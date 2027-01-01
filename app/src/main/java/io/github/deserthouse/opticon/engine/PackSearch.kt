package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.engine.IconPackEngine.PackCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon

/**
 * 图标包里的检索与浏览分区（批 5，2027-01-02）：搜索结果带命中原因分组；空查询按「此应用 / 名称相近 / 包内分类 / 全部图标」分段。
 * 纯函数，不碰 Android——界面层把 [PackHit] / [BrowseSection] 原样铺成带段标题的网格。
 *
 * 推荐只改变排序与分区，不自动勾选；选中身份仍然只有一个（包名 + drawable 名）。
 */
internal object PackSearch {

    /** 命中原因，按展示顺序排列。 */
    enum class HitKind { EXACT, NAME, APP, COMPONENT, LOOSE }

    data class PackHit(val icon: PackIcon, val kind: HitKind)

    enum class SectionKind { THIS_APP, SIMILAR_NAME, CATEGORY, ALL }

    /** 空查询下的一段。CATEGORY 段带分类标题；同一枚图标可以出现在多段（列表键要带上段）。 */
    data class BrowseSection(val kind: SectionKind, val category: String? = null, val icons: List<PackIcon>)

    private fun hints(targetPkg: String, appLabel: String): List<String> =
        listOf(targetPkg.substringAfterLast('.').lowercase(), appLabel.lowercase().replace(" ", ""))
            .filter { it.length >= 3 }   // 缺失的提示词绝不能变成 contains("") 匹配整个包

    private fun belongsToApp(icon: PackIcon, targetPkg: String) =
        icon.components.any { it.componentPackage == targetPkg }

    private fun order(icons: List<PackIcon>, targetPkg: String, appLabel: String): List<PackIcon> {
        val hs = hints(targetPkg, appLabel)
        fun hinted(name: String) = hs.any { name.lowercase().contains(it) }
        return icons.sortedWith(compareBy(
            { if (belongsToApp(it, targetPkg)) 0 else 1 },
            { if (hinted(it.drawableName)) 0 else 1 },
            { it.drawableName.lowercase() }
        ))
    }

    /** 带点儿的标识符（包名 / 类名 / ComponentInfo{…}）：这种查询按 component 命中的结果直接展开，不折叠。 */
    fun looksLikeIdentifier(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty() || q.any { it.isWhitespace() }) return false
        return q.startsWith("componentinfo{") || q.contains('.')
    }

    /**
     * 搜索：资源名 / 完整 component / 包名完全一致 → EXACT；资源名前缀或包含 → NAME；查询词是本应用的名或包、
     * 图标名与它相近 → APP；查询词在说这个应用、图标又映射到本应用（component 里含查询词）→ 也算 APP——它自己的图标不折叠；
     * 只有 component 里含关键词 → COMPONENT（界面默认折叠成「更多组件匹配」，除非 [looksLikeIdentifier]）；
     * 资源名是关键词的子序列（≥ 3 字符）→ LOOSE。组内顺序：映射到本应用的 > 名称相近的 > 字母序。
     */
    fun search(icons: List<PackIcon>, targetPkg: String, appLabel: String, query: String): List<PackHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val hs = hints(targetPkg, appLabel)
        fun matchesHint(name: String) = hs.any { name.contains(it) }
        val targetsApp = q.length >= 3 && (
            appLabel.lowercase().contains(q) || targetPkg.lowercase().contains(q) || matchesHint(q)
        )
        fun subseq(s: String): Boolean {
            var i = 0
            for (ch in s) if (i < q.length && ch == q[i]) i++
            return i == q.length
        }
        val groups = LinkedHashMap<HitKind, MutableList<PackIcon>>()
        for (icon in icons) {
            val d = icon.drawableName.lowercase()
            val comps = icon.components
            val kind = when {
                d == q -> HitKind.EXACT
                comps.any { it.componentRaw.lowercase() == q || it.componentPackage?.lowercase() == q } -> HitKind.EXACT
                d.startsWith(q) -> HitKind.NAME
                d.contains(q) -> HitKind.NAME
                targetsApp && matchesHint(d) -> HitKind.APP
                targetsApp && belongsToApp(icon, targetPkg) &&
                    comps.any { it.componentRaw.lowercase().contains(q) } -> HitKind.APP
                comps.any { it.componentRaw.lowercase().contains(q) } -> HitKind.COMPONENT
                q.length >= 3 && subseq(d) -> HitKind.LOOSE
                else -> continue
            }
            groups.getOrPut(kind) { mutableListOf() }.add(icon)
        }
        return HitKind.entries.flatMap { k -> groups[k]?.let { order(it, targetPkg, appLabel) }?.map { PackHit(it, k) } ?: emptyList() }
    }

    /** 空查询的分区：没有的段直接省略。「全部图标」按字母序，其余各段按推荐顺序。 */
    fun browse(catalogue: PackCatalogue, targetPkg: String, appLabel: String): List<BrowseSection> {
        val sections = mutableListOf<BrowseSection>()
        val thisApp = catalogue.icons.filter { belongsToApp(it, targetPkg) }
        if (thisApp.isNotEmpty()) sections.add(BrowseSection(SectionKind.THIS_APP, null, order(thisApp, targetPkg, appLabel)))
        val hs = hints(targetPkg, appLabel)
        val similar = catalogue.icons.filter { it !in thisApp && hs.any { n -> it.drawableName.lowercase().contains(n) } }
        if (similar.isNotEmpty()) sections.add(BrowseSection(SectionKind.SIMILAR_NAME, null, order(similar, targetPkg, appLabel)))
        val byName = catalogue.icons.associateBy { it.drawableName }
        for (cat in catalogue.categories) {
            val icons = cat.iconNames.mapNotNull { byName[it] }.distinctBy { it.drawableName }
            if (icons.isNotEmpty()) sections.add(BrowseSection(SectionKind.CATEGORY, cat.title, icons))
        }
        sections.add(BrowseSection(SectionKind.ALL, null, catalogue.icons.sortedBy { it.drawableName.lowercase() }))
        return sections
    }
}
