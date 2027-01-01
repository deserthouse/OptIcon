package io.github.deserthouse.opticon.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ST-01（2027-01-01）：重启系统界面的结局里，哪些能说明 Root 状态。 */
class RootFromRestartTest {

    @Test
    fun `a successful restart means root is there`() {
        assertEquals(true, rootFromRestart(RestartResult.Ok))
    }

    @Test
    fun `a restart that could not even start su means root is not there`() {
        assertEquals(false, rootFromRestart(RestartResult.Error("Cannot run program \"su\"")))
    }

    @Test
    fun `a failed or timed out command says nothing about root`() {
        // su 可能被拒，也可能是 kill 自己没成（找不到进程）——不能记成「没有 Root」
        assertNull(rootFromRestart(RestartResult.Failed(1, "permission denied")))
        assertNull(rootFromRestart(RestartResult.Failed(-1, "timeout")))
        assertNull(rootFromRestart(RestartResult.Running))
    }
}
