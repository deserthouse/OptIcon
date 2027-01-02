package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.IconPackEngine
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIconEntry
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.engine.IconPackEngine.PackOverview
import io.github.deserthouse.opticon.engine.IconPackEngine.buildCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.matchIn
import io.github.deserthouse.opticon.engine.IconPackEngine.overviewOf
import io.github.deserthouse.opticon.engine.IconPackEngine.readAppFilter
import io.github.deserthouse.opticon.engine.IconPackEngine.readCategoryXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParser

/** 批 5：图标包目录 = appfilter 的映射与分类目录的并集。 */
class PackCatalogueTest {

    /** 内存里的假游标：够用的 XML 子集（开始 / 结束 / 自闭合标签、属性、文本）。 */
    private class FakeXml(xml: String) : io.github.deserthouse.opticon.engine.IconPackEngine.XmlCursor {
        private class Ev(val type: Int) { var name: String? = null; var text: String? = null; val attrs = HashMap<String, String>() }
        private val events = ArrayList<Ev>()
        private var i = -1
        override fun next(): Int { i++; return if (i < events.size) events[i].type else XmlPullParser.END_DOCUMENT }
        override val name: String? get() = if (i in events.indices) events[i].name else null
        override val text: String? get() = if (i in events.indices) events[i].text else null
        override fun attr(name: String): String? = if (i in events.indices) events[i].attrs[name] else null

        init {
            val t = xml.trim()
            var p = 0
            while (p < t.length) {
                when (t[p]) {
                    '<' -> {
                        val end = t.indexOf('>', p)
                        val body = t.substring(p + 1, end)
                        when {
                            body.startsWith("?") -> {}
                            body.startsWith("/") -> events.add(Ev(XmlPullParser.END_TAG).also { it.name = body.substring(1).trim() })
                            else -> {
                                val selfClosing = body.endsWith("/")
                                val b = if (selfClosing) body.dropLast(1) else body
                                val ev = Ev(XmlPullParser.START_TAG)
                                val m = Regex("([\\w:-]+)\\s*=\\s*\"([^\"]*)\"").findAll(b).toList()
                                val nameEnd = if (m.isEmpty()) b.length else b.indexOf(m[0].value)
                                ev.name = b.substring(0, nameEnd).trim()
                                m.forEach { ev.attrs[it.groupValues[1]] = it.groupValues[2] }
                                events.add(ev)
                                if (selfClosing) events.add(Ev(XmlPullParser.END_TAG).also { it.name = ev.name })
                            }
                        }
                        p = end + 1
                    }
                    else -> {
                        val end = t.indexOf('<', p).let { if (it < 0) t.length else it }
                        events.add(Ev(XmlPullParser.TEXT).also { it.text = t.substring(p, end) })
                        p = end
                    }
                }
            }
        }
    }

    private fun icons(l: List<PackIcon>) = l.map { it.drawableName }

    @Test
    fun `appfilter keeps every component alias and skips items without a drawable`() {
        val xml = """
            <?xml version="1.0"?>
            <iconback img1="0"/>
            <item component="ComponentInfo{com.a/com.a.Main}" drawable="alpha"/>
            <item component="ComponentInfo{com.b/com.b.Main}" drawable="alpha"/>
            <item component="ComponentInfo{com.c/.Legacy}" drawable="beta"/>
            <item component="ComponentInfo{com.d/.NoDrawable}"/>
            <item drawable="gamma"/>
        """.trimIndent()
        val entries = readAppFilter(FakeXml(xml))
        assertEquals(listOf("alpha", "alpha", "beta", "gamma"), entries.map { it.drawableName })
        assertEquals("com.a", entries[0].componentPackage)
        assertEquals("com.b", entries[1].componentPackage)
        assertEquals("com.c", entries[2].componentPackage)
        assertNull(entries[3].componentPackage)
        val icons = buildCatalogue(entries, emptyList()) { true }.icons
        assertEquals(listOf("alpha", "beta", "gamma"), icons(icons))
        assertEquals(listOf("ComponentInfo{com.a/com.a.Main}", "ComponentInfo{com.b/com.b.Main}"), icons[0].components.map { it.componentRaw })
        assertTrue(icons[0].mapped)
    }

    @Test
    fun `category xml reads titles in order, keeps first-seen names, drops empty categories, accepts a drawable attribute`() {
        val xml = """
            <version>1</version>
            <category title=" System "/>
            <category title=" Clock ">
                <item>clock</item>
                <item>clock</item>
                <item>alarm</item>
            </category>
            <category title="Weather">
                <item drawable="sun"/>
                <item>  </item>
            </category>
            <category title="Empty"/>
        """.trimIndent()
        val cats = readCategoryXml(FakeXml(xml))
        // 没有 <item> 的分类（System、Empty）丢弃
        assertEquals(listOf("Clock", "Weather"), cats.map { it.title })
        assertEquals(listOf("clock", "alarm"), cats[0].iconNames)
        assertEquals(listOf("sun"), cats[1].iconNames)
    }

