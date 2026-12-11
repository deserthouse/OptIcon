package io.github.deserthouse.opticon.hook

/**
 * [ShadeIconHook.State] 在 hook 进程里的实现：四个回答接到 [NotificationHook] 的运行时状态上。
 *
 * 这一层接错（比如「就绪」接到总开关上）时，决策、闸、回调的测试全绿，只有设备上才看得出来——
 * 所以单独成类，用假宿主逐项断言（ShadeIconStateTest）。宿主实现接口的那一边由编译器按成员名对上，
 * 构造时只传宿主本身，没有可以填错顺序的参数。
 */
internal class ShadeIconState(private val host: Host) : ShadeIconHook.State {

    interface Host {
        val initialized: Boolean
        val masterEnabled: Boolean
        val shadeIconMode: String
        fun maybeRefreshShadeMode()
    }

    override fun ready() = host.initialized
    override fun masterEnabled() = host.masterEnabled
    override fun mode() = host.shadeIconMode
    override fun refresh() = host.maybeRefreshShadeMode()
}
