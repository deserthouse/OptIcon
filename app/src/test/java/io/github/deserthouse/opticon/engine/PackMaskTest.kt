package io.github.deserthouse.opticon.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackMaskTest {
    private val size = 96
    private val base = 0xff56595b.toInt()
    private val ink = 0xffff837d.toInt()

    private fun disc(radius: Int = 44, fill: (Int, Int) -> Int) =
        IntArray(size * size) { i ->
            val x = i % size - 48
            val y = i / size - 48
            if (x * x + y * y <= radius * radius) fill(x, y) else 0
        }

    private fun mask(pixels: IntArray, adaptive: Boolean = false) =
        IconTint.packMask(pixels, size, adaptive)?.pixels

    @Test fun `key the symbol inside a flat disc even with transparent padding`() {
        for (radius in listOf(44, 35)) {
            val icon = disc(radius) { x, y ->
                if (x in -4..4 && y in -9..16 || x in -12..12 && y in -14..-8) ink else base
            }
            val mask = requireNotNull(IconTint.packMask(icon, size, adaptive = false))
            assertEquals(true, mask.keyed)
            val actual = mask.pixels
            assertEquals(0, actual[48 * size + 68] ushr 24)
            assertEquals(-1, actual[48 * size + 48])
            assertEquals(-1, actual[38 * size + 38])
            assertEquals(icon.count { it == ink }, actual.count { it ushr 24 >= 128 })
        }
    }

    @Test fun `transparent strokes keep every alpha including soft edges for both resource types`() {
        val line = IntArray(size * size)
        for (x in 3..92) {
            line[42 * size + x] = 0x60000001
            line[43 * size + x] = if (x < 48) ink else base
        }
        for (adaptive in listOf(false, true)) {
            assertArrayEquals(IconRedrawEngine.alphaWhiten(line), mask(line, adaptive))
        }
    }

    @Test fun `a monochrome disc can itself be the design`() {
        val solid = disc { _, _ -> base }
        assertArrayEquals(IconRedrawEngine.alphaWhiten(solid), mask(solid))
        assertEquals(false, IconTint.packMask(solid, size, adaptive = false)?.keyed)
    }

    @Test fun `keying does not promote a translucent shadow into the foreground`() {
        val icon = disc(35) { x, y -> if (x in -12..12 && y in -12..12) ink else base }
        val edge = 48 * size + 86
        icon[edge] = 0x19000000
        val keyed = requireNotNull(mask(icon))
        assertEquals(25, keyed[edge] ushr 24)
    }

    @Test fun `translucent line art does not need an opaque pixel to survive`() {
        val icon = IntArray(size * size) { i -> if (i % size == 48) 0x70505050 else 0 }
        assertArrayEquals(IconRedrawEngine.alphaWhiten(icon), mask(icon))
    }

    @Test fun `a multicolour design with no dominant background cannot be keyed safely`() {
        val quarters = disc { x, y ->
            if (x < 0) {
                if (y < 0) ink else base
            } else {
                if (y < 0) 0xff98dc9a.toInt() else 0xff9abeff.toInt()
            }
        }
        assertNull(mask(quarters))
    }

    @Test fun `adaptive foreground is already separate unless it is a solid tile`() {
        val isolated = disc(33) { x, _ -> if (x > 0) ink else base }
        assertArrayEquals(IconRedrawEngine.alphaWhiten(isolated), mask(isolated, adaptive = true))
        val tile = IntArray(size * size) { i ->
            if (i % size in 37..58 && i / size in 37..58) ink else base
        }
        assertEquals(22 * 22, requireNotNull(mask(tile, adaptive = true)).count { it ushr 24 >= 128 })
        assertNull(mask(IntArray(size * size) { base }, adaptive = true))
    }

    @Test fun `do not publish an empty mask or a disc whose tiny mark is lost`() {
        assertNull(mask(IntArray(size * size)))
        assertNull(mask(disc { x, y -> if (x in 0..4 && y in 0..4) ink else base }))
    }
}
