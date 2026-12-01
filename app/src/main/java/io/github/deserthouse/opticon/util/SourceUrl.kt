package io.github.deserthouse.opticon.util

/**
 * 自定义源地址的校验（批 W U14）。添加 / 编辑源时在输入框下面给出原因，「添加 / 保存」不可点。
 *
 * 规则（已定）：去掉首尾空白；必须以 https:// 开头；中间不能有空白；冒号后面得有主机名。
 * 正式包禁止明文流量，http:// 的地址必然同步失败——不如添加的时候就拦住。
 * 调试包放行回环地址上的明文（127.0.0.1 / localhost / ::1）：设备验证套件靠它添加本机测试源，
 * 与规则库的两个测试地址入口同一条口径。
 *
 * 解析自己写、不走 java.net.URI：后者遇到非 ASCII 字符（国际化域名）直接抛异常，
 * 而这里只需要分清「 scheme / 主机 / 其余」。
 */
object SourceUrl {
    enum class Problem { EMPTY, WHITESPACE, NOT_HTTPS, NO_HOST }

    sealed class Checked {
        data class Ok(val url: String) : Checked()
        data class Invalid(val problem: Problem) : Checked()
    }

    /** [allowLoopbackHttp] 只有调试包传 true。返回的 Ok 里是去掉首尾空白之后的地址。 */
    fun check(raw: String, allowLoopbackHttp: Boolean = false): Checked {
        val s = raw.trim()
        if (s.isEmpty()) return Checked.Invalid(Problem.EMPTY)
        if (s.any { it.isWhitespace() }) return Checked.Invalid(Problem.WHITESPACE)
        val scheme = s.substringBefore("://", "").lowercase()   // 没有「://」时为空串
        val secure = scheme == "https"
        if (!secure && scheme != "http") return Checked.Invalid(Problem.NOT_HTTPS)
        val authority = s.substringAfter("://")
            .substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfter('@')                                 // 去掉 userinfo
        val host = if (authority.startsWith("[")) authority.substringAfter("[").substringBefore("]")
        else authority.substringBefore(':')
        if (host.isEmpty()) return Checked.Invalid(Problem.NO_HOST)
        // 明文只认回环地址，且只在调试包里
        if (!secure && !(allowLoopbackHttp && host in LOOPBACK_HOSTS)) return Checked.Invalid(Problem.NOT_HTTPS)
        return Checked.Ok(s)
    }

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
}
