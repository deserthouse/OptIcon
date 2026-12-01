package io.github.deserthouse.opticon.engine

import android.content.Context
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.domain.SourceFormat
import io.github.deserthouse.opticon.network.NetworkExecutor
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.TraceLogger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * SubscriptionManager - icon rule sync from user-selected source
 *
 * Single-source sync with validation. User selects source in Settings.
 *
 * 修复批之后 [sync] 是**同步阻塞**的，调用方负责线程。此前连通性探测是异步回调，
 * 函数返回后真正的工作还在网络线程上跑——进程级互斥罩不住整个过程。
 */
object SubscriptionManager {

    private const val TAG = "OptIcon/Subscription"

    private const val RULES_FILE = "icon_rules.json"
    private const val HASH_FILE = "icon_rules.hash"

    /** 资源文案。生产走 Context.getString；单测换成不依赖 Android 资源的实现
     *  （android.jar 的桩里 getString 永远返回 null，引擎外壳的接线测试走不通）。 */
    internal var strings: (Context, Int, Array<out Any?>) -> String = { c, id, args ->
        if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
    }

    private fun Context.txt(id: Int, vararg args: Any?): String = strings(this, id, args)

    /** 规则库同步取字节的通道。生产为 null（走网络）；单测注入不联网的实现——
     *  例如把同步卡在取清单那一步，用来验证进程级互斥。
     *
     *  这里原先是一个「连通性探测」（GET 上游 GitHub Raw 的 README，不通就报网络不可用）。
     *  批 UP（U1-c）去掉了：下载走的是 github.com，探测的却是 raw.githubusercontent.com，
     *  后者不通、前者通的网络里，内置规则源的同步会被误拦（hook 侧的后台同步不探测，反而能成）。 */
    internal var releaseAccess: AnipReleaseChannel.Access? = null

    /** 内置源的清单地址从哪里读。生产读偏好里的设备验证入口（只有调试包写得了，见 PreferenceManager）；
     *  读不到就是上游官方地址。 */
    internal var anipManifestOverride: () -> String? = { PreferenceManager.anipManifestOverride() }

    /** 内置源退回整库时下的地址从哪里读（调试包的设备验证入口；生产读不到，就是上游整库）。 */
    internal var anipArchiveOverride: () -> String? = { PreferenceManager.anipArchiveOverride() }

    /** SVG → PNG 的渲染器（批 UP）。生产是 [SvgRasterizer]；单测换成不依赖 Android 图形的实现——
     *  渲染本身在设备上验证。 */
    internal var svgRasterizer: AnipSnapshotBuilder.IconRasterizer = SvgRasterizer

    /** 旧版规则源下载的上限（批 W1），与归档相同。 */
    internal const val LEGACY_MAX_BYTES: Long = 64L * 1024 * 1024

    /** 旧版规则源的取字节（批 W1）：带上限、带进度；正文更长时截断并把读到的给回去——内容要是别的
     *  格式（zip），截断了也能按开头认出来。单测注入不联网的实现。 */
    internal var legacyFetch: (url: String, onProgress: ((Long, Long) -> Unit)?) -> NetworkExecutor.HeadFetch? =
        { url, p -> NetworkExecutor.fetchBytesHead(url, LEGACY_MAX_BYTES, p) }

    /** 同步入口看到的源登记（批 W1）。生产读偏好；单测换成内存实现。 */
    internal interface SourceRegistry {
        fun activeAniaSourceId(): String
        fun url(id: String): String?
        fun format(id: String): SourceFormat?
        /** 自定义源才参与格式修复——内置源的格式是固定的。 */
        fun isCustom(id: String): Boolean
        /** 把源登记的格式改成 [to]。走既有的写路径：选中项的校正一并做（源离开通知图标源列表时回到内置源）。 */
        fun repairFormat(id: String, from: SourceFormat, to: SourceFormat)
    }

