package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.domain.SourceFormat
import io.github.deserthouse.opticon.engine.SubscriptionManager
import io.github.deserthouse.opticon.ui.session.AniaSettlement.Decision
import io.github.deserthouse.opticon.ui.session.AniaSettlement.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批 4（2027-01-01）：规则库同步的结局怎么结算——哪一支用错误色、哪一支要刷新订阅列表、哪一支由收尾给状态行。 */
class AniaSettlementTest {
    private val routed = SourceFormat.ANIP_BUNDLE
    private val fallback = "Sync failed"

    private fun result(
        success: Boolean, busy: Boolean = false, repaired: SourceFormat? = null,
        used: SourceFormat? = null, message: String? = null
    ) = SubscriptionManager.SyncResult(success = success, busy = busy, formatRepaired = repaired, usedFormat = used, errorMessage = message)

    @Test
    fun `refused because another sync is running is not a failure`() {
        val d = AniaSettlement.decide(result(success = false, busy = true, message = "Another sync is running"), routed)
        assertEquals(Kind.BUSY, d.kind)
        assertFalse(d.isError); assertFalse(d.refreshSources); assertFalse(d.fromFollowUp)
        assertEquals(SyncBoard.Line("Another sync is running", isError = false), AniaSettlement.line(d, result(success = false, busy = true, message = "Another sync is running"), fallback))
    }

    @Test
    fun `a sync that changed the registered format on the way refreshes the list and finishes through the follow-up`() {
        val d = AniaSettlement.decide(result(success = true, used = SourceFormat.ANIP_BUNDLE), routedBefore = SourceFormat.LEGACY_JSON)
        assertEquals(Kind.FORMAT_CHANGED, d.kind)
        assertFalse(d.isError); assertTrue(d.refreshSources); assertTrue(d.fromFollowUp)
    }

    @Test
    fun `a format repaired without syncing is neutral and refreshes the list`() {
        val d = AniaSettlement.decide(result(success = false, repaired = SourceFormat.ANIP_BUNDLE, message = "Moved to the other list"), routed)
        assertEquals(Kind.FORMAT_REPAIRED, d.kind)
        assertFalse(d.isError); assertTrue(d.refreshSources); assertFalse(d.fromFollowUp)
    }

    @Test
    fun `a real failure is the only branch in the error colour`() {
        val d = AniaSettlement.decide(result(success = false, message = "Network unavailable"), routed)
        assertEquals(Kind.FAILED, d.kind)
        assertTrue(d.isError); assertFalse(d.refreshSources); assertFalse(d.fromFollowUp)
        assertEquals(SyncBoard.Line("Network unavailable", isError = true), AniaSettlement.line(d, result(success = false, message = "Network unavailable"), fallback))
        // 引擎没给说明时用兜底的那一句
        assertEquals(SyncBoard.Line(fallback, isError = true), AniaSettlement.line(d, result(success = false), fallback))
    }

    @Test
    fun `a plain success in the same format goes straight to the follow-up`() {
        val d = AniaSettlement.decide(result(success = true, used = SourceFormat.ANIP_BUNDLE), routed)
        assertEquals(Kind.DONE, d.kind)
        assertFalse(d.isError); assertFalse(d.refreshSources); assertTrue(d.fromFollowUp)
    }

    @Test
    fun `the refusal branch keeps a neutral line even without a message`() {
        val d = Decision(Kind.BUSY)
        assertEquals(SyncBoard.Line(fallback, isError = false), AniaSettlement.line(d, result(success = false, busy = true), fallback))
    }
}
