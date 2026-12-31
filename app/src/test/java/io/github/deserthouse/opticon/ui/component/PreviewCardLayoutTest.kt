package io.github.deserthouse.opticon.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 视觉审查 V02（2026-12-11）与 2027-01-01 视觉审查①②：预览卡的标题行与图例各在什么宽度下换排法、色点对齐哪条线。 */
class PreviewCardLayoutTest {

    // ━━ 标题行：标题 + 与模式组的最小间距 + 标签 + 标签与图标的间距 + 图标位 ━━

    @Test
    fun `title label and icon slot share one row when they fit exactly`() {
        assertTrue(
            headerFitsOneRow(
                availablePx = 300, titlePx = 100, labelPx = 120, gapPx = 40, buttonPx = 20, labelGapPx = 20
            )
        )
    }

    @Test
    fun `one pixel short of one row stacks the header`() {
        assertFalse(
            headerFitsOneRow(
                availablePx = 299, titlePx = 100, labelPx = 120, gapPx = 40, buttonPx = 20, labelGapPx = 20
            )
        )
    }

    @Test
    fun `a longer title label or gap each force the stacked header`() {
        assertTrue(headerFitsOneRow(300, 100, 120, 40, 20, 20))
        assertFalse(headerFitsOneRow(300, 100, 121, 40, 20, 20))
        assertFalse(headerFitsOneRow(300, 101, 120, 40, 20, 20))
        assertFalse(headerFitsOneRow(300, 100, 120, 41, 20, 20))
    }

    @Test
    fun `the icon slot counts in full even when the label is empty`() {
        // 这一条是 V02 的要害：以前标签先量、按钮最后量，按钮可以被挤成零宽
        assertTrue(headerFitsOneRow(availablePx = 300, titlePx = 100, labelPx = 20, gapPx = 40, buttonPx = 120, labelGapPx = 20))
        assertFalse(headerFitsOneRow(availablePx = 300, titlePx = 100, labelPx = 20, gapPx = 40, buttonPx = 121, labelGapPx = 20))
    }

    // ━━ 图例：一行两条时，两段「色点 + 文字」加上中间的最小间隔要放得下 ━━

    @Test
    fun `two legends share one row while both fit with the minimum gap`() {
        // 12 + 138 + 24 + 12 + 138 = 324
        assertTrue(legendsFitOneRow(availablePx = 324, firstLabelPx = 138, secondLabelPx = 138, dotPx = 12, gapPx = 24))
    }

    @Test
    fun `a longer label a wider gap or a narrower row stack both`() {
        assertFalse(legendsFitOneRow(324, 139, 138, 12, 24))
        assertFalse(legendsFitOneRow(324, 138, 139, 12, 24))
        assertFalse(legendsFitOneRow(324, 138, 138, 12, 25))
        assertFalse(legendsFitOneRow(323, 138, 138, 12, 24))
    }

    @Test
    fun `uneven labels share one row as long as the total fits`() {
        // 旧排法各占一半：第二条 190 超过一半就得上下排，第一条身后却空着一大截（2027-01-01 视觉审查①）
        // 12 + 100 + 24 + 12 + 190 = 338
        assertTrue(legendsFitOneRow(availablePx = 338, firstLabelPx = 100, secondLabelPx = 190, dotPx = 12, gapPx = 24))
        assertFalse(legendsFitOneRow(337, 100, 190, 12, 24))
    }

    // ━━ 色点对齐文字的哪条线：拉丁文字是小写字母的中线，汉字是字面的中心 ━━

    @Test
    fun `latin labels align the dot with the lowercase centre`() {
        assertEquals(0.26f, legendCentreFraction("Monochrome silhouette (white)"), 0.001f)
        assertEquals(0.26f, legendCentreFraction("100%"), 0.001f)
        assertEquals(0.26f, legendCentreFraction(""), 0.001f)
    }

    @Test
    fun `CJK labels align the dot with the glyph centre`() {
        // 中文图例是纯汉字加全角括号；混排里只要有一个汉字就按汉字算
        assertEquals(0.38f, legendCentreFraction("单色剪影（默认白）"), 0.001f)
        assertEquals(0.38f, legendCentreFraction("Half 半透明"), 0.001f)
        assertEquals(0.38f, legendCentreFraction("ハーフ"), 0.001f)
    }
}
