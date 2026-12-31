package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.engine.publish.PublishCore
import io.github.deserthouse.opticon.engine.publish.PublishLog
import io.github.deserthouse.opticon.engine.publish.PublishStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 真正的管线锁和磁盘日志，交付位与配置可分别注入失败。 */
class EditorSaveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val on = AppIconConfig("app", enabled = true)
    private val off = on.copy(enabled = false)
    private val oldBytes = byteArrayOf(4, 2)
    private var delivery: ByteArray? = oldBytes
    private var config = on
    private val ops by lazy { tmp.newFolder("ops") }
    private val baked by lazy { tmp.newFolder("baked") }
    private val png get() = File(baked, "app.png")
    private val pending get() = ops.listFiles().orEmpty().count { it.extension == "json" }
    private var refuseRemove = false
    private var refuseRollback = false
    private val events = mutableListOf<String>()
    private val core by lazy {
        PublishCore(object : PublishStore {
            override fun readDelivered(pkg: String) = delivery
            override fun deliver(pkg: String, bytes: ByteArray): Boolean {
                events += "deliver"
                if (refuseRollback) return false
                delivery = bytes
                return true
            }
            override fun remove(pkg: String): Boolean {
                assertEquals(1, pending)
                events += "remove"
                if (refuseRemove) return false
                delivery = null
                return true
            }
        }, ops, baked, object : PublishLog {
            override fun i(m: String) {}
            override fun e(m: String) {}
        })
    }

    private suspend fun save(next: AppIconConfig, write: (AppIconConfig) -> Boolean = { true }) =
        withTimeout(3000) {
            saveEditorConfig(
                next, core, load = { events += "load"; config },
                commit = {
                    events += "write-${it.enabled}"
                    config = it // 偏好内存可能先变，随后磁盘 commit 失败
                    write(it)
                },
                prepareIcon = {
                    assertTrue(next.enabled)
                    events += "bake"
                    PreparedIcon(core.prepare(next.pkg, byteArrayOf(8), it.toJson(), next.toJson())!!, "test")
                },
                afterCommit = {
                    assertEquals(0, pending)
                    assertEquals(next, config)
                    events += "cleanup"
                }
            )
        }

    @Test fun aBlockedSaveNamesTheUnseparablePackGlyphBeforeGenericGuards() {
        assertEquals(R.string.pack_glyph_unavailable, saveBlockRes(rejectedPackPreview = true, rejected = true))
        assertEquals(R.string.pack_glyph_unavailable, saveBlockRes(rejectedPackPreview = true, rejected = false))
        assertEquals(R.string.save_blocked_guard, saveBlockRes(rejectedPackPreview = false, rejected = true))
        assertEquals(R.string.save_blocked_no_icon, saveBlockRes(rejectedPackPreview = false, rejected = false))
    }

    @Test fun disableReturnsWithoutReenteringMutexAndSubsequentEnableRuns() = runBlocking {
        png.writeBytes(oldBytes)
        assertEquals(SaveResult.SAVED, save(off) {
            assertTrue(png.exists())
            assertNull(delivery)
            assertEquals(1, pending)
            true
        })
        assertEquals(listOf("load", "remove", "write-false", "cleanup"), events)
        assertNull(delivery)
        events.clear()
        assertEquals(SaveResult.SAVED, save(on))
        assertEquals(listOf("load", "bake", "deliver", "write-true", "cleanup"), events)
        assertArrayEquals(byteArrayOf(8), delivery)
    }

    @Test fun failedRemovalDoesNotDisableOrCleanAndRetryWorks() = runBlocking {
        refuseRemove = true
        assertEquals(SaveResult.FAILED, save(off))
        assertEquals(listOf("load", "remove", "write-true"), events)
        assertArrayEquals(oldBytes, delivery)
        assertEquals(on, config)
        assertEquals(0, pending)
        refuseRemove = false
        assertEquals(SaveResult.SAVED, save(off))
    }

    @Test fun failedCommitRestoresBytesAndConfigBeforeClearingIntent() = runBlocking {
        assertEquals(SaveResult.FAILED, save(off) { it.enabled })
        assertEquals(listOf("load", "remove", "write-false", "deliver", "write-true"), events)
        assertEquals(on, config)
        assertArrayEquals(oldBytes, delivery)
        assertArrayEquals(oldBytes, png.readBytes())
        assertEquals(0, pending)
    }

    @Test fun failedRollbackRetainsJournalAndStartupConfirmsRemoval() = runBlocking {
        refuseRollback = true
        assertEquals(SaveResult.RECOVERY_PENDING, save(off) { false })
        assertEquals(1, pending)
        assertFalse("cleanup" in events)
        config = on
        core.recover { config = AppIconConfig.fromJson(it!!)!!; true }
        assertEquals(off, config)
        assertNull(delivery)
        assertEquals(0, pending)
    }

    @Test fun failedReenableRestoresDisabledStateAndReleasesLock() = runBlocking {
        config = off
        delivery = null
        assertEquals(SaveResult.FAILED, save(on) { !it.enabled })
        assertNull(delivery)
        assertEquals(off, config)
        assertEquals(0, pending)
        assertEquals(SaveResult.SAVED, save(on))
    }

    @Test fun anotherSaveWaitsUntilCurrentPipelineFinishes() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val holder = async(start = CoroutineStart.UNDISPATCHED) {
            io.github.deserthouse.opticon.engine.publish.PublishCoordinator.withPipeline("other") {
                gate.await()
            }
        }
        val save = async(start = CoroutineStart.UNDISPATCHED) { save(off) }
        try {
            assertFalse(save.isCompleted)
            assertTrue(events.isEmpty())
        } finally {
            gate.complete(Unit)
        }
        holder.await()
        assertEquals(SaveResult.SAVED, save.await())
    }
}
