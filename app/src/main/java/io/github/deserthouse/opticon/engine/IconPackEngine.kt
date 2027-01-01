package io.github.deserthouse.opticon.engine

import android.content.Context
import android.util.LruCache
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.deserthouse.opticon.util.TraceLogger
import org.xmlpull.v1.XmlPullParser

/**
 * IconPackEngine — 第三方分层图标包提取 (方案2)
 *
 * 探测系统已安装的图标包（如"完美图标计划"pzcn），解析 appfilter.xml 匹配
 * 目标应用，提取 AdaptiveIconDrawable 的 foreground 前景层，Tint 纯白后缩放。
 *
 * 图标包识别：通过 intent-filter com.novalauncher.THEME 与 org.adw.launcher.THEMES
 *
 * 目录（批 5，2027-01-02）：手动浏览取两份的并集——appfilter 的映射（保留全部 component 别名）
 * 与分类目录（xml/drawable，缺编译资源时兼容 assets/drawable.xml）。自动选图仍只按显式映射。
 */
object IconPackEngine {

    private const val TAG = "OptIcon/IconPack"
    private const val PERF_TAG = "OptIcon/PackPerf"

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
     * 图标包里的一个图标：drawable 名 + 引用它的全部 component（批 W4）+ 所在的分类标题（批 5）。
     * 浏览网格一格一个图标；选择结果不变（仍是包名 + drawable 名）。
     */
    data class PackIcon(
        val drawableName: String,
        val components: List<PackIconEntry>,
        val categories: List<String> = emptyList()
    ) {
        /** appfilter 里有映射——自动选图（findMatchingDrawable）只会选到这类 */
        val mapped: Boolean get() = components.isNotEmpty()
    }

    /** 分类目录（图标包的 xml/drawable）里的一类：`<category title>` 下按出现顺序的资源名（已去重）。 */
    data class PackCategory(val title: String, val iconNames: List<String>)

