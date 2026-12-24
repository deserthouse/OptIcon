package io.github.deserthouse.opticon.engine

import android.content.Context
import android.util.LruCache
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.deserthouse.opticon.util.TraceLogger
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * IconPackEngine — 第三方分层图标包提取 (方案2)
 *
 * 探测系统已安装的图标包（如"完美图标计划"pzcn），解析 appfilter.xml 匹配
 * 目标应用，提取 AdaptiveIconDrawable 的 foreground 前景层，Tint 纯白后缩放。
 *
 * 图标包识别：通过 intent-filter com.novalauncher.THEME 与 org.adw.launcher.THEMES
 */
object IconPackEngine {

    private const val TAG = "OptIcon/IconPack"

    data class IconPackInfo(
        val packageName: String,
        val label: String,
        val icon: Bitmap?,
        val revision: Long
    )

    /**
     * Single icon entry from an icon pack's appfilter.xml.
     * componentRaw: raw "ComponentInfo{...}" string from XML
     * drawableName: drawable resource name in the icon pack
     */
    data class PackIconEntry(
        val componentRaw: String,
        val componentPackage: String?,
        val drawableName: String
    )

    /**
     * 图标包里的一个图标：drawable 名 + 引用它的全部 component（批 W4）。
     * 浏览网格一格一个图标；选择结果不变（仍是包名 + drawable 名）。
     */
    data class PackIcon(
        val drawableName: String,
        val components: List<PackIconEntry>
    )

    /**
     * 把 appfilter 的条目按图标聚合（批 W4）：同一个 drawable 被多个 component 引用时合成一格，
     * component 全部保留（顺序 = 首次出现的顺序）；完全重复的条目只算一次。图标之间按首次出现的顺序。
     * 此前浏览网格每个 <item> 一格，同一个图标被多个应用引用时就出现多份，只能按单条 component 找。
     */
    internal fun aggregatePackIcons(entries: List<PackIconEntry>): List<PackIcon> {
        val byDrawable = LinkedHashMap<String, MutableList<PackIconEntry>>()
        for (e in entries) {
            val list = byDrawable.getOrPut(e.drawableName) { mutableListOf() }
            if (list.none { it.componentRaw == e.componentRaw }) list.add(e)
        }
        return byDrawable.map { (drawable, components) -> PackIcon(drawable, components) }
    }

    /**
     * Launcher-style picker ordering (cf. Nova/Lawnchair): icons the pack already
     * maps to this app's component float to the top, then entries whose drawable
     * name hints at the app (label or package segment), then everything else
     * alphabetically. With a [query], entries are first tiered: exact match >
     * prefix > substring > subsequence fuzzy (min 3 chars). The query is matched
     * against the drawable name and every component that references it (批 W4：
     * an alias component finds the shared icon). A query naming the
     * app itself (label or package) is treated as "icons for this app": instead
     * of discarding everything, its hint-matched icons survive the filter.
     */
    internal fun sortPackIcons(
        icons: List<PackIcon>,
        targetPkg: String,
        appLabel: String,
        query: String
    ): List<PackIcon> {
        val q = query.trim().lowercase()
        val pkgSeg = targetPkg.substringAfterLast('.').lowercase()
        val label = appLabel.lowercase().replace(" ", "")
        // A missing hint must never become contains("") and match the whole pack.
        val hints = listOf(pkgSeg, label).filter { it.length >= 3 }
        fun matchesHint(name: String) = hints.any { name.contains(it) }
        // "wechat"/"com.tencent.wechat" queries should surface the app's icons
        val targetsApp = q.length >= 3 && (
            label.contains(q) || targetPkg.lowercase().contains(q) || matchesHint(q)
        )
        fun subseq(s: String): Boolean {
            var i = 0
            for (ch in s) if (i < q.length && ch == q[i]) i++
            return i == q.length
        }
        val filtered = if (q.isEmpty()) icons.map { it to 0 } else icons.mapNotNull { e ->
            val d = e.drawableName.lowercase()
            val comps = e.components.map { it.componentRaw.lowercase() }
            val tier = when {
                d == q || comps.any { it == q } -> 0
                d.startsWith(q) || comps.any { it.startsWith(q) } -> 1
                d.contains(q) || comps.any { it.contains(q) } -> 2
                targetsApp && matchesHint(d) -> 2
                q.length >= 3 && subseq(d) -> 3
                else -> return@mapNotNull null
            }
            e to tier
        }
        return filtered.sortedWith(
            compareBy(
                { it.second },
                { if (it.first.components.any { c -> c.componentPackage == targetPkg }) 0 else 1 },
                { if (matchesHint(it.first.drawableName.lowercase())) 0 else 1 },
                { it.first.drawableName.lowercase() }
            )
        ).map { it.first }
    }

