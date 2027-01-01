package io.github.deserthouse.opticon.ui.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 一个订阅库的同步看板（OI26-05，2027-01-01）：进度与结果归「发起这次同步的源」，不归「此刻选中的源」。
 * 此前整组共用一条状态字符串，切换只改选中项——A 同步得慢、这时切到 B，A 的进度和最终结果就显示在 B 的区块里。
 *
 * - 进行中的那一次在发起时定格成 [Target]（源 id、发起时的名称、序号）。回调带着它回来，与当前进行中的那一次
 *   对不上就丢弃：页面重建、离开再进之后晚到的旧回调，改不了新一轮的状态。源被改名或删掉时，界面上仍是发起时的名称。
 * - 结果按源各记一条，只在本次运行内有效。进程重启后不记得谁同步过——界面也就不说「还没同步过」。
 * - 同步开始之前的拒绝（没选格式、没有源）说的是当前选中的源，用 [note] 记到它自己名下，只在选中它时显示。
 * - 发起之后没跑出结局就被放下的那一次（页面没了、作用域取消）用 [abandon]：不留「同步中」，也不算一次同步，口径同上。
 *
 * 看板是进程内的一份（[SourceSyncBoards]），设置页的 ViewModel 重建之后新的一份接着读它。
 * 回调在引擎的后台线程上执行，写操作都加锁；[view] 只读一次快照。
 */
internal class SyncBoard {
    data class Target(val sourceId: String, val sourceName: String, val seq: Int)
    data class Line(val text: String, val isError: Boolean)
    data class Result(val sourceName: String, val line: Line)

    data class State(
        val inFlight: Target? = null,
        /** 「正在准备…」那一句（发起时给）；第一条进度到了就不再用它 */
        val preparing: String? = null,
        val progress: Line? = null,
        /** 每个源最近的一条结论：同步结果，或同步开始前的拒绝 */
        val results: Map<String, Result> = emptyMap(),
        /** 最近一次真正同步过的源（[finish] 记；同步前的拒绝不算） */
        val latestSyncSourceId: String? = null
    )

    /**
     * 给界面的一份，按归属规则算好（[view]），界面只管画。
     */
    data class View(
        val syncing: Boolean,
        val inProgressName: String?,
        val line: Line?,
        val otherResult: Result?,
        val notSynced: Boolean
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var seq = 0

    /** 开始一次同步。已有同步在进行时返回 null（调用方当作重复点击，什么都不做）。 */
    @Synchronized
    fun begin(sourceId: String, sourceName: String, preparing: String): Target? {
        if (_state.value.inFlight != null) return null
        val target = Target(sourceId, sourceName, ++seq)
        _state.value = _state.value.copy(inFlight = target, preparing = preparing)
        return target
    }

    @Synchronized
    fun progress(target: Target, line: Line) {
        val s = _state.value
        if (s.inFlight != target) return
        _state.value = s.copy(progress = line, preparing = null)
    }

    /**
     * 这一次同步结束。[line] 为空时把最后一条进度留作结果（图标库：同步与预取都成功了，只是写不出总结那一句）；
     * 连进度都没有过就不留结果——「正在准备…」不是结论。与当前进行中的那一次对不上的回调不采纳。
     */
    @Synchronized
    fun finish(target: Target, line: Line?) {
        val s = _state.value
        if (s.inFlight != target) return
        val kept = line ?: s.progress
        _state.value = s.copy(
            inFlight = null,
            progress = null,
            preparing = null,
            results = if (kept != null) s.results + (target.sourceId to Result(target.sourceName, kept)) else s.results,
            latestSyncSourceId = if (kept != null) target.sourceId else s.latestSyncSourceId
        )
    }

    /**
     * 没有发起同步就给出的结论（没选格式、没有源）：记在当前选中的源自己名下，只在选中它时显示——
     * 它不是一次同步，不能以「上次同步的是某源」的口径出现在别的源下面。
     */
    @Synchronized
    fun note(sourceId: String, sourceName: String, line: Line) {
        val s = _state.value
        _state.value = s.copy(results = s.results + (sourceId to Result(sourceName, line)))
    }

    /**
     * 这一次没跑出结局就被放下（页面没了、作用域取消）：不留「同步中」，也不算一次同步——[line] 记在它自己名下，
     * 与同步前的拒绝同一口径。与当前进行中的那一次对不上就不生效（正常结算已经落到了看板上，不改它）。
     */
    @Synchronized
    fun abandon(target: Target, line: Line) {
        val s = _state.value
        if (s.inFlight != target) return
        _state.value = s.copy(
            inFlight = null,
            progress = null,
            preparing = null,
            results = s.results + (target.sourceId to Result(target.sourceName, line))
        )
    }

    fun view(activeId: String): View = _state.value.view(activeId)
}

/**
 * 把一份看板状态按当前选中的源整理成给界面的那一份（纯函数，界面与测试都用它）：
 * - 同步中：[View.line] 是进行中这一次的进度；它不是为当前选中的源发起时，[View.inProgressName] 写明正在同步哪个源。
 * - 没在同步：[View.line] 是当前选中的源自己的结论（同步结果或同步前的拒绝）；它本次没有、别的源同步过，就给
 *   [View.otherResult]（最近同步过的那个源的结果，带名字），[View.notSynced] 为 true。
 */
internal fun SyncBoard.State.view(activeId: String): SyncBoard.View {
    val job = inFlight
    if (job != null) {
        return SyncBoard.View(
            syncing = true,
            inProgressName = job.sourceName.takeIf { job.sourceId != activeId },
            line = progress ?: preparing?.let { SyncBoard.Line(it, isError = false) },
            otherResult = null,
            notSynced = false
        )
    }
    results[activeId]?.let { own ->
        return SyncBoard.View(false, null, own.line, null, false)
    }
    val other = latestSyncSourceId?.let { results[it] }
    return SyncBoard.View(false, null, null, other, notSynced = other != null)
}

/** 两个库各一块看板，进程内只有这一份。 */
internal object SourceSyncBoards {
    val ania = SyncBoard()
    val picp = SyncBoard()
}
