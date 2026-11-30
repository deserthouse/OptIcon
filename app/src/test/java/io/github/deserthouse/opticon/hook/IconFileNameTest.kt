package io.github.deserthouse.opticon.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图标文件名 → 包名（批 W U20）。
 * 控制文件被排除；`.opticon` 与 `.png` 都能解析出包名——模块目录下的 PNG 此前永远解析不出来。
 */
class IconFileNameTest {

    @Test
    fun `both icon suffixes resolve to the package name`() {
        assertEquals("com.android.shell", IconFileName.packageOf("com.android.shell.opticon"))
        assertEquals("com.android.shell", IconFileName.packageOf("com.android.shell.png"))
        assertEquals("me.app.xad.skip", IconFileName.packageOf("me.app.xad.skip.png"))
        assertEquals("com.tencent.mm", IconFileName.packageOf("com.tencent.mm.opticon"))
    }

    @Test
    fun `control files in the shared dir are not icon candidates`() {
        for (name in listOf("master_switch.opticon", "auto_lib_update.opticon", "rules_stamp.opticon")) {
            assertNull(name, IconFileName.packageOf(name))
        }
    }

    @Test
    fun `other suffixes and odd names are rejected`() {
        assertNull(IconFileName.packageOf("revoked.lst"))
        assertNull(IconFileName.packageOf("meta.json"))
        assertNull(IconFileName.packageOf("icon"))
        assertNull(IconFileName.packageOf(".png"))
        assertNull(IconFileName.packageOf("com..png"))
        assertNull(IconFileName.packageOf("com.1bad.png"))
        assertNull(IconFileName.packageOf("com.ok. png"))
        assertNull(IconFileName.packageOf("com.ok.png.tmp"))
    }

    @Test
    fun `isIconFile only looks at the suffix`() {
        assertTrue(IconFileName.isIconFile("master_switch.opticon"))
        assertTrue(IconFileName.isIconFile("a.png"))
        assertFalse(IconFileName.isIconFile("a.txt"))
        assertFalse(IconFileName.isIconFile("png"))
    }
}
