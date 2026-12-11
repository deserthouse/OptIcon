package io.github.deserthouse.opticon.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * shouldShowAppIcon 的 hook 体：初始化闸、模式热更新、总开关、三种模式的分派，以及
 * 「声明了偏好小图标」那条路上的查询与缓存。
 */
class ShadeIconGateTest {

    private val calls = ArrayList<String>()
    private val notes = ArrayList<String>()
    private var declared = false
    private var appIcon: Boolean? = true
    private var key = "0:com.example.app"
    private var systemAnswer = false
    private var lookups = 0

    private val gate = ShadeIconGate(note = notes::add)

    private fun intercept(mode: String, ready: Boolean = true, master: Boolean = true): Boolean =
        gate.intercept(
            ready = ready,
            masterEnabled = master,
            mode = {
                calls += "mode"
                mode
            },
            declaresSmallIcon = { calls += "declared"; declared },
            cacheKey = { calls += "key"; key },
            appIcon = {
                calls += "lookup"
                lookups++
                appIcon
            },
            refresh = { calls += "refresh" },
            system = { calls += "system"; systemAnswer },
        )

    // ── 闸 ──

    @Test
    fun `before initialization the system decides and nothing else is touched`() {
        systemAnswer = true

        assertTrue(intercept("notif", ready = false))
        assertEquals(listOf("system"), calls)
    }

    @Test
    fun `an initialized hook refreshes the mode before deciding`() {
        intercept("app")

        assertEquals(listOf("refresh", "mode", "declared", "system"), calls)
    }

    @Test
    fun `a mode change picked up by the refresh applies to the same call`() {
        // 模式在刷新之后才取。传字段值的话，切换模式后的第一条通知仍按旧模式画
        // （2026-12-11 在 Android 17 上实测抓到过：切到「通知图标」后第一条判定还是问了系统）
        var mode = "app"
        systemAnswer = true

        val result = gate.intercept(
            ready = true, masterEnabled = true,
            mode = { mode },
            declaresSmallIcon = { false },
            cacheKey = { key },
            appIcon = { appIcon },
            refresh = { mode = "notif" },
            system = { calls += "system"; systemAnswer },
        )

        assertFalse(result)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `master switch off means the system decides in every mode`() {
        // 两种回答都要跟着系统走：「通知图标」模式本来答的就是 false，只测 false 分不出总开关有没有生效
        for (answer in listOf(true, false)) {
            for (mode in listOf("app", "notif", "pref")) {
                calls.clear()
                systemAnswer = answer
                assertEquals("$mode/$answer", answer, intercept(mode, master = false))
                assertEquals("$mode/$answer", listOf("refresh", "system"), calls)
            }
        }
    }

    // ── 分派 ──

    @Test
    fun `app mode leaves a notification without a declared preference to the system`() {
        // Issue #1：系统给「Android 系统」这类没有桌面入口的系统应用答的是小图标
        declared = false
        systemAnswer = false

        assertFalse(intercept("app"))
        assertEquals(listOf("refresh", "mode", "declared", "system"), calls)
        assertTrue(notes.isEmpty())
    }

    @Test
    fun `app mode replaces a declared preference with the app icon when the package has one`() {
        declared = true
        appIcon = true
        systemAnswer = false

        assertTrue(intercept("app"))
        assertEquals(listOf("refresh", "mode", "declared", "key", "lookup"), calls)
        assertEquals(
            listOf("shade icon: 0:com.example.app declares preferSmallIcon — app icon available: true"),
            notes
        )
    }

    @Test
    fun `app mode answers small icon for a declared preference when the package has no app icon`() {
        declared = true
        appIcon = false
        systemAnswer = true

        assertFalse(intercept("app"))
        assertEquals(listOf("refresh", "mode", "declared", "key", "lookup"), calls)
    }

    @Test
    fun `notification icon mode answers without asking the notification or the system`() {
        declared = true
        appIcon = true
        systemAnswer = true

        assertFalse(intercept("notif"))
        assertEquals(listOf("refresh", "mode"), calls)
    }

    // ── 查询与缓存 ──

    @Test
    fun `an unknown lookup result falls back to the system and is not cached`() {
        declared = true
        appIcon = null
        systemAnswer = true

        assertTrue(intercept("app"))
        assertEquals(listOf("refresh", "mode", "declared", "key", "lookup", "system"), calls)

        assertTrue(intercept("app"))

        assertEquals(2, lookups)
        // 查不到不留痕：每次布局都会再查一遍
        assertTrue(notes.isEmpty())
    }

    @Test
    fun `a failing lookup counts as unknown and does not break the hook`() {
        declared = true
        systemAnswer = true

        val result = ShadeIconGate().intercept(
            ready = true, masterEnabled = true, mode = { "app" },
            declaresSmallIcon = { true },
            cacheKey = { "0:com.example.app" },
            appIcon = { throw IllegalStateException("package manager gone") },
            refresh = {},
            system = { systemAnswer },
        )

        assertTrue(result)
    }

    @Test
    fun `the lookup result is reused for the same package`() {
        declared = true

        assertTrue(intercept("app"))
        assertTrue(intercept("app"))

        assertEquals(1, lookups)
    }

    @Test
    fun `the lookup result is kept per package`() {
        declared = true

        assertTrue(intercept("app"))
        key = "10:com.example.app"
        assertTrue(intercept("app"))

        assertEquals(2, lookups)
    }

    @Test
    fun `a full cache is cleared instead of growing without bound`() {
        declared = true
        val gate = ShadeIconGate()
        fun once(k: String): Boolean = gate.intercept(
            ready = true, masterEnabled = true, mode = { "app" },
            declaresSmallIcon = { true },
            cacheKey = { k },
            appIcon = { lookups++; true },
            refresh = {},
            system = { false },
        )

        repeat(64) { once("0:pkg$it") }
        assertEquals(64, lookups)

        once("0:pkg0")
        assertEquals(64, lookups)

        // 第 65 个包进来时整体清空，之前的包再问到要重新查
        once("0:pkg64")
        once("0:pkg0")
        assertEquals(66, lookups)
    }
}
