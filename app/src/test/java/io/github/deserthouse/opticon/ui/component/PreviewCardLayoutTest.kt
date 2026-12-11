package io.github.deserthouse.opticon.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 视觉审查 V02（2026-12-11）：预览卡的标题行与图例各在什么宽度下换排法。 */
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

    // ━━ 图例：两条各占一半，每一半都要容下色点与整条文字 ━━

    @Test
    fun `two legends share one row while each fits in half the width`() {
        assertTrue(legendsFitOneRow(availablePx = 300, firstLabelPx = 138, secondLabelPx = 138, dotPx = 12))
    }

    @Test
    fun `one legend over half the width stacks both`() {
        assertFalse(legendsFitOneRow(300, 139, 138, 12))
        assertFalse(legendsFitOneRow(300, 138, 139, 12))
    }

    @Test
    fun `an odd width gives each legend the smaller half`() {
        // 301 px 的一半按 150 算：需要 151 的那条要换排法
        assertFalse(legendsFitOneRow(301, 139, 138, 12))
        assertTrue(legendsFitOneRow(301, 138, 138, 12))
    }
}
