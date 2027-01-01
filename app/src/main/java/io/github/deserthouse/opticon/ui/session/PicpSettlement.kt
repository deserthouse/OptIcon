package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.engine.PicpEngine

/**
 * 把图标库同步的结局落到看板上（批 4，2027-01-01）。预取、「已同步」标记、总结那一句由调用方注入——
 * 这一段是「调用纯函数的那一段」，单独成类才测得到（项目 2026-11-28 立的规矩）。
 * [settle] 自己不兜异常，由调用方的 runCatching 兜，兜到之后用 [settleCrashed] 结算。
 */
internal class PicpSyncSettler(
    private val board: SyncBoard,
    /** 索引同步成功之后为已安装的应用预取图标；结束时回调下载到的数量 */
    private val prefetch: (onDone: (Int) -> Unit) -> Unit,
    /** 索引同步成功：调用方据此作废构造期的慢读数（A3，R2-03 同源） */
    private val onIndexSynced: () -> Unit,
    /** 总结那一句（「已同步 N 枚，预取 M 枚」） */
    private val summary: (indexed: Int, downloaded: Int) -> String,
) {
    fun settle(target: SyncBoard.Target, end: PicpEngine.SyncEnd, failed: String) {
        when (end) {
            is PicpEngine.SyncEnd.Success -> {
                onIndexSynced()
                prefetch { downloaded ->
                    board.finish(target, SyncBoard.Line(summary(end.count, downloaded), isError = false))
                }
            }
            is PicpEngine.SyncEnd.Failed -> board.finish(target, SyncBoard.Line(end.message, isError = true))
            // 取消 / 已有同步在进行：不是失败，不以错误色显示（X-18）
            is PicpEngine.SyncEnd.Cancelled -> board.finish(target, SyncBoard.Line(end.message, isError = false))
            is PicpEngine.SyncEnd.Busy -> board.finish(target, SyncBoard.Line(end.message, isError = false))
        }
    }

    /**
     * 回调体出了异常。同步其实已经成功、只是预取没接上时不把它说成失败：最后一条进度留作结果。
     * 正常结算已经落到看板上时这里对不上号、不生效。
     */
    fun settleCrashed(target: SyncBoard.Target, end: PicpEngine.SyncEnd, failed: String) {
        if (end is PicpEngine.SyncEnd.Success) board.finish(target, null)
        else board.finish(target, SyncBoard.Line(failed, isError = true))
    }

    /** 引擎自己抛了异常、没有给出任何结局：按失败结算，看板上不留「同步中」。 */
    fun settleCrashedBeforeResult(target: SyncBoard.Target, failed: String) =
        board.finish(target, SyncBoard.Line(failed, isError = true))
}
