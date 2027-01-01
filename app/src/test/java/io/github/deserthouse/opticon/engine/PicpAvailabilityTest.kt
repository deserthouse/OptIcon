package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.engine.PicpAvailability.LIBRARY_NOT_SYNCED
import io.github.deserthouse.opticon.engine.PicpAvailability.NOT_IN_LIBRARY
import io.github.deserthouse.opticon.engine.PicpAvailability.READY
import io.github.deserthouse.opticon.engine.PicpAvailability.UNREADABLE
import org.junit.Assert.assertEquals
import org.junit.Test

/** OI26-07（2027-01-01）：图标库的状态按「库里有没有东西 → 包在不在 → 文件读不读得出」的顺序判。 */
class PicpAvailabilityTest {

    @Test
    fun `an empty library means not synced, whatever the index says about this app`() {
        assertEquals(LIBRARY_NOT_SYNCED, picpAvailability(0, inIndex = true, decodable = null))
        assertEquals(LIBRARY_NOT_SYNCED, picpAvailability(0, inIndex = false, decodable = true))
    }

    @Test
    fun `a synced library without this app is not in library`() {
        assertEquals(NOT_IN_LIBRARY, picpAvailability(1200, inIndex = false, decodable = null))
    }

    @Test
    fun `indexed but unreadable is not ready, and not having tried yet counts as ready`() {
        assertEquals(UNREADABLE, picpAvailability(1200, inIndex = true, decodable = false))
        assertEquals(READY, picpAvailability(1200, inIndex = true, decodable = null))
        assertEquals(READY, picpAvailability(1200, inIndex = true, decodable = true))
    }
}
