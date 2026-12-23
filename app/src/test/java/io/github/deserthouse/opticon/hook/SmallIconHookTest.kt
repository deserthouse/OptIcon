package io.github.deserthouse.opticon.hook

import android.graphics.drawable.Icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallIconHookTest {
    private class Image(val type: Int = Icon.TYPE_BITMAP)
    private class Payload(var small: Image? = Image(), var extra: String? = null)
    private class Entry(var payload: Payload, val pkg: String = "demo.sender")

    private class Adapter(val sbn: String)
    private class AdaptedRow(private var mEntryAdapter: Adapter?) {
        fun rebind(next: Adapter?) { mEntryAdapter = next }
    }
    private class PublicRow(val entryAdapter: Adapter)
    private class LegacyEntry(private val mSbn: String)
    private class LegacyRow(val entry: LegacyEntry)

    @Test
    fun `Android 17 inlined entry getter reads the current adapter each time`() {
        val row = AdaptedRow(null)
        val reader = NotificationRowReader(row.javaClass)
        assertNull(reader.read(row))
        row.rebind(Adapter("first"))
        assertEquals("first", reader.read(row))
        row.rebind(Adapter("second"))
        assertEquals("second", reader.read(row))
        row.rebind(null)
        assertNull(reader.read(row))
    }

    @Test
    fun `row reader accepts public and legacy layouts and rejects unknown layouts`() {
        val api = PublicRow(Adapter("api"))
        val old = LegacyRow(LegacyEntry("old"))
        assertEquals("api", NotificationRowReader(api.javaClass).read(api))
        assertEquals("old", NotificationRowReader(old.javaClass).read(old))
        assertThrows(IllegalStateException::class.java) { NotificationRowReader(Any::class.java) }
    }

    @Suppress("UNUSED_PARAMETER")
    private class Manager {
        fun createIcons(entry: Entry) {}
        fun createIcons(context: String, bundle: Int) {}
        fun updateIcons(entry: Entry) {}
        fun updateIcons(entry: Entry, usingCache: Boolean) {}
        fun updateIcons(flag: Int, entry: Entry, usingCache: Boolean) {}
        fun updateIcons(first: Entry, second: Entry) {}
        fun updateIcons(bundle: String) {}
    }

    private val baked = Image()
    private var enabled = true
    private var failWrite = false
    private var beforeResolve: (() -> Unit)? = null
    private var rulePresent = true
    private val owners = mutableListOf<String>()
    private val captured = mutableListOf<Image?>()
    private val writes = mutableListOf<Payload>()
    private val warnings = mutableListOf<String>()
    private val hook = SmallIconHook<Payload, Image>(
        modulePackage = "demo.self",
        enabled = { enabled },
        readIcon = { it.small },
        resolve = { pkg, _ ->
            owners += pkg
            beforeResolve?.let { beforeResolve = null; it() }
            if (rulePresent && (pkg == "demo.sender" || pkg == "demo.self")) baked else null
        },
        writeIcon = { n, icon ->
            if (failWrite) error("write failed")
            n.small = icon
            writes += n
        },
        captureOriginal = { _, icon -> captured += icon },
        warn = warnings::add,
        note = {},
    )

    private fun bind(creating: Boolean, vararg args: Any?) {
        hook.onEntry(creating, args.toList(), Entry::class.java) {
            val entry = it as Entry
            entry.pkg to entry.payload
        }
    }

    private fun recover(n: Payload) {
        hook.onRecovered(n) { payload, key ->
            if (key == "android.appInfo") payload.extra else null
        }
    }

    @Test
    fun `registration selects single entry overloads including the Android 17 signature`() {
        fun sizes(name: String) = SmallIconHook.targets(Manager::class.java, name, Entry::class.java)
            .map { it.parameterCount }.sorted()
        assertEquals(listOf(1), sizes("createIcons"))
        assertEquals(listOf(1, 2, 3), sizes("updateIcons"))
    }

    @Test
    fun `new payload on an existing row is replaced before recovery on every update`() {
        val first = Payload()
        val original = first.small
        val entry = Entry(first)
        bind(true, entry)
        assertSame(baked, first.small)
        recover(first)
        val second = Payload()
        entry.payload = second
        bind(false, entry, false)
        assertSame(baked, second.small)
        recover(second)
        val third = Payload()
        entry.payload = third
        bind(false, entry, true)
        assertSame(baked, third.small)
        recover(third)
        assertEquals(listOf(first, second, third), writes)
        assertEquals(listOf(original), captured)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `one and three arguments work but zero and two entry candidates are ignored`() {
        val a = Entry(Payload())
        val b = Entry(Payload())
        bind(false, null, false)
        bind(false, a, b)
        assertTrue(owners.isEmpty())
        bind(false, a)
        bind(false, 1, b, false)
        assertEquals(listOf(a.payload, b.payload), writes)
        assertTrue(captured.isEmpty())
    }

    @Test
    fun `builder alone uses framework app info for native bitmaps and all other icon types`() {
        for (type in 1..6) {
            val n = Payload(Image(type), "demo.sender")
            recover(n)
            assertSame(baked, n.small)
            recover(n)
        }
        assertEquals(6, writes.size)
        assertEquals(6, owners.size)
    }

    @Test
    fun `the same object with a fresh bitmap is not mistaken for our previous write`() {
        val n = Payload()
        bind(false, Entry(n), false)
        n.small = Image()
        recover(n)
        assertSame(baked, n.small)
        assertEquals(2, writes.size)
    }

    @Test
    fun `recovery before creation and repeated creates capture only the real original`() {
        val n = Payload(extra = "demo.sender")
        val native = n.small
        recover(n)
        assertSame(baked, n.small)
        repeat(2) { bind(true, Entry(n)) }
        assertEquals(listOf(native, native), captured)
        assertSame(baked, n.small)
    }

    @Test
    fun `authoritative entry undoes a conflicting provisional write even without a rule`() {
        for (sender in listOf("demo.other", "demo.self", "android")) {
            val n = Payload(extra = "demo.sender")
            val native = n.small
            recover(n)
            assertSame(baked, n.small)
            bind(false, Entry(n, sender), false)
            recover(n)
            assertSame(native, n.small)
        }
    }

    @Test
    fun `a provisional write on an empty payload can be undone`() {
        val n = Payload(null, "demo.sender")
        recover(n)
        assertSame(baked, n.small)
        bind(true, Entry(n, "demo.other"))
        assertNull(n.small)
        assertNull(captured.single())
    }

    @Test
    fun `a late provisional resolve cannot overwrite a newer authoritative miss`() {
        val n = Payload(extra = "demo.sender")
        val native = n.small
        beforeResolve = { bind(false, Entry(n, "demo.other"), true) }
        recover(n)
        assertSame(native, n.small)
        assertTrue(writes.isEmpty())
        recover(n)
        assertSame(native, n.small)
    }

    @Test
    fun `external replacement during resolve wins and is captured on the next creation`() {
        val n = Payload(extra = "demo.sender")
        val fresh = Image(Icon.TYPE_RESOURCE)
        beforeResolve = { n.small = fresh }
        recover(n)
        assertSame(fresh, n.small)
        bind(true, Entry(n))
        assertSame(fresh, captured.single())
        assertSame(baked, n.small)
    }

    @Test
    fun `same object update without a rule restores only a still owned icon`() {
        val n = Payload()
        val native = n.small
        bind(true, Entry(n))
        rulePresent = false
        bind(false, Entry(n), true)
        assertSame(native, n.small)
        rulePresent = true
        bind(false, Entry(n), false)
        val fresh = Image()
        n.small = fresh
        bind(true, Entry(n, "demo.other"))
        assertSame(fresh, n.small)
        assertSame(fresh, captured.last())
    }

    @Test
    fun `an entry beats conflicting extras even when there is no matching rule`() {
        val n = Payload(Image(Icon.TYPE_RESOURCE), "demo.sender")
        val original = n.small
        bind(false, Entry(n, "demo.other"), false)
        recover(n)
        assertSame(original, n.small)
        assertTrue(owners.all { it == "demo.other" })
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `missing blank malformed and module identities never use the resource owner`() {
        for (pkg in listOf(null, "", "  ", "demo.self", "../demo.sender", "master_switch", "a..b")) {
            recover(Payload(Image(Icon.TYPE_RESOURCE), pkg))
        }
        hook.onRecovered(Payload()) { _, _ -> error("invalid parcel") }
        assertEquals(1, warnings.size)
        bind(true, Entry(Payload(), "demo.self"))
        assertTrue(owners.isEmpty())
        assertTrue(captured.isEmpty())
    }

    @Test
    fun `a failed entry write leaves the original and recovery can retry`() {
        val n = Payload()
        val original = n.small
        failWrite = true
        bind(false, Entry(n), false)
        assertSame(original, n.small)
        assertEquals(1, warnings.size)
        failWrite = false
        recover(n)
        assertSame(baked, n.small)
    }

    @Test
    fun `non resource types including baked bitmaps never touch resource fields`() {
        for (type in listOf(1, 3, 4, 5, 6, 999)) {
            assertNull(hook.onView(Image(type), type, android.R.id.icon, { error("resPackage") }, { error("row") }))
        }
        assertTrue(owners.isEmpty())
    }

    private fun view(resource: String?, row: String?, id: Int = android.R.id.icon) =
        hook.onView(Image(Icon.TYPE_RESOURCE), Icon.TYPE_RESOURCE, id, { resource }, { row })

    @Test
    fun `only an attached matching small icon slot qualifies for view fallback`() {
        assertNull(view("demo.sender", "demo.sender", android.R.id.button1))
        assertNull(view("demo.sender", null))
        assertNull(view("demo.sender", "demo.other"))
        assertNull(view(null, "demo.sender"))
        assertNull(view("android", "android"))
        assertNull(view("demo.self", "demo.self"))
        assertTrue(owners.isEmpty())
        assertSame(baked, view("demo.sender", "demo.sender"))
    }

    @Test
    fun `master off neither captures nor resolves on any path`() {
        enabled = false
        val entry = Entry(Payload(extra = "demo.sender"))
        bind(true, entry)
        bind(false, entry, false)
        recover(entry.payload)
        assertNull(view("demo.sender", "demo.sender"))
        assertTrue(captured.isEmpty())
        assertTrue(owners.isEmpty())
        assertTrue(writes.isEmpty())
        enabled = true
        bind(false, entry, false)
        assertSame(baked, entry.payload.small)
    }

    @Test
    fun `unconfigured Android System and Shell keep their notification icons through updates`() {
        for (pkg in listOf("android", "com.android.shell")) {
            val entry = Entry(Payload(), pkg)
            for (creating in listOf(true, false)) {
                val original = Image(Icon.TYPE_RESOURCE)
                entry.payload = Payload(original, "demo.sender")
                if (creating) bind(true, entry) else bind(false, entry, false)
                recover(entry.payload)
                assertSame(original, entry.payload.small)
            }
        }
        assertTrue(writes.isEmpty())
        assertTrue(owners.none { it == "demo.sender" })
    }
}
