package io.github.deserthouse.opticon.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.deserthouse.opticon.engine.AutoUpdateReconcile
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.engine.SharedIconStore

/**
 * PreferenceManager — 模块配置持久化 (5 方案并列 + 云端订阅)
 *
 * 每应用配置：策略方法 / Master Switch / 算法参数 / 自定义路径 / 方案6分支
 * 全局配置：日志 / 预测性返回 / Emoji彩蛋 / 订阅池
 */
object PreferenceManager {

    private const val PREFS_NAME = "optcon_prefs"

    // per-app keys
    private const val KEY_METHOD_PREFIX = "method_"
    private const val KEY_METHOD_ENABLED_PREFIX = "method_enabled_"
    private const val KEY_MANUAL_BRANCH_PREFIX = "manual_branch_"
    private const val KEY_CUSTOM_PATH_PREFIX = "custom_path_"
    private const val KEY_MATERIAL_ICON_PREFIX = "material_icon_"
    private const val KEY_EMOJI_TEXT_PREFIX = "emoji_text_"
    private const val KEY_SCALE_PREFIX = "scale_"
    private const val KEY_THRESHOLD_PREFIX = "threshold_"
    private const val KEY_OFFSET_X_PREFIX = "offset_x_"
    private const val KEY_OFFSET_Y_PREFIX = "offset_y_"
    private const val KEY_RADIUS_PREFIX = "radius_"

    // global keys
    private const val KEY_GLOBAL_VERBOSE_LOG = "global_verbose_log"
    private const val KEY_AUTO_LIB_UPDATE = "auto_lib_update"
    private const val KEY_PICP_SIZE_CONFIRMED = "picp_size_confirmed"
    private const val KEY_GLOBAL_DYNAMIC_COLOR = "global_dynamic_color"
    private const val KEY_GLOBAL_SHOW_TUNING = "global_show_tuning"
    private const val KEY_EMOJI_UNLOCKED = "emoji_unlocked"
    private const val KEY_SHADE_ICON_MODE = "shade_icon_mode"
    private const val KEY_RAMBLE_EXTRA_SHOWN = "ramble_extra_shown"
    private const val KEY_AI_CONFIG = "ai_config"
    private const val KEY_SUBSCRIPTION_URLS = "subscription_urls"

    private var prefs: SharedPreferences? = null

    /** JVM 单测注入假 SharedPreferences（RepositoryLegacyTest）；生产路径禁用 */
    internal fun initForTest(p: SharedPreferences) {
        prefs = p
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        modulePrefs = context.getSharedPreferences(MODULE_PREFS_NAME, Context.MODE_PRIVATE)
        ctxRef = java.lang.ref.WeakReference(context.applicationContext)
        // 启动时对账选中指针（修复批 X-14）：悬空的、或指向已不在对应列表里的源的指针，
        // 回到内置源。此前只有删除源时会校正。
        try {
            reconcileActivePointers()
        } catch (_: Exception) {}
        // Ensure master_switch file exists and is world-readable
        try {
            val file = java.io.File(context.filesDir, "master_switch")
            if (!file.exists()) {
                file.writeText(if (isModuleEnabled()) "true" else "false")
            }
            file.setReadable(true, false)
            context.filesDir.setExecutable(true, false)
            context.filesDir.setReadable(true, false)
        } catch (_: Exception) {}
        // Production channel bootstrap: mirror master_switch into the shared
        // Downloads dir on first launch (idempotent, off main thread) so the
        // SystemUI hook can read it without touching filesDir.
        Thread {
            try {
                val ctx = context.applicationContext
                val shared = io.github.deserthouse.opticon.engine.SharedIconStore.masterSwitchFile()
                val needWrite = !shared.exists() ||
                    (shared.readText().trim() != if (isModuleEnabled()) "true" else "false")
                if (needWrite) {
                    io.github.deserthouse.opticon.engine.SharedIconStore.writeMasterSwitch(ctx, isModuleEnabled())
                }
            } catch (_: Exception) {}
            // 自动更新开关的对账（修复批 X-05 关联项）：双向，以应用内偏好为事实源
            try {
                reconcileAutoLibUpdate(context.applicationContext)
            } catch (_: Exception) {}
        }.start()
    }

    // ━━━ 3 strategies ━━━

    private const val KEY_STRATEGY_PREFIX = "strategy_"

