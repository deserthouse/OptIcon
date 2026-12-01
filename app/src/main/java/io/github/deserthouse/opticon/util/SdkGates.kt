package io.github.deserthouse.opticon.util

/**
 * 按 Android 版本决定设置页里哪些项才显示（批 W U28）。
 *
 * 「通知栏图标」这一行对应的 hook 只在 Android 17 上存在
 * （NotificationIconStyleProviderImpl.shouldShowAppIcon，见 NotificationHook.hookShadeAppIcon），
 * 17 以下装不上、改了也不生效——设置页上不再渲染这一行，偏好照旧保留。
 */
object SdkGates {
    const val SHADE_ICON_ROW_MIN_SDK = 37

    fun showShadeIconRow(sdkInt: Int): Boolean = sdkInt >= SHADE_ICON_ROW_MIN_SDK
}
