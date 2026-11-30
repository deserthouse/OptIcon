package io.github.deserthouse.opticon.util

import io.github.deserthouse.opticon.util.SourceUrl.Checked
import io.github.deserthouse.opticon.util.SourceUrl.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自定义源地址校验（批 W U14）与按版本显示的设置项（U28）。 */
class SourceUrlTest {

    private fun problem(raw: String, loopback: Boolean = false) =
        (SourceUrl.check(raw, loopback) as Checked.Invalid).problem

    @Test
    fun `https addresses are accepted and trimmed`() {
        assertEquals(Checked.Ok("https://example.com/rules.zip"), SourceUrl.check("https://example.com/rules.zip"))
        assertEquals(Checked.Ok("https://example.com/rules.zip"), SourceUrl.check("  https://example.com/rules.zip \n"))
        assertEquals(Checked.Ok("HTTPS://Example.COM/a?b=1#c"), SourceUrl.check("HTTPS://Example.COM/a?b=1#c"))
        assertEquals(Checked.Ok("https://例子.中国/规则.zip"), SourceUrl.check("https://例子.中国/规则.zip"))
        assertEquals(Checked.Ok("https://user:pw@example.com/x"), SourceUrl.check("https://user:pw@example.com/x"))
        assertEquals(Checked.Ok("https://[2001:db8::1]/x"), SourceUrl.check("https://[2001:db8::1]/x"))
    }

    @Test
    fun `plain http is rejected unless it is a loopback address in a debug build`() {
        assertEquals(Problem.NOT_HTTPS, problem("http://example.com/rules.zip"))
        assertEquals(Problem.NOT_HTTPS, problem("http://example.com/rules.zip", loopback = true))
        assertEquals(Problem.NOT_HTTPS, problem("http://127.0.0.1evil.com/rules.zip", loopback = true))
        assertEquals(Checked.Ok("http://127.0.0.1:28765/good.zip"), SourceUrl.check("http://127.0.0.1:28765/good.zip", true))
        assertEquals(Checked.Ok("http://localhost/x.zip"), SourceUrl.check("http://localhost/x.zip", true))
        assertEquals(Checked.Ok("http://[::1]:8080/x.zip"), SourceUrl.check("http://[::1]:8080/x.zip", true))
        assertEquals(Problem.NOT_HTTPS, problem("http://127.0.0.1:28765/good.zip"))
    }

    @Test
    fun `missing scheme, whitespace and missing host are told apart`() {
        assertEquals(Problem.NOT_HTTPS, problem("example.com/rules.zip"))
        assertEquals(Problem.NOT_HTTPS, problem("ftp://example.com/rules.zip"))
        assertEquals(Problem.NOT_HTTPS, problem("https:/example.com/rules.zip"))
        assertEquals(Problem.WHITESPACE, problem("https://example.com/rul es.zip"))
        assertEquals(Problem.WHITESPACE, problem("https://example.com/a\tb"))
        assertEquals(Problem.NO_HOST, problem("https://"))
        assertEquals(Problem.NO_HOST, problem("https:///rules.zip"))
        assertEquals(Problem.NO_HOST, problem("https://:8443/x"))
        assertEquals(Problem.EMPTY, problem("   "))
    }

    @Test
    fun `shade icon row shows only from Android 17`() {
        assertTrue(SdkGates.showShadeIconRow(37))
        assertTrue(SdkGates.showShadeIconRow(38))
        assertTrue(!SdkGates.showShadeIconRow(36))
        assertTrue(!SdkGates.showShadeIconRow(31))
    }
}