    fun getStrategy(pkgName: String): io.github.deserthouse.opticon.ui.state.IconStrategy {
        val value = prefs?.getString("$KEY_STRATEGY_PREFIX$pkgName", null) ?: return io.github.deserthouse.opticon.ui.state.IconStrategy.FANKES
        return runCatching { io.github.deserthouse.opticon.ui.state.IconStrategy.valueOf(value) }
            .getOrDefault(io.github.deserthouse.opticon.ui.state.IconStrategy.FANKES)
    }

    fun setStrategy(pkgName: String, strategy: io.github.deserthouse.opticon.ui.state.IconStrategy) {
        prefs?.edit { putString("$KEY_STRATEGY_PREFIX$pkgName", strategy.name) }
    }

    // ━━━ OI-05: full per-app branch persistence (sub-strategy / algo source / pack) ━━━

    fun getAssetSubStrategy(pkgName: String): String? =
        prefs?.getString("asset_sub_$pkgName", null)

    fun setAssetSubStrategy(pkgName: String, value: String?) {
        prefs?.edit { if (value == null) remove("asset_sub_$pkgName") else putString("asset_sub_$pkgName", value) }
    }

    fun getAlgoSource(pkgName: String): String? =
        prefs?.getString("algo_source_$pkgName", null)

    fun setAlgoSource(pkgName: String, value: String?) {
        prefs?.edit { if (value == null) remove("algo_source_$pkgName") else putString("algo_source_$pkgName", value) }
    }

    fun getSelectedIconPack(pkgName: String): String? =
        prefs?.getString("icon_pack_$pkgName", null)

    fun getSelectedPackDrawable(pkgName: String): String? =
        prefs?.getString("pack_drawable_$pkgName", null)

    fun setSelectedIconPack(pkgName: String, packPkg: String?, drawable: String?) {
        prefs?.edit {
            if (packPkg == null) { remove("icon_pack_$pkgName"); remove("pack_drawable_$pkgName") }
            else { putString("icon_pack_$pkgName", packPkg); putString("pack_drawable_$pkgName", drawable ?: "") }
        }
    }

    // ━━━ 图标策略方法 (5 方案 + 智能全自动) ━━━

    fun getMethod(pkgName: String): IconMethod {
        val value = prefs?.getString("$KEY_METHOD_PREFIX$pkgName", null) ?: return IconMethod.AUTO
        return runCatching { IconMethod.valueOf(value) }.getOrDefault(IconMethod.AUTO)
    }

    fun setMethod(pkgName: String, method: IconMethod) {
        prefs?.edit { putString("$KEY_METHOD_PREFIX$pkgName", method.name) }
    }

    fun isMethodEnabled(pkgName: String): Boolean =
        prefs?.getBoolean("$KEY_METHOD_ENABLED_PREFIX$pkgName", false) ?: false

    fun setMethodEnabled(pkgName: String, enabled: Boolean) {
        prefs?.edit { putBoolean("$KEY_METHOD_ENABLED_PREFIX$pkgName", enabled) }
    }

    // ━━━ F1-2: 配置批量提交（AppIconConfigRepository 单 Editor 事务） ━━

    /** 单 Editor 事务写入一批键；commit()（同步）返回值即写入成败（IO 线程调用）。 */
    fun editConfig(commit: (SharedPreferences.Editor) -> Unit): Boolean = try {
        val p = prefs ?: return false
        val editor = p.edit()
        commit(editor)
        editor.commit()
    } catch (_: Exception) {
        false
    }

    fun hasStrategyKey(pkgName: String): Boolean = prefs?.contains("strategy_$pkgName") == true

    /** 旧版方案键（IconMethod 时代），legacy 迁移判据用 */
    fun getLegacyMethodRaw(pkgName: String): String? = prefs?.getString("$KEY_METHOD_PREFIX$pkgName", null)

    /** C10：显式 enabled 键存在性——legacy 迁移时用户明确的开关值优先于映射默认 */
    fun hasExplicitEnabledKey(pkgName: String): Boolean = prefs?.contains("$KEY_METHOD_ENABLED_PREFIX$pkgName") == true

    /** RB-2：全部已提交 custom_path 值快照（AssetRepository 孤儿判定的引用集）。 */
    fun allCustomIconPaths(): Set<String> = try {
        val out = HashSet<String>()
        prefs?.all?.forEach { (k, v) ->
            if (k.startsWith(KEY_CUSTOM_PATH_PREFIX) && v is String && v.isNotBlank()) out.add(v)
        }
        out
    } catch (_: Exception) {
        emptySet()
    }

