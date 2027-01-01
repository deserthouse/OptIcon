package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.ui.session.SyncBoard.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OI26-05（2027-01-01）：同步的进度与结果归发起它的那个源，切换选中项不改归属。 */
class SyncBoardTest {
    private val ok = Line("Done: 928 icons", isError = false)
    private val failed = Line("Network unavailable", isError = true)

    @Test
    fun `while a sync runs the progress belongs to the source that started it`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.progress(a, Line("Downloading 40%", false))

        val onA = board.view("a")
        assertTrue(onA.syncing)
        assertNull(onA.inProgressName)
        assertEquals(Line("Downloading 40%", false), onA.line)

        val onB = board.view("b")
        assertTrue(onB.syncing)
        assertEquals("Source A", onB.inProgressName)
        assertEquals(Line("Downloading 40%", false), onB.line)
        assertNull(onB.otherResult)
        assertFalse(onB.notSynced)
    }

    @Test
    fun `a finished result shows on its own source and is attributed elsewhere`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.finish(a, ok)

        val onA = board.view("a")
        assertFalse(onA.syncing)
        assertEquals(ok, onA.line)
        assertNull(onA.otherResult)
        assertFalse(onA.notSynced)

        val onB = board.view("b")
        assertFalse(onB.syncing)
        assertNull(onB.line)
        assertEquals(SyncBoard.Result("Source A", ok), onB.otherResult)
        assertTrue(onB.notSynced)
    }

    @Test
    fun `two sources keep their own results`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.finish(a, ok)
        val b = board.begin("b", "Source B", "Preparing…")!!
        board.finish(b, failed)

        assertEquals(ok, board.view("a").line)
        assertNull(board.view("a").otherResult)
        assertEquals(failed, board.view("b").line)
        assertNull(board.view("b").otherResult)
        assertFalse(board.view("b").notSynced)
    }

    @Test
    fun `a source renamed or removed during the sync is still shown by its start-time name`() {
        val board = SyncBoard()
        val a = board.begin("a", "Old name", "Preparing…")!!
        board.finish(a, ok)
        assertEquals("Old name", board.view("b").otherResult?.sourceName)
    }

    @Test
    fun `a second tap during a sync does not start another job`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        assertNull(board.begin("a", "Source A", "Preparing…"))
        assertNull(board.begin("b", "Source B", "Preparing…"))
        assertTrue(board.view("b").syncing)
    }

    @Test
    fun `callbacks from an earlier job cannot touch the next one`() {
        val board = SyncBoard()
        val first = board.begin("a", "Source A", "Preparing…")!!
        board.finish(first, ok)
        val second = board.begin("a", "Source A", "Preparing…")!!

        board.progress(first, Line("late progress", false))
        board.finish(first, failed)

        assertTrue(board.view("a").syncing)
        assertEquals(Line("Preparing…", false), board.view("a").line)
        board.finish(second, ok)
        assertEquals(ok, board.view("a").line)
    }

    @Test
    fun `finishing without a summary keeps the last progress line as the result`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.progress(a, Line("Index synced", false))
        board.finish(a, null)
        assertFalse(board.view("a").syncing)
        assertEquals(Line("Index synced", false), board.view("a").line)
    }

    @Test
    fun `finishing with nothing to keep clears the job and records no result`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.progress(a, Line("Index synced", false))
        board.finish(a, null)
        // 第二次：没有进度也没有总结——不留结果，也不留「同步中」，更不把它算成「最近同步过的源」
        val b = board.begin("b", "Source B", "Preparing…")!!
        board.finish(b, null)
        assertFalse(board.view("b").syncing)
        assertNull(board.view("b").line)
        assertNull(board.state.value.results["b"])
        assertEquals("a", board.state.value.latestSyncSourceId)
        // 别的源看到的仍是 A 那一次——唯一有结论的那一次
        assertEquals(SyncBoard.Result("Source A", Line("Index synced", false)), board.view("c").otherResult)
    }

    @Test
    fun `a run where the only job kept nothing claims no sync at all`() {
        val board = SyncBoard()
        val b = board.begin("b", "Source B", "Preparing…")!!
        board.finish(b, null)
        assertFalse(board.view("b").syncing)
        assertNull(board.view("b").line)
        assertNull(board.view("b").otherResult)
        assertFalse(board.view("b").notSynced)
    }

    @Test
    fun `a refusal before any sync is filed under the selected source and shown nowhere else`() {
        val board = SyncBoard()
        board.note("b", "Source B", failed)
        assertEquals(failed, board.view("b").line)
        // 别的源下面不出现——拒绝不是一次同步，不能写成「上次同步的是 B」
        assertNull(board.view("a").line)
        assertNull(board.view("a").otherResult)
        assertFalse(board.view("a").notSynced)
    }

    @Test
    fun `a refusal does not hide the last real sync of another source`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.finish(a, ok)
        board.note("c", "Source C", failed)
        assertEquals(SyncBoard.Result("Source A", ok), board.view("b").otherResult)
        assertEquals(failed, board.view("c").line)
    }

    @Test
    fun `a new refusal replaces the old one for the same source`() {
        val board = SyncBoard()
        board.note("b", "Source B", failed)
        board.note("b", "Source B", Line("No source selected", false))
        assertEquals(Line("No source selected", false), board.view("b").line)
    }

    @Test
    fun `nothing is claimed before the first sync of this run`() {
        val board = SyncBoard()
        val fresh = board.view("a")
        assertFalse(fresh.syncing)
        assertNull(fresh.line)
        assertNull(fresh.otherResult)
        assertFalse(fresh.notSynced)
    }

    @Test
    fun `the last synced result is what another source sees, whichever finished later`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.finish(a, ok)
        val b = board.begin("b", "Source B", "Preparing…")!!
        board.finish(b, failed)
        val seen = board.view("c").otherResult
        assertNotNull(seen)
        assertEquals("Source B", seen!!.sourceName)
        assertEquals(failed, seen.line)
    }

    @Test
    fun `a job abandoned before any outcome is filed as a note, not as a sync`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.abandon(a, Line("That sync was not started", isError = false))
        assertFalse(board.view("a").syncing)
        assertEquals(Line("That sync was not started", false), board.view("a").line)
        // 不算一次同步：别的源下面不出现「上次同步的是 A」，也不说它们「还没同步过」
        assertNull(board.view("b").otherResult)
        assertFalse(board.view("b").notSynced)
    }

    @Test
    fun `abandoning a job that already settled does not touch its result`() {
        val board = SyncBoard()
        val a = board.begin("a", "Source A", "Preparing…")!!
        board.finish(a, ok)
        board.abandon(a, Line("That sync was not started", false))
        assertEquals(ok, board.view("a").line)
    }
}