    /**
     * 一个图标包的目录：appfilter 的映射与分类目录的并集。icons 按资源名聚合，顺序 = 首次出现（映射先、目录后）；
     * categories 只留至少解析得到一枚图标的分类，顺序照包；unresolved 是分类目录里解析不到资源的名字数（诊断用，不进列表）。
     */
    data class PackCatalogue(
        val icons: List<PackIcon>,
        val categories: List<PackCategory>,
        val unresolved: Int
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
     * 映射与分类目录取并集（批 5）：映射里的图标全部保留（哪怕资源解析不到——预览时才报「读不出来」，
     * 这是原来的行为）；目录里的名字要解析得到资源才算一枚图标，解析不到的计入 unresolved。
     * 一个图标可以在多个分类里；分类里一枚都解析不到就不进 categories。
     */
    internal fun buildCatalogue(
        entries: List<PackIconEntry>,
        categoryXml: List<PackCategory>,
        resolves: (String) -> Boolean
    ): PackCatalogue {
        val byDrawable = LinkedHashMap<String, PackIcon>()
        for (icon in aggregatePackIcons(entries)) byDrawable[icon.drawableName] = icon
        var unresolved = 0
        val resolved = HashMap<String, Boolean>()
        fun ok(name: String): Boolean = resolved.getOrPut(name) { resolves(name) }
        val categories = mutableListOf<PackCategory>()
        for (cat in categoryXml) {
            val names = mutableListOf<String>()
            for (name in cat.iconNames) {
                val existing = byDrawable[name]
                if (existing == null && !ok(name)) { unresolved++; continue }
                val current = existing ?: PackIcon(name, emptyList())
                if (cat.title !in current.categories) {
                    byDrawable[name] = current.copy(categories = current.categories + cat.title)
                }
                if (name !in names) names.add(name)
            }
            if (names.isNotEmpty()) categories.add(PackCategory(cat.title, names))
        }
        return PackCatalogue(byDrawable.values.toList(), categories, unresolved)
    }

    /** 解析 XML 用的最小游标：只用到 XmlPullParser 的这几个成员，测试里换成内存里的假游标。 */
    internal interface XmlCursor {
        /** 走到下一个事件，返回事件类型（XmlPullParser 的常量） */
        fun next(): Int
        /** 当前标签名（START_TAG / END_TAG 时） */
        val name: String?
        /** 当前开始标签的属性值，没有就 null */
        fun attr(name: String): String?
        /** 当前文本（TEXT 事件时），别的事件为 null */
        val text: String?
    }

    private class PullParserCursor(private val p: XmlPullParser) : XmlCursor {
        override fun next(): Int = p.next()
        override val name: String? get() = p.name
        override fun attr(name: String): String? = p.getAttributeValue(null, name)
        override val text: String? get() = p.text
    }

    /** appfilter.xml → 映射条目：`<item component="ComponentInfo{…}" drawable="…"/>`；没有 drawable 属性的条目跳过。 */
    internal fun readAppFilter(c: XmlCursor): List<PackIconEntry> {
        val result = mutableListOf<PackIconEntry>()
        var event = c.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && c.name == "item") {
                val comp = c.attr("component")
                val drawable = c.attr("drawable")
                if (drawable != null) {
                    val pkg = if (comp != null) extractComponentPackage(comp) else null
                    result.add(PackIconEntry(componentRaw = comp ?: "", componentPackage = pkg, drawableName = drawable))
                }
            }
            event = c.next()
        }
        return result
    }

    /**
     * 分类目录（xml/drawable，或 assets/drawable.xml）→ 分类列表：`<category title="…">` 里的 `<item>资源名</item>`。
     * 一类里重复的名字只留第一个；没有标题的分类用空串（界面按「未分类」显示）；没有 `<item>` 的分类丢弃。
     */
    internal fun readCategoryXml(c: XmlCursor): List<PackCategory> {
        val result = mutableListOf<PackCategory>()
        var title: String? = null
        var names: MutableList<String>? = null
        var event = c.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            when {
                event == XmlPullParser.START_TAG && c.name == "category" -> {
                    title = c.attr("title")?.trim().orEmpty()
                    names = mutableListOf()
                }
                event == XmlPullParser.START_TAG && c.name == "item" && names != null -> {
                    // 资源名写在文本里（Lawnchair 等的约定）；个别包写成 drawable 属性
                    val text = c.attr("drawable") ?: readText(c)
                    if (text.isNotEmpty() && text !in names) names.add(text)
                }
                event == XmlPullParser.END_TAG && c.name == "category" && names != null -> {
                    if (names.isNotEmpty()) result.add(PackCategory(title.orEmpty(), names))
                    title = null; names = null
                }
            }
            event = c.next()
        }
        return result
    }

    /** 读到当前标签的文本并停在它的 END_TAG（调用方接着 next() 走下一个标签）。 */
    private fun readText(c: XmlCursor): String {
        val sb = StringBuilder()
        var event = c.next()
        while (event != XmlPullParser.END_TAG && event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.TEXT) sb.append(c.text.orEmpty())
            event = c.next()
        }
        return sb.toString().trim()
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
     * 带命中原因的分组搜索见 [PackSearch]（批 5）。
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
     * 一个图标包的目录：appfilter 的映射与分类目录的并集（见 [buildCatalogue]）。读不出来（包没了、资源打不开、
     * XML 坏了）返回 null——调用方报「读不出来」，与「空目录」（icons 为空、error 不设）分开。
     */
    fun loadCatalogue(context: Context, iconPackPkg: String): PackCatalogue? {
        val t0 = System.currentTimeMillis()
        try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val entries = mutableListOf<PackIconEntry>()
            val xmlId = packRes.getIdentifier("appfilter", "xml", iconPackPkg)
            if (xmlId != 0) {
                packRes.getXml(xmlId).use { xml -> entries.addAll(readAppFilter(PullParserCursor(xml))) }
            }
            val t1 = System.currentTimeMillis()
            val categoryXml = readCategories(packRes, iconPackPkg)
            val t2 = System.currentTimeMillis()
            val catalogue = buildCatalogue(entries, categoryXml) { name ->
                packRes.getIdentifier(name, "drawable", iconPackPkg) != 0
            }
            TraceLogger.d(PERF_TAG, "catalogue $iconPackPkg appfilter=${t1 - t0}ms entries=${entries.size} " +
                "categories=${t2 - t1}ms names=${categoryXml.sumOf { it.iconNames.size }} resolve=${System.currentTimeMillis() - t2}ms " +
                "icons=${catalogue.icons.size} unresolved=${catalogue.unresolved}")
            return catalogue
        } catch (e: Exception) {
            TraceLogger.w(TAG, "loadCatalogue failed: ${e.message}")
            return null // never expose a partially parsed catalogue
        }
    }

    /** 分类目录：编译资源 xml/drawable 优先；没有就读包的 assets/drawable.xml；都没有 = 空表（不算失败）。 */
    private fun readCategories(packRes: android.content.res.Resources, iconPackPkg: String): List<PackCategory> {
        val xmlId = packRes.getIdentifier("drawable", "xml", iconPackPkg)
        if (xmlId != 0) {
            packRes.getXml(xmlId).use { xml -> return readCategoryXml(PullParserCursor(xml)) }
        }
        return try {
            packRes.assets.open("drawable.xml").use { stream ->
                val parser = android.util.Xml.newPullParser()
                parser.setInput(stream, null)
                readCategoryXml(PullParserCursor(parser))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * 列出指定图标包里的全部图标（appfilter 的映射与分类目录的并集，按 drawable 聚合——一个图标一格，
     * 引用它的 component 全部保留），供 UI 呈现手动选择 / 保存前核对。读不出来返回 null。
     */
    fun listAllIcons(context: Context, iconPackPkg: String): List<PackIcon>? = loadCatalogue(context, iconPackPkg)?.icons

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

    /** Resolve the same drawable name the grid would pass to the shared renderer.
     *  只按显式映射——分类目录里的图标不会成为自动选图的结果。 */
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
            xml.use {
                for (entry in readAppFilter(PullParserCursor(it))) {
                    if (entry.componentPackage == targetPkg) return entry.drawableName
                }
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
