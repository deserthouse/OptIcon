package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.domain.SourceFormat
import io.github.deserthouse.opticon.engine.SubscriptionManager

/**
 * 规则库一次同步结束之后怎么结算（批 4，2027-01-01，从设置页 ViewModel 的回调里抽出来，纯函数、有测试）：
 * 走哪一支、要不要刷新订阅列表、状态行是否用错误色、那一句是不是由收尾给出。
 */
internal object AniaSettlement {
    enum class Kind { BUSY, FORMAT_CHANGED, FORMAT_REPAIRED, FAILED, DONE }

    data class Decision(val kind: Kind) {
        /** 只有真失败用错误色 */
        val isError: Boolean get() = kind == Kind.FAILED

        /** 源登记的格式变了（改掉或修好）：列表里的格式要跟着刷新——不刷新的话，同一页上点「编辑订阅源」
         *  还显示旧格式，顺手保存就把它写回去了（批 W1，对抗自查 F-6） */
        val refreshSources: Boolean get() = kind == Kind.FORMAT_CHANGED || kind == Kind.FORMAT_REPAIRED

        /** 状态行由收尾（镜像、撤销清理、版本戳）给出；其余各支直接用结果里的说明 */
        val fromFollowUp: Boolean get() = kind == Kind.FORMAT_CHANGED || kind == Kind.DONE
    }

    fun decide(r: SubscriptionManager.SyncResult, routedBefore: SourceFormat): Decision = Decision(when {
        // 已有同步在进行（进程级互斥拒绝）：不是失败
        r.busy -> Kind.BUSY
        // 同步中途按内容改了登记的格式（旧版 JSON → ANIP 资源包）并把同步做完了：收尾按实际走的格式
        r.success && r.usedFormat != null && r.usedFormat != routedBefore -> Kind.FORMAT_CHANGED
        // 源的实际格式与登记不符，已经改好、这一次没有同步：提示去另一个列表里同步
        r.formatRepaired != null -> Kind.FORMAT_REPAIRED
        !r.success -> Kind.FAILED
        else -> Kind.DONE
    })

    /** 不走收尾的那几支的状态行：结果里的说明，没有就用 [fallback]。 */
    fun line(d: Decision, r: SubscriptionManager.SyncResult, fallback: String): SyncBoard.Line =
        SyncBoard.Line(r.errorMessage ?: fallback, isError = d.isError)
}

/**
 * 把规则库同步的结局落到看板上（在同步线程上调；[settle] 自己不兜异常，由调用方的 runCatching 兜，
 * 兜到之后用 [settleCrashed] 结算）。收尾与「刷新订阅列表」由调用方注入——这一段是「调用纯函数的那一段」，
 * 单独成类才测得到（项目 2026-11-28 立的规矩）。
 */
internal class AniaSyncSettler(
    private val board: SyncBoard,
    private val refreshSources: () -> Unit,
    private val followUp: (SubscriptionManager.SyncResult) -> SyncBoard.Line,
) {
    /** [failed] 是引擎没给说明时的兜底句。 */
    fun settle(target: SyncBoard.Target, r: SubscriptionManager.SyncResult, routedBefore: SourceFormat, failed: String) {
        val decision = AniaSettlement.decide(r, routedBefore)
        if (decision.refreshSources) refreshSources()
        board.finish(target, if (decision.fromFollowUp) followUp(r) else AniaSettlement.line(decision, r, failed))
    }

    /** 回调体出了异常：按失败结算，看板上不留「同步中」。正常结算已经落到看板上时这里对不上号、不生效。 */
    fun settleCrashed(target: SyncBoard.Target, failed: String) =
        board.finish(target, SyncBoard.Line(failed, isError = true))
}
