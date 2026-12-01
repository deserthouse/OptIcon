package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.FakeFilesContext
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.domain.SourceFormat
import io.github.deserthouse.opticon.network.NetworkExecutor
import io.github.deserthouse.opticon.util.InMemoryPrefs
import io.github.deserthouse.opticon.util.PreferenceManager
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 同步入口的格式修复（批 W1）：源登记的格式与内容不符时按内容改登记，认不出不改。
 * 跑的是未改动的 SubscriptionManager.sync；登记、取字节都换成内存实现，不发真实网络请求。
 */
class SourceFormatRepairTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class Source(var url: String?, var format: SourceFormat, val custom: Boolean)

    private class FakeRegistry : SubscriptionManager.SourceRegistry {
        val sources = LinkedHashMap<String, Source>()
        var active = "ania_raw"
        val repairs = ArrayList<Triple<String, SourceFormat, SourceFormat>>()
        override fun activeAniaSourceId() = active
        override fun url(id: String): String? = sources[id]?.url
        override fun format(id: String): SourceFormat? = sources[id]?.format
        override fun isCustom(id: String): Boolean = sources[id]?.custom == true
        override fun repairFormat(id: String, from: SourceFormat, to: SourceFormat) {
            repairs += Triple(id, from, to)
            sources[id]!!.format = to
        }
    }

    /** 假的取字节通道：按地址给归档。 */
    private class FakeAccess : AnipReleaseChannel.Access {
        val served = HashMap<String, ByteArray>()
        val downloads = ArrayList<String>()
        override fun fetchSmall(url: String, maxBytes: Long): ByteArray? = null
        override fun fetchToFile(url: String, dest: File, maxBytes: Long): Boolean {
            downloads += url
            val bytes = served[url] ?: return false
            dest.writeBytes(bytes)
            return true
        }
    }

    private val registry = FakeRegistry()
    private val access = FakeAccess()
    private var served: ByteArray? = null
    private var truncated = false
    private lateinit var oldRegistry: SubscriptionManager.SourceRegistry
    private lateinit var oldLegacy: (String, ((Long, Long) -> Unit)?) -> NetworkExecutor.HeadFetch?
    private var oldAccess: AnipReleaseChannel.Access? = null
    private lateinit var oldRaster: AnipSnapshotBuilder.IconRasterizer
    private lateinit var oldStrings: (android.content.Context, Int, Array<out Any?>) -> String

    private val picpUrl = "http://127.0.0.1/picp.zip"
    private val anipUrl = "http://127.0.0.1/anip.zip"
    private val picp: ByteArray
    private val anip: ByteArray = AnipZipFixtures.build(
        root = "", iconsDir = false,
        categories = listOf(AnipZipFixtures.Category("app", listOf(AnipZipFixtures.Declared("com.a"), AnipZipFixtures.Declared("com.b"))))
    )

    init {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("themes/default/icons/com.example.app/1.png")); zos.write("png".toByteArray()); zos.closeEntry()
            zos.putNextEntry(ZipEntry("themes/dark/icons/com.example.app/1.png")); zos.write("png".toByteArray()); zos.closeEntry()
        }
        picp = out.toByteArray()
    }

    @Before
    fun setUp() {
        PreferenceManager.initForTest(InMemoryPrefs())
        oldRegistry = SubscriptionManager.registry
        oldLegacy = SubscriptionManager.legacyFetch
        oldAccess = SubscriptionManager.releaseAccess
        oldRaster = SubscriptionManager.svgRasterizer
        oldStrings = SubscriptionManager.strings
        SubscriptionManager.registry = registry
        SubscriptionManager.releaseAccess = access
        SubscriptionManager.svgRasterizer = AnipSnapshotBuilder.NO_RASTERIZER
        SubscriptionManager.strings = { _, id, _ -> "#$id" }
        SubscriptionManager.legacyFetch = { _, _ -> served?.let { NetworkExecutor.HeadFetch(it, truncated) } }
        access.served[anipUrl] = anip
        access.served[picpUrl] = picp
    }

    @After
    fun restore() {
        SubscriptionManager.registry = oldRegistry
        SubscriptionManager.legacyFetch = oldLegacy
        SubscriptionManager.releaseAccess = oldAccess
        SubscriptionManager.svgRasterizer = oldRaster
        SubscriptionManager.strings = oldStrings
    }

    private fun custom(id: String, url: String, format: SourceFormat): String {
        registry.sources[id] = Source(url, format, custom = true)
        registry.active = id
        return id
    }

    private fun run(): SubscriptionManager.SyncResult {
        val result = CompletableDeferred<SubscriptionManager.SyncResult>()
        val files = tmp.newFolder()   // 每次调用一个新目录（同一个测试里可能同步多次）
        SubscriptionManager.sync(FakeFilesContext(files), onResult = { result.complete(it) })
        return kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(10_000) { result.await() } }
    }

    private fun assertMessage(r: SubscriptionManager.SyncResult, resId: Int) =
        assertEquals("#$resId", r.errorMessage)

    @Test
    fun `a zip registered as legacy json that is really a PICP bundle is re-registered and not downloaded here`() {
        val id = custom("c1", picpUrl, SourceFormat.LEGACY_JSON)
        served = picp
        val r = run()
        assertFalse(r.success)
        assertEquals(SourceFormat.PICP_ZIPBALL, r.formatRepaired)
        assertMessage(r, R.string.sync_source_is_picp)
        assertEquals(listOf(Triple(id, SourceFormat.LEGACY_JSON, SourceFormat.PICP_ZIPBALL)), registry.repairs)
        assertEquals(SourceFormat.PICP_ZIPBALL, registry.format(id))
        assertTrue("no archive download for a PICP bundle", access.downloads.isEmpty())
        assertNull("nothing was synced here", r.usedFormat)
    }

    @Test
    fun `only the head of a huge PICP bundle is enough`() {
        // 整库几百 MB，超过旧版规则源的上限：只拿到开头一段，也要认得出来
        custom("c1", picpUrl, SourceFormat.LEGACY_JSON)
        served = picp.copyOf(80)
        truncated = true
        val r = run()
        assertEquals(SourceFormat.PICP_ZIPBALL, r.formatRepaired)
        assertEquals(1, registry.repairs.size)
    }

    @Test
    fun `a zip registered as legacy json that is really an ANIP bundle is re-registered and the sync finishes right away`() {
        val id = custom("c2", anipUrl, SourceFormat.LEGACY_JSON)
        served = anip
        val r = run()
        assertTrue(r.success)
        assertEquals(2, r.iconCount)
        assertNull(r.formatRepaired)
        assertEquals(listOf(Triple(id, SourceFormat.LEGACY_JSON, SourceFormat.ANIP_BUNDLE)), registry.repairs)
        assertEquals(SourceFormat.ANIP_BUNDLE, registry.format(id))
        assertEquals(listOf(anipUrl), access.downloads)   // 修复之后按新格式下了一次归档
        // 收尾按同步实际走的格式（盲审 W-1）：发起前算的是 LEGACY_JSON，照它收尾会把旧版规则文件导进去
        assertEquals(SourceFormat.ANIP_BUNDLE, r.usedFormat)
    }

    @Test
    fun `an unknown zip or an html page changes nothing`() {
        custom("c3", "http://127.0.0.1/other.zip", SourceFormat.LEGACY_JSON)
        served = zipOf("readme.txt" to "hi", "lib/x.jar" to "")
        val r1 = run()
        assertFalse(r1.success)
        assertNull(r1.formatRepaired)
        assertMessage(r1, R.string.sync_invalid_data)
        assertTrue(registry.repairs.isEmpty())

        // 认不出的 zip、又超过了上限（只拿到开头）：与带上限的取字节同一个结局——下载失败，不是数据无效
        served = zipOf("readme.txt" to "hi", "lib/x.jar" to "").copyOf(40)
        truncated = true
        val r1b = run()
        assertMessage(r1b, R.string.sync_download_failed)
        assertNull(r1b.formatRepaired)
        truncated = false

        served = "<!DOCTYPE html><html>404</html>".toByteArray()
        val r2 = run()
        assertNull(r2.formatRepaired)
        assertMessage(r2, R.string.sync_invalid_data)
        assertTrue(registry.repairs.isEmpty())
    }

    @Test
    fun `real legacy json is left alone`() {
        custom("c4", "http://127.0.0.1/old.json", SourceFormat.LEGACY_JSON)
        served = """[{"packageName":"com.a","iconBitmap":"AA=="}]""".toByteArray()
        val r = run()
        // org.json 在 JVM 里是桩，这里走到「数据无效」为止；要验的是没有改格式
        assertNull(r.formatRepaired)
        assertTrue(registry.repairs.isEmpty())
    }

    @Test
    fun `a download failure does not repair anything`() {
        custom("c5", "http://127.0.0.1/gone.zip", SourceFormat.LEGACY_JSON)
        served = null
        val r = run()
        assertFalse(r.success)
        assertMessage(r, R.string.sync_download_failed)
        assertTrue(registry.repairs.isEmpty())
    }

    @Test
    fun `an ANIP-registered source whose archive is a PICP bundle is re-registered when the sync is rejected`() {
        val id = custom("c6", picpUrl, SourceFormat.ANIP_BUNDLE)
        val r = run()
        assertFalse(r.success)
        assertEquals(SourceFormat.PICP_ZIPBALL, r.formatRepaired)
        assertMessage(r, R.string.sync_source_is_picp)
        assertEquals(listOf(Triple(id, SourceFormat.ANIP_BUNDLE, SourceFormat.PICP_ZIPBALL)), registry.repairs)
        assertEquals(listOf(picpUrl), access.downloads)
    }

    @Test
    fun `a matching registration changes nothing`() {
        custom("c7", anipUrl, SourceFormat.ANIP_BUNDLE)
        val r = run()
        assertTrue(r.success)
        assertEquals(2, r.iconCount)
        assertTrue(registry.repairs.isEmpty())
        assertEquals(SourceFormat.ANIP_BUNDLE, r.usedFormat)
    }

    @Test
    fun `built-in sources never take part`() {
        registry.sources["ania_raw"] = Source(picpUrl, SourceFormat.LEGACY_JSON, custom = false)
        registry.active = "ania_raw"
        served = picp
        val r = run()
        assertNull(r.formatRepaired)
        assertTrue(registry.repairs.isEmpty())
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos -> entries.forEach { (name, text) -> zos.putNextEntry(ZipEntry(name)); zos.write(text.toByteArray()); zos.closeEntry() } }
        return out.toByteArray()
    }
}
