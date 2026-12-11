package io.github.deserthouse.opticon.ui.state

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.HitSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** 开关下面那一句「来源」：来源字段要等预览算完才更新，开关一拨就变——两头的不一致都不照搬。 */
class EnableSourceLabelTest {

    @Test
    fun `enabled but not resolved yet says checking instead of disabled`() {
        assertEquals(R.string.hit_checking, enableSourceLabelRes(methodEnabled = true, source = HitSource.DISABLED))
    }

    @Test
    fun `switch off says disabled whatever the source field still holds`() {
        HitSource.entries.forEach { source ->
            assertEquals("source $source", R.string.hit_disabled, enableSourceLabelRes(methodEnabled = false, source = source))
        }
    }

    @Test
    fun `enabled with a resolved source shows that source`() {
        HitSource.entries.filter { it != HitSource.DISABLED }.forEach { source ->
            assertEquals(hitLevelRes(source), enableSourceLabelRes(methodEnabled = true, source = source))
        }
    }
}
