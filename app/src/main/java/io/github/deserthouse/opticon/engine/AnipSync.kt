package io.github.deserthouse.opticon.engine

import android.content.Context
import io.github.deserthouse.opticon.network.NetworkExecutor
import io.github.deserthouse.opticon.util.TraceLogger
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * AnipSync — ANIP (Android Notification Icon Project) rules sync.
 *
 * Upstream: https://github.com/BetterAndroid/android-notification-icon-project
 * (renamed from fankes/AndroidNotifyIconAdapt, license AGPL-3.0 -> Apache-2.0).
 * The old repository's json/ data was removed upstream — the legacy base64
 * subscription format is dead; this adapter speaks the new format instead:
 *
 *   <category>/manifest.json — { "<pkg>": { label, format, color, overlay, contributors | target } }
 *   <category>/res/<pkg>.png | .svg
 *
 * Transport (批 UP): the builtin source speaks the upstream release channel
 * ([AnipReleaseChannel]) — a 260-byte manifest tells whether there is a new version;
 * only then is the ~1.8MB bundle downloaded and verified against the manifest's
 * size and SHA-256. If the channel is unavailable the sync falls back to the
 * branch archive (~3.7MB zipball of the whole repository), which is also what
 * custom archive URLs get. One request either way — direct GitHub connections
 * from constrained networks reset long bursts of small requests.
 *
 * Categories: app, game, system/common, system/coloros, system/mios.
 * Output layout is identical to IconLibEngine.ingestJson (dir/{pkg}.png +
 * meta.json), so every downstream consumer (IconLibEngine.lookup,
 * bakeRemote, hook-side cache) works unchanged.
 *
 * Batch SYNC V2: the sync is snapshot-atomic. The new version is built
 * completely inside a sibling staging dir, then swapped in via
 * FileSnapshotSwitch. Upstream revocations (a package absent from the new
 * bundle) take effect — the old live dir is replaced wholesale — and an
 * interrupted sync can no longer leave a half-new/half-old mix (U02: the
 * previous write-in-place loop never deleted anything, so hasIcon/lookup,
 * which key on file existence, could never observe a revocation).
 *
 * 修复批（X-03 / X-07 / X-15 / X-17 / X-23）之后本类只是外壳：构建逻辑在
 * [AnipSnapshotBuilder]（纯 JVM、有测试），读取路径的恢复在 [RuleLibrary]。
 *  - 清单解析不了 = 整体失败；声明了但读不出的包沿用旧图标（失败 ≠ 撤销）；
 *  - 归档根目录自动探测，[url] 可指向自定义归档（默认仍是上游官方地址）；
 *  - 切换失败由原语自己恢复，调用方不再回滚。
 */
object AnipSync {

    private const val TAG = "OptIcon/AnipSync"
    const val BASE =
        "https://raw.githubusercontent.com/BetterAndroid/android-notification-icon-project/main/icons/"
    const val ZIP_URL =
        "https://github.com/BetterAndroid/android-notification-icon-project/archive/refs/heads/main.zip"
    val CATEGORIES = listOf("app", "game", "system/common", "system/coloros", "system/mios")

    /** Internal legacy builtin source id (kept stable so stored prefs resolve). */
    const val BUILTIN_SOURCE_ID = "ania_raw"

    /** 快照的来历：官方发布通道 / 整库归档（兜底，或自定义地址）。 */
    const val CHANNEL_RELEASE = "release"
    const val CHANNEL_ARCHIVE = "archive"

    /** 同步没做成的原因，调用方据此选提示。 */
    enum class Failure {
        /** 本地问题：上一个快照放不回去、切换失败、同步过程中的意外异常。 */
        LOCAL,

        /** 归档没下载下来。 */
        NETWORK,

        /** 归档下载到了，但构建被拒绝：不是完整的 zip、清单解析不了、空快照、超过上限。 */
        INVALID,

        /** 本地写不进去：磁盘满、建不了目录（下载落盘、写快照或写来历文件时出的错，批 MT M3）。 */
        STORAGE
    }

