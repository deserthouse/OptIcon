package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconPackEngine.PackCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIconEntry
import io.github.deserthouse.opticon.engine.IconPackEngine.aggregatePackIcons
import io.github.deserthouse.opticon.engine.PackSearch
import io.github.deserthouse.opticon.engine.PackSearch.SectionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图标包浏览按图标聚合（批 W4）：一个 drawable 一格、component 全保留、重复行去重；
 * 搜索按 drawable 名或任一 component（包名、组件类名）都能命中这一格（批 5 起搜索在 PackSearch 里）。
 */
class PackIconAggregationTest {

    private fun item(pkg: String, cls: String = "Main", drawable: String) =
        PackIconEntry("ComponentInfo{$pkg/$cls}", pkg, drawable)

    @Test
    fun `several components pointing at one drawable give one cell and keep every component`() {
        val entries = listOf(
            item("com.a", drawable = "shared"),
            item("com.b", drawable = "shared"),
            item("com.c", "Activity", "shared"),
            item("com.d", drawable = "other")
        )
        val icons = aggregatePackIcons(entries)
        assertEquals(listOf("shared", "other"), icons.map { it.drawableName })
        assertEquals(listOf("com.a", "com.b", "com.c"), icons[0].components.map { it.componentPackage })
        assertEquals("ComponentInfo{com.c/Activity}", icons[0].components[2].componentRaw)
        assertEquals(1, icons[1].components.size)
    }

    @Test
    fun `duplicate item lines count once`() {
        val entries = listOf(
            item("com.a", drawable = "icon"), item("com.a", drawable = "icon"),
            item("com.b", drawable = "icon"), item("com.a", drawable = "icon")
        )
        val icons = aggregatePackIcons(entries)
        assertEquals(1, icons.size)
        assertEquals(listOf("com.a", "com.b"), icons[0].components.map { it.componentPackage })
    }

    @Test
    fun `icons keep their first appearance order and nothing is invented for an empty pack`() {
        val entries = listOf(item("com.a", drawable = "z"), item("com.b", drawable = "a"), item("com.c", drawable = "z"))
        assertEquals(listOf("z", "a"), aggregatePackIcons(entries).map { it.drawableName })
        assertTrue(aggregatePackIcons(emptyList()).isEmpty())
    }

    @Test
    fun `searching by an alias component finds the shared icon`() {
        val icons = aggregatePackIcons(listOf(
            item("com.tencent.mm", drawable = "wechat"),
            item("com.tencent.mm.lite", drawable = "wechat"),
            item("com.other", drawable = "unrelated")
        ))
        fun names(q: String) = PackSearch.search(icons, "com.android.shell", "Shell", q).map { it.icon.drawableName }
        assertEquals(listOf("wechat"), names("com.tencent.mm.lite"))
        // 按组件类名同样命中（子串）
        assertEquals(listOf("wechat"), names("mm"))
        // 精确匹配 drawable 名
        assertEquals(listOf("unrelated"), names("unrelated"))
        assertTrue(names("nothing").isEmpty())
    }

    @Test
    fun `an icon mapped to the target app floats to the top whichever component names it`() {
        val icons = aggregatePackIcons(listOf(
            item("com.x", drawable = "aaa"),
            item("com.google.android.deskclock", "Alias", drawable = "zzz")
        ))
        // 空查询：包直接给这个应用配的图标单独成段、排在最前
        val sections = PackSearch.browse(PackCatalogue(icons, emptyList(), 0), "com.google.android.deskclock", "Clock")
        assertEquals(SectionKind.THIS_APP, sections.first().kind)
        assertEquals(listOf("zzz"), sections.first().icons.map { it.drawableName })
    }

    @Test
    fun `the same drawable in two packs is counted once per pack`() {
        val packA = aggregatePackIcons(listOf(item("com.a", drawable = "logo")))
        val packB = aggregatePackIcons(listOf(item("com.b", drawable = "logo")))
        assertEquals(listOf("logo"), packA.map { it.drawableName })
        assertEquals(listOf("logo"), packB.map { it.drawableName })
        assertEquals(2, packA.size + packB.size)
    }
}
