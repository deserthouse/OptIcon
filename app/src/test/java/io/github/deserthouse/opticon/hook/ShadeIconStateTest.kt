package io.github.deserthouse.opticon.hook

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * hook 进程里那四个回答的接线。逐项对四种「已初始化 × 总开关」的组合断言：两个布尔接反了才抓得出来。
 */
class ShadeIconStateTest {

    private class FakeHost : ShadeIconState.Host {
        override var initialized = false
        override var masterEnabled = true
        override var shadeIconMode = "app"
        var refreshes = 0

        override fun maybeRefreshShadeMode() {
            refreshes++
        }
    }

    private val host = FakeHost()
    private val state = ShadeIconState(host)

    @Test
    fun `ready follows initialization only`() {
        for (initialized in listOf(false, true)) {
            for (masterEnabled in listOf(false, true)) {
                host.initialized = initialized
                host.masterEnabled = masterEnabled

                assertEquals("initialized=$initialized masterEnabled=$masterEnabled", initialized, state.ready())
            }
        }
    }

    @Test
    fun `the master switch is reported as it is`() {
        for (initialized in listOf(false, true)) {
            for (masterEnabled in listOf(false, true)) {
                host.initialized = initialized
                host.masterEnabled = masterEnabled

                assertEquals("initialized=$initialized masterEnabled=$masterEnabled", masterEnabled, state.masterEnabled())
            }
        }
    }

    @Test
    fun `the mode is whatever the host holds at the time of asking`() {
        for (mode in listOf("app", "notif", "pref")) {
            host.shadeIconMode = mode

            assertEquals(mode, state.mode())
        }
    }

    @Test
    fun `refresh reaches the host once per call`() {
        state.refresh()
        state.refresh()

        assertEquals(2, host.refreshes)
    }
}
