package io.github.deserthouse.opticon.hook

import android.content.Context
import android.service.notification.StatusBarNotification
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * shouldShowAppIcon 被「调系统原方法」前后那一段接线：从实参里取通知与上下文，把闸要的几个取值函数接上。
 * 状态（初始化与否、总开关、模式、刷新）经 [State] 注入，调系统原方法是个函数——都不碰 libxposed，单测进得去。
 * 决策在 [ShadeIconDecision]，分派与缓存在 [ShadeIconGate]，取参在 [ShadeIconInputs]。
 */
internal class ShadeIconHook(
    private val gate: ShadeIconGate,
    private val state: State,
    private val warn: (String) -> Unit = {},
    /** 这条通知有没有声明「偏好小图标」。读的是通知上的 extras，android.jar 的桩上读不出来，单测里换成假的。 */
    private val declaredBy: (StatusBarNotification) -> Boolean = ShadeIconInputs::declaredBy,
    /** 这个包拿不拿得出桌面图标（null = 判不出来）。 */
    private val appIconOf: (StatusBarNotification, Context) -> Boolean? = ShadeIconInputs::appIconOf,
) {
    interface State {
        fun ready(): Boolean
        fun masterEnabled(): Boolean
        fun mode(): String
        fun refresh()
    }

    /**
     * @param args 系统原方法的实参
     * @param proceed 调系统原方法
     * @throws Throwable 系统原方法自己抛出来的异常原样交还——没有模块时系统遇到的就是它；不多调一次，也不吞
     */
    fun intercept(args: List<Any?>, proceed: () -> Any?): Boolean {
        val sbn = ShadeIconInputs.sbnOf(args)
        val context = ShadeIconInputs.contextOf(args)
        var asked = false
        try {
            return gate.intercept(
                ready = state.ready(),
                masterEnabled = state.masterEnabled(),
                // 取值函数，不传字段值：模式在闸里刷新之后才读，切换模式后的第一条通知才按新模式画
                mode = state::mode,
                // 前一段只在「应用图标」模式下才会被问；声明了偏好小图标，后两段才会被问
                declaresSmallIcon = { sbn?.let(declaredBy) ?: false },
                cacheKey = { sbn?.let(ShadeIconInputs::cacheKey).orEmpty() },
                appIcon = {
                    val n = sbn
                    if (n == null || context == null) null else appIconOf(n, context)
                },
                refresh = state::refresh,
                system = {
                    asked = true
                    proceed() as Boolean
                },
            )
        } catch (e: Throwable) {
            if (asked) throw e
            warn("shouldShowAppIcon hook: ${e.message}")
            return proceed() as? Boolean ?: false
        }
    }

    companion object {
        /** 在图标样式的提供者上找要接管的方法：名字对、返回布尔值、参数正好是一个 Context 和一个通知（顺序随版本变过）。
         *  用 methods 而不是 declaredMethods：Android 17 有的构建把它声明在基类上（17.0.0_r1 的源码就是这样，
         *  实现类只重写 packageHasAppIcon）。抽象的声明没有方法体，接管不了，滤掉。 */
        fun targets(provider: Class<*>): List<Method> = provider.methods.filter {
            it.name == "shouldShowAppIcon" && it.returnType == java.lang.Boolean.TYPE &&
                !Modifier.isAbstract(it.modifiers) &&
                it.parameterTypes.toList().toSet() == setOf(Context::class.java, StatusBarNotification::class.java)
        }
    }
}
