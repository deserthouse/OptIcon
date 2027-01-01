package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.domain.SourceFormat
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.SubscriptionManager
import io.github.deserthouse.opticon.ui.session.SyncBoard.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批 4（2027-01-01）：同步的结局怎么落到看板上——这一段是「调用纯函数的那一段」（规则库与图标库各一个）。 */
class SyncSettlersTest {
    private val fallback = "Sync failed"
    private val routed = SourceFormat.ANIP_BUNDLE

    private fun result(success: Boolean, busy: Boolean = false, repaired: SourceFormat? = null,
                       used: SourceFormat? = null, message: String? = null) =
        SubscriptionManager.SyncResult(success = success, busy = busy, formatRepaired = repaired, usedFormat = used, errorMessage = message)

    // ── 规则库 ──

    @Test
    fun `rules - a plain success takes the follow-up line and does not refresh the list`() {
        val board = SyncBoard(); val calls = mutableListOf<String>()
        val settler = AniaSyncSettler(board, refreshSources = { calls += "refresh" }, followUp = { r ->
            calls += "followUp:${r.usedFormat}"
            Line("Rules up to date", isError = false)
        })
        val t = board.begin("a", "A", "Preparing…")!!
        settler.settle(t, result(success = true, used = routed), routed, fallback)
        assertEquals(listOf("followUp:ANIP_BUNDLE"), calls)
        assertFalse(board.view("a").syncing)
        assertEquals(Line("Rules up to date", false), board.view("a").line)
    }

    @Test
    fun `rules - a format changed on the way refreshes the list first, then follows up`() {
        val board = SyncBoard(); val calls = mutableListOf<String>()
        val settler = AniaSyncSettler(board, refreshSources = { calls += "refresh" }, followUp = { calls += "followUp"; Line("Done", false) })
        val t = board.begin("a", "A", "Preparing…")!!
        settler.settle(t, result(success = true, used = SourceFormat.ANIP_BUNDLE), routedBefore = SourceFormat.LEGACY_JSON, fallback)
        assertEquals(listOf("refresh", "followUp"), calls)
        assertEquals(Line("Done", false), board.view("a").line)
    }

    @Test
    fun `rules - a repaired format refreshes the list and shows the engine's neutral message without the follow-up`() {
        val board = SyncBoard(); var followed = 0
        val settler = AniaSyncSettler(board, refreshSources = { }, followUp = { followed++; Line("x", false) })
        val t = board.begin("a", "A", "Preparing…")!!
        settler.settle(t, result(success = false, repaired = routed, message = "Moved to the other list"), routed, fallback)
        assertEquals(0, followed)
        assertEquals(Line("Moved to the other list", false), board.view("a").line)
    }

    @Test
    fun `rules - busy is neutral, failure is an error, neither touches the follow-up`() {
        val board = SyncBoard(); var followed = 0
        val settler = AniaSyncSettler(board, refreshSources = { }, followUp = { followed++; Line("x", false) })
        val busy = board.begin("a", "A", "Preparing…")!!
        settler.settle(busy, result(success = false, busy = true, message = "Another sync is running"), routed, fallback)
        assertEquals(Line("Another sync is running", false), board.view("a").line)
        val failed = board.begin("a", "A", "Preparing…")!!
        settler.settle(failed, result(success = false), routed, fallback)
        assertEquals(Line(fallback, true), board.view("a").line)
        assertEquals(0, followed)
    }

    @Test
    fun `rules - a crashing follow-up leaves the job open until the caller settles the crash`() {
        val board = SyncBoard()
        val settler = AniaSyncSettler(board, refreshSources = { }, followUp = { throw IllegalStateException("disk full") })
        val t = board.begin("a", "A", "Preparing…")!!
        var thrown: Throwable? = null
        try { settler.settle(t, result(success = true, used = routed), routed, fallback) } catch (e: Throwable) { thrown = e }
        assertTrue(thrown is IllegalStateException)
        // 结算没落到看板上：调用方（ViewModel 的 runCatching）兜到之后用 settleCrashed 收尾
        assertTrue(board.view("a").syncing)
        settler.settleCrashed(t, fallback)
        assertEquals(Line(fallback, true), board.view("a").line)
    }

