package io.github.deserthouse.opticon.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 源列表从描述里取项目地址的规则（批 W8：「Project page」与行下的链接）。
 * 资源里的真换行会被折成空格，内置通知图标源的介绍就吃过这个亏——内置源取地址不能只认「最后一行以 http 开头」；
 * 自定义源的描述只按约定取（盲审 W-5：地址写在句子中间时不另渲染成链接，否则正文里一份、行下一份）。
 */
class SourceDescriptionTest {

    @Test
    fun `the last line is the link when it starts with http`() {
        assertEquals("https://github.com/a/b", descriptionLink("Made by someone.\nhttps://github.com/a/b"))
    }

    @Test
    fun `a builtin link folded onto the same line by the resource compiler is still found`() {
        // strings.xml 里写真换行 → 编译后是「… (lead: fankes). https://github.com/…」
        assertEquals("https://github.com/BetterAndroid/android-notification-icon-project",
            descriptionLink("Standardized icons (lead: fankes). https://github.com/BetterAndroid/android-notification-icon-project", findInline = true))
    }

    @Test
    fun `a custom description with the address inside a sentence is not turned into a link`() {
        assertNull(descriptionLink("Homepage is https://x.dev, enjoy"))
    }

    @Test
    fun `the last link wins when there are several`() {
        assertEquals("https://b.dev", descriptionLink("see https://a.dev and\nmore https://b.dev", findInline = true))
    }

    @Test
    fun `trailing blank lines do not hide the link`() {
        assertEquals("https://x.dev", descriptionLink("text\nhttps://x.dev\n\n"))
    }

    @Test
    fun `no link gives null`() {
        assertNull(descriptionLink("just a description"))
        assertNull(descriptionLink("", findInline = true))
        assertNull(descriptionLink("   \n  "))
        assertNull(descriptionLink(null))
    }
}