    @Test
    fun `category xml accepts the flat layout real packs use - a self-closing category followed by its items`() {
        // Arcticons Black / Delta 的 drawable.xml：分类是自闭合的，条目跟在后面同级排着，名字写在 drawable 属性里（2027-01-02 设备上抓到）
        val xml = """
            <version>1</version>
            <category title="New"/>
            <item drawable="_750g"/>
            <item drawable="abimobil"/>
            <item drawable="abimobil"/>
            <category title="Communication"/>
            <item drawable="whatsapp"/>
            <item>telegram</item>
        """.trimIndent()
        val cats = readCategoryXml(FakeXml(xml))
        assertEquals(listOf("New", "Communication"), cats.map { it.title })
        assertEquals(listOf("_750g", "abimobil"), cats[0].iconNames)
        assertEquals(listOf("whatsapp", "telegram"), cats[1].iconNames)
    }

    @Test
    fun `category xml puts items before the first category under an empty title, and drops a flat category with no items`() {
        val xml = """
            <category title="Empty"/>
            <category title="Later"/>
            <item drawable="x"/>
        """.trimIndent()
        val cats = readCategoryXml(FakeXml(xml))
        // Empty 后面紧跟着另一个分类：没有条目，丢弃；Later 带着它后面的条目
        assertEquals(listOf("Later"), cats.map { it.title })
        assertEquals(listOf("x"), cats[0].iconNames)
        val stray = readCategoryXml(FakeXml("<item drawable=\"orphan\"/><category title=\"A\"/><item drawable=\"x\"/>"))
        assertEquals(listOf("", "A"), stray.map { it.title })
        assertEquals(listOf("orphan"), stray[0].iconNames)
        assertEquals(listOf("x"), stray[1].iconNames)
    }

    @Test
    fun `mapped icons stay even when their resource cannot be resolved`() {
        val entries = listOf(PackIconEntry("ComponentInfo{com.a/.A}", "com.a", "ghost"))
        val cats = listOf(io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("C", listOf("real")))
        val c = buildCatalogue(entries, cats) { it == "real" }
        assertEquals(listOf("ghost", "real"), icons(c.icons))
        assertEquals(0, c.unresolved)
        assertEquals(1, c.categories.size)
    }

    @Test
    fun `directory-only names need a resolvable resource - the rest are counted and left out`() {
        val cats = listOf(
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("A", listOf("one", "two", "three")),
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("B", listOf("two", "four"))
        )
        val c = buildCatalogue(emptyList(), cats) { it == "one" || it == "two" }
        assertEquals(listOf("one", "two"), icons(c.icons))
        assertEquals(2, c.unresolved)
        assertEquals(listOf("A", "B"), c.categories.map { it.title })
        assertEquals(listOf("one", "two"), c.categories[0].iconNames)
        assertEquals(listOf("two"), c.categories[1].iconNames)
    }

    @Test
    fun `an icon in several categories carries every title and is listed under each`() {
        val cats = listOf(
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("Games", listOf("chess")),
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("Board", listOf("chess", "go"))
        )
        val c = buildCatalogue(emptyList(), cats) { true }
        val chess = c.icons.single { it.drawableName == "chess" }
        assertEquals(listOf("Games", "Board"), chess.categories)
        assertEquals(2, c.categories.size)
        assertEquals("go", c.icons.last().drawableName)
    }

    @Test
    fun `a category without a single resolvable icon is dropped but still counts its names`() {
        val cats = listOf(
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("Gone", listOf("x1", "x2")),
            io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("Kept", listOf("y1"))
        )
        val c = buildCatalogue(emptyList(), cats) { it.startsWith("y") }
        assertEquals(listOf("Kept"), c.categories.map { it.title })
        assertEquals(2, c.unresolved)
    }

    @Test
    fun `union keeps first-seen order - mapped first then directory-only`() {
        val entries = listOf(PackIconEntry("ComponentInfo{com.a/.A}", "com.a", "m1"), PackIconEntry("ComponentInfo{com.b/.B}", "com.b", "m2"))
        val cats = listOf(io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("C", listOf("d1", "m2", "d2")))
        val c = buildCatalogue(entries, cats) { true }
        assertEquals(listOf("m1", "m2", "d1", "d2"), icons(c.icons))
        assertEquals(listOf("C"), c.icons.first { it.drawableName == "m2" }.categories)
        assertEquals(emptyList<String>(), c.icons.first { it.drawableName == "m1" }.categories)
    }