    /** 批 W3：全部「已启用自定义图标」的包名（遍历已提交配置时用）。按字典序，结果稳定。 */
    fun enabledPackages(): List<String> = try {
        val out = ArrayList<String>()
        prefs?.all?.forEach { (k, v) ->
            if (k.startsWith(KEY_METHOD_ENABLED_PREFIX) && v == true) out.add(k.removePrefix(KEY_METHOD_ENABLED_PREFIX))
        }
        out.sorted()
    } catch (_: Exception) {
        emptyList()
    }

    // 键名访问器：批量写入与逐键方法必须保持同一拼写
    fun keyStrategy(pkg: String) = "strategy_$pkg"
    fun keyMethodEnabled(pkg: String) = "$KEY_METHOD_ENABLED_PREFIX$pkg"
    fun keyAssetSub(pkg: String) = "asset_sub_$pkg"
    fun keyAlgoSource(pkg: String) = "algo_source_$pkg"
    fun keyIconPack(pkg: String) = "icon_pack_$pkg"
    fun keyPackDrawable(pkg: String) = "pack_drawable_$pkg"
    fun keyCustomPath(pkg: String) = "$KEY_CUSTOM_PATH_PREFIX$pkg"
    fun keyMaterialIcon(pkg: String) = "$KEY_MATERIAL_ICON_PREFIX$pkg"
    fun keyEmojiText(pkg: String) = "$KEY_EMOJI_TEXT_PREFIX$pkg"
    fun keyScale(pkg: String) = "$KEY_SCALE_PREFIX$pkg"
    fun keyThreshold(pkg: String) = "$KEY_THRESHOLD_PREFIX$pkg"
    fun keyOffsetX(pkg: String) = "$KEY_OFFSET_X_PREFIX$pkg"
    fun keyOffsetY(pkg: String) = "$KEY_OFFSET_Y_PREFIX$pkg"
    fun keyRadius(pkg: String) = "$KEY_RADIUS_PREFIX$pkg"

    // ━━━ 方案 6 子分支 ━━━

    fun getManualBranch(pkgName: String): ManualBranch {
        val value = prefs?.getString("$KEY_MANUAL_BRANCH_PREFIX$pkgName", null)
            ?: return ManualBranch.LOCAL_FILE
        return runCatching { ManualBranch.valueOf(value) }.getOrDefault(ManualBranch.LOCAL_FILE)
    }

    fun setManualBranch(pkgName: String, branch: ManualBranch) {
        prefs?.edit { putString("$KEY_MANUAL_BRANCH_PREFIX$pkgName", branch.name) }
    }

    fun getCustomIconPath(pkgName: String): String? =
        prefs?.getString("$KEY_CUSTOM_PATH_PREFIX$pkgName", null)

    fun setCustomIconPath(pkgName: String, path: String?) {
        prefs?.edit { putString("$KEY_CUSTOM_PATH_PREFIX$pkgName", path) }
    }

    fun getMaterialIconName(pkgName: String): String? =
        prefs?.getString("$KEY_MATERIAL_ICON_PREFIX$pkgName", null)

    fun setMaterialIconName(pkgName: String, name: String?) {
        prefs?.edit { putString("$KEY_MATERIAL_ICON_PREFIX$pkgName", name) }
    }

    fun getEmojiText(pkgName: String): String? =
        prefs?.getString("$KEY_EMOJI_TEXT_PREFIX$pkgName", null)

    fun setEmojiText(pkgName: String, text: String?) {
        prefs?.edit { putString("$KEY_EMOJI_TEXT_PREFIX$pkgName", text) }
    }

    // ━━━ 算法参数（保留 scale/threshold，其余隐藏）━━━

    fun getScale(pkgName: String): Float =
        prefs?.getFloat("$KEY_SCALE_PREFIX$pkgName", RedrawParams.DEFAULT_SCALE)
            ?: RedrawParams.DEFAULT_SCALE

    fun setScale(pkgName: String, value: Float) {
        prefs?.edit { putFloat("$KEY_SCALE_PREFIX$pkgName", value) }
    }

    fun getThreshold(pkgName: String): Int =
        prefs?.getInt("$KEY_THRESHOLD_PREFIX$pkgName", RedrawParams.DEFAULT_THRESHOLD)
            ?: RedrawParams.DEFAULT_THRESHOLD

