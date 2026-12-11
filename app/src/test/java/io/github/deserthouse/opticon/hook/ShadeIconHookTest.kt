package io.github.deserthouse.opticon.hook

import android.content.Context
import android.content.ContextWrapper
import android.service.notification.StatusBarNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * shouldShowAppIcon 回调的接线：实参怎么取、闸要的取值函数接到哪里、系统原方法什么时候调、调几次。
 *
 * 单测里的 android.jar 是桩：StatusBarNotification 的实例只当作「一个 StatusBarNotification 类型的对象」
 * （它的 uid 读出来是 0）；通知上的声明与包信息经 ShadeIconHook 的注入点换成假的。
 */
class ShadeIconHookTest {

    private var ready = true
    private var master = true
    private var mode = "app"
    private var systemAnswer = false
    private var failRefresh = false
    private val calls = ArrayList<String>()
    private val warnings = ArrayList<String>()
    private var lookups = 0

    private val state = object : ShadeIconHook.State {
        override fun ready() = ready
        override fun masterEnabled() = master
        override fun mode() = mode
        override fun refresh() {
            calls += "refresh"
            check(!failRefresh) { "mode file unreadable" }
        }
    }

    /** 桩上的 getPackageName / getUid 读不出构造时给的值，靠子类覆写。 */
    private fun notif(pkg: String, uid: Int = 10001): StatusBarNotification =
        object : StatusBarNotification(pkg, pkg, 1, null, uid, 100, 0, null, null, 0L) {
            override fun getPackageName() = pkg
            override fun getUid() = uid
        }

    private val app = notif("com.example.app")
    private val context: Context = ContextWrapper(null)
    private var declared = false
    private var appIcon: Boolean? = true

    private val hook = ShadeIconHook(
        gate = ShadeIconGate(),
        state = state,
        warn = warnings::add,
        declaredBy = {
            calls += "declared"
            declared
        },
        appIconOf = { _, _ ->
            calls += "lookup"
            lookups++
            appIcon
        },
    )

    private fun intercept(vararg args: Any?): Boolean {
        calls.clear()
        return hook.intercept(args.toList()) {
            calls += "system"
            systemAnswer
        }
    }

    // ── 找要接管的方法 ──

    abstract class DeclaredOnBase {
        open fun shouldShowAppIcon(context: Context, sbn: StatusBarNotification): Boolean = true
    }

    class InheritedOnly : DeclaredOnBase()

    class Overriding : DeclaredOnBase() {
        override fun shouldShowAppIcon(context: Context, sbn: StatusBarNotification) = false
    }

    abstract class OnlyAbstract {
        abstract fun shouldShowAppIcon(context: Context, sbn: StatusBarNotification): Boolean
    }

    class NotificationFirst {
        fun shouldShowAppIcon(sbn: StatusBarNotification, context: Context): Boolean = true
    }

    class OtherSignatures {
        fun shouldShowAppIcon(): Boolean = true
        fun shouldShowAppIcon(context: Context): Boolean = true
        fun shouldShowAppIcon(sbn: StatusBarNotification, text: String): Boolean = true
        fun shouldShowAppIcon(context: Context, sbn: StatusBarNotification): String = ""
    }

    @Test
    fun `the method is found where the build declares it, base class included`() {
        // Android 17.0.0_r1 的源码把它声明在基类上，实现类只重写 packageHasAppIcon
        val inherited = ShadeIconHook.targets(InheritedOnly::class.java)

        assertEquals(1, inherited.size)
        assertEquals(DeclaredOnBase::class.java, inherited[0].declaringClass)
    }

    @Test
    fun `an override is hooked once, not once per class in the chain`() {
        val overriding = ShadeIconHook.targets(Overriding::class.java)

        assertEquals(1, overriding.size)
        assertEquals(Overriding::class.java, overriding[0].declaringClass)
    }

    @Test
    fun `either argument order is a target`() {
        assertEquals(1, ShadeIconHook.targets(NotificationFirst::class.java).size)
    }

    @Test
    fun `abstract declarations and other signatures are not targets`() {
        assertTrue(ShadeIconHook.targets(OnlyAbstract::class.java).isEmpty())
        assertTrue(ShadeIconHook.targets(OtherSignatures::class.java).isEmpty())
    }

    // ── 实参 ──

