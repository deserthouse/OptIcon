package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconPackEngine.PackCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIconEntry
import io.github.deserthouse.opticon.engine.IconPackEngine.aggregatePackIcons
import io.github.deserthouse.opticon.engine.PackSearch
import io.github.deserthouse.opticon.engine.PackSearch.BrowseSection
import io.github.deserthouse.opticon.engine.PackSearch.HitKind
import io.github.deserthouse.opticon.engine.PackSearch.SectionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批 5：搜索结果带命中原因分组；空查询按「此应用 / 名称相近 / 包内分类 / 全部图标」分段。 */
class PackSearchTest {

    private val pkg = "com.android.settings"
    private val label = "Settings"

    private fun icon(drawable: String, vararg comps: String): PackIcon =
        if (comps.isEmpty()) PackIcon(drawable, emptyList())
        else aggregatePackIcons(comps.map { PackIconEntry("ComponentInfo{$it}", it.substringBefore('/'), drawable) }).first()

    private fun hits(icons: List<PackIcon>, q: String) = PackSearch.search(icons, pkg, label, q)
    private fun names(h: List<PackSearch.PackHit>) = h.map { it.icon.drawableName }
    private fun byKind(h: List<PackSearch.PackHit>) = h.groupBy { it.kind }.mapValues { it.value.size }

    @Test
    fun `settings query - one exact, thirteen by name, one hundred fifty only by component`() {
        // 方案里的实测构成：164 枚 = 1 枚同名并直接映射 + 13 枚图名含关键词 + 150 枚只有组件含关键词
        val icons = ArrayList<PackIcon>()
        icons.add(icon("settings", "com.android.settings/com.android.settings.Settings"))
        repeat(13) { icons.add(icon("settings_extra_$it", "com.foo$it/com.foo$it.Main")) }
        repeat(150) { icons.add(icon("_app$it", "com.bar$it/com.bar$it.SettingsActivity")) }
        icons.add(icon("unrelated", "com.baz/com.baz.Main"))
        val h = hits(icons, " settings ")
        assertEquals(mapOf(HitKind.EXACT to 1, HitKind.NAME to 13, HitKind.COMPONENT to 150), byKind(h))
        assertEquals("settings", h.first().icon.drawableName)
        assertTrue(h.take(14).all { it.kind == HitKind.EXACT || it.kind == HitKind.NAME })
        assertTrue(h.drop(14).all { it.kind == HitKind.COMPONENT })
    }

    @Test
    fun `dotted identifiers are not folded, plain words are`() {
        assertTrue(PackSearch.looksLikeIdentifier("com.android.settings"))
        assertTrue(PackSearch.looksLikeIdentifier("ComponentInfo{com.android.settings/.Settings}"))
        assertFalse(PackSearch.looksLikeIdentifier("settings"))
        assertFalse(PackSearch.looksLikeIdentifier("clock face"))
        assertFalse(PackSearch.looksLikeIdentifier(""))
    }

    @Test
    fun `exact by full component string and by package name`() {
        val icons = listOf(icon("gear", "com.android.settings/.SettingsActivity"), icon("sun", "com.android.weather/.Main"))
        assertEquals(listOf("gear"), names(hits(icons, "componentinfo{com.android.settings/.settingsactivity}")))
        assertEquals(listOf("gear"), names(hits(icons, "com.android.settings")))
        assertEquals(HitKind.EXACT, hits(icons, "com.android.settings").single().kind)
        // 只按资源名完全一致也是 EXACT
        assertEquals(listOf("sun"), names(hits(icons, "sun")))
        assertEquals(HitKind.EXACT, hits(icons, "sun").single().kind)
    }

    @Test
    fun `a query naming the app keeps name-similar icons and the app's own mapped icons out of the folded group`() {
        val icons = listOf(icon("settings_gear", "com.foo/.Main"), icon("gear", "com.android.settings/.SettingsActivity"), icon("plum", "com.x/.Main"))
        val h = hits(icons, "settings")
        // 名称含关键词的在前（NAME）；应用自己的图标靠 component 命中，但不算「更多组件匹配」、不折叠（APP）
        assertEquals(listOf("settings_gear", "gear"), names(h))
        assertEquals(listOf(HitKind.NAME, HitKind.APP), h.map { it.kind })
        // 查询词不是在说这个应用时（activity 不是应用名的一部分），同一个图标只按 component 命中 → 折叠组
        assertEquals(listOf(HitKind.COMPONENT), hits(icons, "activity").map { it.kind })
        assertEquals("gear", hits(icons, "activity").single().icon.drawableName)
        // 包名的一段也算在说这个应用：应用自己的图标（映射到它）排在名称相近的前面
        assertEquals(listOf("gear", "settings_gear"), names(hits(icons, "android")))
        assertEquals(listOf(HitKind.APP, HitKind.APP), hits(icons, "android").map { it.kind })
    }

