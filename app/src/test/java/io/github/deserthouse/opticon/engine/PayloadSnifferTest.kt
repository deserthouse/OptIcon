package io.github.deserthouse.opticon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 按内容识别自定义源的载荷（批 W1）。只认明确的结构。 */
class PayloadSnifferTest {

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos -> entries.forEach { (name, text) -> zos.putNextEntry(ZipEntry(name)); zos.write(text.toByteArray()); zos.closeEntry() } }
        return out.toByteArray()
    }

    private fun picpZip(): ByteArray = zip(
        "Perfect-Icons-Completion-Project-main/" to "",
        "Perfect-Icons-Completion-Project-main/README.md" to "# picp",
        "Perfect-Icons-Completion-Project-main/themes/default/manifest.json" to "{}",
        "Perfect-Icons-Completion-Project-main/themes/default/icons/com.example.app/1.png" to "png",
        "Perfect-Icons-Completion-Project-main/themes/dark/icons/com.example.app/1.png" to "png"
    )

    private fun anipZip(iconsDir: Boolean, root: String = ""): ByteArray {
        val prefix = root + if (iconsDir) "icons/" else ""
        return zip(
            "${prefix}app/manifest.json" to """{"com.a":{"label":"A"}}""",
            "${prefix}app/res/com.a.png" to "png",
            "${prefix}app/res/com.b.png" to "png"
        )
    }

    @Test
    fun `recognizes the PICP bundle by a theme icon path`() {
        assertEquals(PayloadKind.PICP_ZIPBALL, PayloadSniffer.sniff(picpZip()))
        // 归档外层目录名不一样也认
        assertEquals(PayloadKind.PICP_ZIPBALL, PayloadSniffer.sniff(zip("x/themes/t/icons/p/1.png" to "")))
    }

    @Test
    fun `recognizes the ANIP bundle in both layouts`() {
        assertEquals(PayloadKind.ANIP_BUNDLE, PayloadSniffer.sniff(anipZip(iconsDir = false)))
        assertEquals(PayloadKind.ANIP_BUNDLE, PayloadSniffer.sniff(anipZip(iconsDir = true)))
        assertEquals(PayloadKind.ANIP_BUNDLE, PayloadSniffer.sniff(anipZip(iconsDir = true, root = "android-notification-icon-project-main/")))
        // 官方资源包：没有 icons/ 这一层，带外层目录
        assertEquals(PayloadKind.ANIP_BUNDLE, PayloadSniffer.sniff(anipZip(iconsDir = false, root = "android-notification-icon-project-main/")))
    }

    @Test
    fun `a manifest without resources in its own category is not an ANIP bundle`() {
        // 清单和资源不在同一个前缀下：不算
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(zip("app/manifest.json" to "{}", "icons/app/res/x.png" to "")))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(zip("app/res/x.png" to "")))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(zip("readme.txt" to "hi", "lib/x.jar" to "")))
    }

    @Test
    fun `a truncated head of the archive still counts if the evidence came early`() {
        val full = picpZip()
        // 第一个 themes 图标条目排在前面：开头一小段就够
        val early = zip("themes/default/icons/com.example.app/1.png" to "png", "other.txt" to "x")
        assertEquals(PayloadKind.PICP_ZIPBALL, PayloadSniffer.sniff(early.copyOf(80)))   // 本地文件头 30 字节 + 条目名 41 字节
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(full.copyOf(12)))   // 还没读到能下结论的条目
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(byteArrayOf(0x50, 0x4b, 0x03)))
    }

    @Test
    fun `json text is the legacy format, anything else is unknown`() {
        assertEquals(PayloadKind.LEGACY_JSON, PayloadSniffer.sniff("""[{"packageName":"com.a","iconBitmap":"AA=="}]""".toByteArray()))
        assertEquals(PayloadKind.LEGACY_JSON, PayloadSniffer.sniff("""  {"apps": [{"packageName": "com.a", "iconBitmap": "AA=="}]}  """.toByteArray()))
        assertEquals(PayloadKind.LEGACY_JSON, PayloadSniffer.sniff("﻿[1, 2.5e3, -0.5, \"x\\\"y\", true, null, {\"a\": []}]".toByteArray()))   // 带 BOM
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("<!DOCTYPE html><html><body>404</body></html>".toByteArray()))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("".toByteArray()))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("[1, 2,".toByteArray()))          // 截断的 JSON
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("{\"a\": 01}".toByteArray()))     // 前导零
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("{\"a\" 1}".toByteArray()))       // 缺冒号
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("[1] trailing".toByteArray()))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("\"just a string\"".toByteArray()))  // 顶层得是数组或对象
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff("just text".toByteArray()))
        assertEquals(PayloadKind.UNKNOWN, PayloadSniffer.sniff(byteArrayOf(0, 1, 2, 3, 0xFF.toByte())))
    }
}
