package io.github.deserthouse.opticon.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下拉通知行图标的决策表（Android 17+ 的 shouldShowAppIcon）。
 *
 * 系统的规则：应用声明了偏好小图标，或者发布通知的包是没有桌面入口的系统应用，就显示小图标。
 * Issue #1：「应用图标」模式原先恒返回 true，「Android 系统」（包名 android）的 USB 通知
 * 显示成了 android 包的通用启动图标。
 */
class ShadeIconDecisionTest {

    /** 这条通知有没有声明偏好小图标（null = 没被问到） */
    private var declared = false
    /** 这个包拿不拿得出桌面图标（null = 判不出来） */
    private var appIcon: Boolean? = false
    private var systemAnswer = false
    private val asked = ArrayList<String>()

    private fun decide(mode: String): Boolean = ShadeIconDecision(
        prefersSmallIcon = { asked += "declared"; declared },
        packageHasAppIcon = { asked += "appIcon"; appIcon },
    ).decide(mode) {
        asked += "system"
        systemAnswer
    }

    // ── Issue #1：「应用图标」模式以系统的判定为准 ──

    @Test
    fun `app mode keeps the small icon the system picks for a system app without a launcher entry`() {
        declared = false
        systemAnswer = false

        assertFalse(decide("app"))
        assertEquals(listOf("declared", "system"), asked)
    }

    @Test
    fun `app mode keeps the app icon the system picks`() {
        declared = false
        systemAnswer = true

        assertTrue(decide("app"))
        assertEquals(listOf("declared", "system"), asked)
    }

    // ── 「应用图标」模式唯一顶替系统的地方：应用声明了偏好小图标 ──

    @Test
    fun `app mode shows the app icon for an app that prefers its small icon, when it has one`() {
        declared = true
        appIcon = true
        systemAnswer = false

        assertTrue(decide("app"))
        assertEquals(listOf("declared", "appIcon"), asked)
    }

    @Test
    fun `app mode answers small icon for a declared preference when the package has no app icon`() {
        declared = true
        appIcon = false
        systemAnswer = true

        // 系统在这条通知上也会答小图标（它先看声明）；这里不必再去问它
        assertFalse(decide("app"))
        assertEquals(listOf("declared", "appIcon"), asked)
    }

    @Test
    fun `app mode falls back to the system when it cannot tell whether the package has an icon`() {
        declared = true
        appIcon = null

        // 结果必须跟着系统走，而不是自己定一个
        systemAnswer = false
        assertFalse(decide("app"))
        systemAnswer = true
        assertTrue(decide("app"))
    }

    // ── 另外两种模式 ──

    @Test
    fun `notification icon mode answers small icon without touching the notification or the system`() {
        declared = true
        appIcon = true
        systemAnswer = true

        assertFalse(decide("notif"))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `respect-preference mode is the system's answer, whatever the notification declares`() {
        declared = true
        appIcon = true

        systemAnswer = false
        assertFalse(decide("pref"))
        systemAnswer = true
        assertTrue(decide("pref"))
        assertEquals(listOf("system", "system"), asked)
    }

    @Test
    fun `an unrecognized mode value is the system's answer`() {
        // 旧实现在这里落到 else 分支、答的是「小图标」：取值坏了等于悄悄替用户选了另一档
        for (mode in listOf("APP", "App ", "", "automatic")) {
            for (answer in listOf(false, true)) {
                asked.clear()
                systemAnswer = answer
                assertEquals(mode, answer, decide(mode))
                assertEquals(mode, listOf("system"), asked)
            }
        }
    }
}