    fun setThreshold(pkgName: String, value: Int) {
        prefs?.edit { putInt("$KEY_THRESHOLD_PREFIX$pkgName", value) }
    }

    fun getOffsetX(pkgName: String): Float =
        prefs?.getFloat("$KEY_OFFSET_X_PREFIX$pkgName", 0f) ?: 0f

    fun getOffsetY(pkgName: String): Float =
        prefs?.getFloat("$KEY_OFFSET_Y_PREFIX$pkgName", 0f) ?: 0f

    fun getRadius(pkgName: String): Float =
        prefs?.getFloat("$KEY_RADIUS_PREFIX$pkgName", 0f) ?: 0f

    fun setOffsetX(pkgName: String, value: Float) {
        prefs?.edit { putFloat("$KEY_OFFSET_X_PREFIX$pkgName", value) }
    }

    fun setOffsetY(pkgName: String, value: Float) {
        prefs?.edit { putFloat("$KEY_OFFSET_Y_PREFIX$pkgName", value) }
    }

    fun setRadius(pkgName: String, value: Float) {
        prefs?.edit { putFloat("$KEY_RADIUS_PREFIX$pkgName", value) }
    }

    // ━━━ AI 配置 ━━━

    data class AIConfig(
        val baseUrl: String = "",
        val apiKey: String = "",
        val model: String = "gemini-2.5-flash-image",
        val prompt: String = ""
    )

    fun getAIConfig(): AIConfig {
        val raw = prefs?.getString(KEY_AI_CONFIG, null) ?: return AIConfig()
        return try {
            val obj = org.json.JSONObject(raw)
            AIConfig(
                baseUrl = obj.optString("baseUrl", ""),
                apiKey = obj.optString("apiKey", ""),
                model = obj.optString("model", "gemini-2.5-flash-image"),
                prompt = obj.optString("prompt", "")
            )
        } catch (_: Exception) { AIConfig() }
    }

    fun setAIConfig(config: AIConfig) {
        val obj = org.json.JSONObject().apply {
            put("baseUrl", config.baseUrl); put("apiKey", config.apiKey)
            put("model", config.model); put("prompt", config.prompt)
        }
        prefs?.edit { putString(KEY_AI_CONFIG, obj.toString()) }
    }

    // ━━━ 模块总开关（独立文件 module_settings，供 XSharedPreferences 跨进程读取）━━━

    private const val MODULE_PREFS_NAME = "module_settings"
    private var modulePrefs: SharedPreferences? = null
    private const val KEY_MODULE_ENABLED = "is_enabled"

    fun isModuleEnabled(): Boolean =
        modulePrefs?.getBoolean(KEY_MODULE_ENABLED, true) ?: true

    /** @return the shared-dir path on success, null when the cross-process
     *  write failed — the caller MUST surface that (a silently lost "off"
     *  leaves the hook replacing icons the user asked to stop). */
    fun setModuleEnabled(enabled: Boolean): Boolean {
        modulePrefs?.edit { putBoolean(KEY_MODULE_ENABLED, enabled) }
        // Also write a world-readable file for cross-process read by SystemUI hook
        return try {
            val ctx = ctxRef?.get() ?: return false
            val file = java.io.File(ctx.filesDir, "master_switch")
            file.writeText(if (enabled) "true" else "false")
            file.setReadable(true, false)
            // Production channel: mirror to shared Downloads dir (readable by SystemUI)
            io.github.deserthouse.opticon.engine.SharedIconStore.writeMasterSwitch(ctx, enabled) != null
        } catch (_: Exception) {
            false
        }
    }

    private var ctxRef: java.lang.ref.WeakReference<Context>? = null

    // ━━━ 全局配置 ━━━

    fun isVerboseLogging(): Boolean =
        prefs?.getBoolean(KEY_GLOBAL_VERBOSE_LOG, false) ?: false

    fun setVerboseLogging(enabled: Boolean) {
        prefs?.edit { putBoolean(KEY_GLOBAL_VERBOSE_LOG, enabled) }
    }

    // ━━━ 批 SYNC V5：规则库后台自动更新（默认关） ━━━
    // prefs 是 App 侧 UI 的事实源；hook 进程读的是 SharedIconStore 写出的
    // auto_lib_update.opticon 文件（SystemUI 读不到本模块 prefs）。
    // 两处的写入由 SettingsViewModel.setAutoLibUpdate 联动执行：先写文件、成功才落偏好。

    fun isAutoLibUpdate(): Boolean =
        prefs?.getBoolean(KEY_AUTO_LIB_UPDATE, false) ?: false