    @Test
    fun `rules - a crash settlement after a normal one does not overwrite it`() {
        val board = SyncBoard()
        val settler = AniaSyncSettler(board, refreshSources = { }, followUp = { Line("Done", false) })
        val t = board.begin("a", "A", "Preparing…")!!
        settler.settle(t, result(success = true, used = routed), routed, fallback)
        settler.settleCrashed(t, fallback)
        assertEquals(Line("Done", false), board.view("a").line)
    }

    // ── 图标库 ──

    @Test
    fun `picp - success marks the index synced, prefetches, and finishes only when prefetch reports back`() {
        val board = SyncBoard(); var marked = 0; var prefetchCalls = 0; var done: ((Int) -> Unit)? = null
        val settler = PicpSyncSettler(board, prefetch = { onDone -> prefetchCalls++; done = onDone }, onIndexSynced = { marked++ },
            summary = { indexed, downloaded -> "Synced $indexed, prefetched $downloaded" })
        val t = board.begin("p", "P", "Preparing…")!!
        settler.settle(t, PicpEngine.SyncEnd.Success(count = 3), fallback)
        assertEquals(1, marked); assertEquals(1, prefetchCalls)
        assertTrue("预取还没回来：仍是同步中", board.view("p").syncing)
        done!!(2)
        assertFalse(board.view("p").syncing)
        assertEquals(Line("Synced 3, prefetched 2", false), board.view("p").line)
    }

    @Test
    fun `picp - failure is an error and never prefetches, cancelled and busy are neutral`() {
        // 三种结局各自的说明（基类 SyncEnd 上没有 message，说明随条目一起给）
        val cases = listOf(
            Triple(PicpEngine.SyncEnd.Failed("Network unavailable"), "Network unavailable", true),
            Triple(PicpEngine.SyncEnd.Cancelled("Sync cancelled"), "Sync cancelled", false),
            Triple(PicpEngine.SyncEnd.Busy("Another sync is running"), "Another sync is running", false)
        )
        for ((end, message, isError) in cases) {
            val board = SyncBoard(); var prefetchCalls = 0
            val settler = PicpSyncSettler(board, prefetch = { prefetchCalls++ }, onIndexSynced = { }, summary = { _, _ -> "x" })
            val t = board.begin("p", "P", "Preparing…")!!
            settler.settle(t, end, fallback)
            assertEquals(Line(message, isError), board.view("p").line)
            assertEquals(0, prefetchCalls)
        }
    }

    @Test
    fun `picp - a crash after a successful sync keeps the last progress instead of calling it a failure`() {
        val board = SyncBoard()
        val settler = PicpSyncSettler(board, prefetch = { throw IllegalStateException("pm unavailable") }, onIndexSynced = { }, summary = { _, _ -> "x" })
        val t = board.begin("p", "P", "Preparing…")!!
        board.progress(t, Line("Index synced", false))
        val end = PicpEngine.SyncEnd.Success(count = 3)
        var thrown: Throwable? = null
        try { settler.settle(t, end, fallback) } catch (e: Throwable) { thrown = e }
        assertTrue(thrown is IllegalStateException)
        settler.settleCrashed(t, end, fallback)
        assertEquals(Line("Index synced", false), board.view("p").line)
    }

    @Test
    fun `picp - a crash on any other outcome is a failure, and a crash before any outcome settles as failed`() {
        val board = SyncBoard()
        val settler = PicpSyncSettler(board, prefetch = { }, onIndexSynced = { }, summary = { _, _ -> "x" })
        val t = board.begin("p", "P", "Preparing…")!!
        settler.settleCrashed(t, PicpEngine.SyncEnd.Failed("x"), fallback)
        assertEquals(Line(fallback, true), board.view("p").line)
        val t2 = board.begin("p", "P", "Preparing…")!!
        settler.settleCrashedBeforeResult(t2, fallback)
        assertEquals(Line(fallback, true), board.view("p").line)
        // 结算过了之后再收尾一次：不改
        settler.settleCrashedBeforeResult(t2, "other")
        assertEquals(Line(fallback, true), board.view("p").line)
    }
}
