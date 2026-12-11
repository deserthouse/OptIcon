package io.github.deserthouse.opticon.hook

/**
 * 下拉通知行左侧显示哪一种图标（Android 17+：NotificationIconStyleProviderImpl.shouldShowAppIcon）。
 * true = 应用图标，false = 通知自带的小图标。纯决策，不碰 Android 类，单测进得去。
 * 接线在 ShadeIconHook，分派与缓存在 ShadeIconGate，取参在 ShadeIconInputs。
 *
 * 系统自己的规则（2026-12-11 按 Android 17 镜像 CE2A.260420 里 SystemUI 的字节码核对，与 AOSP 源码一致）：
 * 应用声明了 preferSmallIcon，**或者发布通知的包是没有桌面入口的系统应用**，就显示小图标。
 * 后一条是「Android 系统」（包名 android）的 USB、调试、热点这类通知显示小图标的原因。
 *
 * 三种模式：
 *  - [MODE_APP]   有图标就用应用图标。没声明偏好的通知照系统的判定走；声明了偏好小图标、
 *                 而这个包确有桌面图标的，才顶替成应用图标。
 *  - [MODE_NOTIF] 一律小图标。
 *  - [MODE_PREF]  一律照系统的判定走。总开关关着、或者取值不认识，也是这一档。
 *
 * Issue #1：「应用图标」模式原先不问系统、恒返回 true，把系统给无桌面入口的系统应用留下的
 * 小图标也顶掉了——「Android 系统」的 USB 通知显示成了 android 包的通用启动图标。
 */
internal class ShadeIconDecision(
    private val prefersSmallIcon: () -> Boolean,
    /** 这个包拿不拿得出桌面图标；null = 判不出来。只在通知声明了偏好小图标时才会被问到。 */
    private val packageHasAppIcon: () -> Boolean?,
) {
    /** [system] 是系统原方法的回答；不需要问系统的分支不会调用它。 */
    fun decide(mode: String, system: () -> Boolean): Boolean = when (mode) {
        MODE_NOTIF -> false
        MODE_APP -> if (prefersSmallIcon()) packageHasAppIcon() ?: system() else system()
        else -> system()
    }

    companion object {
        const val MODE_APP = "app"
        const val MODE_NOTIF = "notif"
        const val MODE_PREF = "pref"
    }
}