    /**
     * 一次规则库同步的结果。count ≤ 0 = 失败（原因见 [failure]），现有目录不动。
     * [revokedPackages]：同步前在库里、新版本里没有的包（上游撤销）——
     * 供调用方在别的读取通道上把它们的图标一并清掉（修复批 X-04）。
     * [unchanged]：官方通道说上游没有新版本，且现有快照核实过是完整的——没有下载、没有重建，
     * count 是现有快照的条数。
     * [versionTime]：上游这个版本的发布时间（毫秒时间戳），界面用它显示日期；没有版本可报时为 0。
     */
    data class SyncOutcome(
        val count: Int,
        val revokedPackages: List<String> = emptyList(),
        val unchanged: Boolean = false,
        val channel: String = CHANNEL_ARCHIVE,
        val tag: String? = null,
        val versionTime: Long = 0L,
        val failure: Failure? = null
    ) {
        val ok: Boolean get() = count > 0
    }

    /** 内置源的地址是清单基址（历史遗留），不是归档地址；其余地址视为自定义归档地址。 */
    fun archiveUrlFor(sourceUrl: String): String = if (sourceUrl == BASE) ZIP_URL else sourceUrl

    /** 走网络的取字节实现。本地写不进去时抛 [StorageWriteException]（接口的布尔返回值说不出这一种失败）。 */
    internal object NetworkAccess : AnipReleaseChannel.Access {   // SubscriptionManager 包一层识别内容时要拿到它
        override fun fetchSmall(url: String, maxBytes: Long): ByteArray? =
            NetworkExecutor.fetchBytesBounded(url, maxBytes)

        override fun fetchToFile(url: String, dest: File, maxBytes: Long): Boolean =
            accessResult(NetworkExecutor.fetchToFileBounded(url, dest, maxBytes), dest)
    }

    /** 下载结果 → 取字节通道的布尔返回值。存储失败在这里变成异常，免得被接口的布尔值抹平成「没下到」。 */
    internal fun accessResult(outcome: NetworkExecutor.DownloadOutcome, dest: File): Boolean = when (outcome) {
        NetworkExecutor.DownloadOutcome.OK -> true
        NetworkExecutor.DownloadOutcome.STORAGE -> throw StorageWriteException("cannot write ${dest.name}")
        else -> false
    }

