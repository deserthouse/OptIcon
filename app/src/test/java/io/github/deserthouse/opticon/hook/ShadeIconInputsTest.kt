package io.github.deserthouse.opticon.hook

import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.service.notification.StatusBarNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * shouldShowAppIcon 取参层里不依赖框架实现的部分。
 *
 * 单测里的 android.jar 是桩：StatusBarNotification 的构造与 getter 都不做事，这里只把它的实例当作
 * 「一个 StatusBarNotification 类型的对象」来用；extras 的读取（声明与否）和包上下文在桩上测不了——
 * 包信息的判定把 ApplicationInfo 当普通数据传进来测，读取那一段在 Android 17 的系统界面进程里实测（2026-12-11）。
 */
class ShadeIconInputsTest {

    /** 桩上的 getPackageName / getUid 读不出构造时给的值，靠子类覆写。 */
    private fun sbn(pkg: String = "com.example.app", uid: Int = 10001): StatusBarNotification =
        object : StatusBarNotification(pkg, pkg, 1, null, uid, 100, 0, null, null, 0L) {
            override fun getPackageName() = pkg
            override fun getUid() = uid
        }

    private fun info(pkg: String = "com.example.app", flags: Int = 0) =
        ApplicationInfo().apply {
            packageName = pkg
            this.flags = flags
        }

    private val context = ContextWrapper(null)

    @Test
    fun `picks the notification and the context out of either argument order`() {
        val n = sbn()

        assertTrue(ShadeIconInputs.sbnOf(listOf(n, context)) === n)
        assertTrue(ShadeIconInputs.contextOf(listOf(n, context)) === context)
        assertTrue(ShadeIconInputs.sbnOf(listOf(context, n)) === n)
        assertTrue(ShadeIconInputs.contextOf(listOf(context, n)) === context)
    }

    @Test
    fun `missing arguments come back as null`() {
        assertNull(ShadeIconInputs.sbnOf(emptyList()))
        assertNull(ShadeIconInputs.contextOf(emptyList()))
        assertNull(ShadeIconInputs.contextOf(listOf<Any?>(null, sbn())))
        assertNull(ShadeIconInputs.sbnOf(listOf(context)))
        assertNull(ShadeIconInputs.contextOf(listOf(sbn())))
    }

    @Test
    fun `a notification that cannot be read counts as not declaring a preference`() {
        // 桩上 notification 是 null：读不到 extras
        assertFalse(ShadeIconInputs.declaredBy(sbn()))
    }

    @Test
    fun `the preference key is the framework constant`() {
        assertEquals("android.app.preferSmallIcon", ShadeIconInputs.EXTRA_PREFER_SMALL_ICON)
    }

    @Test
    fun `the cache key tells installations apart by uid and package`() {
        assertEquals("10001:com.example.app", ShadeIconInputs.cacheKey(sbn()))
        assertEquals("10010:com.example.app", ShadeIconInputs.cacheKey(sbn(uid = 10010)))
    }

    // ── AOSP belongsToHeadlessSystemApp 取反 ──

    @Test
    fun `a non-system app has an app icon without looking for a launcher entry`() {
        var asked = false

        assertEquals(
            true,
            ShadeIconInputs.packageHasAppIcon(info(flags = ApplicationInfo.FLAG_INSTALLED), "com.example.app") {
                asked = true
                false
            }
        )
        assertFalse(asked)
    }

    @Test
    fun `a system app has an app icon exactly when it has a launcher entry`() {
        val system = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP

        assertEquals(true, ShadeIconInputs.packageHasAppIcon(info(flags = system), "com.example.app") { true })
        assertEquals(false, ShadeIconInputs.packageHasAppIcon(info(flags = system), "com.example.app") { false })
        assertNull(ShadeIconInputs.packageHasAppIcon(info(flags = system), "com.example.app") { null })
    }

    @Test
    fun `no application info means unknown, without asking further`() {
        var asked = false

        assertNull(ShadeIconInputs.packageHasAppIcon(null, "com.example.app") { asked = true; true })
        assertFalse(asked)
    }

    @Test
    fun `application info of another package means unknown, without asking further`() {
        // 包解析不出来时系统把调用方自己的上下文交回来（2026-12-11 在 Android 17 上实测）：
        // 那是别的包的应用信息，不能拿它下结论——无论入口查不查得到
        var asked = false
        val systemUi = info(pkg = "com.android.systemui", flags = ApplicationInfo.FLAG_SYSTEM)

        assertNull(ShadeIconInputs.packageHasAppIcon(systemUi, "no.such.package") { asked = true; true })
        assertNull(ShadeIconInputs.packageHasAppIcon(systemUi, "no.such.package") { asked = true; false })
        assertFalse(asked)
    }
}
