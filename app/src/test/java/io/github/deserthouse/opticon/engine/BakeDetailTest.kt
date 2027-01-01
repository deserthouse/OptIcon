package io.github.deserthouse.opticon.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** 烘焙结局的详情字符串是存储格式的一部分（写进已保存图标的 meta，详情页按相等的比较分类，OI26-03）——钉住字面量。 */
class BakeDetailTest {

    @Test
    fun `detail strings stay exactly as the engine has always written them`() {
        assertEquals("not an adaptive icon", BakeDetail.NOT_ADAPTIVE)
        assertEquals("picp not fetched", BakeDetail.PICP_NOT_FETCHED)
        assertEquals("algo: no file", BakeDetail.NO_FILE)
        assertEquals("algo: file decode failed", BakeDetail.FILE_DECODE_FAILED)
        assertEquals("algo: no material icon", BakeDetail.NO_MATERIAL_ICON)
        assertEquals("algo: material asset missing (re-select the icon)", BakeDetail.MATERIAL_ASSET_MISSING)
        assertEquals("algo: material asset decode failed", BakeDetail.MATERIAL_ASSET_DECODE_FAILED)
        assertEquals("algo: no emoji/text", BakeDetail.NO_EMOJI_TEXT)
        assertEquals("algo: emoji render failed", BakeDetail.EMOJI_RENDER_FAILED)
        assertEquals("drawable not found", BakeDetail.DRAWABLE_NOT_FOUND)
        assertEquals("missing foreground", BakeDetail.MISSING_FOREGROUND)
    }
}