    /**
     * [syncDetailed] 的完整结果（含被撤销的包）。同步是阻塞的，调用方负责线程。
     *  [ops] / [access] / [rasterizer] 是注入点，生产用默认值；[manifestUrl] 同理（官方发布清单的地址，
     *  调试包的设备验证套件把它指到本机测试源）。[fallbackArchiveUrl] 是内置源退回整库时用的地址，
     *  null = 上游整库 zipball；设备验证套件同样可以把它指到本机测试源。
     */
    internal fun syncDetailed(
        dir: File,
        onProgress: ((String) -> Unit)? = null,
        context: Context? = null,
        url: String = ZIP_URL,
        ops: FileSnapshotSwitch.FsOps = FileSnapshotSwitch.FsOps.Default,
        access: AnipReleaseChannel.Access? = null,
        rasterizer: AnipSnapshotBuilder.IconRasterizer = AnipSnapshotBuilder.NO_RASTERIZER,
        limits: AnipSnapshotBuilder.Limits = AnipSnapshotBuilder.DEFAULT_LIMITS,
        manifestUrl: String = AnipReleaseChannel.MANIFEST_URL,
        fallbackArchiveUrl: String? = null
    ): SyncOutcome {
        // Context-free callers (hook self-sync) fall back to locale tables so the
        // progress strings stay single-language on either locale.
        fun progress(resId: Int) = onProgress?.invoke(
            if (context != null) context.getString(resId)
            else if (Locale.getDefault().language == "zh") ZH_PROGRESS[resId].orEmpty()
            else EN_PROGRESS[resId].orEmpty()
        )
        // 入口收敛。旧版放不回去就拒绝同步：绝不能在完好的 prev 旁边建一个空的 live
        // ——下一次收敛会把它当成「新版已上线」而删掉 prev（X-07）。
        if (!RuleLibrary.prepareForSync(dir, ops)) {
            TraceLogger.w(TAG, "ANIP sync refused: previous snapshot cannot be restored")
            return SyncOutcome(0, failure = Failure.LOCAL)
        }
        dir.setExecutable(true, false)
        dir.setReadable(true, false)
        val parent = dir.parentFile ?: return SyncOutcome(0, failure = Failure.LOCAL)
        // Zip lands OUTSIDE dir — the whole dir is about to be replaced, and
        // this also sweeps legacy in-dir zips on the first snapshot switch.
        val zipFile = File(parent, dir.name + RuleLibrary.ARCHIVE_TMP_SUFFIX)
        val staging = FileSnapshotSwitch.stagingOf(parent, dir.name)
        val net = access ?: NetworkAccess
        try {
            var source = RuleLibrary.Source(CHANNEL_ARCHIVE, null, 0L, null)
            // 整库归档：内置源的兜底，或自定义归档地址
            fun fetchArchive(archiveUrl: String): Boolean {
                progress(io.github.deserthouse.opticon.R.string.sync_anip_bundle)
                if (!net.fetchToFile(archiveUrl, zipFile, limits.archiveBytes)) {
                    TraceLogger.w(TAG, "ANIP archive could not be downloaded: $archiveUrl")
                    return false
                }
                source = RuleLibrary.Source(CHANNEL_ARCHIVE, null, System.currentTimeMillis(), sha256Of(zipFile))
                return true
            }

            var haveArchive = false
            if (url == ZIP_URL) {
                // 内置源：先走官方发布通道，用不上再退回整库
                when (val fetched = AnipReleaseChannel.fetchLatest(net, manifestUrl)) {
                    is AnipReleaseChannel.Fetched.Ok -> {
                        val release = fetched.release
                        val live = RuleLibrary.readSource(dir)
                        val liveCount = RuleLibrary.packages(dir).size
                        // 「已经是这个版本」要三件事都成立，缺一件就重新下载（盲审 BU-05 / BU-06）：
                        //  ① 来历记录说的就是这个版本；② 图标一个不少（缓存目录可能被系统或清理工具删掉一部分）；
                        //  ③ 目录没有被旧版规则就地写入过——旧版落库会覆盖图标和 meta，却留下旧的来历记录。
                        val alreadyCurrent = live != null && live.icons > 0 && liveCount == live.icons &&
                            live.channel == CHANNEL_RELEASE && live.tag == release.tag &&
                            !File(dir, IconLibEngine.LEGACY_ORIGIN_FILE).exists()
                        if (alreadyCurrent) {
                            TraceLogger.i(TAG, "ANIP source: release ${release.tag} is already in place ($liveCount icons) — nothing to download")
                            return SyncOutcome(
                                liveCount, emptyList(), unchanged = true, channel = CHANNEL_RELEASE,
                                tag = release.tag, versionTime = release.timestamp
                            )
                        }
                        progress(io.github.deserthouse.opticon.R.string.sync_anip_bundle)
                        val downloaded = net.fetchToFile(release.downloadUrl, zipFile, release.size)
                        if (downloaded && AnipReleaseChannel.verify(zipFile, release)) {
                            source = RuleLibrary.Source(CHANNEL_RELEASE, release.tag, release.timestamp, release.sha256)
                            TraceLogger.i(TAG, "ANIP source: release ${release.tag} (${release.size} bytes, sha256 verified)")
                            haveArchive = true
                        } else {
                            TraceLogger.w(
                                TAG,
                                "ANIP release ${release.tag} " +
                                    (if (downloaded) "failed its size / sha256 verification" else "could not be downloaded") +
                                    " — falling back to the branch archive"
                            )
                            zipFile.delete()
                        }
                    }

                    is AnipReleaseChannel.Fetched.Unavailable ->
                        TraceLogger.w(TAG, "ANIP release channel unavailable (${fetched.reason}) — falling back to the branch archive")
                }
            }
            if (!haveArchive && !fetchArchive(fallbackArchiveUrl ?: url)) return SyncOutcome(0, failure = Failure.NETWORK)

            progress(io.github.deserthouse.opticon.R.string.sync_unpacking)
            val before = RuleLibrary.packages(dir)
            val built = when (
                val result = AnipSnapshotBuilder.build(
                    zipFile, oldDir = dir, staging = staging,
                    preferZh = Locale.getDefault().language == "zh",
                    rasterizer = rasterizer, limits = limits
                )
            ) {
                is AnipSnapshotBuilder.Result.Rejected -> {
                    TraceLogger.w(TAG, "ANIP snapshot rejected (${result.reason}) — keeping live dir")
                    return SyncOutcome(0, failure = Failure.INVALID)
                }
                is AnipSnapshotBuilder.Result.Built -> result
            }
            val stats = built.stats
            TraceLogger.i(
                TAG,
                "ANIP snapshot built: ${built.items.size} icons " +
                    "(declared ${stats.declared}, written ${stats.written}, rendered ${stats.rendered}, " +
                    "aliased ${stats.aliased}, carried over ${stats.carriedOver}, missing ${stats.missing}, " +
                    "unresolved ${stats.unresolved}, render failed ${stats.renderFailed})"
            )

            // 来历随快照一起切换：下一次同步据此判断官方通道有没有新版本，以及这份快照还完不完整
            if (!RuleLibrary.writeSource(staging, source.copy(icons = built.items.size))) {
                TraceLogger.w(TAG, "ANIP snapshot source record could not be written — keeping live dir")
                return SyncOutcome(0, failure = Failure.STORAGE)
            }

            // Switch: staging validated, swap atomically. IconLibEngine's
            // cacheDir File is path-keyed (re-resolved per lookup) and the App
            // caller rebuilds metaIndex/l1Cache right after this returns, so
            // no extra invalidation hook is needed.
            try {
                FileSnapshotSwitch.switchIn(parent, dir.name, ops)
                dir.setExecutable(true, false)
                dir.setReadable(true, false)
            } catch (e: Exception) {
                // switchIn 自己负责恢复：返回前旧版已放回原位，
                // 或停在读取路径认得的中间态（X-23，调用方不再回滚）。
                TraceLogger.w(TAG, "ANIP switch failed, live dir restored: ${e.message}")
                return SyncOutcome(0, failure = Failure.LOCAL)
            }
            val after = HashSet<String>(built.items.size)
            built.items.forEach { after.add(it.pkg) }
            val revoked = before.filter { it !in after }.sorted()
            TraceLogger.i(
                TAG,
                "ANIP sync: ${built.items.size} icons switched in, ${revoked.size} revoked (channel ${source.channel})"
            )
            return SyncOutcome(
                built.items.size, revoked,
                unchanged = false, channel = source.channel, tag = source.tag, versionTime = source.timestamp
            )
        } catch (_: StorageWriteException) {
            TraceLogger.w(TAG, "ANIP sync could not write to local storage — nothing was switched in")
            return SyncOutcome(0, failure = Failure.STORAGE)
        } catch (e: Exception) {
            TraceLogger.w(TAG, "ANIP sync error: ${e.message}")
            return SyncOutcome(0, failure = Failure.LOCAL)
        } finally {
            // 清理先于返回：归档与没上位的暂存目录都不留
            staging.deleteRecursively()
            zipFile.delete()
        }
    }

    private fun sha256Of(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    private val ZH_PROGRESS = mapOf(
        io.github.deserthouse.opticon.R.string.sync_anip_bundle to "正在下载 ANIP 资源包…",
        io.github.deserthouse.opticon.R.string.sync_unpacking to "正在解包 ANIP 资源…"
    )
    private val EN_PROGRESS = mapOf(
        io.github.deserthouse.opticon.R.string.sync_anip_bundle to "Downloading ANIP bundle…",
        io.github.deserthouse.opticon.R.string.sync_unpacking to "Unpacking ANIP resources…"
    )
}
