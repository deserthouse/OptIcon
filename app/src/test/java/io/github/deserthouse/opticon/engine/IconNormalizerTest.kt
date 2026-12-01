package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.engine.IconNormalizer.Placement
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 归一化的几何（批 W3，U06）：内容边只认 alpha ≥ 32 的像素、向外扩 1px；等比缩放后包围盒中心落在画布中心。
 * Android 位图那一层（normalize 本身）在 JVM 里跑不了，由设备套件 d19 验产物。
 */
class IconNormalizerTest {

    private fun alphaOf(content: Set<Pair<Int, Int>>, halo: Set<Pair<Int, Int>> = emptySet()): (Int, Int) -> Int =
        { x, y -> when (x to y) { in content -> 255; in halo -> 10; else -> 0 } }

    private fun square(x0: Int, x1: Int, y0: Int, y1: Int) =
        (x0..x1).flatMap { x -> (y0..y1).map { y -> x to y } }.toSet()

    @Test
    fun `a low-alpha halo does not stretch the content box`() {
        // 内容 4×4 在 (3..6, 3..6)，整张图其余部分是 alpha = 10 的光晕
        val a = alphaOf(square(3, 6, 3, 6), halo = square(0, 9, 0, 9))
        assertArrayEquals(intArrayOf(3, 3, 6, 6), IconNormalizer.contentBounds(a, 10, 10))
        // 旧判据（alpha > 0）会被光晕撑到整张图——这正是内容偏在左上的原因
        assertArrayEquals(intArrayOf(0, 0, 9, 9), IconNormalizer.contentBounds(a, 10, 10, minAlpha = 1))
        // 31 不算内容，32 算（第 1 列整列都是 32）
        assertArrayEquals(intArrayOf(1, 0, 1, 3), IconNormalizer.contentBounds({ x, _ -> if (x == 1) 32 else 31 }, 4, 4))
        assertNull(IconNormalizer.contentBounds({ _, _ -> 31 }, 4, 4))
    }

    @Test
    fun `the box grows by one pixel and is clipped at the image edge`() {
        assertArrayEquals(intArrayOf(2, 2, 7, 7), IconNormalizer.expandToBounds(intArrayOf(3, 3, 6, 6), 10, 10))
        assertArrayEquals(intArrayOf(0, 0, 3, 3), IconNormalizer.expandToBounds(intArrayOf(0, 0, 2, 2), 10, 10))
        assertArrayEquals(intArrayOf(6, 6, 9, 9), IconNormalizer.expandToBounds(intArrayOf(7, 7, 9, 9), 10, 10))
    }

    @Test
    fun `a foreground layer that painted its own background counts as an opaque block`() {
        // AdHammer 的前景层：一整块绿底 + 图形（2026-12-01 设备实证）——按透明度取轮廓只会得到实心方块
        assertTrue(IconNormalizer.isOpaqueBlock({ _, _ -> 255 }, 96, 96))
        // 底色 + 四个角的抗锯齿透明像素：仍算实心
        assertTrue(IconNormalizer.isOpaqueBlock({ x, y -> if ((x == 0 || x == 95) && (y == 0 || y == 95)) 0 else 255 }, 96, 96))
        // 正常的前景层：图形之外是透明的
        assertTrue(!IconNormalizer.isOpaqueBlock(alphaOf(square(20, 75, 20, 75)), 96, 96))
        // 低 alpha 的光晕不算不透明
        assertTrue(!IconNormalizer.isOpaqueBlock({ _, _ -> 10 }, 96, 96))
        // 铺满画布的半透明光晕（alpha 40~120）也不算：按颜色键控时它不计入主色，当成实心图会把图形当底色抠掉
        assertTrue(!IconNormalizer.isOpaqueBlock({ x, _ -> if (x < 48) 255 else 120 }, 96, 96))
        // 空图不算
        assertTrue(!IconNormalizer.isOpaqueBlock({ _, _ -> 255 }, 0, 0))
    }

    @Test
    fun `the opaque-block threshold is nine tenths`() {
        // 10×10 的图：90 个不透明像素刚好过线，89 个不过
        val ninety = alphaOf(square(0, 8, 0, 9))
        assertTrue(IconNormalizer.isOpaqueBlock(ninety, 10, 10))
        val eightyNine = { x: Int, y: Int -> if (x == 0 || (x == 1 && y == 0)) 0 else 255 }   // 去掉第 0 列和 (1, 0)
        assertTrue(!IconNormalizer.isOpaqueBlock(eightyNine, 10, 10))
    }

    @Test
    fun `square content gets an 86px long side centered on the 96px canvas`() {
        val p = IconNormalizer.fitCentered(108, 108, 110, 110, cx = 55f, cy = 55f)
        assertCentered(p)
        assertEquals(86f, 108 * (p.width / 110f), 1e-3f)   // 内容长边 = 96 × 0.9
        assertTrue(p.left >= 0f && p.right <= 96f)
    }

    @Test
    fun `a wide glyph keeps its ratio and stays centered`() {
        val p = IconNormalizer.fitCentered(200, 100, 202, 102, cx = 101f, cy = 51f)
        assertCentered(p)
        val scale = p.width / 202f
        assertEquals(86f, 200 * scale, 1e-3f)   // 长边（宽）= 86
        assertEquals(43f, 100 * scale, 1e-3f)   // 短边等比
        val tall = IconNormalizer.fitCentered(100, 200, 102, 202, cx = 51f, cy = 101f)
        assertCentered(tall)
        assertEquals(86f, 200 * (tall.height / 202f), 1e-3f)
    }

    @Test
    fun `a box clipped at the image edge is still placed by the content center`() {
        // 内容贴着左上角：裁剪区 (0,0)-(3,3)，包围盒中心在裁剪区里是 (1, 1)
        val p = IconNormalizer.fitCentered(3, 3, 3, 3, cx = 1f, cy = 1f)
        assertEquals(48f, p.left + 1f * (p.width / 3f), 1e-3f)
        assertEquals(48f, p.top + 1f * (p.height / 3f), 1e-3f)
    }

    @Test
    fun `degenerate sizes never collapse or throw`() {
        val thin = IconNormalizer.fitCentered(1000, 2, 1000, 2, cx = 500f, cy = 1f)
        assertEquals(86f, thin.width, 1e-3f)
        assertTrue("height ≥ 1px, was ${thin.height}", thin.height >= 1f)
        IconNormalizer.fitCentered(0, 0, 0, 0, cx = 0f, cy = 0f)
        val tiny = IconNormalizer.fitCentered(1, 1, 1, 1, cx = 0.5f, cy = 0.5f)
        assertEquals(86f, tiny.width, 1e-3f)
    }

    @Test
    fun `target size and inset are honoured`() {
        val p = IconNormalizer.fitCentered(50, 50, 50, 50, cx = 25f, cy = 25f, targetSize = 48, insetRatio = 0.5f)
        assertEquals(24f, p.width, 1e-3f)
        assertCentered(p, canvas = 48f)
    }

    private fun assertCentered(p: Placement, canvas: Float = 96f) {
        assertEquals(canvas / 2f, (p.left + p.right) / 2f, 1e-3f)
        assertEquals(canvas / 2f, (p.top + p.bottom) / 2f, 1e-3f)
    }
}