    private object PrefRegistry : SourceRegistry {
        override fun activeAniaSourceId(): String = PreferenceManager.getActiveAniaSourceId()
        override fun url(id: String): String? = PreferenceManager.getSourceUrl(id)
        override fun format(id: String): SourceFormat? = PreferenceManager.getSourceFormat(id)
        override fun isCustom(id: String): Boolean =
            !PreferenceManager.isBuiltinSource(id) && PreferenceManager.findSource(id) != null
        override fun repairFormat(id: String, from: SourceFormat, to: SourceFormat) {
            val source = PreferenceManager.findSource(id) ?: return
            PreferenceManager.updateCustomSource(source.id, source.name, source.url, source.description, to)
            TraceLogger.i(TAG, "source format repaired: id=${source.id} ${from.name} -> ${to.name} (payload says so)")
        }
    }

    internal var registry: SourceRegistry = PrefRegistry

    data class SyncResult(
        val success: Boolean,
        val iconCount: Int = 0,
        val wasChanged: Boolean = false,
        val errorMessage: String? = null,
        /** 上游撤销的包（规则库快照同步）。调用方据此清理别的读取通道上的图标（修复批 X-04）。 */
        val revokedPackages: List<String> = emptyList(),
        /** 被进程级同步互斥拒绝（已有同步在进行）。不是失败，界面不以错误色显示。 */
        val busy: Boolean = false,
        /** 规则库快照的版本标签（来自上游官方发布通道；整库归档没有）。 */
        val tag: String? = null,
        /** 上游这个版本的发布时间（毫秒时间戳）；没有版本可报时为 0。 */
        val versionTime: Long = 0L,
        /** 源登记的格式与内容不符，已经改好（批 W1）。非空时 [errorMessage] 是给用户的说明，不是失败。 */
        val formatRepaired: SourceFormat? = null,
        /**
         * 这次同步实际走的格式（成功时有值）。批 W1 的修复会在同步中途把登记的格式改掉、按新格式把同步做完——
         * 调用方发起前算好的那个格式这时已经过期：收尾「旧版规则文件要不要导入」必须按这个来，否则刚同步好的
         * 规则库会被盘上残留的旧版规则文件就地覆盖回去（盲审 W-1，2026-12-01）。
         */
        val usedFormat: SourceFormat? = null
    )

    /** Pre-V3 url-prefix heuristic, kept ONLY as the fallback for legacy
     *  callers that pass neither sourceFormat nor a resolvable source id. */
    private fun legacyRoute(url: String): SourceFormat =
        if (url.startsWith(AnipSync.BASE)) SourceFormat.ANIP_BUNDLE else SourceFormat.LEGACY_JSON

    /** 同步实际会走的格式：显式格式 → 源上登记的格式 → 旧的地址前缀启发式。
     *  同步后的收尾（旧版规则文件要不要导入）必须用同一个判断。 */
    fun resolveFormat(sourceFormat: SourceFormat?, url: String): SourceFormat =
        sourceFormat
            ?: registry.format(registry.activeAniaSourceId())
            ?: legacyRoute(url)

