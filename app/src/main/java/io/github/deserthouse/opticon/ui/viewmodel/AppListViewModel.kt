package io.github.deserthouse.opticon.ui.viewmodel

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.deserthouse.opticon.engine.AdaptiveIconExtractor
import io.github.deserthouse.opticon.engine.IconLibEngine
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.SubscriptionManager
import io.github.deserthouse.opticon.ui.state.AppGroup
import io.github.deserthouse.opticon.ui.state.AppListUiState
import io.github.deserthouse.opticon.ui.state.AppUiEntry
import io.github.deserthouse.opticon.ui.state.FilterMode
import io.github.deserthouse.opticon.ui.state.ModificationSource
import io.github.deserthouse.opticon.util.AppInfoProvider
import io.github.deserthouse.opticon.data.AppIconConfigRepository
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.PreferenceManager.IconMethod
import io.github.deserthouse.opticon.util.TraceLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

//                                                   
// AppListViewModel 
//                                                   
//
//          IO      ? ?Main       ?//                               ?
/**
 * Q5（补课）：refresh 写回守卫——启动时快照与当前列表身份不一致（scan 已换新表）
 * 时丢弃本次刷新结果，防止旧快照覆盖新列表（丢更新窗口）。返回 null=丢弃。
 */
internal fun <T> refreshWriteback(snapshot: List<T>, current: List<T>, updated: List<T>): List<T>? =
    if (current !== snapshot) null else updated

class AppListViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "OptIcon/AppListVM"
    }

    private val _uiState = MutableStateFlow(AppListUiState())
    val uiState: StateFlow<AppListUiState> = _uiState.asStateFlow()

    init {
        // launchAfterInit：构造完成之后才开始（见 LaunchAfterInit.kt）——初始化很快、不挂起时，
        // 后面的 refreshLsposedStatus / scanApps 会在构造函数里就地执行
        launchAfterInit {
            withContext(Dispatchers.IO) { initializeIconLibEngine() }
            refreshLsposedStatus()
            scanApps()
        }
    }

    /** Real LSPosed hook detection (same source + timeout as SettingsViewModel) —
     *  the hero status must reflect truth, not a hardcoded green dot.
     *  A-1 (2026-10-03 AVD audit): the old C1 first-run grace held null/"Checking…"
     *  for the first 5 min of every process life on non-activated installs —
     *  no timeout, no terminal state. Superseded: both booleans are terminal now;
     *  after a data wipe the ≤5 min heartbeat window may briefly show "not
     *  activated" before the hook's first report lands (subtitle points to
     *  Settings, matching the settings page's own verdict). */
    fun refreshLsposedStatus() {
        viewModelScope.launch {
            val active = withContext(Dispatchers.IO) {
                io.github.deserthouse.opticon.ui.viewmodel.SettingsViewModel
                    .Companion.checkLsposed(getApplication())
            }
            _uiState.update { it.copy(lsposedActive = active) }
        }
    }

    //                                           
    //     
    //                                           

    fun scanApps() {
        if (_uiState.value.isScanning) return

        viewModelScope.launch {
            // O-2 (2026-10-03 audit): keep the previous list visible while a
            // refresh re-scans — wiping `apps` here flashed the whole screen
            // empty on every pull-to-refresh.
            _uiState.update { it.copy(isScanning = true) }

            val context = getApplication<Application>().applicationContext

            val installedApps = withContext(Dispatchers.IO) {
                AppInfoProvider.getInstalledApps(
                    context = context,
                    includeSystemApps = false,
                    requireNotificationCapable = true
                )
            }

            val total = installedApps.size
            _uiState.update { it.copy(scanProgress = 0 to total, installedCount = total) }
            TraceLogger.i(TAG, "Scan started: $total apps")

            // Build all entries in IO, then update once (H4 fix: avoid O(n²))
            val entries = withContext(Dispatchers.IO) {
                installedApps.mapIndexed { idx, app ->
                    if (idx % 20 == 0) {
                        _uiState.update { it.copy(scanProgress = idx to total) }
                    }
                    analyzeApp(context, app.packageName, app.appName, app.icon, app.isSystemApp)
                }
            }

            _uiState.update { it.copy(apps = entries, scanProgress = total to total, isScanning = false) }
            TraceLogger.i(TAG, "Scan complete: $total apps analyzed")
        }
    }

    //                                           
    //      ?    //                                           

    /** Re-evaluate ANIA/PICP/Adaptive status for all loaded apps without clearing the list.
     *  Call this when returning from Settings after syncing sources.
     *  Q5：写回前核对列表身份——期间 scanApps 已换新表时本次刷新整体丢弃，
     *  不再用启动前快照覆盖新列表（丢更新窗口）。 */
    fun refreshIconStatus() {
        val currentApps = _uiState.value.apps
        if (currentApps.isEmpty() || _uiState.value.isScanning) return
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            refreshLsposedStatus()
            val updated = withContext(Dispatchers.IO) {
                currentApps.map { app ->
                    val fresh = analyzeApp(ctx, app.packageName, app.appName, app.icon, app.isSystemApp)
                    app.copy(
                        aniaAdapted = fresh.aniaAdapted,
                        picpAdapted = fresh.picpAdapted,
                        hasAdaptiveIcon = fresh.hasAdaptiveIcon,
                        isUserModified = fresh.isUserModified,
                        modificationSource = fresh.modificationSource,
                        iconCompliant = fresh.iconCompliant
                    )
                }
            }
            _uiState.update { s ->
                // Q5（补课）：守卫逻辑收敛为可测函数——快照身份失效（scan 已换表）→ 丢弃
                refreshWriteback(currentApps, s.apps, updated)?.let { s.copy(apps = it) } ?: s
            }
            TraceLogger.i(TAG, "Icon status refreshed: ${updated.count { it.isUserModified }} modified")
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setFilterMode(mode: FilterMode) {
        _uiState.update { it.copy(filterMode = mode) }
    }

    //                                           
    //    /        ?    //                                           

    fun buildGroups(apps: List<AppUiEntry>): Map<AppGroup, List<AppUiEntry>> {
        val modified = mutableListOf<AppUiEntry>()
        val unmodified = mutableListOf<AppUiEntry>()

        for (app in apps) {
            if (app.isUserModified) modified.add(app) else unmodified.add(app)
        }

        return mapOf(AppGroup.MODIFIED to modified, AppGroup.UNMODIFIED to unmodified)
    }

    fun applySearchAndFilter(
        apps: List<AppUiEntry>,
        query: String,
        filter: FilterMode
    ): List<AppUiEntry> {
        return apps.filter { app ->
            val matchesQuery = query.isBlank() ||
                app.appName.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)

            val matchesFilter = when (filter) {
                FilterMode.MODIFIED -> app.isUserModified
                FilterMode.ANIA_ADAPTED -> app.aniaAdapted
                FilterMode.PICP_ADAPTED -> app.picpAdapted
                FilterMode.HAS_ADAPTIVE -> app.hasAdaptiveIcon
                FilterMode.ALL -> true
            }
            matchesQuery && matchesFilter
        }
    }

    //                                           
    //   
    //                                           

    private fun analyzeApp(
        context: Context,
        pkgName: String,
        appName: String,
        icon: Drawable?,
        isSystem: Boolean
    ): AppUiEntry {
        val hasLib = try { IconLibEngine.hasIcon(pkgName) } catch (e: Exception) { false }
        val picpAdapted = PicpEngine.hasIcon(pkgName, context)
        val hasAdaptive = AdaptiveIconExtractor.hasAdaptiveIcon(context, pkgName)
        // OI-11: derive from the CURRENT strategy model — the legacy IconMethod
        // values drifted from what the detail screen actually saves.
        val enabled = PreferenceManager.isMethodEnabled(pkgName)
        // A06（F1-2）：徽标派生经仓库出口（legacy 迁移同入口）
        val modSource = AppIconConfigRepository.loadModificationSource(pkgName)

        return AppUiEntry(
            packageName = pkgName, appName = appName, icon = icon, isSystemApp = isSystem,
            aniaAdapted = hasLib, picpAdapted = picpAdapted, hasAdaptiveIcon = hasAdaptive,
            isUserModified = enabled, modificationSource = modSource,
            iconCompliant = io.github.deserthouse.opticon.hook.ComplianceDetector.readFlag(
                io.github.deserthouse.opticon.engine.SharedIconStore.publicDir(), pkgName)
        )
    }


    /** 从磁盘加载规则库（需用户先同步）。走哪条路见 [loadRuleLibraryForActiveSource]。 */
    private fun initializeIconLibEngine() {
        try {
            when (loadRuleLibraryForActiveSource(getApplication<Application>().applicationContext)) {
                io.github.deserthouse.opticon.engine.RuleSyncFollowUp.Load.INGEST_LEGACY_RULES ->
                    TraceLogger.i(TAG, "Subscription rules loaded: ${IconLibEngine.getIndexedCount()} entries")
                io.github.deserthouse.opticon.engine.RuleSyncFollowUp.Load.READ_SNAPSHOT ->
                    TraceLogger.i(TAG, "ANIP rules loaded: ${IconLibEngine.getIndexedCount()} entries")
                io.github.deserthouse.opticon.engine.RuleSyncFollowUp.Load.NOTHING ->
                    TraceLogger.i(TAG, "No rules downloaded yet — visit Settings to sync")
            }
        } catch (e: Exception) {
            TraceLogger.e(TAG, "IconLibEngine UI init failed", e)
        }
    }
}

/** 按当前选中的规则源把规则库从磁盘载入内存。与同步收尾共用 RuleLibraryLoader：旧版 base64 规则文件只在当前源确实是
 *  Legacy JSON 时才导入——此前首页这里「只要旧文件还在就导入」，应用进程一重启，刚同步好的规则库就被旧内容覆盖
 *  （修复批 X-21 的启动入口）。
 *
 *  首页启动与详情页共用（2027-01-01 盲审）：详情页可能在进程被回收之后直接恢复，首页的 ViewModel 没机会先跑，
 *  内存里就没有规则库——预览查不到、保存也烘不出图。已经载入过时调用方自己跳过（`IconLibEngine.isLoaded()`）。 */
internal fun loadRuleLibraryForActiveSource(
    context: Context
): io.github.deserthouse.opticon.engine.RuleSyncFollowUp.Load {
    val activeId = PreferenceManager.getActiveAniaSourceId()
    val routedFormat = SubscriptionManager.resolveFormat(null, PreferenceManager.getSourceUrl(activeId) ?: "")
    return io.github.deserthouse.opticon.engine.RuleLibraryLoader.load(context, routedFormat)
}
