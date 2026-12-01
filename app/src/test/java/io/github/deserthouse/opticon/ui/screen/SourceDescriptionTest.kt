package io.github.deserthouse.opticon.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 源列表从描述里取项目地址的规则（批 W8：「Project page」与行下的链接）。资源里的真换行会被折成空格，
 * 内置通知图标源的介绍就吃过这个亏——取地址不能只认「最后一行以 http 开头」。
 */
class SourceDescriptionTest {

    @Test
    fun `the last line is the link when it starts with http`() {
        assertEquals("https://github.com/a/b", descriptionLink("Made by someone.\nhttps://github.com/a/b"))
    }

    @Test
    fun `a link folded onto the same line by the resource compiler is still found`() {
        // strings.xml 里写真换行 → 编译后是「… (lead: fankes). https://github.com/…」
        assertEquals("https://github.com/BetterAndroid/android-notification-icon-project",
            descriptionLink("Standardized icons (lead: fankes). https://github.com/BetterAndroid/android-notification-icon-project"))
    }

    @Test
    fun `the last link wins when there are several`() {
        assertEquals("https://b.dev", descriptionLink("see https://a.dev and\nmore https://b.dev"))
    }

    @Test
    fun `trailing blank lines do not hide the link`() {
        assertEquals("https://x.dev", descriptionLink("text\nhttps://x.dev\n\n"))
    }

    @Test
    fun `no link gives null`() {
        assertNull(descriptionLink("just a description"))
        assertNull(descriptionLink(""))
        assertNull(descriptionLink("   \n  "))
        assertNull(descriptionLink(null))
    }
}
