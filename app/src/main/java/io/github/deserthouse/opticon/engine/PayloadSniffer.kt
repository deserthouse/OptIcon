package io.github.deserthouse.opticon.engine

import java.io.EOFException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** 下载到的自定义源载荷是哪一种（批 W1）。 */
enum class PayloadKind { PICP_ZIPBALL, ANIP_BUNDLE, LEGACY_JSON, UNKNOWN }

/**
 * 按内容识别自定义源的载荷（批 W1）。0.19.6 的一次性迁移把不在 ANIP 基址下的自定义源一律记成
 * 「旧版 JSON」——包括 zip 形式的应用图标源；这些源同步时把 zip 当文本下载、报「数据无效」，
 * 只能手动编辑格式。同步入口先认内容：认得出就改登记的格式。
 *
 * - 以 `PK\x03\x04` 开头 → zip：里面有 `themes/<主题>/icons/<包名>/1.png` → PICP 整库包；
 *   有 `<类别>/manifest.json`（带或不带 `icons/` 这一层）且同类别下有 `res/` → ANIP 资源包；其余 zip → 不认识
 * - 非 zip 且是一份完整的 JSON 文本（数组或对象）→ 旧版 JSON；其余 → 不认识
 *
 * 只认明确的结构：认不出就不认，调用方不改用户的数据。两个目录约定与真正的解析器同形
 * （[PicpZipScanner] 的 ICON_PATH、[AnipSnapshotBuilder] 的目录约定）。
 */
object PayloadSniffer {
    // 与 PicpZipScanner 的 ICON_PATH 同形；真实归档都有外层目录，这里外层目录可有可无
    private val PICP_ICON = Regex("^(?:.*/)?themes/[^/]+/icons/[^/]+/1\\.png$")
    private val CATS = AnipSync.CATEGORIES.joinToString("|") { Regex.escape(it) }
    // 组 1 = 外层目录 + 可选的 icons/ 这一层，组 2 = 类别
    private val ANIP_MANIFEST = Regex("^((?:.*/)?(?:icons/)?)($CATS)/manifest\\.json$")
    private val ANIP_RES = Regex("^((?:.*/)?(?:icons/)?)($CATS)/res/")

    /** 最多看这么多条目——真实归档的目录顺序不保证，但也不该为了识别把整个大包读一遍。 */
    private const val MAX_ENTRIES = 20000

    fun sniff(bytes: ByteArray): PayloadKind {
        if (isZipHeader(bytes)) return sniffZip(bytes.inputStream())
        return if (JsonShape.isJson(bytes)) PayloadKind.LEGACY_JSON else PayloadKind.UNKNOWN
    }

    fun isZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()

    /**
     * 顺序读 zip 的条目名，读到能下结论为止。流在读够之前断了（只拿到了归档开头的一段）或坏了，
     * 就按已经看到的算——还没结论就是不认识。
     */
    fun sniffZip(input: InputStream): PayloadKind {
        try {
            ZipInputStream(input).use { zip ->
                val manifests = HashSet<String>()
                val resources = HashSet<String>()
                var n = 0
                while (n < MAX_ENTRIES) {
                    val entry = zip.nextEntry ?: break
                    n++
                    val name = entry.name
                    if (PICP_ICON.matches(name)) return PayloadKind.PICP_ZIPBALL
                    ANIP_MANIFEST.find(name)?.let { manifests += it.groupValues[1] + "|" + it.groupValues[2] }
                    ANIP_RES.find(name)?.let { resources += it.groupValues[1] + "|" + it.groupValues[2] }
                    // 同一个前缀、同一个类别下既有清单又有资源：是 ANIP 资源包
                    if (manifests.any { it in resources }) return PayloadKind.ANIP_BUNDLE
                }
            }
        } catch (_: EOFException) {
            // 只拿到了归档开头：按已经看到的算
        } catch (_: Exception) {
            // 坏了的流：同上
        }
        return PayloadKind.UNKNOWN
    }
}

/**
 * 手写的 JSON 结构校验（只回答「是不是一份完整的 JSON 文本」）。不用 org.json：它在 JVM 单测里是桩。
 * 顶层数组或对象，前后只允许空白（含 UTF-8 BOM）；字符串、数字、字面量按 JSON 文本（RFC 8259）的写法。
 */
internal object JsonShape {
    private const val BOM = "\uFEFF"

    fun isJson(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.UTF_8)
        val p = Parser(text)
        p.skipBom()
        p.skipWs()
        if (p.atEnd()) return false
        val ok = when (p.peek()) {
            '[' -> p.array()
            '{' -> p.obj()
            else -> false
        }
        if (!ok) return false
        p.skipWs()
        return p.atEnd()
    }

    private class Parser(private val s: String) {
        var i = 0

        fun atEnd() = i >= s.length
        fun peek() = s[i]
        fun skipBom() {
            if (s.startsWith(BOM)) i = BOM.length
        }
        fun skipWs() {
            while (!atEnd() && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }
        fun take(c: Char): Boolean {
            if (!atEnd() && s[i] == c) { i++; return true }
            return false
        }

        fun value(): Boolean {
            skipWs()
            if (atEnd()) return false
            return when (val c = peek()) {
                '[' -> array()
                '{' -> obj()
                '"' -> string()
                '-', in '0'..'9' -> number()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> false
            }
        }

        fun array(): Boolean {
            if (!take('[')) return false
            skipWs()
            if (take(']')) return true
            while (true) {
                if (!value()) return false
                skipWs()
                if (take(',')) continue
                return take(']')
            }
        }

        fun obj(): Boolean {
            if (!take('{')) return false
            skipWs()
            if (take('}')) return true
            while (true) {
                skipWs()
                if (!string()) return false
                skipWs()
                if (!take(':')) return false
                if (!value()) return false
                skipWs()
                if (take(',')) continue
                return take('}')
            }
        }

        fun string(): Boolean {
            if (!take('"')) return false
            while (!atEnd()) {
                val c = s[i++]
                if (c == '"') return true
                if (c == '\\') {
                    if (atEnd()) return false
                    when (s[i++]) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> {}
                        'u' -> {
                            if (i + 4 > s.length) return false
                            for (k in 0 until 4) if (!s[i + k].isHex()) return false
                            i += 4
                        }
                        else -> return false
                    }
                } else if (c < ' ') {
                    return false   // 没转义的控制字符
                }
            }
            return false
        }

        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        fun number(): Boolean {
            val start = i
            take('-')
            if (!atEnd() && peek() == '0') i++ else if (!atEnd() && peek() in '1'..'9') { while (!atEnd() && peek() in '0'..'9') i++ } else return false
            if (!atEnd() && peek() == '.') {
                i++
                if (atEnd() || peek() !in '0'..'9') return false
                while (!atEnd() && peek() in '0'..'9') i++
            }
            if (!atEnd() && (peek() == 'e' || peek() == 'E')) {
                i++
                if (!atEnd() && (peek() == '+' || peek() == '-')) i++
                if (atEnd() || peek() !in '0'..'9') return false
                while (!atEnd() && peek() in '0'..'9') i++
            }
            return i > start
        }

        fun literal(word: String): Boolean {
            if (s.startsWith(word, i)) { i += word.length; return true }
            return false
        }
    }
}
