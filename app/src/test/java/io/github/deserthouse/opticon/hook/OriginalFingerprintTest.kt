package io.github.deserthouse.opticon.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
/** 原始通知图标归档的指纹与「要不要重写」（批 W U17）。 */
class OriginalFingerprintTest {

    private fun solid(w: Int, h: Int, color: Int): Long = OriginalFingerprint.of(w, h) { _, _ -> color }

    private fun sample(w: Int, h: Int, colorAt: (Int, Int) -> Int): (Int, Int) -> Int {
        val seen = mutableSetOf<Pair<Int, Int>>()
        val px = { x: Int, y: Int -> colorAt(x, y).also { seen.add(x to y) } }
        OriginalFingerprint.of(w, h, px)
        // 采样点必须落在位图之内，且确实采到了四个角
        assertTrue(seen.all { it.first in 0 until w && it.second in 0 until h })
        assertTrue(seen.contains(0 to 0) && seen.contains(w - 1 to h - 1))
        return px
    }

    @Test
    fun `same pixels give the same fingerprint`() {
        val a = sample(48, 48) { x, _ -> if (x < 24) 0xffffffff.toInt() else 0xff000000.toInt() }
        val b = sample(48, 48) { x, _ -> if (x < 24) 0xffffffff.toInt() else 0xff000000.toInt() }
        assertEquals(OriginalFingerprint.of(48, 48, a), OriginalFingerprint.of(48, 48, b))
        assertEquals(solid(96, 96, 7), solid(96, 96, 7))
    }

    @Test
    fun `different size or sampled pixels give a different fingerprint`() {
        assertNotEquals(solid(48, 48, 1), solid(48, 49, 1))
        assertNotEquals(solid(48, 48, 1), solid(49, 48, 1))
        // 一个非角落的采样点变了（120 宽时第 6 个采样点在 x=54：5×119/11）
        val base = sample(120, 120) { _, _ -> 0 }
        val changed = OriginalFingerprint.of(120, 120) { x, y -> if (x == 54 && y == 54) 1 else 0 }
        assertNotEquals(OriginalFingerprint.of(120, 120, base), changed)
    }

    @Test
    fun `one-pixel and degenerate sizes do not throw`() {
        assertEquals(solid(1, 1, 3), solid(1, 1, 3))
        OriginalFingerprint.of(0, 16) { _, _ -> 0 }
    }

    @Test
    fun `archive is skipped only when the fingerprint is unchanged and the file is still there`() {
        val fp = solid(64, 64, 9)
        assertTrue("第一次（没有上次记录）要写", OriginalFingerprint.shouldArchive(null, fp, fileExists = true))
        assertTrue("文件没了要写", OriginalFingerprint.shouldArchive(fp, fp, fileExists = false))
        assertTrue("位图变了要写", OriginalFingerprint.shouldArchive(fp, fp + 1, fileExists = true))
        assertFalse("位图没变、文件还在：不写", OriginalFingerprint.shouldArchive(fp, fp, fileExists = true))
    }
}