    fun setAutoLibUpdate(enabled: Boolean) {
        prefs?.edit { putBoolean(KEY_AUTO_LIB_UPDATE, enabled) }
    }

    /**
     * 自动更新开关两通道对账（判定在 AutoUpdateReconcile）。在后台线程调用——
     * 读写共享目录。应用启动时与进入设置页时各做一次，幂等。
     */
    internal fun reconcileAutoLibUpdate(ctx: Context): AutoUpdateReconcile.Outcome {
        val shared = io.github.deserthouse.opticon.engine.SharedIconStore.readAutoLibUpdate()
        val desired = AutoUpdateReconcile.desiredSharedFile(prefEnabled = isAutoLibUpdate(), sharedEnabled = shared)
            ?: return if (shared == null) AutoUpdateReconcile.Outcome.UNKNOWN else AutoUpdateReconcile.Outcome.CONSISTENT
        val written = io.github.deserthouse.opticon.engine.SharedIconStore.writeAutoLibUpdate(ctx, desired) != null
        return if (written) AutoUpdateReconcile.Outcome.FIXED else AutoUpdateReconcile.Outcome.UNKNOWN
    }

    // ━━━ 应用图标库首次同步前的体积确认（修复批 X-09）━━━
    // 用户确认过一次之后不再弹。

    fun isPicpSizeConfirmed(): Boolean =
        prefs?.getBoolean(KEY_PICP_SIZE_CONFIRMED, false) ?: false

    fun setPicpSizeConfirmed(confirmed: Boolean) {
        prefs?.edit { putBoolean(KEY_PICP_SIZE_CONFIRMED, confirmed) }
    }

    /** App 自身主题动态取色（Material You）。默认开；关=品牌靛蓝金色板。 */
    fun isDynamicColor(): Boolean =
        prefs?.getBoolean(KEY_GLOBAL_DYNAMIC_COLOR, true) ?: true

    fun setDynamicColor(enabled: Boolean) {
        prefs?.edit { putBoolean(KEY_GLOBAL_DYNAMIC_COLOR, enabled) }
    }

    /** 策略卡微调选项可见性（2026-09-25 用户裁决：默认关=三级策略全自动）。 */
    fun isTuningOptionsVisible(): Boolean =
        prefs?.getBoolean(KEY_GLOBAL_SHOW_TUNING, false) ?: false

    fun setTuningOptionsVisible(visible: Boolean) {
        prefs?.edit { putBoolean(KEY_GLOBAL_SHOW_TUNING, visible) }
    }

    // ━━━ 彩蛋 ━━━

    fun isEmojiUnlocked(): Boolean =
        prefs?.getBoolean(KEY_EMOJI_UNLOCKED, false) ?: false

    fun setEmojiUnlocked(unlocked: Boolean) {
        prefs?.edit { putBoolean(KEY_EMOJI_UNLOCKED, unlocked) }
    }

    // ━━━ Shade row icon mode (Android 17+ dropdown area) ━━━
    // "app" = app icon wherever the app has one (the system's decision, plus
    // apps that declare preferSmallIcon) · "notif" = small icon everywhere ·
    // "pref" = the system's decision, always. See ShadeIconDecision.
    // Mirrored to the shared dir so the SystemUI hook can read it.

    fun getShadeAppIconMode(): String =
        prefs?.getString(KEY_SHADE_ICON_MODE, "app") ?: "app"

    fun setShadeAppIconMode(context: Context, mode: String) {
        prefs?.edit { putString(KEY_SHADE_ICON_MODE, mode) }
        try {
            SharedIconStore.writeShadeIconMode(context, mode)
        } catch (_: Exception) {}
    }

    fun isRambleExtraShown(): Boolean =
        prefs?.getBoolean(KEY_RAMBLE_EXTRA_SHOWN, false) ?: false

    fun setRambleExtraShown(shown: Boolean) {
        prefs?.edit { putBoolean(KEY_RAMBLE_EXTRA_SHOWN, shown) }
    }

    // ━━━ 订阅源管理 ━━━

    /** 订阅源数据类（批 SYNC V3：+format 路由字段） */
    data class SubscriptionSource(
        val id: String,
        val name: String,
        val url: String,
        val description: String = "",
        val isBuiltin: Boolean = false,
        val format: io.github.deserthouse.opticon.domain.SourceFormat =
            io.github.deserthouse.opticon.domain.SourceFormat.LEGACY_JSON
    )

