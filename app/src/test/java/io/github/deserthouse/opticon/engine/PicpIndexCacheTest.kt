package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.FakeFilesContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 图标库索引每个目录在一个进程里只读一次（对抗自查 F-4，2026-12-01）。
 * 此前拿「包集合非空」当已加载：没同步过、或库里全是 0 字节文件时，每张卡片的查询都重扫目录、还去争同步的锁。
 * 「有没有读盘」看的是副作用：空闲时的读路径会顺手清掉遗留的归档文件（picp_repo.zip）——
 * 再放一个回去，下一次查询要是又读了盘，它就又没了。（数「问上下文要目录」的次数不行：定位目录每次查询都要问。）
 */
class PicpIndexCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `an empty library is scanned once per process, not once per lookup`() {
        val ctx = FakeFilesContext(tmp.newFolder("empty-" + System.nanoTime()))
        val archive = File(File(ctx.filesDir, "picp"), PicpLibrary.ARCHIVE)
        assertFalse(PicpEngine.hasIcon("com.a", ctx))     // 第一次查询：读盘，顺手清掉遗留的归档
        assertFalse("第一次读盘清掉了归档", archive.exists())
        archive.parentFile.mkdirs()
        archive.writeText("leftover")
        assertFalse(PicpEngine.hasIcon("com.b", ctx))     // 再查：库是空的，也不该再读盘
        assertEquals(0, PicpEngine.getIndexedCount(ctx))
        assertTrue("第二次、第三次查询没有再读盘：归档还在", archive.exists())
    }

    @Test
    fun `a library in another directory is read on the first lookup there`() {
        val empty = FakeFilesContext(tmp.newFolder("e-" + System.nanoTime()))
        assertFalse(PicpEngine.hasIcon("com.a", empty))
        val full = FakeFilesContext(tmp.newFolder("f-" + System.nanoTime()))
        File(File(full.filesDir, "picp"), PicpLibrary.ICONS_DIR).apply { mkdirs() }
            .resolve("index.txt").writeText("com.a")
        assertTrue(PicpEngine.hasIcon("com.a", full))
        assertEquals(1, PicpEngine.getIndexedCount(full))
    }
}
