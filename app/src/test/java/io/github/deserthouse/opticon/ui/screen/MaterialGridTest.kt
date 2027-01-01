package io.github.deserthouse.opticon.ui.screen

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.IconCategory
import io.github.deserthouse.opticon.engine.IconEntry
import io.github.deserthouse.opticon.engine.MaterialIconRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Material 选择器网格的行结构（批 W W5）：标题占满整行、每个类别先标题后图标、第一个类别的标题上方留白小、
 * key 唯一；类别名各有本地化字符串，不再显示写死的英文键。
 */
class MaterialGridTest {

    @Test
    fun `every built-in category has its own localized title`() {
        val titles = MaterialIconRenderer.categories.map { materialCategoryTitleRes(it.first) }
        assertEquals(titles.size, titles.toSet().size)                 // 各不相同
        assertTrue(titles.none { it == R.string.material_cat_other })   // 没有落到「其他」
        assertEquals(R.string.material_cat_other, materialCategoryTitleRes("Something New"))
    }

    @Test
    fun `rows put a header before each category and mark only the first one`() {
        val rows = materialGridRows()
        val headers = rows.filterIsInstance<MaterialGridRow.Header>()
        assertEquals(MaterialIconRenderer.categories.map { it.first }, headers.map { it.category })
        assertEquals(listOf(true) + List(headers.size - 1) { false }, headers.map { it.first })
        // 每个标题后面紧跟的格子都属于这个类别，顺序与定义一致
        for ((category, entries) in MaterialIconRenderer.categories) {
            val start = rows.indexOfFirst { it.key == "cat_$category" }
            val cells = rows.subList(start + 1, start + 1 + entries.size).filterIsInstance<MaterialGridRow.Cell>()
            assertEquals(entries.map { it.first }, cells.map { it.name })
            assertTrue(cells.all { it.category == category })
        }
        assertEquals(MaterialIconRenderer.categories.sumOf { it.second.size }, rows.filterIsInstance<MaterialGridRow.Cell>().size)
    }

    @Test
    fun `keys are unique across the grid`() {
        val keys = materialGridRows().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `an empty category list gives no rows and a custom list is laid out the same way`() {
        assertTrue(materialGridRows(emptyList()).isEmpty())
        val fake = listOf<Pair<IconCategory, List<IconEntry>>>("Tools" to emptyList(), "Social" to emptyList())
        val rows = materialGridRows(fake)
        assertEquals(listOf("cat_Tools", "cat_Social"), rows.map { it.key })
        assertEquals(listOf(true, false), rows.map { (it as MaterialGridRow.Header).first })
    }

    // ━━ 读屏念的图标名（OI26-04，2027-01-01）：格子里原先没有说明 ━━

    @Test
    fun `every built-in icon has its own spoken name`() {
        val names = MaterialIconRenderer.categories.flatMap { it.second.map { it.first } }
        val labels = names.map { materialIconLabelRes(it) }
        assertTrue("有图标没登记读屏名字：$names", labels.none { it == 0 })
        // 各不相同：同一类里挨着的图标，读屏全靠这句话区分
        assertEquals(labels.size, labels.toSet().size)
        // 没登记的名字不落到随便哪一个上，调用方退回念原名
        assertEquals(0, materialIconLabelRes("SomethingNew"))
    }
}
