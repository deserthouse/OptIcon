package io.github.deserthouse.opticon.ui.screen

import androidx.compose.ui.graphics.vector.ImageVector
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.IconCategory
import io.github.deserthouse.opticon.engine.IconEntry
import io.github.deserthouse.opticon.engine.MaterialIconRenderer

/** Material 选择器网格的一行：类别标题（占满整行）或一个图标格。key 在整个网格里唯一。 */
sealed class MaterialGridRow(val key: String) {
    class Header(val category: IconCategory, val titleRes: Int, val first: Boolean) : MaterialGridRow("cat_$category")
    class Cell(val category: IconCategory, val name: String, val icon: ImageVector) : MaterialGridRow("$category-$name")
}

/**
 * 类别 → 标题的字符串资源。批 W W5：类别名本地化——此前标题直接显示写死的英文键
 * （「Communication」在中文界面上也照样是英文，还被压进 72dp 的单列里断成「Communicat / ion」）。
 */
fun materialCategoryTitleRes(category: IconCategory): Int = when (category) {
    "Communication" -> R.string.material_cat_communication
    "Social" -> R.string.material_cat_social
    "Tools" -> R.string.material_cat_tools
    "Gaming" -> R.string.material_cat_gaming
    "Media" -> R.string.material_cat_media
    "System" -> R.string.material_cat_system
    "Shopping" -> R.string.material_cat_shopping
    "Travel" -> R.string.material_cat_travel
    else -> R.string.material_cat_other
}

/**
 * 把「类别 → 图标」摊平成网格的行：每个类别先一行标题、再是它的图标。第一个类别的标题上方留白小一些
 * （它紧贴着网格顶部），其余类别的标题上方留白大一些——分组靠留白，不加分隔线。
 */
fun materialGridRows(
    categories: List<Pair<IconCategory, List<IconEntry>>> = MaterialIconRenderer.categories
): List<MaterialGridRow> = buildList {
    categories.forEachIndexed { index, (category, entries) ->
        add(MaterialGridRow.Header(category, materialCategoryTitleRes(category), first = index == 0))
        entries.forEach { (name, icon) -> add(MaterialGridRow.Cell(category, name, icon)) }
    }
}
