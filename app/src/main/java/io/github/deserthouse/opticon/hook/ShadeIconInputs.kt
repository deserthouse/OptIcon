package io.github.deserthouse.opticon.hook

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.service.notification.StatusBarNotification

/**
 * [ShadeIconDecision] 的取参层：shouldShowAppIcon 的实参、通知上的声明、包信息，翻译成决策要的输入。
 * 碰 Android 类的部分都在这里，决策与接线（ShadeIconGate / ShadeIconHook）不认识 Android。
 */
internal object ShadeIconInputs {

    /** Notification.EXTRA_PREFER_SMALL_ICON 是隐藏常量，这里用它的值（Android 17 镜像的字节码里就是这串）。 */
    const val EXTRA_PREFER_SMALL_ICON = "android.app.preferSmallIcon"

    /** shouldShowAppIcon 的实参顺序随版本变过：16 QPR2 与 17 的部分构建是 (sbn, ctx)，
     *  17 镜像 CE2A.260420 是 (ctx, sbn)。按类型取，不按下标。 */
    fun sbnOf(args: List<Any?>): StatusBarNotification? =
        args.filterIsInstance<StatusBarNotification>().firstOrNull()

    fun contextOf(args: List<Any?>): Context? =
        args.filterIsInstance<Context>().firstOrNull()

    /** 通知有没有声明「偏好小图标」。读不到通知或 extras 一律当作没有声明。 */
    fun declaredBy(sbn: StatusBarNotification): Boolean = try {
        sbn.notification?.extras?.getBoolean(EXTRA_PREFER_SMALL_ICON) == true
    } catch (_: Throwable) {
        false
    }

    /** 缓存键：同一个包在另一个用户（工作资料）里是另一个 uid、可能是另一份安装。 */
    fun cacheKey(sbn: StatusBarNotification): String =
        "${sbn.uid}:${sbn.packageName}"

    /**
     * 这个包拿不拿得出桌面图标——AOSP belongsToHeadlessSystemApp 取反：
     * 非系统应用有图标；系统应用看有没有桌面入口。
     *
     * [info] 是包上下文里的应用信息。包解析不出来时（已卸载、这个进程看不见），系统的 getPackageContext 不抛异常，
     * 而是把调用方自己的上下文交回来——2026-12-11 在 Android 17 上实测到。包对不上号就是这种情况，答 null = 判不出来，
     * 不顶替系统的回答。系统在这种情况下的结论不保证对：它拿交回来的那个包的应用信息去判，桌面入口查的也是那个包的
     * （这台镜像上是系统界面自己，没有入口，所以也答小图标；别的 ROM 未必）。
     * [launcherEntry] 答 null = 查不到入口。
     */
    fun packageHasAppIcon(info: ApplicationInfo?, packageName: String, launcherEntry: () -> Boolean?): Boolean? {
        if (info == null || info.packageName != packageName) return null
        if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) return true
        return launcherEntry()
    }

    /**
     * AOSP 的取法：通知所属用户的包上下文（StatusBarNotification.getPackageContext，隐藏 API）。
     * 用不了这个方法的构建答「判不出来」，交给系统——16 与 17 的源码里，系统自己的实现也靠它取包上下文。
     */
    fun appIconOf(sbn: StatusBarNotification, context: Context): Boolean? = try {
        val pkgContext = sbn.javaClass.getMethod("getPackageContext", Context::class.java)
            .invoke(sbn, context) as? Context ?: return null
        packageHasAppIcon(pkgContext.applicationInfo, sbn.packageName) {
            hasLauncherEntry(pkgContext.packageManager, sbn.packageName)
        }
    } catch (_: Throwable) {
        null
    }

    private val launchIntentMethod: java.lang.reflect.Method? by lazy {
        try {
            PackageManager::class.java.getMethod(
                "getLaunchIntentForPackage", String::class.java, Boolean::class.javaPrimitiveType
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** 有没有桌面入口；null = 查不了。
     *  AOSP 用的是带 includeDirectBootUnaware = true 的重载：首次解锁前只认得出直接启动感知的入口，
     *  不然锁屏时看到的「没有入口」会被当成定论。没有这个重载的版本退到公开的单参重载，那时首次解锁前查到的
     *  「没有」可能是假的，还会留在闸的缓存里直到系统界面重启——只有系统应用会走到这一步（非系统应用不查入口）。 */
    fun hasLauncherEntry(pm: PackageManager, pkg: String): Boolean? {
        val method = launchIntentMethod
        return try {
            if (method != null) (method.invoke(pm, pkg, true) as? android.content.Intent) != null
            else pm.getLaunchIntentForPackage(pkg) != null
        } catch (_: Throwable) {
            null
        }
    }
}
