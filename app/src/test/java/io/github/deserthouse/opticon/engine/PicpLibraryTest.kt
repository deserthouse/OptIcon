package io.github.deserthouse.opticon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * PicpLibrary 读路径单测（修复批 F4 / X-06 / X-08）。
 *
 * 验收：在切换的每一步之间被杀后冷启，索引集合恒等于目录里的图标集合，
 * 且至少有完整的一版可用（旧版或新版）。中间态按原语的步骤逐个构造。
 */
class PicpLibraryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var cache: File
    private val icons get() = File(cache, PicpLibrary.ICONS_DIR)
    private val staging get() = FileSnapshotSwitch.stagingOf(cache, PicpLibrary.ICONS_DIR)
    private val prev get() = FileSnapshotSwitch.prevOf(cache, PicpLibrary.ICONS_DIR)

    @Before
    fun setUp() {
        cache = tmp.newFolder("picp")
    }

    private fun write(dir: File, files: Map<String, String>) {
        dir.mkdirs()
        files.forEach { (name, content) -> File(dir, name).writeText(content) }
    }

    private fun pngNames(dir: File) =
        dir.list()!!.filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }.toSet()

    // ━━ 切换的每一步之间被杀，然后冷启 ━━

    @Test
    fun `cold start after a kill between any two switch steps yields one complete version`() {
        val old = mapOf("a.png" to "old-a", "b.png" to "old-b", "index.txt" to "a\nb")
        val new = mapOf("a.png" to "new-a", "c.png" to "new-c", "index.txt" to "a\nc")

        for (step in 0..4) {
            cache = tmp.newFolder("kill-after-step-$step")
            write(icons, old)      // 旧版在线
            write(staging, new)    // 新版本在暂存目录构建完毕
            when (step) {
                0 -> Unit          // 切换之前
                1 -> Unit          // a 之后：与切换前相同
                2 -> icons.renameTo(prev)                 // b 之后：旧版已让位，新版本未上位
                3 -> {                                   // c 之后：已提交，旧版还没清
                    icons.renameTo(prev)
                    staging.renameTo(icons)
                }
                4 -> {                                   // d 之后：全部完成
                    icons.renameTo(prev)
                    staging.renameTo(icons)
                    prev.deleteRecursively()
                }
            }

            val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

            val expected = if (step <= 2) setOf("a", "b") else setOf("a", "c")
            val why = "killed after step $step"
            assertEquals(why, expected, pngNames(icons))            // 至少有完整的一版可用
            assertEquals(why, expected, loaded.packages)            // 索引集合 = 目录里的图标集合
            assertEquals(
                why,
                if (step <= 2) "old-a" else "new-a",
                File(icons, "a.png").readText()
            )
            // 收敛之后不留中间态
            assertFalse(why, prev.exists())
            assertFalse(why, staging.exists())
            assertEquals(why, 1, cache.listFiles()!!.count { it.name.startsWith("icons") })
        }
    }

    // ━━ 索引来源 ━━

    @Test
    fun `inner index is the source of truth`() {
        write(icons, mapOf("a.png" to "x", "b.png" to "x", "index.txt" to "a\nb"))

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.INNER, loaded.source)
        assertEquals(setOf("a", "b"), loaded.packages)
    }

    @Test
    fun `legacy root index is read when the inner index is absent`() {
        // 0.19.6-beta 的布局：索引在 cacheDir 根部
        write(icons, mapOf("a.png" to "x", "b.png" to "x"))
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("a\nb")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.LEGACY_ROOT, loaded.source)
        assertEquals(setOf("a", "b"), loaded.packages)
    }

    @Test
    fun `untrusted legacy root index falls back to the directory listing`() {
        // 0.19.6-beta 的根索引换位做到一半被杀：根部索引与图标目录是否对应无从分辨
        write(icons, mapOf("a.png" to "x"))
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("ghost")
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX + ".tmp").writeText("a")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.DIRECTORY_LISTING, loaded.source)
        assertEquals(setOf("a"), loaded.packages)
        assertFalse(File(cache, PicpLibrary.LEGACY_ROOT_INDEX).exists())
        assertFalse(File(cache, PicpLibrary.LEGACY_ROOT_INDEX + ".tmp").exists())
    }

    @Test
    fun `an empty legacy root index does not hide the icons on disk`() {
        // 2026-12-01 设备实证：根部的索引是 0 字节、图标目录里有 1964 张图（0.19.6-beta 把索引搬到根部时留下的）。
        // 空索引不是「库里一个包都没有」的证据——图标目录里有什么，库就有什么
        write(icons, mapOf("a.png" to "x", "c.png" to "x"))
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.DIRECTORY_LISTING, loaded.source)
        assertEquals(setOf("a", "c"), loaded.packages)
    }

    @Test
    fun `an empty legacy root index with no icons stays an empty legacy library`() {
        write(icons, emptyMap())
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("  \n")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.LEGACY_ROOT, loaded.source)
        assertTrue(loaded.packages.isEmpty())
    }

    @Test
    fun `empty icon files do not count as library contents`() {
        // 写到一半失败留下的 0 字节文件（2026-12-01 设备实证：1964 个空 PNG）——库是空的，不是「有图标但画不出来」
        write(icons, mapOf("a.png" to "x", "c.png" to ""))

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.DIRECTORY_LISTING, loaded.source)
        assertEquals(setOf("a"), loaded.packages)
    }

    @Test
    fun `an empty inner index does not hide the icons on disk`() {
        // 对抗自查 F-5：目录内的索引是 0 字节（有效库里它不会是空的），图标却都在
        write(icons, mapOf("a.png" to "x", "b.png" to "x", "index.txt" to ""))

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.DIRECTORY_LISTING, loaded.source)
        assertEquals(setOf("a", "b"), loaded.packages)
    }

    @Test
    fun `a legacy index without an icon directory is not a library`() {
        // 对抗自查 F-5：只有根部的旧索引、没有 icons/ 目录——取图的地方就是图标目录，显示「有图标」只会进详情页加载失败
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("a\nb")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.NONE, loaded.source)
        assertTrue(loaded.packages.isEmpty())
    }

    @Test
    fun `a legacy index only counts packages whose icon file is usable`() {
        // 对抗自查 F-5：旧索引说三个包，盘上一个有图、一个 0 字节、一个没有文件
        write(icons, mapOf("a.png" to "x", "hollow.png" to ""))
        File(cache, PicpLibrary.LEGACY_ROOT_INDEX).writeText("a\nhollow\nghost")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.LEGACY_ROOT, loaded.source)
        assertEquals(setOf("a"), loaded.packages)
    }

    @Test
    fun `missing index falls back to the directory listing`() {
        write(icons, mapOf("a.png" to "x", "c.png" to "x"))

        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.DIRECTORY_LISTING, loaded.source)
        assertEquals(setOf("a", "c"), loaded.packages)
    }

    @Test
    fun `no library yields none`() {
        val loaded = PicpLibrary.readPackages(cache, clearStaging = true)

        assertEquals(PicpLibrary.IndexSource.NONE, loaded.source)
        assertEquals(emptySet<String>(), loaded.packages)
    }

    // ━━ 读路径的清理边界 ━━

    @Test
    fun `read path clears staging and leftover archives when idle`() {
        write(icons, mapOf("a.png" to "x", "index.txt" to "a"))
        write(staging, mapOf("half.png" to "x"))
        File(cache, PicpLibrary.ARCHIVE).writeText("stale archive")
        File(cache, PicpLibrary.ARCHIVE_TMP).writeText("partial archive")

        PicpLibrary.readPackages(cache, clearStaging = true)

        assertFalse(staging.exists())
        assertFalse(File(cache, PicpLibrary.ARCHIVE).exists())
        assertFalse(File(cache, PicpLibrary.ARCHIVE_TMP).exists())
        assertEquals(setOf("a"), pngNames(icons))
    }

    @Test
    fun `read path leaves staging and archives alone while a sync may be building them`() {
        write(icons, mapOf("a.png" to "x", "index.txt" to "a"))
        write(staging, mapOf("half.png" to "x", "index.txt" to "a\nc"))
        File(cache, PicpLibrary.ARCHIVE_TMP).writeText("downloading")

        val loaded = PicpLibrary.readPackages(cache, clearStaging = false)

        assertEquals(setOf("a"), loaded.packages) // 读到的仍是在线的旧版
        assertTrue(File(staging, "half.png").exists())
        assertEquals("downloading", File(cache, PicpLibrary.ARCHIVE_TMP).readText())
    }
}
