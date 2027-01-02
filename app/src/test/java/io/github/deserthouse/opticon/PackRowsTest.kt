package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconPackEngine.PackCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIconEntry
import io.github.deserthouse.opticon.engine.IconPackEngine.aggregatePackIcons
import io.github.deserthouse.opticon.engine.PackSearch
import io.github.deserthouse.opticon.engine.PackSearch.GridRow
import io.github.deserthouse.opticon.engine.PackSearch.SectionLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批 5：选图网格的行模型——分段标题、折叠、定位、默认选包。 */
class PackRowsTest {

    private val pkg = "com.android.settings"
    private val label = "Settings"

    private fun icon(drawable: String, vararg comps: String): PackIcon =
        if (comps.isEmpty()) PackIcon(drawable, emptyList())
        else aggregatePackIcons(comps.map { PackIconEntry("ComponentInfo{$it}", it.substringBefore('/'), drawable) }).first()

    private fun heads(rows: List<GridRow>) = rows.filterIsInstance<GridRow.Heading>().map { it.label to it.count }
    private fun icons(rows: List<GridRow>) = rows.filterIsInstance<GridRow.Icon>()

    @Test
    fun `browse rows - a heading per section, its icons after it, keys carry the section`() {
        val entries = listOf(PackIconEntry("ComponentInfo{$pkg/.A}", pkg, "gear"), PackIconEntry("ComponentInfo{com.x/.X}", "com.x", "sun"))
        // 两个分类同名（包作者写重了）：键也不能撞
        val cats = listOf(PackCategory("System", listOf("gear", "sun")), PackCategory("System", listOf("moon")))
        val catalogue = PackCatalogue(aggregatePackIcons(entries) + listOf(PackIcon("moon", emptyList())), cats, 0)
        val rows = PackSearch.browseRows(PackSearch.browse(catalogue, pkg, label))
        // 此应用（1）+ 分类 System（2）+ 分类 System（1）+ 全部（3）；没有名称相近的一段
        assertEquals(listOf(SectionLabel.THIS_APP to 1, SectionLabel.CATEGORY to 2, SectionLabel.CATEGORY to 1, SectionLabel.ALL to 3), heads(rows))
        assertEquals(
            listOf("THIS_APP:#0:gear", "CATEGORY:#1:gear", "CATEGORY:#1:sun", "CATEGORY:#2:moon", "ALL:#3:gear", "ALL:#3:moon", "ALL:#3:sun"),
            icons(rows).map { it.key }
        )
        assertEquals("同一枚图标出现在几段里、两个分类同名，键都各不相同", rows.size, rows.map { it.key }.toSet().size)
        assertEquals("System", rows.filterIsInstance<GridRow.Heading>()[1].category)
        assertEquals("System", rows.filterIsInstance<GridRow.Heading>()[2].category)
        // 标题行在它那一段的图标前面
        assertTrue(rows[0] is GridRow.Heading && (rows[1] as GridRow.Icon).icon.drawableName == "gear")
    }

    @Test
    fun `search rows - the component group folds into one row when other groups have results`() {
        val list = ArrayList<PackIcon>()
        list.add(icon("settings", "$pkg/$pkg.Settings"))
        repeat(13) { list.add(icon("settings_extra_$it", "com.foo$it/com.foo$it.Main")) }
        repeat(150) { list.add(icon("_app$it", "com.bar$it/com.bar$it.SettingsActivity")) }
        val hits = PackSearch.search(list, pkg, label, "settings")
        val folded = PackSearch.searchRows(hits, "settings", unfoldComponents = false)
        assertEquals(listOf(SectionLabel.EXACT to 1, SectionLabel.NAME to 13), heads(folded))
        assertEquals(14, icons(folded).size)
        // 折叠着的组件匹配只有折叠行（它自己就是标题，带数量），没有标题行
        assertEquals(GridRow.Folded("COMPONENT:folded", 150), folded[16])
        assertEquals(17, folded.size)
        assertEquals(listOf(GridRow.Folded("COMPONENT:folded", 150)), folded.filterIsInstance<GridRow.Folded>())
        assertEquals(folded.size, folded.map { it.key }.toSet().size)
        // 展开后 150 枚都在、没有折叠行
        val open = PackSearch.searchRows(hits, "settings", unfoldComponents = true)
        assertEquals(164, icons(open).size)
        assertTrue(open.filterIsInstance<GridRow.Folded>().isEmpty())
        assertEquals(open.size, open.map { it.key }.toSet().size)
        assertEquals(17 + 150, open.size)
    }