    @Test
    fun `a query that contains the app's name counts as being about this app`() {
        val icons = listOf(icon("settings_gear", "com.foo/.Main"), icon("plum", "com.x/.Main"))
        // mysettingsapp 不是应用名、也不在包名里，但含着应用名：名称相近的图标算 APP，不是「更多组件匹配」
        val h = hits(icons, "mysettingsapp")
        assertEquals(listOf("settings_gear"), names(h))
        assertEquals(listOf(HitKind.APP), h.map { it.kind })
    }

    @Test
    fun `the APP group needs a query of three characters or more that is about this app`() {
        val icons = listOf(icon("settings_act", "com.foo/.ActivityMain"), icon("gear", "$pkg/.SettingsActivity"))
        // activity 不在应用名里：名称相近、又只有 component 命中 → 折叠组，不进 APP
        assertEquals(listOf(HitKind.COMPONENT, HitKind.COMPONENT), hits(icons, "activity").map { it.kind })
        // 两个字符不算在说这个应用：应用自己的图标也只按 component 命中 → 折叠组
        assertEquals(listOf("settings_act", "gear"), names(hits(icons, "se")))
        assertEquals(listOf(HitKind.NAME, HitKind.COMPONENT), hits(icons, "se").map { it.kind })
    }

    @Test
    fun `loose subsequence needs three characters and comes last`() {
        val icons = listOf(icon("clock"), icon("alarm"), icon("circular"))
        assertEquals(listOf("clock"), names(hits(icons, "clck")))
        // 两个字符不构成子序列匹配；"cl" 是 clock 的前缀，照常命中（前缀没有最短长度）
        assertTrue(hits(icons, "lk").isEmpty())
        assertEquals(HitKind.NAME, hits(icons, "cl").single().kind)
        assertEquals(HitKind.LOOSE, hits(icons, "clck").single().kind)
    }

    @Test
    fun `inside a group order is mapped, hinted, alphabetical - shown through a prefix query`() {
        val icons = listOf(icon("s_aa", "com.other/.Main"), icon("s_zz", "$pkg/.A"), icon("s_mm_settings", "com.other/.Main"))
        assertEquals(listOf("s_zz", "s_mm_settings", "s_aa"), names(hits(icons, "s_")))
    }

    @Test
    fun `empty query gives no hits - browse is a separate call`() {
        assertTrue(hits(listOf(icon("a")), "").isEmpty())
        assertTrue(hits(listOf(icon("a")), "   ").isEmpty())
    }

    @Test
    fun `browse - this app, similar names, each category, then everything alphabetical, empty sections omitted`() {
        val entries = listOf(
            PackIconEntry("ComponentInfo{$pkg/.A}", pkg, "gear"),
            PackIconEntry("ComponentInfo{com.x/.X}", "com.x", "sun"),
            PackIconEntry("ComponentInfo{$pkg/.Home}", pkg, "settings_home")
        )
        val cats = listOf(PackCategory("System", listOf("gear", "sun", "moon")), PackCategory("Empty", listOf("nope")))
        val catalogue = PackCatalogue(
            aggregatePackIcons(entries) + listOf(PackIcon("moon", emptyList()), PackIcon("settings_alt", emptyList()), PackIcon("alpha", emptyList())),
            cats, 0
        )
        val sections = PackSearch.browse(catalogue, pkg, label)
        assertEquals(listOf(SectionKind.THIS_APP, SectionKind.SIMILAR_NAME, SectionKind.CATEGORY, SectionKind.ALL), sections.map { it.kind })
        // 此应用：名称相近的排前
        assertEquals(listOf("settings_home", "gear"), sections[0].icons.map { it.drawableName })
        // 名称相近：已经在「此应用」里的不重复出现
        assertEquals(listOf("settings_alt"), sections[1].icons.map { it.drawableName })
        assertEquals("System", sections[2].category)
        assertEquals(listOf("gear", "sun", "moon"), sections[2].icons.map { it.drawableName })
        assertEquals(listOf("alpha", "gear", "moon", "settings_alt", "settings_home", "sun"), sections[3].icons.map { it.drawableName })
    }

    @Test
    fun `the same icon can appear in several sections - keys have to include the section`() {
        val entries = listOf(PackIconEntry("ComponentInfo{$pkg/.A}", pkg, "gear"))
        val cats = listOf(PackCategory("System", listOf("gear")), PackCategory("Tools", listOf("gear")))
        val sections = PackSearch.browse(PackCatalogue(aggregatePackIcons(entries), cats, 0), pkg, label)
        val where = sections.filter { s -> s.icons.any { it.drawableName == "gear" } }.map { it.kind to it.category }
        assertEquals(listOf(SectionKind.THIS_APP to null, SectionKind.CATEGORY to "System", SectionKind.CATEGORY to "Tools", SectionKind.ALL to null), where)
    }

    @Test
    fun `browse without categories still has everything and nothing is recommended when no hint fits`() {
        val catalogue = PackCatalogue(listOf(PackIcon("b", emptyList()), PackIcon("a", emptyList())), emptyList(), 0)
        val sections = PackSearch.browse(catalogue, "org.foo", "")
        assertEquals(listOf(SectionKind.ALL), sections.map { it.kind })
        assertEquals(listOf("a", "b"), sections.single().icons.map { it.drawableName })
    }
}
