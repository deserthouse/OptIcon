package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconRedrawEngine
import io.github.deserthouse.opticon.engine.IconRedrawEngine.OutRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 非方图重绘的落位（批 W2，U30）：等比缩放，不把宽条或竖条拉成正方形。
 */
class FitRectTest {

    private fun rect(w: Int, h: Int, scale: Float = 1f, ox: Float = 0f, oy: Float = 0f, out: Int = 96) =
        IconRedrawEngine.fitRect(w, h, out, scale, ox, oy)

    @Test
    fun `square input lands exactly where it did before`() {
        // 原先的算法：边长 = 96 × scale，居中 + 偏移
        for (scale in listOf(1f, 0.8f, 0.5f)) {
            val old = OutRect((96 - 96 * scale) / 2f, (96 - 96 * scale) / 2f, (96 - 96 * scale) / 2f + 96 * scale, (96 - 96 * scale) / 2f + 96 * scale)
            assertEquals(old, rect(100, 100, scale))
            assertEquals(old, rect(1, 1, scale))
        }
        assertEquals(OutRect(0f, 0f, 96f, 96f), rect(512, 512))
        // 宽高读不出来：按正方形处理，不抛异常
        assertEquals(OutRect(0f, 0f, 96f, 96f), rect(0, 0))
        assertEquals(OutRect(0f, 0f, 96f, 96f), rect(-3, 40))
    }

    @Test
    fun `a 2 to 1 bar becomes 96 by 48 centered`() {
        assertEquals(OutRect(0f, 24f, 96f, 72f), rect(200, 100))
        assertEquals(OutRect(0f, 24f, 96f, 72f), rect(2, 1))
        assertEquals(OutRect(0f, 24f, 96f, 72f), rect(384, 192))
    }

    @Test
    fun `a 1 to 2 bar becomes 48 by 96 centered`() {
        assertEquals(OutRect(24f, 0f, 72f, 96f), rect(100, 200))
        assertEquals(OutRect(24f, 0f, 72f, 96f), rect(1, 2))
    }

    @Test
    fun `scale shrinks the box and keeps the ratio`() {
        // 0.8：框 76.8；2:1 → 76.8 × 38.4（浮点落位按容差比）
        assertRect(OutRect(9.6f, 28.8f, 86.4f, 67.2f), rect(2, 1, scale = 0.8f))
        assertRect(OutRect(9.6f, 9.6f, 86.4f, 86.4f), rect(3, 3, scale = 0.8f))
    }

    private fun assertRect(e: OutRect, a: OutRect) {
        assertEquals(e.left, a.left, 1e-3f)
        assertEquals(e.top, a.top, 1e-3f)
        assertEquals(e.right, a.right, 1e-3f)
        assertEquals(e.bottom, a.bottom, 1e-3f)
    }

    @Test
    fun `offset moves the rectangle without changing its size`() {
        val base = rect(200, 100)
        val moved = rect(200, 100, ox = 5f, oy = -3f)
        assertEquals(base.width, moved.width, 0f)
        assertEquals(base.height, moved.height, 0f)
        assertEquals(OutRect(5f, 21f, 101f, 69f), moved)
    }

    @Test
    fun `a very thin bar keeps at least one pixel and never collapses`() {
        val r = rect(1000, 2)
        assertEquals(96f, r.width, 1e-4f)
        assertTrue("height ≥ 1px, was ${r.height}", r.height >= 1f)
        assertEquals(47.5f, r.top, 1e-4f)   // 1px 居中
        val tall = rect(2, 1000)
        assertTrue(tall.width >= 1f)
        assertEquals(96f, tall.height, 1e-4f)
        assertEquals(47.5f, tall.left, 1e-4f)
    }

    @Test
    fun `the rectangle always fits inside the canvas for ordinary inputs`() {
        for ((w, h) in listOf(3 to 7, 7 to 3, 16 to 9, 9 to 16, 1 to 3, 5 to 1)) {
            val r = rect(w, h)
            assertTrue(r.left >= -1e-4f && r.top >= -1e-4f && r.right <= 96f + 1e-4f && r.bottom <= 96f + 1e-4f)
            // 等比：缩放后两条边用同一个系数
            assertEquals(w * (r.width / w), r.width, 1e-3f)
            assertEquals(r.width / w, r.height / h, 1e-3f)
        }
    }
}