    @Test
    fun `search rows - a dotted query or a lone component group is not folded`() {
        val icons = listOf(icon("gear", "$pkg/.SettingsActivity"), icon("sun", "com.x.weather/.Main"))
        // 带点的标识符：直接展开
        val byPackage = PackSearch.searchRows(PackSearch.search(icons, pkg, label, "com.android.settings"), "com.android.settings", false)
        assertTrue(byPackage.filterIsInstance<GridRow.Folded>().isEmpty())
        assertEquals(1, icons(byPackage).size)
        assertEquals(listOf(SectionLabel.EXACT to 1), heads(byPackage))
        // 带点的标识符 + 别的组也有结果：组件匹配照样直接展开
        val widgetIcons = listOf(icon("gear", "$pkg/.SettingsActivity"), icon("widget", "$pkg.widget/.Main"))
        val withWidget = PackSearch.searchRows(PackSearch.search(widgetIcons, pkg, label, "com.android.settings"), "com.android.settings", false)
        assertEquals(listOf(SectionLabel.EXACT to 1, SectionLabel.COMPONENT to 1), heads(withWidget))
        assertTrue(withWidget.filterIsInstance<GridRow.Folded>().isEmpty())
        assertEquals(2, icons(withWidget).size)
        // 只有一组组件匹配（查询词没有点）：没别的可看，不折
        val only = PackSearch.searchRows(PackSearch.search(icons, pkg, label, "activity"), "activity", false)
        assertEquals(listOf(SectionLabel.COMPONENT to 1), heads(only))
        assertTrue(only.filterIsInstance<GridRow.Folded>().isEmpty())
        assertEquals(2, only.size)
        // 别的组有结果时，同一个查询词的组件匹配要折
        val rows = PackSearch.searchRows(PackSearch.search(icons + icon("activity_log", "com.x/.Main"), pkg, label, "activity"), "activity", false)
        // 折叠着的组件匹配只有折叠行，没有标题行
        assertEquals(listOf(SectionLabel.NAME to 1), heads(rows))
        assertEquals(listOf(GridRow.Folded("COMPONENT:folded", 1)), rows.filterIsInstance<GridRow.Folded>())
        assertEquals(1, icons(rows).size)
        // 没有结果就没有行
        assertTrue(PackSearch.searchRows(emptyList(), "nothing", false).isEmpty())
    }

    @Test
    fun `locate - the first occurrence, not inside a folded group, minus one when absent`() {
        val entries = listOf(PackIconEntry("ComponentInfo{$pkg/.A}", pkg, "gear"))
        val cats = listOf(PackCategory("System", listOf("gear")))
        val rows = PackSearch.browseRows(PackSearch.browse(PackCatalogue(aggregatePackIcons(entries), cats, 0), pkg, label))
        // 此应用的标题在第 0 行，gear 第一次出现在第 1 行；分类段里再出现一次是第 3 行
        assertEquals(listOf(SectionLabel.THIS_APP to 1, SectionLabel.CATEGORY to 1, SectionLabel.ALL to 1), heads(rows))
        assertEquals(1, PackSearch.indexOf(rows, "gear"))
        assertEquals(-1, PackSearch.indexOf(rows, "moon"))
        assertEquals(-1, PackSearch.indexOf(rows, null))
        val list = listOf(icon("gear", "com.other/.SettingsMain"), icon("settings_x", "com.x/.Main"))
        val folded = PackSearch.searchRows(PackSearch.search(list, pkg, label, "settings"), "settings", false)
        assertEquals(-1, PackSearch.indexOf(folded, "gear"))
        assertEquals(1, PackSearch.indexOf(folded, "settings_x"))
    }

