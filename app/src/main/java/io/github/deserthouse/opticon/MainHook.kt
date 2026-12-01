package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.hook.NotificationHook
import io.github.deserthouse.opticon.util.TraceLogger
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * MainHook — LSPosed module entry point (libxposed API 102)
 *
 * Hooks into com.android.systemui to intercept notification icon rendering.
 * Does NOT hook system_server or other processes.
 *
 * Master switch: NotificationHook reads filesDir/master_switch file
 * (world-readable, written by UI process). No XSharedPreferences needed.
 */
class MainHook : XposedModule() {

    companion object {
        private const val TAG = "OptIcon/MainHook"
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return

        TraceLogger.i(TAG, "SystemUI package loaded — installing OptIcon hooks")

        try {
            NotificationHook.install(this, param.defaultClassLoader)
            TraceLogger.i(TAG, "Notification hooks installed successfully")
            // 「hook 已装入」的旗标只由 NotificationHook 的心跳上报（用 SystemUI 真身的
            // Application 上下文）；这里原先另起线程经 ActivityThread.getSystemUiContext()
            // 再写一遍，两条路重复，已删（批 W U21）。
        } catch (e: Throwable) {
            TraceLogger.e(TAG, "Failed to install notification hooks", e)
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        TraceLogger.d(TAG, "SystemServer starting — OptIcon only hooks SystemUI, skipping")
    }

    /** Disable hot reload to prevent hook stacking */
    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        TraceLogger.i(TAG, "Hot reload requested — denying to prevent hook stacking")
        return false
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        TraceLogger.i(TAG, "Hot reload completed")
    }
}