    @Test
    fun `the notification and the context are taken by type, in either argument order`() {
        systemAnswer = true

        assertTrue(intercept(context, app))
        assertEquals(listOf("refresh", "declared", "system"), calls)

        assertTrue(intercept(app, context))
        assertEquals(listOf("refresh", "declared", "system"), calls)
    }

    @Test
    fun `a call without a notification is left to the system without reading anything`() {
        systemAnswer = true

        assertTrue(intercept(context))
        assertEquals(listOf("refresh", "system"), calls)
    }

    // ── 闸 ──

    @Test
    fun `the mode is read after the refresh, so a mode change applies to the same call`() {
        // 2026-12-11 在 Android 17 上实测抓到过：把模式的字段值当参数传进去的话，切换模式后的第一条判定仍按旧模式问系统
        var current = "app"
        val switching = ShadeIconHook(
            gate = ShadeIconGate(),
            state = object : ShadeIconHook.State {
                override fun ready() = true
                override fun masterEnabled() = true
                override fun mode() = current
                override fun refresh() {
                    current = "notif"
                }
            },
            declaredBy = { false },
        )
        systemAnswer = true
        calls.clear()

        assertFalse(switching.intercept(listOf(context, app)) { calls += "system"; systemAnswer })

        assertTrue(calls.isEmpty())
    }

    @Test
    fun `before the hook is ready the system decides and nothing else is touched`() {
        ready = false
        systemAnswer = true

        assertTrue(intercept(context, app))
        assertEquals(listOf("system"), calls)
    }

    @Test
    fun `master switch off leaves every mode to the system`() {
        master = false

        // 两种回答都要跟着系统走：「通知图标」模式本来答的就是 false，只测 false 分不出总开关有没有生效
        for (m in listOf("app", "notif", "pref")) {
            for (answer in listOf(true, false)) {
                mode = m
                systemAnswer = answer

                assertEquals("$m/$answer", answer, intercept(context, app))
                assertEquals("$m/$answer", listOf("refresh", "system"), calls)
            }
        }
    }

    // ── 「应用图标」模式下，通知声明了偏好小图标 ──

    @Test
    fun `a declared preference is overridden with the app icon, the package being looked up once`() {
        declared = true
        appIcon = true
        systemAnswer = false

        assertTrue(intercept(context, app))
        assertEquals(listOf("refresh", "declared", "lookup"), calls)

        // 同一个包再问到，用记下的答案
        assertTrue(intercept(app, context))
        assertEquals(listOf("refresh", "declared"), calls)
        assertEquals(1, lookups)
    }

    @Test
    fun `a declared preference with an unknown package is left to the system`() {
        declared = true
        appIcon = null
        systemAnswer = true

        assertTrue(intercept(context, app))
        assertEquals(listOf("refresh", "declared", "lookup", "system"), calls)
    }

    @Test
    fun `a declared preference without a context is left to the system`() {
        declared = true
        systemAnswer = true

        assertTrue(intercept(app))
        assertEquals(listOf("refresh", "declared", "system"), calls)
    }

    @Test
    fun `each package is looked up on its own`() {
        val other = notif("com.example.other", uid = 10002)
        declared = true
        appIcon = true

        assertTrue(intercept(context, app))
        assertTrue(intercept(context, other))

        assertEquals(2, lookups)
    }

    @Test
    fun `notification icon mode answers without touching the notification or the system`() {
        mode = "notif"
        declared = true

        assertFalse(intercept(context, app))
        assertEquals(listOf("refresh"), calls)
    }

    // ── 异常 ──

    @Test
    fun `an exception from the system original is handed back and the original runs once`() {
        val failure = IllegalStateException("system original failed")
        calls.clear()

        try {
            hook.intercept(listOf(context, app)) {
                calls += "system"
                throw failure
            }
            fail("the exception should have been handed back")
        } catch (e: IllegalStateException) {
            assertSame(failure, e)
        }

        assertEquals(listOf("refresh", "declared", "system"), calls)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `an exception from the hook itself falls back to the system and leaves a note`() {
        failRefresh = true

        // 两种回答都要原样照系统的来，只测一种分不出「自己答」和「问系统」
        for (answer in listOf(true, false)) {
            systemAnswer = answer

            assertEquals(answer, intercept(context, app))
            assertEquals(listOf("refresh", "system"), calls)
        }
        assertEquals(
            listOf("shouldShowAppIcon hook: mode file unreadable", "shouldShowAppIcon hook: mode file unreadable"),
            warnings
        )
    }
}