    /** 内置源 — 只保留 GitHub Raw 直连（无需授权）。
     *  id "ania_raw" 为历史遗留内部标识（老用户已存偏好），实际已指向 ANIP。 */
    val BUILTIN_ANIA_SOURCES = listOf(
        SubscriptionSource("ania_raw", "Android 通知图标项目（ANIP，原 AndroidNotifyIconAdapt）",
            io.github.deserthouse.opticon.engine.AnipSync.BASE,
            "", true, io.github.deserthouse.opticon.domain.SourceFormat.ANIP_BUNDLE),
    )

    /** PICP 完美图标计划源 — main 分支的整库 zipball。
     *  地址用普通的归档形式而不是 GitHub API 接口（批 UP）：内容相同，但 API 接口有匿名调用限额
     *  （60 次 / 小时 / 每 IP），共用出口 IP 的用户会被误拒。扫描器按 `themes/<主题>/icons/<包名>/1.png`
     *  匹配，不依赖归档外层目录名，所以两种地址下下来的包都能用。 */
    val BUILTIN_PICP_SOURCES = listOf(
        SubscriptionSource("picp_github", "完美图标补全计划（Perfect-Icons-Completion-Project）",
            "https://github.com/pzcn/Perfect-Icons-Completion-Project/archive/refs/heads/main.zip",
            "", true, io.github.deserthouse.opticon.domain.SourceFormat.PICP_ZIPBALL),
    )

    /** OI-14: builtin sources have no editable registry entry — expose the
     *  capability so the edit dialog can go read-only instead of假保存. */
    fun isBuiltinSource(id: String): Boolean =
        BUILTIN_ANIA_SOURCES.any { it.id == id } || BUILTIN_PICP_SOURCES.any { it.id == id }

    // ── 设备验证入口（仅调试包） ──
    // 设备验证套件（scripts/device）把内置规则源的官方发布清单指到本机测试源，用来控制「有没有新版本」
    // 「包对不对得上」这些情形；兜底的整库归档同理可以指过去，「核对不上退回整库」的已知答案
    // 就不跟着真实上游变。正式包里 [anipManifestOverride] / [anipArchiveOverride] 恒返回 null：BuildConfig.DEBUG
    // 为 false，也没有任何界面、接收器会写这两个键。
    private const val KEY_E2E_ANIP_MANIFEST = "e2e_anip_manifest_url"
    private const val KEY_E2E_ANIP_ARCHIVE = "e2e_anip_archive_url"

    /** 内置规则源的清单改用这个地址；null = 用上游官方地址。只认 https，或回环地址上的明文。 */
    internal fun anipManifestOverride(): String? = deviceVerificationUrl(KEY_E2E_ANIP_MANIFEST)

    /** 内置规则源退回整库时改用这个地址；null = 上游整库 zipball。校验同上。 */
    internal fun anipArchiveOverride(): String? = deviceVerificationUrl(KEY_E2E_ANIP_ARCHIVE)

    private fun deviceVerificationUrl(key: String): String? {
        if (!io.github.deserthouse.opticon.BuildConfig.DEBUG) return null
        val url = try {
            prefs?.getString(key, null)
        } catch (_: Exception) {
            null
        } ?: return null
        return url.trim().takeIf {
            it.startsWith("https://") || it.startsWith("http://127.0.0.1:") || it.startsWith("http://10.0.2.2:")
        }
    }

    private const val KEY_CUSTOM_SOURCES = "custom_sub_sources"
    private const val KEY_ACTIVE_ANIA_SOURCE = "active_ania_source"
    private const val KEY_ACTIVE_PICP_SOURCE = "active_picp_source"
    private const val KEY_HIDDEN_BUILTINS = "hidden_builtin_sources"

    private fun getHiddenBuiltins(): Set<String> {
        val raw = prefs?.getString(KEY_HIDDEN_BUILTINS, null) ?: return emptySet()
        return raw.split(",").filter { it.isNotBlank() }.toSet()
    }

    private fun addHiddenBuiltin(id: String) {
        val current = getHiddenBuiltins().toMutableSet(); current.add(id)
        prefs?.edit { putString(KEY_HIDDEN_BUILTINS, current.joinToString(",")) }
    }

