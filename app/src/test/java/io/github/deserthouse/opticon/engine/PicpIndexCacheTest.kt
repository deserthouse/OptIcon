package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.FakeFilesContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * 图标库索引每个目录在一个进程里只读一次（对抗自查 F-4，2026-12-01）。
 * 此前拿「包集合非空」当已加载：没同步过、或库里全是 0 字节文件时，每张卡片的查询都重扫目录、还去争同步的锁。
 * 数的是「问上下文要目录」的次数：每次查询要一次（定位），整个进程里扫盘只多一次。
 */
class PicpIndexCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class CountingContext(files: File) : FakeFilesContext(files) {
        val dirReads = AtomicInteger()
        override fun getFilesDir(): File {
            dirReads.incrementAndGet()
            return super.getFilesDir()
        }
    }

    @Test
    fun `an empty library is scanned once per process, not once per lookup`() {
        val ctx = CountingContext(tmp.newFolder("empty-" + System.nanoTime()))
        repeat(4) { assertFalse(PicpEngine.hasIcon("com.a", ctx)) }
        assertEquals(0, PicpEngine.getIndexedCount(ctx))
        assertEquals("4 次查询各要一次目录，扫盘只多这一次", 4 + 1, ctx.dirReads.get())
    }

    @Test
    fun `a library that just appeared is picked up by the next lookup`() {
        // 同步完成之后包集合直接更新，不依赖下一次查询重扫；这里验的是：换了一个目录（另一个上下文）就会重新读盘
        val empty = CountingContext(tmp.newFolder("e-" + System.nanoTime()))
        assertFalse(PicpEngine.hasIcon("com.a", empty))
        val full = CountingContext(tmp.newFolder("f-" + System.nanoTime()))
        // 图标库目录：files/picp（PicpEngine.CACHE_DIR 是私有的常量）
        File(full.filesDir, "picp").resolve(PicpLibrary.ICONS_DIR).apply { mkdirs() }
            .resolve("index.txt").writeText("com.a")
        assertTrue(PicpEngine.hasIcon("com.a", full))
        assertEquals(1, PicpEngine.getIndexedCount(full))
    }
}