    private val themes = listOf("com.novalauncher.THEME", "org.adw.launcher.THEMES")

    private fun themeActivities(context: Context, pkg: String? = null) = themes.asSequence().flatMap {
        context.packageManager.queryIntentActivities(Intent(it).setPackage(pkg), 0)
    }.distinctBy { it.activityInfo.packageName }

    /** Disabled packages can still expose Resources. Require an enabled theme activity as well. */
    fun currentRevision(context: Context, pkg: String): Long? = try {
        val info = context.packageManager.getPackageInfo(pkg, 0)
        info.lastUpdateTime.takeIf { info.applicationInfo?.enabled == true && themeActivities(context, pkg).any() }
    } catch (_: Exception) {
        null
    }

    fun listInstalledIconPacks(context: Context): List<IconPackInfo> {
        val pm = context.packageManager
        return themeActivities(context).mapNotNull { ri ->
            val pkg = ri.activityInfo.packageName
            try {
                val info = pm.getPackageInfo(pkg, 0)
                if (info.applicationInfo?.enabled != true) return@mapNotNull null
                val icon = try {
                    drawableToBitmap(ri.loadIcon(pm), 48)
                } catch (_: Exception) { null }
                IconPackInfo(pkg, ri.loadLabel(pm).toString(), icon, info.lastUpdateTime)
            } catch (_: Exception) { null } // removed while enumerating
        }.toList()
    }