    @Test
    fun `locate waits while the rows on hand were built from another query or fold state`() {
        val other = "com.other"
        val icons = aggregatePackIcons(listOf(
            PackIconEntry("ComponentInfo{$other/.Main}", other, "alpha"),
            PackIconEntry("ComponentInfo{$other/.Main}", other, "beta")
        ))
        val browse = PackSearch.browseRows(PackSearch.browse(PackCatalogue(icons, emptyList(), 0), pkg, label))
        val search = PackSearch.searchRows(PackSearch.search(icons, pkg, label, "bet"), "bet", false)
        // 同一枚图标在搜索结果里是第 1 行、在浏览分段里是第 2 行：拿旧结果算位置会滚错
        assertEquals(1, PackSearch.indexOf(search, "beta"))
        assertEquals(2, PackSearch.indexOf(browse, "beta"))
        // 输入已经清空、手上的还是搜索结果：先等，不消耗定位请求
        assertEquals(PackSearch.LOCATE_WAIT, PackSearch.locateIndex(search, "bet", false, "", false, "beta"))
        // 展开状态变了同样先等（折叠行换成标题加图标，后面的行都挪位）
        assertEquals(PackSearch.LOCATE_WAIT, PackSearch.locateIndex(browse, "", false, "", true, "beta"))
        assertEquals(PackSearch.LOCATE_WAIT, PackSearch.locateIndex(browse, "", true, "", false, "beta"))
        // 一致的那一份到了：按它算；这一份里没有就是没有（-1，不是等）
        assertEquals(2, PackSearch.locateIndex(browse, "", false, "", false, "beta"))
        assertEquals(-1, PackSearch.locateIndex(browse, "", false, "", false, "moon"))
        assertEquals(-1, PackSearch.locateIndex(browse, "", false, "", false, null))
    }

    @Test
    fun `catalogue problem - still reading is not the same as unreadable`() {
        val one = listOf("a")
        // 包列表还在读 / 当前包的目录还在读：没有问题要说（界面画加载圈）——批 5 独立审查 P1：这两支曾掉进「读不出来」
        assertEquals(PackSearch.CatalogueProblem.NONE, PackSearch.catalogueProblem(null, null, false, false, null))
        assertEquals(PackSearch.CatalogueProblem.NONE, PackSearch.catalogueProblem(one, "a", true, false, null))
        assertEquals(PackSearch.CatalogueProblem.NO_PACKS, PackSearch.catalogueProblem(emptyList<Any>(), null, false, false, null))
        assertEquals(PackSearch.CatalogueProblem.CHOOSE_PACK, PackSearch.catalogueProblem(listOf("a", "b"), null, false, false, null))
        // 默认选谁还没定下来（各包的小样还在读）：同样不说「先选一个包」——b5d 取证的连拍抓到这句闪了半秒
        assertEquals(PackSearch.CatalogueProblem.NONE, PackSearch.catalogueProblem(listOf("a", "b"), null, false, false, null, deciding = true))
        assertEquals(PackSearch.CatalogueProblem.NONE, PackSearch.catalogueProblem(one, null, false, false, null, deciding = true))
        assertEquals(PackSearch.CatalogueProblem.PACK_UNAVAILABLE, PackSearch.catalogueProblem(one, "gone", false, false, null))
        // 目录读完了、得到 null：才是「读不出来」；读出来是空的：没有图标
        assertEquals(PackSearch.CatalogueProblem.READ_FAILED, PackSearch.catalogueProblem(one, "a", true, true, null))
        assertEquals(PackSearch.CatalogueProblem.EMPTY, PackSearch.catalogueProblem(one, "a", true, true, emptyList()))
        assertEquals(PackSearch.CatalogueProblem.NONE, PackSearch.catalogueProblem(one, "a", true, true, listOf(PackIcon("gear", emptyList()))))
    }

    @Test
    fun `default pack - the only one, or the only one with a direct match, otherwise none`() {
        assertEquals("a", PackSearch.defaultPack(listOf("a"), emptySet()))
        assertEquals("b", PackSearch.defaultPack(listOf("a", "b", "c"), setOf("b")))
        assertNull(PackSearch.defaultPack(listOf("a", "b"), setOf("a", "b")))
        assertNull(PackSearch.defaultPack(listOf("a", "b"), emptySet()))
        assertNull(PackSearch.defaultPack(emptyList(), emptySet()))
        // 直接匹配的包已经不在列表里：不算
        assertNull(PackSearch.defaultPack(listOf("a", "b"), setOf("gone")))
        // 只装了一个时，别的包的直接匹配不改变结论
        assertEquals("a", PackSearch.defaultPack(listOf("a"), setOf("gone")))
    }
}
