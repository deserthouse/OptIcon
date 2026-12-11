package io.github.deserthouse.opticon.hook

import java.util.concurrent.ConcurrentHashMap

/**
 * shouldShowAppIcon 的 hook 体：模式 + 这条通知 → 显示哪种图标。不碰 Android 类，单测进得去；
 * 决策在 [ShadeIconDecision]，取参在 [ShadeIconInputs]，装 hook 在 NotificationHook。
 */
internal class ShadeIconGate(
    /** 留痕（顶替系统判定的那条路，每次判定记一条）。 */
    private val note: (String) -> Unit = {},
) {
    /** 「这个包拿不拿得出桌面图标」按包记一份：只有声明了偏好小图标的通知会走到，
     *  而每次通知行 inflate 都会问一遍。满了整体清空——走到这里的包本来就少。
     *  不随包变化作废：只有系统应用的桌面入口会因应用更新而增减，这种通知又得声明偏好小图标才查得到这里，
     *  重启系统界面（或装满清空）之前沿用的是旧答案；系统那一侧的缓存会随包事件清掉（2026-12-11 盲审指出，评估后不改）。 */
    private val appIconPackages = ConcurrentHashMap<String, Boolean>()

    /**
     * @param ready 初始化完成没有；没完成一律照系统的判定走
     * @param mode 下拉通知栏图标模式，在 [refresh] 之后才取——模式文件刚变过时，这一条通知就得按新模式画
     * @param declaresSmallIcon 这条通知有没有声明「偏好小图标」，只在「应用图标」模式下会被问
     * @param appIcon 声明了偏好时用：这个包拿不拿得出桌面图标（null = 判不出来），不经缓存；
     *                [cacheKey] 相同的后续调用直接用记下的答案
     * @param system 调用系统原方法
     * @return true = 应用图标，false = 通知自带的小图标
     */
    fun intercept(
        ready: Boolean,
        masterEnabled: Boolean,
        mode: () -> String,
        declaresSmallIcon: () -> Boolean,
        cacheKey: () -> String,
        appIcon: () -> Boolean?,
        refresh: () -> Unit,
        system: () -> Boolean,
    ): Boolean {
        if (!ready) return system()
        refresh()
        return ShadeIconDecision(
            prefersSmallIcon = declaresSmallIcon,
            packageHasAppIcon = { cachedAppIcon(cacheKey(), appIcon) },
        ).decide(if (masterEnabled) mode() else ShadeIconDecision.MODE_PREF, system)
    }

    /** null = 判不出来；判不出来就不顶替系统的回答，也不记、不留痕（每次布局都会再查一遍，留痕会刷屏）。 */
    private fun cachedAppIcon(key: String, lookup: () -> Boolean?): Boolean? {
        appIconPackages[key]?.let { return it }
        val has = try {
            lookup()
        } catch (_: Throwable) {
            null
        }
        if (has != null) {
            if (appIconPackages.size >= APP_ICON_CACHE_LIMIT) appIconPackages.clear()
            appIconPackages[key] = has
            note("shade icon: $key declares preferSmallIcon — app icon available: $has")
        }
        return has
    }

    companion object {
        private const val APP_ICON_CACHE_LIMIT = 64
    }
}