    @Test
    fun `buildCatalogue never changes the components of a mapped icon`() {
        val entry = PackIconEntry("ComponentInfo{com.a/com.a.Main}", "com.a", "m")
        val c = buildCatalogue(listOf(entry), listOf(io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("C", listOf("m")))) { true }
        assertEquals(listOf(entry), c.icons.single().components)
    }

    @Test
    fun `a category listing a name twice still leaves one title on the icon and one row`() {
        val cats = listOf(io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("C", listOf("m", "m")))
        val c = buildCatalogue(emptyList(), cats) { true }
        assertEquals(listOf("C"), c.icons.single().categories)
        assertEquals(listOf("m"), c.categories.single().iconNames)
    }

    @Test
    fun `a mapped icon listed in a category stays even when its resource cannot be resolved, and is not counted`() {
        val entries = listOf(PackIconEntry("ComponentInfo{com.a/.A}", "com.a", "ghost"))
        val cats = listOf(io.github.deserthouse.opticon.engine.IconPackEngine.PackCategory("C", listOf("ghost", "real")))
        val c = buildCatalogue(entries, cats) { it == "real" }
        assertEquals(listOf("ghost", "real"), icons(c.icons))
        assertEquals(0, c.unresolved)
        assertEquals(listOf("ghost", "real"), c.categories.single().iconNames)
        assertEquals(listOf("C"), c.icons.first { it.drawableName == "ghost" }.categories)
    }

    @Test
    fun `automatic matching takes the first entry for the app and stops reading there`() {
        val e = listOf(
            PackIconEntry("ComponentInfo{com.a/.A}", "com.a", "one"),
            PackIconEntry("ComponentInfo{com.b/.B}", "com.b", "two"),
            PackIconEntry("ComponentInfo{com.b/.C}", "com.b", "three")
        )
        assertEquals("two", matchIn(e.asSequence(), "com.b"))
        assertNull(matchIn(e.asSequence(), "com.z"))
        // 边读边找：找到那一条就不再往下取（自动选图不用读完整个 appfilter）
        var pulled = 0
        val lazy = e.asSequence().map { pulled++; it }
        assertEquals("two", matchIn(lazy, "com.b"))
        assertEquals(2, pulled)
    }

    @Test
    fun `overview - the pack's own icon for this app first, then the first distinct names, three at most`() {
        val e = listOf(
            PackIconEntry("ComponentInfo{com.a/.A}", "com.a", "one"),
            PackIconEntry("ComponentInfo{com.b/.B}", "com.b", "one"),
            PackIconEntry("ComponentInfo{com.c/.Main}", "com.c", "two"),
            PackIconEntry("ComponentInfo{com.c/.Other}", "com.c", "three"),
            PackIconEntry("ComponentInfo{com.d/.D}", "com.d", "four")
        )
        assertEquals(PackOverview("two", listOf("one", "two", "three")), overviewOf(e, "com.c"))
        assertEquals(PackOverview(null, listOf("one", "two", "three")), overviewOf(e, "com.z"))
        assertEquals(PackOverview(null, emptyList()), overviewOf(emptyList(), "com.c"))
    }

    @Test
    fun `attribute text - a resource reference is resolved, and falls back to the raw value`() {
        // Pure Icon Pack 的分类标题是 `title=@0x7f130153` 这种资源引用（2027-01-02 从设备上拉下来的包里读到的）
        assertEquals("Bank", IconPackEngine.attrText("@7f130153", 0x7f130153) { "Bank" })
        assertEquals("@7f130153", IconPackEngine.attrText("@7f130153", 0x7f130153) { null })   // 资源表里没有：退回原始值
        assertEquals("@7f130153", IconPackEngine.attrText("@7f130153", 0x7f130153) { throw IllegalStateException("x") })
        assertEquals("Plain", IconPackEngine.attrText("Plain", 0) { throw AssertionError("不是引用不该去查") })
        assertNull(IconPackEngine.attrText(null, 0) { "x" })
    }

    @Test
    fun `category titles that are resource references come out as text`() {
        val base = FakeXml("""<?xml version="1.0"?><category title="@7f130153"/><item drawable="za_bank"/><category title="Plain"><item drawable="beta"/></category>""")
        val cursor = object : IconPackEngine.XmlCursor by base {
            override fun attrText(name: String): String? = base.attr(name)?.let { if (it == "@7f130153") "Bank" else it }
        }
        val cats = readCategoryXml(cursor)
        assertEquals(listOf("Bank" to listOf("za_bank"), "Plain" to listOf("beta")), cats.map { it.title to it.iconNames })
    }
}
