package io.github.deserthouse.opticon.engine

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * IconLibEngine —— Icon library lookup engine (memory-safe)
 *
 * Architecture change (batch 3 memory optimization):
 *   - Discarded HashMap<String, IconLibEntry> holding Base64 permanently.
 *   - Download JSON —— immediately decode Base64 —— write to filesDir/fankes_cache/{pkg}.png.
 *   - Only keep lightweight HashMap<String, IconLibMeta> (appName/contributor etc.).
 *   - lookup() changed from HashMap lookup to O(1) File.exists() + decodeFile.
 *   - L1 LRU cache for hot icons (<=20 entries), L2 = disk PNG (primary storage).
 *
 * Data source: https://github.com/fankes/AndroidNotifyIconAdapt (AGPL-3.0)
 */
object IconLibEngine {

    private const val TAG = "OptIcon/IconLibEngine"
    private const val ICON_SIZE_PX_TARGET = 96
    private const val L1_CACHE_MAX_ENTRIES = 20

    /** Cache dir name — public so sync writers (AnipSync) share the layout. */
    const val CACHE_DIR_ACCESSIBLE = "fankes_cache"
    private const val CACHE_DIR = CACHE_DIR_ACCESSIBLE
    private const val META_FILE = "meta.json"

    /** 库目录里的来源标记：存在 = 目录内容来自旧版（Legacy JSON）规则。整目录切换会把它带走。 */
    const val LEGACY_ORIGIN_FILE = "legacy_rules.origin"

    // Lightweight metadata (no Base64)
    data class IconLibMeta(
        val appName: String = "",
        val contributorName: String = "",
        val isEnabled: Boolean = true
    )

    // State
    private var isInitialized = false
    private var cacheDir: File? = null
    private val lock = ReentrantReadWriteLock()

    // Lightweight index: only appName/contributor (no Base64)
    private val metaIndex = HashMap<String, IconLibMeta>(800)

    // L1 bitmap cache
    private var l1Cache: LruCache<String, Bitmap>? = null