    /** 获取 ANIA 源列表（过滤已隐藏的内置源；V3：自定义源按 format 过滤——
     *  ANIA 列表接受 ANIP bundle 与 legacy JSON，PICP zipball 归 PICP 列表。
     *  待确认的源（修复批 X-02）两个列表都显示，带提示等用户选定格式） */
    fun getAniaSources(): List<SubscriptionSource> {
        val hidden = getHiddenBuiltins()
        return BUILTIN_ANIA_SOURCES.filter { it.id !in hidden } +
            getCustomSources().filter { it.format in SourceMigration.ANIA_FORMATS }
    }

    /** PICP 源列表（V3：仅 PICP_ZIPBALL 格式——旧版把全部自定义源混进两个
     *  列表，zipball 之外的载荷会被误送 zipball 解析器）。待确认的源也显示在这里。 */
    fun getPicpSources(): List<SubscriptionSource> {
        val hidden = getHiddenBuiltins()
        return BUILTIN_PICP_SOURCES.filter { it.id !in hidden } +
            getCustomSources().filter { it.format in SourceMigration.PICP_FORMATS }
    }

    fun getActiveAniaSourceId(): String =
        prefs?.getString(KEY_ACTIVE_ANIA_SOURCE, BUILTIN_ANIA_ID) ?: BUILTIN_ANIA_ID

    fun getActivePicpSourceId(): String =
        prefs?.getString(KEY_ACTIVE_PICP_SOURCE, BUILTIN_PICP_ID) ?: BUILTIN_PICP_ID

    fun setActiveAniaSourceId(id: String) { prefs?.edit { putString(KEY_ACTIVE_ANIA_SOURCE, id) } }
    fun setActivePicpSourceId(id: String) { prefs?.edit { putString(KEY_ACTIVE_PICP_SOURCE, id) } }

    fun getSourceUrl(id: String): String? = findSource(id)?.url

    /** 批 W1：按 id 找源（内置或自定义）。同步入口修复格式时要读它的名字、地址、描述。 */
    fun findSource(id: String): SubscriptionSource? =
        (BUILTIN_ANIA_SOURCES + BUILTIN_PICP_SOURCES + getCustomSources()).find { it.id == id }

    // ━━━ 自定义源 ━━━

    private const val KEY_FORMATS_MIGRATED = "custom_sources_formats_migrated"

    /** 内置源 id（落盘的选中指针用到，保持稳定）。 */
    private const val BUILTIN_ANIA_ID = "ania_raw"
    private const val BUILTIN_PICP_ID = "picp_github"

    private fun getCustomSources(): List<SubscriptionSource> {
        migrateFormatsOnce()
        val raw = prefs?.getString(KEY_CUSTOM_SOURCES, null) ?: return emptyList()
        val arr = try {
            org.json.JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("id", "")
            if (id.isEmpty()) return@mapNotNull null
            SubscriptionSource(
                id, obj.optString("name", ""), obj.optString("url", ""),
                obj.optString("description", ""), false,
                // 不认识的格式名记为「待确认」，不猜成某一种
                SourceMigration.parseFormat(obj.optString("format", ""))
            )
        }
    }

    /**
     * 一次性迁移（修复批 X-01 / X-02）：只处理缺格式字段的旧记录，带格式字段的
     * 原样保留——此前它把用户刚添加的源所选的格式也覆盖掉。规则见 [SourceMigration]。
     * 迁移标记在第一次读取时写入，与有没有自定义源无关。
     */
    private fun migrateFormatsOnce() {
        val p = prefs ?: return
        if (p.getString(KEY_FORMATS_MIGRATED, null) != null) return
        val outcome = SourceMigration.migrate(
            rawJson = p.getString(KEY_CUSTOM_SOURCES, null),
            pointers = SourceMigration.Pointers(getActiveAniaSourceId(), getActivePicpSourceId())
        )
        val raw = p.getString(KEY_CUSTOM_SOURCES, null)
        val migrated = outcome.rawJson
        if (migrated != null && migrated != raw) {
            p.edit { putString(KEY_CUSTOM_SOURCES, migrated) }
        }
        applyPointers(outcome.pointers)
        p.edit { putString(KEY_FORMATS_MIGRATED, "1") }
    }

    /**
     * 选中指针校正（X-14）：选中的源必须仍在对应当的列表里，否则回到内置源。
     * 启动时、以及增删改源之后调用。此前只有删除会校正——把选中源的格式改掉之后
     * 指针就悬空了：列表里没有选中项，同步却还按那个源进行。
     */
    fun reconcileActivePointers() {
        val formats = getCustomSources().associate { it.id to it.format }
        val current = SourceMigration.Pointers(getActiveAniaSourceId(), getActivePicpSourceId())
        applyPointers(
            SourceMigration.reconcilePointers(current, formats, BUILTIN_ANIA_ID, BUILTIN_PICP_ID)
        )
    }

