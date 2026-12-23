package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.engine.publish.jsonGetString
import io.github.deserthouse.opticon.engine.publish.jsonObj
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy

/**
 * 烘焙配方版本（批 W3）：烘焙元数据 baked/<pkg>.meta 里记着这个图标是按哪一版配方做的，
 * 升级后据此判断哪些应用要重做一遍。没有记录（或记录读不出来）的视为 0——旧配方。
 *
 * - 2：归一化输出 96×96、内容居中（[IconNormalizer]）。此前的自适应 / PICP 图标是按内容尺寸输出的，
 *   可能偏在左上，需要重做；
 * - 0 / 1：之前的产物。重做只碰「自适应拆解」与「PICP」两种策略；手选的本地图、表情、Material 图标、
 *   图标包条目与规则库图标不自动重做。图标包仅在重新生成时对去底后的图案归一化。
 */
object BakeRecipe {
    const val CURRENT = 2
    private const val KEY = "recipe"

    /** 写进 meta 的文本：JSON（此前是一行来源说明；没有任何代码读它，格式可以直接换）。 */
    fun metaText(detail: String, recipe: Int = CURRENT): String =
        jsonObj("detail" to detail, KEY to recipe.toString())

    /** 从 meta 文本里读配方版本；没有文件、旧格式或读不出来都是 0。 */
    fun parse(meta: String?): Int = meta?.let { jsonGetString(it, KEY)?.toIntOrNull() } ?: 0

    /** 这个应用的图标要不要按当前配方重做。 */
    fun needsRebake(enabled: Boolean, strategy: IconStrategy, sub: AssetSubStrategy?, recipeInMeta: Int): Boolean =
        enabled && recipeInMeta < CURRENT && strategy == IconStrategy.ASSET_IMPORT &&
            (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE || sub == AssetSubStrategy.PERFECT_ICONS)
}
