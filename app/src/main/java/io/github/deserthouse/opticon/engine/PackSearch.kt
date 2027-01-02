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

    /** 网格里的一行（批 5）。标题行独占一整行；图标行占一格；折叠行独占一整行、点了才展开它代表的那组。纯数据，界面原样铺成网格。 */
    sealed interface GridRow {
        /** 分段 + 资源名：同一枚图标可以出现在多段，键必须带上分段（网格的键重复会崩） */
        val key: String

        data class Heading(override val key: String, val label: SectionLabel, val category: String? = null, val count: Int) : GridRow
        data class Icon(override val key: String, val icon: PackIcon) : GridRow
        data class Folded(override val key: String, val count: Int) : GridRow
    }

    /** 段标题的几种。CATEGORY 的标题用图标包自己的分类名（[GridRow.Heading.category]），其余由界面按语言取名。 */
    enum class SectionLabel { EXACT, NAME, APP, COMPONENT, LOOSE, THIS_APP, SIMILAR_NAME, CATEGORY, ALL }

    /** 空查询的行：每段一个标题，后跟它的图标（段内顺序见 [browse]）。键里的分段用序号——分类标题可能重复，不能拿它当键。 */
    fun browseRows(sections: List<BrowseSection>): List<GridRow> {
        val rows = mutableListOf<GridRow>()
        for ((i, s) in sections.withIndex()) {
            val label = when (s.kind) {
                SectionKind.THIS_APP -> SectionLabel.THIS_APP
                SectionKind.SIMILAR_NAME -> SectionLabel.SIMILAR_NAME
                SectionKind.CATEGORY -> SectionLabel.CATEGORY
                SectionKind.ALL -> SectionLabel.ALL
            }
            val id = "${s.kind}:#$i:"
            rows.add(GridRow.Heading(id + "heading", label, s.category, s.icons.size))
            for (icon in s.icons) rows.add(GridRow.Icon(id + icon.drawableName, icon))
        }
        return rows
    }

    /**
     * 查询的行：按命中原因分段，顺序见 [HitKind]。「组件匹配」默认折叠成一行，除非查询词是带点的标识符
     * （[looksLikeIdentifier]）、用户已经展开过（[unfoldComponents]），或它是唯一有结果的一组——没别的可看时不折。
     */
    fun searchRows(hits: List<PackHit>, query: String, unfoldComponents: Boolean): List<GridRow> {
        val fold = !unfoldComponents && !looksLikeIdentifier(query) && hits.any { it.kind != HitKind.COMPONENT }
        val sizes = HashMap<HitKind, Int>()
        hits.forEach { sizes[it.kind] = (sizes[it.kind] ?: 0) + 1 }
        val rows = mutableListOf<GridRow>()
        var kind: HitKind? = null
        for (hit in hits) {
            val k = hit.kind
            if (k != kind) {
                kind = k
                // 折叠着的组件匹配只出一行折叠行（它自己就是这一段的标题，带着数量）；展开之后才是标题行 + 图标
                if (k == HitKind.COMPONENT && fold) rows.add(GridRow.Folded("$k:folded", sizes[k] ?: 0))
                else rows.add(GridRow.Heading("$k:heading", k.label(), null, sizes[k] ?: 0))
            }
            if (k == HitKind.COMPONENT && fold) continue
            rows.add(GridRow.Icon("$k:${hit.icon.drawableName}", hit.icon))
        }
        return rows
    }

    private fun HitKind.label(): SectionLabel = when (this) {
        HitKind.EXACT -> SectionLabel.EXACT
        HitKind.NAME -> SectionLabel.NAME
        HitKind.APP -> SectionLabel.APP
        HitKind.COMPONENT -> SectionLabel.COMPONENT
        HitKind.LOOSE -> SectionLabel.LOOSE
    }

    /** 这个名字的图标行在 rows 里的序号（第一次出现的那一行；折叠着的组里不算）；没有返回 -1。 */
    fun indexOf(rows: List<GridRow>, drawable: String?): Int {
        if (drawable == null) return -1
        return rows.indexOfFirst { it is GridRow.Icon && it.icon.drawableName == drawable }
    }

    /** [locateIndex] 的「先等」：手上的结果不是按当前输入算的，定位请求留着，等一致的那一份到了再算。 */
    const val LOCATE_WAIT = -2

    /**
     * 定位这一刻的决定：rows 是按（rowsQuery, rowsUnfolded）算出来的，和当前输入不一致就不能拿它算位置——
     * 搜索结果与浏览分段的行位置完全不同，拿旧结果算要么滚错要么找不到，找不到还把请求消耗掉。
     * 一致时同 [indexOf]（找不到 -1）；不一致返回 [LOCATE_WAIT]，调用方不消耗定位请求。
     */
    fun locateIndex(
        rows: List<GridRow>, rowsQuery: String, rowsUnfolded: Boolean,
        query: String, unfolded: Boolean, drawable: String?
    ): Int {
        if (rowsQuery != query || rowsUnfolded != unfolded) return LOCATE_WAIT
        return indexOf(rows, drawable)
    }

    /** [catalogueProblem] 的几种结局。[NONE] = 没有问题要说（还在读），界面画加载圈。 */
    enum class CatalogueProblem { NONE, NO_PACKS, CHOOSE_PACK, PACK_UNAVAILABLE, READ_FAILED, EMPTY }

    /**
     * 网格画不出图标时该说哪一句。包列表或当前包的目录还在读（packs == null、或包在而目录没读完）返回 [CatalogueProblem.NONE]——
     * 「读不出来」是目录读完了得到 null（[icons] == null 且 [catalogueLoaded]），两者不能混：混了的话每次打开都要先闪一下
     * 「无法读取图标包」加「重新检测」（批 5 独立审查 P1，2027-01-02）。
     * [deciding]：没有保存过包、默认选谁还没定下来（各包的小样还在读）——这时也不说「先选一个包」，定下来再说
     * （批 5 整跑 b5d 取证的连拍：点进来半秒内闪过「Choose a pack to start」加「Check again」）。
     */
    fun catalogueProblem(
        packs: List<*>?, pkg: String?, activePresent: Boolean, catalogueLoaded: Boolean, icons: List<PackIcon>?,
        deciding: Boolean = false
    ): CatalogueProblem = when {
        packs == null -> CatalogueProblem.NONE
        packs.isEmpty() -> CatalogueProblem.NO_PACKS
        pkg == null -> if (deciding) CatalogueProblem.NONE else CatalogueProblem.CHOOSE_PACK
        !activePresent -> CatalogueProblem.PACK_UNAVAILABLE
        !catalogueLoaded -> CatalogueProblem.NONE
        icons == null -> CatalogueProblem.READ_FAILED
        icons.isEmpty() -> CatalogueProblem.EMPTY
        else -> CatalogueProblem.NONE
    }

    /**
     * 没有已保存的包时默认选哪个：只装了一个就用它；只有一个包直接给本应用配了图标、而且它还装着，就用它；
     * 其余不替用户选（先出选包面板）。已保存的包（哪怕现在不可用）由调用方直接沿用，不经过这里。
     */
    fun defaultPack(packs: List<String>, directMatches: Set<String>): String? {
        val matches = directMatches.filter { it in packs }
        return when {
            packs.size == 1 -> packs[0]
            matches.size == 1 -> matches.first()
            else -> null
        }
    }
}
