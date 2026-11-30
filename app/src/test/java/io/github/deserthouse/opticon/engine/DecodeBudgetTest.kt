package io.github.deserthouse.opticon.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DecodeBudget.sampleSize 单测（对抗自查，2026-11-29）。解码本身依赖 Android 图形，这里只测缩放比的判定——
 * 调用点传进去的尺寸来自不可信的归档（自定义规则源的位图只有字节上限），判定错了要么白缩小，要么漏掉该缩的。
 */
class DecodeBudgetTest {

    @Test
    fun `images within the budget are decoded at their original size`() {
        assertEquals(1, DecodeBudget.sampleSize(72, 72, 256))
        assertEquals(1, DecodeBudget.sampleSize(256, 100, 256))
        assertEquals(1, DecodeBudget.sampleSize(100, 256, 256))
        assertEquals(1, DecodeBudget.sampleSize(512, 300, DecodeBudget.LOOKUP_MAX_SIDE))
    }

    @Test
    fun `the longer side decides - whichever of width or height it is`() {
        assertEquals(4, DecodeBudget.sampleSize(10, 1024, 256))
        assertEquals(4, DecodeBudget.sampleSize(1024, 10, 256))
        assertEquals(2, DecodeBudget.sampleSize(513, 10, 256))
        assertEquals(2, DecodeBudget.sampleSize(10, 513, 256))
    }

    @Test
    fun `scale is a power of two - never the raw quotient`() {
        // 800 / 256 = 3：原始商不是 2 的幂，BitmapFactory 自己也不会按它缩；按 2 的幂取整后长边落在上限与两倍上限之间
        assertEquals(2, DecodeBudget.sampleSize(800, 10, 256))
        assertEquals(2, DecodeBudget.sampleSize(1000, 1000, 256))
        assertEquals(4, DecodeBudget.sampleSize(1100, 10, 256))
    }

    @Test
    fun `absurd declared dimensions stay bounded - no overflow`() {
        assertEquals(32, DecodeBudget.sampleSize(12000, 12000, 256))
        assertEquals(256, DecodeBudget.sampleSize(100_000, 1, 256))
        assertEquals(4_194_304, DecodeBudget.sampleSize(Int.MAX_VALUE, 1, 256))
    }

    @Test
    fun `non-positive sizes or budgets mean original size`() {
        assertEquals(1, DecodeBudget.sampleSize(0, 0, 256))
        assertEquals(1, DecodeBudget.sampleSize(-1, 100, 256))
        assertEquals(1, DecodeBudget.sampleSize(100, 100, 0))
        assertEquals(1, DecodeBudget.sampleSize(100, 100, -5))
    }
}
