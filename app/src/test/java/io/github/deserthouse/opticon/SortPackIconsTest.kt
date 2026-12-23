package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIconEntry
import io.github.deserthouse.opticon.engine.IconPackEngine.aggregatePackIcons
import io.github.deserthouse.opticon.engine.IconPackEngine.sortPackIcons
import org.junit.Assert.assertEquals
import org.junit.Test

class SortPackIconsTest {

    private val targetPkg = "com.google.android.deskclock"
    private val appLabel = "Clock"

    // 每个图标只被一个 component 引用（批 W4 之后排序的输入是按图标聚合过的）
    private fun e(drawable: String, pkg: String? = null) =
        aggregatePackIcons(listOf(PackIconEntry("ComponentInfo{$pkg/...}", pkg, drawable))).single()

    private fun entries(vararg drawables: String) = drawables.map { e(it) }
    private fun names(l: List<PackIcon>) = l.map { it.drawableName }

    @Test
    fun `short localized label does not turn a settings search into the entire pack`() {
        val icons = entries("taxi", "settings_alt", "settings", "rain", "s_e_ttings") +
            e("gear", "com.android.settings")
        for (label in listOf("设置", "Settings", "")) {
            val result = sortPackIcons(icons, "com.android.settings", label, " settings ")
            assertEquals(label, listOf("settings", "settings_alt", "gear", "s_e_ttings"), names(result))
        }
    }

    @Test
    fun `short package suffix still permits a genuine label hint`() {
        val icons = entries("plum", "wechat_alt", "rain") + e("bubble", "com.tencent.mm")
        val result = sortPackIcons(icons, "com.tencent.mm", "WeChat", "tencent")
        assertEquals(listOf("bubble", "wechat_alt"), names(result))
    }

    @Test
    fun `short label still permits a genuine package hint`() {
        val icons = entries("plum", "wechat_alt", "rain") + e("bubble", "com.tencent.wechat")
        val result = sortPackIcons(icons, "com.tencent.wechat", "微信", "tencent")
        assertEquals(listOf("bubble", "wechat_alt"), names(result))
    }

    @Test
    fun `without usable hints only direct component or name matches survive`() {
        val icons = entries("plum", "mm", "rain") + e("wechat", "com.tencent.mm")
        val result = sortPackIcons(icons, "com.tencent.mm", "微信", "tencent")
        assertEquals(listOf("wechat"), names(result))
        assertEquals(emptyList<String>(), names(sortPackIcons(icons, "org.foo.mm", "微信", "foo")))
    }

    @Test
    fun `no query - component match first then hint then alphabetical`() {
        val icons = entries("alarm", "clock_round", "watch") +
            listOf(e("clock", "com.google.android.deskclock"))
        val out = sortPackIcons(icons, targetPkg, appLabel, "")
        assertEquals(listOf("clock", "clock_round", "alarm", "watch"), names(out))
    }

    @Test
    fun `exact match beats prefix beats substring`() {
        // "clockish" is a prefix hit; "clock_monochrome" only contains — but
        // both also start with the query, so alphabetical breaks the tie
        val icons = entries("alarm", "clockish", "clock_monochrome", "clock")
        val out = sortPackIcons(icons, targetPkg, appLabel, "clock")
        assertEquals(listOf("clock", "clock_monochrome", "clockish"), names(out))
    }

    @Test
    fun `fuzzy subsequence fallback - clck finds clock`() {
        val icons = entries("analog", "clock", "circular")
        val out = sortPackIcons(icons, targetPkg, appLabel, "clck")
        assertEquals(listOf("clock"), names(out))
    }

    @Test
    fun `query by package segment keeps app-hinted icons`() {
        // "deskclock" names the app itself; clock-hinted drawables survive,
        // unrelated ones ("desk" matches neither hint) are dropped
        val icons = entries("alarm", "clock_round", "watch", "desk")
        val out = sortPackIcons(icons, targetPkg, appLabel, "deskclock")
        assertEquals(listOf("clock_round"), names(out))
    }

    @Test
    fun `query by app label keeps app-hinted icons`() {
        val icons = entries("alarm", "clock_round", "watch")
        val out = sortPackIcons(icons, targetPkg, appLabel, "Clock")
        assertEquals(listOf("clock_round"), names(out))
    }

    @Test
    fun `case insensitive and trimmed query`() {
        val icons = entries("CLOCK")
        assertEquals(listOf("CLOCK"), names(sortPackIcons(icons, targetPkg, appLabel, "  CLOCK ")))
    }

    @Test
    fun `short query skips fuzzy tier`() {
        // "ce" is a subsequence of "clockery" but not a substring, and too
        // short for the fuzzy tier — nothing else matches
        val icons = entries("clockery", "alarm")
        assertEquals(emptyList<String>(), names(sortPackIcons(icons, targetPkg, appLabel, "ce")))
    }
}
