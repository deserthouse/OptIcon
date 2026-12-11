package io.github.deserthouse.opticon.ui.state

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.HitSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** 开关下面那一句「来源」与预览卡上的那一句：来源字段要等预览算完才有意义，开关一拨就变——两头的不一致都不照搬。 */
class EnableSourceLabelTest {

    @Test
    fun `enabled but not resolved yet says checking whatever stale value the field holds`() {
        HitSource.entries.forEach { source ->
            assertEquals("source $source", R.string.hit_checking, enableSourceLabelRes(methodEnabled = true, source = source, resolved = false))
        }
    }

    @Test
    fun `switch off says disabled whatever the source field holds`() {
        HitSource.entries.forEach { source ->
            listOf(true, false).forEach { resolved ->
                assertEquals("source $source resolved $resolved", R.string.hit_disabled, enableSourceLabelRes(methodEnabled = false, source = source, resolved = resolved))
            }
        }
    }

    @Test
    fun `enabled with a resolved source shows that source`() {
        HitSource.entries.forEach { source ->
            assertEquals("source $source", hitLevelRes(source), enableSourceLabelRes(methodEnabled = true, source = source, resolved = true))
        }
    }

    @Test
    fun `preview card tag says checking until the source is resolved`() {
        HitSource.entries.forEach { source ->
            assertEquals("source $source", R.string.hit_checking, sourceTagRes(source, resolved = false))
            assertEquals("source $source", hitLevelRes(source), sourceTagRes(source, resolved = true))
        }
    }
}
