package io.github.deserthouse.opticon.engine

/** [IconEngine.BakeResult.detail] 里详情页要认的那几句（预览据此说明「为什么没有图」，OI26-03，2027-01-01）。
 *  值会写进已保存图标的 meta，改字面量等于改存储格式；详情页只做相等的比较。 */
internal object BakeDetail {
    const val NOT_ADAPTIVE = "not an adaptive icon"
    const val PICP_NOT_FETCHED = "picp not fetched"
    const val NO_FILE = "algo: no file"
    const val FILE_DECODE_FAILED = "algo: file decode failed"
    const val NO_MATERIAL_ICON = "algo: no material icon"
    const val MATERIAL_ASSET_MISSING = "algo: material asset missing (re-select the icon)"
    const val MATERIAL_ASSET_DECODE_FAILED = "algo: material asset decode failed"
    const val NO_EMOJI_TEXT = "algo: no emoji/text"
    const val EMOJI_RENDER_FAILED = "algo: emoji render failed"
    const val DRAWABLE_NOT_FOUND = "drawable not found"
    const val MISSING_FOREGROUND = "missing foreground"
}