    /**
     * 阻塞直到同步结束。[onResult] 在调用线程上回调。
     *
     * 进行期间持有 [SyncGate]（修复批 X-22）：已有同步在跑时立即返回 busy，不排队——
     * 两次同步并发会互删对方的暂存目录。
     */
    fun sync(
        context: Context,
        sourceUrl: String? = null,
        sourceFormat: SourceFormat? = null,
        onProgress: ((String) -> Unit)? = null,
        onResult: (SyncResult) -> Unit,
        /** 发起同步时选中的源。带上它，同步中途「按内容改格式」改的才是用户点的那个源——
         *  不带的话要到同步线程上现读选中项，用户这时切了源就会改到另一个头上（对抗自查 F-12） */
        sourceId: String? = null
    ) {
        if (!SyncGate.tryAcquire()) {
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_busy), busy = true))
            return
        }
        // 同步体里的意外（磁盘写失败、读偏好出错……）如实报失败，不让异常逃到调用方的协程里
        // 带崩进程；应用图标库那一侧的编排层本来就是这样兜的。结果只送达一次：异常若出自
        // 回调本身（界面已经拿到结果），不重复送达。
        var delivered = false
        fun deliver(result: SyncResult) {
            delivered = true
            onResult(result)
        }
        try {
            syncHoldingGate(context, sourceUrl, sourceFormat, onProgress, ::deliver, allowRepair = true, sourceId = sourceId)
        } catch (e: Exception) {
            TraceLogger.w(TAG, "sync failed unexpectedly: $e")
            if (!delivered) deliver(SyncResult(false, errorMessage = context.txt(R.string.sync_failed)))
        } finally {
            SyncGate.release()
        }
    }

    private fun syncHoldingGate(
        context: Context,
        sourceUrl: String?,
        sourceFormat: SourceFormat?,
        onProgress: ((String) -> Unit)?,
        onResult: (SyncResult) -> Unit,
        sourceId: String? = null
    ) = syncHoldingGate(context, sourceUrl, sourceFormat, onProgress, onResult, allowRepair = true, sourceId = sourceId)

    /**
     * [allowRepair]：这一次同步里还能不能修源的格式——修过一次之后按新格式重进，不再修（不会来回改）。
     *
     * 格式修复（批 W1）：0.19.6 的一次性迁移把不在 ANIP 基址下的自定义源一律记成「旧版 JSON」，包括 zip
     * 形式的应用图标源；这些源同步时把 zip 当文本下载、报「数据无效」，只能手动编辑格式。现在按下载到的
     * 内容认：认得出就改登记的格式，认不出不改、照旧如实报。只对自定义源做，内置源的格式是固定的。
     */
    private fun syncHoldingGate(
        context: Context,
        sourceUrl: String?,
        sourceFormat: SourceFormat?,
        onProgress: ((String) -> Unit)?,
        onResult: (SyncResult) -> Unit,
        allowRepair: Boolean,
        sourceId: String? = null
    ) {
        val activeId = sourceId ?: registry.activeAniaSourceId()
        val url = sourceUrl ?: registry.url(activeId)
        if (url == null) {
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_no_source)))
            return
        }
        val format = resolveFormat(sourceFormat, url)
        if (format == SourceFormat.UNSPECIFIED) {
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_format_unspecified)))
            return
        }
        val repairableId = activeId.takeIf { allowRepair && registry.isCustom(it) }

        onProgress?.invoke(context.txt(R.string.sync_preparing))

        // ANIP source (bundle → snapshot) — resource-sync, no base64 JSON
        if (format == SourceFormat.ANIP_BUNDLE) {
            onProgress?.invoke(context.txt(R.string.sync_fetching_manifests))
            // 自定义源：下载归档时顺手认内容。同步要是被拒（归档不是 ANIP 资源包），归档在返回前就删了，
            // 事后没地方看它是什么——所以记在取字节这一层。
            val sniffer = if (repairableId != null) SniffingAccess(releaseAccess ?: AnipSync.NetworkAccess) else null
            val outcome = AnipSync.syncDetailed(
                File(context.filesDir, IconLibEngine.CACHE_DIR_ACCESSIBLE),
                onProgress,
                context,
                // 修复批 X-17：自定义「ANIP 资源包」地址从此真的被使用
                AnipSync.archiveUrlFor(url),
                access = sniffer ?: releaseAccess,
                rasterizer = svgRasterizer,
                manifestUrl = anipManifestOverride() ?: AnipReleaseChannel.MANIFEST_URL,
                fallbackArchiveUrl = anipArchiveOverride()
            )
            if (outcome.count <= 0) {
                // 归档其实是 PICP 整库包：登记改过来，提示去应用图标源里同步（不在这里下几百 MB）
                if (repairableId != null && sniffer?.kind == PayloadKind.PICP_ZIPBALL) {
                    onResult(repairSourceFormat(context, repairableId, format, SourceFormat.PICP_ZIPBALL))
                    return
                }
                // 没下到、下到了但用不了、本地出了状况——三种原因各有各的提示
                onResult(
                    SyncResult(
                        false,
                        errorMessage = context.txt(
                            when (outcome.failure) {
                                AnipSync.Failure.NETWORK -> R.string.sync_download_failed
                                AnipSync.Failure.INVALID -> R.string.sync_invalid_data
                                AnipSync.Failure.STORAGE -> R.string.sync_storage_full
                                else -> R.string.sync_failed
                            }
                        )
                    )
                )
                return
            }
            File(context.filesDir, HASH_FILE).writeText("${outcome.count}", Charsets.UTF_8)
            onResult(
                SyncResult(
                    success = true,
                    iconCount = outcome.count,
                    // 官方通道说上游没有新版本时快照没动：镜像与撤销清理不必重做。
                    // 调用方收到 wasChanged = false 仍会核实共享目录里的镜像还齐不齐（见 RuleSyncFinisher.repairIfNeeded）。
                wasChanged = !outcome.unchanged,
                revokedPackages = outcome.revokedPackages,
                tag = outcome.tag,
                versionTime = outcome.versionTime,
                usedFormat = SourceFormat.ANIP_BUNDLE
            )
        )
        return
    }

        if (format == SourceFormat.PICP_ZIPBALL) {
            // A PICP payload has no place in the ANIA sync flow — the V3
            // list split should make this unreachable; fail honestly if a
            // stale pointer ever lands here.
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_invalid_data)))
            return
        }

        onProgress?.invoke(context.txt(R.string.sync_downloading))
        val fetch = legacyFetch(url) { downloaded, total ->
            val kb = downloaded / 1024
            val text = if (total > 0) "$kb / ${total / 1024} KB (${downloaded * 100 / total} %)" else "$kb KB"
            onProgress?.invoke(context.txt(R.string.sync_downloading_progress, text))
        }

        if (fetch == null) {
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_download_failed)))
            return
        }

        // 登记成旧版 JSON，内容却是 zip：按内容改登记的格式
        val kind = PayloadSniffer.sniff(fetch.bytes)
        if (repairableId != null && (kind == PayloadKind.PICP_ZIPBALL || kind == PayloadKind.ANIP_BUNDLE)) {
            val actual = kind.asSourceFormat()
            if (actual == SourceFormat.PICP_ZIPBALL) {
                onResult(repairSourceFormat(context, repairableId, format, actual))
                return
            }
            registry.repairFormat(repairableId, format, actual)
            // 其实是 ANIP 资源包：格式已改好，当次同步按新格式做完
            syncHoldingGate(context, sourceUrl, actual, onProgress, onResult, allowRepair = false, sourceId = sourceId)
            return
        }
        if (fetch.truncated) {
            // 超过上限：与带上限的取字节同一个结局
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_download_failed)))
            return
        }
        val json = fetch.bytes.toString(Charsets.UTF_8)

        val iconCount = validateAndCountIcons(json)
        if (iconCount <= 0) {
            onResult(SyncResult(false, errorMessage = context.txt(R.string.sync_invalid_data)))
            return
        }

        if (!needsApply(context, json)) {
            onResult(SyncResult(true, iconCount = iconCount, wasChanged = false, usedFormat = format))
            return
        }

        onProgress?.invoke(context.txt(R.string.sync_saving, iconCount))
        saveRules(context, json, iconCount)
        onResult(SyncResult(true, iconCount = iconCount, wasChanged = true, usedFormat = format))
    }

    /** 下载归档时顺手识别内容（批 W1）。只包 fetchToFile——清单那一步不认。 */
    private class SniffingAccess(inner: AnipReleaseChannel.Access) : AnipReleaseChannel.Access {
        var kind: PayloadKind? = null
            private set
        private val inner: AnipReleaseChannel.Access = inner
        override fun fetchSmall(url: String, maxBytes: Long): ByteArray? = inner.fetchSmall(url, maxBytes)
        override fun fetchToFile(url: String, dest: File, maxBytes: Long): Boolean {
            val ok = inner.fetchToFile(url, dest, maxBytes)
            if (ok) kind = try { dest.inputStream().use { PayloadSniffer.sniffZip(it) } } catch (_: Exception) { null }
            return ok
        }
    }

    /** 把源登记的格式改过来。结果不算失败：[SyncResult.errorMessage] 是给用户的说明。 */
    private fun repairSourceFormat(context: Context, id: String, from: SourceFormat, to: SourceFormat): SyncResult {
        registry.repairFormat(id, from, to)
        return SyncResult(false, errorMessage = context.txt(R.string.sync_source_is_picp), formatRepaired = to)
    }

    private fun PayloadKind.asSourceFormat(): SourceFormat = when (this) {
        PayloadKind.PICP_ZIPBALL -> SourceFormat.PICP_ZIPBALL
        PayloadKind.ANIP_BUNDLE -> SourceFormat.ANIP_BUNDLE
        else -> SourceFormat.UNSPECIFIED
    }

    private fun validateAndCountIcons(json: String): Int {
        return try {
            if (json.trimStart().startsWith("<")) -1
            else {
                val arr = if (json.trimStart().startsWith("[")) JSONArray(json)
                else JSONObject(json).optJSONArray("apps") ?: JSONArray()
                var count = 0
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (obj.has("packageName") && obj.has("iconBitmap")) count++
                }
                count
            }
        } catch (e: Exception) { -1 }
    }

    /**
     * 下载到的旧版（Legacy JSON）规则要不要重新落库。
     *
     * 内容没变也可能要：期间规则库（ANIP）同步过，库目录被整个换成了它的快照，旧版图标已经不在
     * 盘上。旧版落库时会在库目录里留一个来源标记（[IconLibEngine.LEGACY_ORIGIN_FILE]），整目录切换
     * 时标记随之消失。少了这一条，从规则库切回内容没变的旧版源会直接报「已是最新」——旧版独有的包
     * 的镜像在上一步被当作撤销删掉之后再也回不来（独立复审 D-03）。
     */
    internal fun needsApply(context: Context, newJson: String): Boolean {
        val file = File(context.filesDir, RULES_FILE)
        if (!file.exists()) return true
        val origin = File(File(context.filesDir, IconLibEngine.CACHE_DIR_ACCESSIBLE), IconLibEngine.LEGACY_ORIGIN_FILE)
        if (!origin.exists()) return true
        return file.readText() != newJson
    }

    private fun saveRules(context: Context, json: String, iconCount: Int) {
        val file = File(context.filesDir, RULES_FILE)
        val tmp = File(context.filesDir, "$RULES_FILE.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(json, Charsets.UTF_8)
        }
        try { file.setReadable(true, false) } catch (_: Exception) {}
        File(context.filesDir, HASH_FILE).writeText("$iconCount", Charsets.UTF_8)
        TraceLogger.i(TAG, "Saved $iconCount icon rules (${file.length()} bytes)")
    }

    fun hasRules(context: Context): Boolean =
        File(context.filesDir, RULES_FILE).let { it.exists() && it.length() > 100 }

    fun getIconCount(context: Context): Int =
        try { File(context.filesDir, HASH_FILE).readText().toIntOrNull() ?: 0 } catch (_: Exception) { 0 }

    fun readRulesJson(context: Context): String? =
        File(context.filesDir, RULES_FILE).takeIf { it.exists() }?.readText(Charsets.UTF_8)
}