    /**
     * Initialize from disk cache files.
     * Called after SubscriptionManager downloads and decodes the JSON.
     */
    fun initializeFromFiles(context: Context, cacheFiles: List<File>): Boolean {
        lock.write {
            // 读取路径恢复（修复批 X-07）：先收敛上次切换的中间态，再确保目录存在。
            // 顺序不能反——中间态下先建目录，会把完好的旧版困在备份里。
            cacheDir = File(context.filesDir, CACHE_DIR).also { RuleLibrary.ensureDir(it) }
            l1Cache = LruCache(L1_CACHE_MAX_ENTRIES)

            // Rebuild meta index from disk
            val metaFile = File(cacheDir, META_FILE)
            if (metaFile.exists()) {
                try {
                    val json = JSONObject(metaFile.readText(Charsets.UTF_8))
                    val arr = json.optJSONArray("apps") ?: JSONArray()
                    metaIndex.clear()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val pkg = obj.getString("packageName")
                        metaIndex[pkg] = IconLibMeta(
                            appName = obj.optString("appName", ""),
                            contributorName = obj.optString("contributorName", ""),
                            isEnabled = obj.optBoolean("isEnabled", true)
                        )
                    }
                } catch (e: Exception) {
                    metaIndex.clear()
                }
            }

            isInitialized = true
        }
        return true
    }

    /** 清空内存索引。磁盘上没有可加载的东西时调用——保证内存里不残留上一次的内容。 */
    fun clearMemory() {
        lock.write {
            metaIndex.clear()
            l1Cache = null
            isInitialized = false
        }
    }

    /** True when a previously synced meta.json exists (ANIP direct-write).
     *  启动时最先被调用的读取入口——在这里收敛上次切换留下的中间态。 */
    fun hasMetaIndex(context: Context): Boolean {
        val dir = File(context.filesDir, CACHE_DIR_ACCESSIBLE)
        RuleLibrary.prepareForRead(dir)
        return File(dir, META_FILE).exists()
    }

    /** 这个进程里是否已经载入过一份规则库（规则库快照或旧版规则）。false = 这台设备上还没同步过——
     *  与 [hasIcon] 分开回答：没同步过和库里没有这个应用，给用户的下一步不一样（OI26-03）。 */
    fun isLoaded(): Boolean = lock.read { isInitialized }

    fun hasIcon(packageName: String): Boolean {
        if (!isInitialized) return false
        return lock.read {
            val dir = cacheDir ?: return@read false
            File(dir, "$packageName.png").exists()
        }
    }

    fun lookup(packageName: String): Bitmap? {
        if (!isInitialized) return null
        return lock.read {
            // L1 cache check
            l1Cache?.get(packageName)?.let { return@read it }

            // L2 disk read
            val dir = cacheDir ?: return@read null
            val file = File(dir, "$packageName.png")
            if (!file.exists()) return@read null

            // 两遍解码，长边不超过 DecodeBudget.LOOKUP_MAX_SIDE：规则库里的位图只有字节上限，
            // 尺寸异常大的直接解码会抛 OutOfMemoryError，下面的 catch 接不住（对抗自查，2026-11-29）
            try {
                val bitmap = DecodeBudget.decode(file, DecodeBudget.LOOKUP_MAX_SIDE) ?: return@read null
                l1Cache?.put(packageName, bitmap)
                bitmap
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * 旧版规则就地写入之后，要在库目录里留下的两样东西：
     *  - 来源标记：库目录里现在是旧版（Legacy JSON）规则。规则库（ANIP）同步是整目录切换，标记随之消失——
     *    下一次旧版同步即使内容没变，也知道要重新落库（SubscriptionManager.needsApply）。
     *  - 作废版本记录（source.json）：就地写入之后目录里已经不是规则库同步留下的那份快照，记录留着的话，
     *    下一次规则库同步会因为「上游标签没变」判成已是最新，库里却还是旧版规则的内容（盲审 BU-05）。
     * 纯文件操作，单测用临时目录就能测。
     */
    internal fun markLegacyInPlace(dir: File, iconsWritten: Int) {
        try { File(dir, RuleLibrary.SOURCE_FILE).delete() } catch (_: Exception) { }
        if (iconsWritten > 0) {
            try { File(dir, LEGACY_ORIGIN_FILE).writeText("legacy", Charsets.UTF_8) } catch (_: Exception) { }
        }
    }

    fun getMeta(packageName: String): IconLibMeta? = lock.read { metaIndex[packageName] }

    fun getIndexedCount(): Int = lock.read { metaIndex.size }

    /**
     * Decode and persist a single JSON download: parse Base64 icons —— write PNG files,
     * then GC the JSON object.
     */
    fun ingestJson(context: Context, jsonString: String): Int {
        // 旧版规则文件是就地写入的，不经过快照切换；进入前同样先收敛中间态
        val dir = File(context.filesDir, CACHE_DIR).also { RuleLibrary.ensureDir(it) }
        // Make directory world-traversable for SystemUI hook access
        dir.setExecutable(true, false)
        dir.setReadable(true, false)
        var count = 0

        try {
            val s = jsonString.trim()
            val apps = if (s.startsWith("[")) JSONArray(s)
            else JSONObject(s).optJSONArray("apps") ?: JSONArray()
            val metaArr = JSONArray()

            for (i in 0 until apps.length()) {
                val obj = apps.getJSONObject(i)
                val pkg = obj.getString("packageName")
                // Validate package name format to prevent path traversal
                if (!pkg.matches(Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)*$"))) continue
                val b64 = obj.optString("iconBitmap", "").ifBlank { obj.optString("iconBase64", "") }
                val appName = obj.optString("appName", "")
                val contributor = obj.optString("contributorName", "")
                val enabled = obj.optBoolean("isEnabled", true)

                // Decode Base64 —— write PNG
                if (b64.isNotBlank()) {
                    try {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val pngFile = File(dir, "$pkg.png")
                        pngFile.writeBytes(bytes)
                        pngFile.setReadable(true, false) // World-readable for SystemUI
                        count++
                    } catch (_: Exception) { }
                }

                // Save meta entry
                val metaObj = JSONObject().apply {
                    put("packageName", pkg)
                    put("appName", appName)
                    put("contributorName", contributor)
                    put("isEnabled", enabled)
                }
                metaArr.put(metaObj)
            }

            // Persist meta index
            val metaJson = JSONObject().apply { put("apps", metaArr) }
            File(dir, META_FILE).writeText(metaJson.toString(), Charsets.UTF_8)
            markLegacyInPlace(dir, count)

            // Rebuild in-memory meta index (lightweight, no Base64)
            lock.write {
                cacheDir = dir
                metaIndex.clear()
                for (i in 0 until metaArr.length()) {
                    val obj = metaArr.getJSONObject(i)
                    metaIndex[obj.getString("packageName")] = IconLibMeta(
                        appName = obj.optString("appName", ""),
                        contributorName = obj.optString("contributorName", ""),
                        isEnabled = obj.optBoolean("isEnabled", true)
                    )
                }
                l1Cache = LruCache(L1_CACHE_MAX_ENTRIES)
                isInitialized = true
            }

        } catch (e: Exception) {
            android.util.Log.e(TAG, "ingestJson failed: ${e.message}", e)
        }

        return count
    }
}