    /**
     * 列出指定图标包里的全部图标（来自 appfilter.xml 的 <item> 节点，按 drawable 聚合——
     * 一个图标一格，引用它的 component 全部保留），供 UI 呈现手动选择/浏览图标资产。
     */
    fun listAllIcons(context: Context, iconPackPkg: String): List<PackIcon>? {
        val result = mutableListOf<PackIconEntry>()
        try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val xmlId = packRes.getIdentifier("appfilter", "xml", iconPackPkg)
            if (xmlId == 0) return emptyList()

            packRes.getXml(xmlId).use { xml ->
                var event = xml.next()
                while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (event == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "item") {
                        val comp = xml.getAttributeValue(null, "component")
                        val drawable = xml.getAttributeValue(null, "drawable")
                        if (drawable != null) {
                            val pkg = if (comp != null) extractComponentPackage(comp) else null
                            result.add(PackIconEntry(
                                componentRaw = comp ?: "",
                                componentPackage = pkg,
                                drawableName = drawable
                            ))
                        }
                    }
                    event = xml.next()
                }
            }
        } catch (e: Exception) {
            TraceLogger.w(TAG, "listAllIcons failed: ${e.message}")
            return null // never expose a partially parsed catalogue
        }
        // Real packs (e.g. Pure) ship duplicate <item> lines (same component+drawable
        // repeated); the browse grid keys on the drawable, so an icon listed twice
        // would crash Compose with "Key was already used". Aggregation also dedupes.
        return aggregatePackIcons(result)
    }

    /**
     * 从图标包中按指定 drawable 名渲染到位图（用于浏览预览），
     * 支持自适应模式直接返回原图，预览失败时返回 null。
     */
    fun loadIconPreview(context: Context, iconPackPkg: String, drawableName: String, size: Int = 48): Bitmap? {
        try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val drawableId = packRes.getIdentifier(drawableName, "drawable", iconPackPkg)
            if (drawableId == 0) return null
            val drawable = packRes.getDrawable(drawableId, null) ?: return null
            return drawableToBitmap(drawable, size)
        } catch (e: Exception) {
            return null
        }
    }

    // ━━━ Grid preview pipeline (#12 fix): cache + throttle ━━━
    // Scrolling a 7000+ icon pack used to spawn a full drawable decode per
    // visible cell (getResourcesForApplication + getDrawable each) — that is
    // the "scroll and crash" OOM source. Now: Resources cached per pack,
    // decoded 48px bitmaps cached per (pack,drawable,size), decode throttled
    // to 2 concurrent, and LruCache bounds memory (~512 × 9KB ≈ 4.6MB).

    private val packResourcesCache = LruCache<String, android.content.res.Resources>(4)
    private val previewCache = LruCache<String, Bitmap>(512)
    private val decodeDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(2)

    private fun packResources(context: Context, iconPackPkg: String, revision: Long): android.content.res.Resources? {
        val key = "$iconPackPkg:$revision"
        packResourcesCache.get(key)?.let { return it }
        return try {
            context.packageManager.getResourcesForApplication(iconPackPkg)
                .also { packResourcesCache.put(key, it) }
        } catch (e: Exception) {
            null
        }
    }

    /** Cached + throttled preview for grid scrolling. Suspends on the
     *  2-permit decode dispatcher; repeat calls hit the LruCache. */
    suspend fun loadIconPreviewCached(
        context: Context, iconPackPkg: String, drawableName: String, size: Int = 48, revision: Long
    ): Bitmap? = kotlinx.coroutines.withContext(decodeDispatcher) {
        val key = "$iconPackPkg:$revision:$drawableName:$size"
        previewCache.get(key)?.let { return@withContext it }
        try {
            val res = packResources(context, iconPackPkg, revision) ?: return@withContext null
            val drawableId = res.getIdentifier(drawableName, "drawable", iconPackPkg)
            if (drawableId == 0) return@withContext null
            val drawable = res.getDrawable(drawableId, null) ?: return@withContext null
            val bmp = drawableToBitmap(drawable, size)
            previewCache.put(key, bmp)
            bmp
        } catch (e: Exception) {
            TraceLogger.w(TAG, "loadIconPreviewCached($drawableName): ${e.message}")
            null
        }
    }

    /** Resolve the same drawable name the grid would pass to the shared renderer. */
    internal fun findMatchingDrawable(
        context: Context,
        iconPackPkg: String,
        targetPkg: String
    ): String? {
        try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val xmlId = packRes.getIdentifier("appfilter", "xml", iconPackPkg)
            if (xmlId == 0) return null

            val xml = packRes.getXml(xmlId)
            var event = xml.next()
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (event == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "item") {
                    val comp = xml.getAttributeValue(null, "component")
                    val drawable = xml.getAttributeValue(null, "drawable")
                    if (comp != null && drawable != null) {
                        // component = "ComponentInfo{targetPkg/targetPkg.SplashActivity}"
                        val pkg = extractComponentPackage(comp)
                        if (pkg == targetPkg) {
                            return drawable
                        }
                    }
                }
                event = xml.next()
            }
        } catch (e: Exception) {
            TraceLogger.w(TAG, "appfilter parse failed: ${e.message}")
        }
        return null
    }

    /**
     * 从 ComponentInfo{…} 字符串提取包名。
     * 例如 "ComponentInfo{com.example/com.example.MainActivity}" → "com.example"
     */
    private fun extractComponentPackage(component: String): String? {
        val start = component.indexOf('{').takeIf { it >= 0 } ?: return null
        val end = component.indexOf('/').takeIf { it >= 0 } ?: component.indexOf('}')
        if (end < 0) return null
        return component.substring(start + 1, end)
    }

    // ━━ 工具 ━━

    fun hasLaunchableActivity(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        } catch (_: Exception) { false }
    }

    private fun drawableToBitmap(
        drawable: android.graphics.drawable.Drawable,
        size: Int
    ): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bmp
    }
}