    private fun applyPointers(pointers: SourceMigration.Pointers) {
        if (getActiveAniaSourceId() != pointers.activeAnia) setActiveAniaSourceId(pointers.activeAnia)
        if (getActivePicpSourceId() != pointers.activePicp) setActivePicpSourceId(pointers.activePicp)
    }

    private fun saveCustomSources(sources: List<SubscriptionSource>) {
        val arr = org.json.JSONArray()
        sources.forEach { s ->
            arr.put(org.json.JSONObject().apply {
                put("id", s.id); put("name", s.name); put("url", s.url); put("description", s.description)
                put("format", s.format.name)
            })
        }
        prefs?.edit { putString(KEY_CUSTOM_SOURCES, arr.toString()) }
    }

    fun addCustomSource(
        name: String, url: String, description: String = "",
        format: io.github.deserthouse.opticon.domain.SourceFormat =
            io.github.deserthouse.opticon.domain.SourceFormat.UNSPECIFIED
    ): SubscriptionSource {
        // id 只需唯一：毫秒时间戳后面再接一段随机数，同一毫秒内连加两个也不会撞
        val id = "custom_${System.currentTimeMillis()}_${(Math.random() * 0xFFFF).toInt().toString(16)}"
        val source = SubscriptionSource(id, name, url, description, false, format)
        val current = getCustomSources().toMutableList()
        current.add(source)
        saveCustomSources(current)
        return source
    }

    fun updateCustomSource(
        id: String, name: String, url: String, description: String = "",
        format: io.github.deserthouse.opticon.domain.SourceFormat? = null
    ) {
        val current = getCustomSources().map {
            if (it.id == id) it.copy(
                name = name, url = url, description = description,
                format = format ?: it.format
            ) else it
        }
        saveCustomSources(current)
        // 改格式可能让这个源离开选中它的那个列表（X-14）
        reconcileActivePointers()
    }

    /** V3: authoritative format for a source id (custom or builtin), for sync routing. */
    fun getSourceFormat(id: String): io.github.deserthouse.opticon.domain.SourceFormat? {
        (BUILTIN_ANIA_SOURCES + BUILTIN_PICP_SOURCES + getCustomSources())
            .find { it.id == id }?.let { return it.format }
        return null
    }

    fun removeCustomSource(id: String) {
        // Handle builtin sources
        if (BUILTIN_ANIA_SOURCES.any { it.id == id } || BUILTIN_PICP_SOURCES.any { it.id == id }) {
            addHiddenBuiltin(id)
        } else {
            saveCustomSources(getCustomSources().filter { it.id != id })
        }
        // 被删掉的源如果正被选中，指针回到内置源（X-14）
        reconcileActivePointers()
    }

    /** Restore a hidden builtin source (e.g. user clicked "Restore default") */
    fun restoreBuiltinSource(id: String) {
        val current = getHiddenBuiltins().toMutableSet(); current.remove(id)
        prefs?.edit { putString(KEY_HIDDEN_BUILTINS, current.joinToString(",")) }
    }

    // ━━━ 枚举：5 方案 + 方案 6 分支 ━━━

    /**
     * 图标策略方法（并列可选，智能全自动为默认）。
     */
    enum class IconMethod {
        /** 智能全自动配置 — 引擎按责任链自动择优（远程→图标包→自适应→null） */
        AUTO,
        /** 方案 2：远程订阅源（Fankes JSON） */
        REMOTE_SUB,
        /** 方案 3：第三方分层图标包提取 */
        ICON_PACK,
        /** 方案 4：本机自适应图标提取 */
        ADAPTIVE,
        /** 方案 5：自研四角采样色彩距离过滤 */
        SELF_FILTER,
        /** 方案 6：用户手动重写（多分支） */
        MANUAL
    }

    /**
     * 方案 6 手动重写的子分支。
     */
    enum class ManualBranch {
        /** A 本地上传 (PNG/WEBP) */
        LOCAL_FILE,
        /** B Material 设计图标库兜底 */
        MATERIAL_LIB,
        /** C 文本/Emoji 剪影转换（彩蛋，需解锁） */
        EMOJI_TEXT
    }

}
