package io.github.deserthouse.opticon.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.deserthouse.opticon.engine.IconLibEngine
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.SubscriptionManager
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.TraceLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Result of `su -c kill $(pidof com.android.systemui)` — surfaced inline, no toast.
 *  Q20：由 VM 持有（此前 remember 在旋转/重建时丢失 Running 与结果）。 */
internal sealed interface RestartResult {
    data object Running : RestartResult
    data object Ok : RestartResult
    data class Failed(val exitCode: Int, val stderr: String) : RestartResult
    data class Error(val message: String) : RestartResult
}

/** 重启系统界面的结局能不能说明 Root 状态：重启成功=有；连 su 都起不来=没有；其余（命令失败、超时）说明不了——
 *  命令失败可能是 su 被拒，也可能是 kill 自己没成，不能当成「没有 Root」。 */
internal fun rootFromRestart(r: RestartResult): Boolean? = when (r) {
    is RestartResult.Ok -> true
    is RestartResult.Error -> false
    else -> null
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "OptIcon/SettingsVM"
        private const val EMOJI_UNLOCK_TAPS = 7

        /** 检测 LSPosed 是否已激活作用域
         *
         *  原理: Hook 安装时记录 SystemUI 的 PID 到 ContentProvider。
         *  UI 读取 PID 后检查该进程是否仍然存活 — 如果存活, 说明当前 SystemUI 实例有 Hook。
         *  如果用户取消勾选作用域后重启 SystemUI, 新 PID 与记录不匹配, 判定为未激活。
         *
         *  带 5s 超时 (A-1, 2026-10-03 审计): provider 调用挂死时两页共用终态 false,
         *  首页 Hero 与设置页状态卡永不各自为政地停在 Checking。
         */
        suspend fun checkLsposed(context: android.content.Context): Boolean {
            return try {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                    val uri = android.net.Uri.parse("content://io.github.deserthouse.opticon.icons/__flag__")
                    val result = context.contentResolver.call(uri, "get_flag", null, null)
                        ?: return@withTimeoutOrNull false
                    val hookPid = result.getInt("hook_pid", 0)
                    if (hookPid <= 0) return@withTimeoutOrNull false
                    // Liveness = flag freshness: the hook re-reports every 5 min
                    // (heartbeat); SystemUI crash/deactivation stops the heartbeat
                    // and the flag goes stale. Avoids /proc cross-process reads
                    // (unreliable under SELinux/hidepid).
                    val flagFile = java.io.File(context.filesDir, "hook_installed")
                    val age = System.currentTimeMillis() - flagFile.lastModified()
                    age < HEARTBEAT_TIMEOUT_MS
                } ?: false
            } catch (e: Exception) {
                false
            }
        }

        private val HEARTBEAT_TIMEOUT_MS = 10 * 60 * 1000L
        private val ROOT_CACHE_MS = 5 * 60 * 1000L

        @Volatile var rootCache: Pair<Long, Boolean>? = null

        /** App theme dynamic-color switch, shared across nav destinations —
         *  MainActivity collects this so a flip inside Settings re-themes the
         *  whole app instantly. Calibrated from prefs in MainActivity.onCreate
         *  before first frame. */
        val dynamicColorFlow = MutableStateFlow(true)

        /** 等 su 应答的上限。原先是 3 秒：授权弹窗还没点，就判成了「没有 Root」还缓存 5 分钟。ST-01 之后进设置不再
         *  先请求一次，手动刷新与重启系统界面都可能赶上管理器第一次弹窗——管理器自己的请求超时最长可设到 60 秒，
         *  这里给到 65 秒：管理器替用户拒掉之后 su 立刻返回，正常授权也是秒回，只有弹窗一直没人点才会等到上限。 */
        private const val SU_WAIT_SECONDS = 65L

        /** Root 检测 — InstallerX Revived 风格: 实际执行 su -c 命令验证。
         *  OI-16: output drain runs on a reader thread so waitFor's deadline
         *  covers the whole call — a su that never closes its output stream
         *  used to block past the timeout on readText().
         *  @return true / false = 探到了；null = 等到上限 su 还没应答（多半是授权弹窗没人点），说明不了有没有 Root */
        fun checkRoot(): Boolean? {
            val paths = "/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk/bin"
            return try {
                val proc = ProcessBuilder("su", "-c", "export PATH=\$PATH:$paths && echo ok")
                    .redirectErrorStream(true)
                    .start()
                val output = java.util.concurrent.atomic.AtomicReference<String?>(null)
                val reader = Thread {
                    try { output.set(proc.inputStream.bufferedReader().readText()) } catch (_: Exception) {}
                }
                reader.start()
                val exited = proc.waitFor(SU_WAIT_SECONDS, TimeUnit.SECONDS)
                if (!exited) { proc.destroy(); reader.join(500); return null }
                reader.join(500)
                output.get()?.contains("ok") ?: false
            } catch (e: Exception) { false }
        }
    }

    private val _lsposedActive = MutableStateFlow<Boolean?>(null)
    val lsposedActive: StateFlow<Boolean?> = _lsposedActive.asStateFlow()

    private val _rootAvailable = MutableStateFlow<Boolean?>(null)
    val rootAvailable: StateFlow<Boolean?> = _rootAvailable.asStateFlow()

    private val _rechecking = MutableStateFlow(false)
    val rechecking: StateFlow<Boolean> = _rechecking.asStateFlow()

    /** Root 那一行自己的「检测中」：只有它真的在执行 su 时才转圈（与 LSPosed 的重检分开，ST-01） */
    private val _rootChecking = MutableStateFlow(false)
    val rootChecking: StateFlow<Boolean> = _rootChecking.asStateFlow()

    init {
        // 构造期启动的协程一律用 launchAfterInit：保证协程体在构造完成之后才开始
        // （见 LaunchAfterInit.kt——就地执行时，下面写到的几个状态属性还是 null）。
        // Run slow checks off main thread (H2 fix)
        launchAfterInit { recheckStatuses() }
        // Q2c：构造期文件/MediaStore 读移 IO——订阅计数与强制单色策略位
        // 异步回填（首页/设置首帧用默认值，毫秒级翻转不可感）
        launchAfterInit {
            val app = getApplication<Application>()
            val counts = withContext(Dispatchers.IO) {
                Triple(
                    SubscriptionManager.getIconCount(app),
                    PicpEngine.getIndexedCount(app),
                    io.github.deserthouse.opticon.engine.SharedIconStore.readColorMode()
                )
            }
            // A3（R2-03 同源）：用户已操作（同步/切策略位）时 init 慢读数不回灌旧值
            if (!statusSupersededByUser) {
                _aniaIconCount.value = counts.first
                _picpCount.value = counts.second
                _forceMono.value = counts.third == "force_mono"
                _forceMonoUnknown.value = counts.third == null
            }
            // 自动更新开关两通道对账（修复批：双向，以应用内偏好为事实源）。
            // 此前只处理「偏好开着而文件缺失」；清除应用数据后「偏好关、文件开」
            // 没人管——界面显示关，后台却一直在同步。
            val outcome = withContext(Dispatchers.IO) {
                PreferenceManager.reconcileAutoLibUpdate(app)
            }
            if (outcome != io.github.deserthouse.opticon.engine.AutoUpdateReconcile.Outcome.CONSISTENT) {
                TraceLogger.i(TAG, "auto lib update reconcile: $outcome")
            }
        }
    }

    /** 重检 LSPosed 活性；Root 状态只取 5 分钟内的缓存。
     *  ST-01（2027-01-01）：这里不执行 su——构造期每次进设置都调它，等于每开一次设置页就向 Root 管理器
     *  请求一次授权。没有缓存时 Root 那一行显示「未检测」，等用户点它自己的刷新（[recheckRoot]）
     *  或重启系统界面。 */
    fun recheckStatuses() {
        if (_rechecking.value) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            _rechecking.value = true
            val lsposed = withContext(Dispatchers.IO) { checkLsposed(app) }
            _lsposedActive.value = lsposed
            // Root 那一行这里只回填缓存（重建后的新 VM），已经有值就保持原样——它的刷新归 recheckRoot
            _rootAvailable.value = _rootAvailable.value ?: cachedRoot()
            _rechecking.value = false
        }
    }

    /** 用户点了 Root 那一行的刷新：真的执行 su（Root 管理器可能弹授权提示），结果进缓存。 */
    fun recheckRoot() {
        if (_rootChecking.value) return
        viewModelScope.launch {
            _rootChecking.value = true
            try {
                val probed = withContext(Dispatchers.IO) {
                    checkRoot()?.also { rootCache = System.currentTimeMillis() to it }
                }
                // 等到上限也没应答（null）：不下结论，这一行回到「未检测」；旧缓存一并作废，免得下次进设置
                // 又从缓存里回到先前的「可用」
                if (probed == null) rootCache = null
                _rootAvailable.value = probed
            } finally {
                _rootChecking.value = false
            }
        }
    }

    /** 5 分钟内探测过的 Root 结果；过期或没探测过就是 null。 */
    private fun cachedRoot(): Boolean? =
        rootCache?.takeIf { System.currentTimeMillis() - it.first < ROOT_CACHE_MS }?.second

    // ━━━ SystemUI 重启（Q20 自 UI remember 下沉） ━━━

    private val _restartState = MutableStateFlow<RestartResult?>(null)
    internal val restartState: StateFlow<RestartResult?> = _restartState.asStateFlow()

    /** 确认对话框点击后触发；Running 期间重入被忽略。成功行静默 6s 自清。
     *  重启本身就是一次 su 调用，结局能说明 Root 状态时顺手记下（见 [rootFromRestart]）。 */
    fun restartSystemUi() {
        if (_restartState.value is RestartResult.Running) return
        viewModelScope.launch {
            _restartState.value = RestartResult.Running
            val r = doRestartSystemUi()
            _restartState.value = r
            rootFromRestart(r)?.let { root ->
                rootCache = System.currentTimeMillis() to root
                _rootAvailable.value = root
            }
            if (r is RestartResult.Ok) {
                kotlinx.coroutines.delay(6000)
                if (_restartState.value === r) _restartState.value = null
            }
        }
    }

    /**
     * Runs the restart on IO. Reads the real su exit code —
     * a missing/forbidden su or a failed kill no longer shows a fake success toast.
     */
    private suspend fun doRestartSystemUi(): RestartResult = withContext(Dispatchers.IO) {
        try {
            // pidof = exact package match. pkill -f is a FULL-CMDLINE SUBSTRING
            // match and would collateral-kill any process whose cmdline merely
            // contains the string (e.g. OOS wallpaper engine on A17 → wallpaper
            // + Monet palette reset, reported by the tester).
            val proc = ProcessBuilder("su", "-c", "kill \$(pidof com.android.systemui)")
                .redirectErrorStream(true)
                .start()
            // OI-16: drain output off-thread so waitFor's deadline actually
            // bounds the whole call even when su never closes its stdout.
            val outputRef = java.util.concurrent.atomic.AtomicReference<String>("")
            val drained = Thread { try { outputRef.set(proc.inputStream.bufferedReader().readText().trim()) } catch (_: Exception) {} }
            drained.start()
            // 等待上限与 checkRoot 同一个理由：用户确认之后 su 可能先弹授权窗口（见 SU_WAIT_SECONDS）
            val exited = proc.waitFor(SU_WAIT_SECONDS, TimeUnit.SECONDS)
            if (!exited) {
                proc.destroy()
                RestartResult.Failed(-1, "timeout")
            } else if (proc.exitValue() == 0) {
                RestartResult.Ok
            } else {
                RestartResult.Failed(proc.exitValue(), outputRef.get())
            }
        } catch (e: Exception) {
            RestartResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    private val _verboseLogging = MutableStateFlow(PreferenceManager.isVerboseLogging())
    val verboseLogging: StateFlow<Boolean> = _verboseLogging.asStateFlow()

    private val _masterEnabled = MutableStateFlow(PreferenceManager.isModuleEnabled())
    val masterEnabled: StateFlow<Boolean> = _masterEnabled.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _emojiUnlocked = MutableStateFlow(PreferenceManager.isEmojiUnlocked())
    val emojiUnlocked: StateFlow<Boolean> = _emojiUnlocked.asStateFlow()

    private val _rambleExtraShown = MutableStateFlow(PreferenceManager.isRambleExtraShown())
    val rambleExtraShown: StateFlow<Boolean> = _rambleExtraShown.asStateFlow()

    // ━━━ ANIA subscription ━━━
    private val _aniaSyncStatus = MutableStateFlow<String?>(null)
    val aniaSyncStatus: StateFlow<String?> = _aniaSyncStatus.asStateFlow()
    // O-10 (2026-10-03 audit): structured failure bit — the UI must not guess
    // failure by matching English substrings inside the status text.
    private val _aniaSyncFailed = MutableStateFlow(false)
    val aniaSyncFailed: StateFlow<Boolean> = _aniaSyncFailed.asStateFlow()
    private val _aniaIconCount = MutableStateFlow(0)
    val aniaIconCount: StateFlow<Int> = _aniaIconCount.asStateFlow()
    private val _aniaSyncing = MutableStateFlow(false)
    val aniaSyncing: StateFlow<Boolean> = _aniaSyncing.asStateFlow()
    private val _aniaSources = MutableStateFlow(PreferenceManager.getAniaSources())
    val aniaSources: StateFlow<List<PreferenceManager.SubscriptionSource>> = _aniaSources.asStateFlow()
    private val _activeAniaSource = MutableStateFlow(PreferenceManager.getActiveAniaSourceId())
    val activeAniaSource: StateFlow<String> = _activeAniaSource.asStateFlow()

    // ━━━ PICP subscription ━━━
    private val _picpSyncStatus = MutableStateFlow<String?>(null)
    val picpSyncStatus: StateFlow<String?> = _picpSyncStatus.asStateFlow()
    private val _picpSyncFailed = MutableStateFlow(false)
    val picpSyncFailed: StateFlow<Boolean> = _picpSyncFailed.asStateFlow()
    private val _picpCount = MutableStateFlow(0)
    val picpCount: StateFlow<Int> = _picpCount.asStateFlow()
    private val _picpSyncing = MutableStateFlow(false)
    val picpSyncing: StateFlow<Boolean> = _picpSyncing.asStateFlow()
    private val _picpSources = MutableStateFlow(PreferenceManager.getPicpSources())
    val picpSources: StateFlow<List<PreferenceManager.SubscriptionSource>> = _picpSources.asStateFlow()
    private val _activePicpSource = MutableStateFlow(PreferenceManager.getActivePicpSourceId())
    val activePicpSource: StateFlow<String> = _activePicpSource.asStateFlow()

    // ━━━ Shared source management ━━━
    private val _showAddSource = MutableStateFlow(false)
    val showAddSource: StateFlow<Boolean> = _showAddSource.asStateFlow()
    private val _showEditSource = MutableStateFlow<PreferenceManager.SubscriptionSource?>(null)
    val showEditSource: StateFlow<PreferenceManager.SubscriptionSource?> = _showEditSource.asStateFlow()

    private val _infoMessage = MutableStateFlow<String?>(null)
    val infoMessage: StateFlow<String?> = _infoMessage.asStateFlow()

    private val _toastEvent = MutableStateFlow<String?>(null)
    val toastEvent: StateFlow<String?> = _toastEvent.asStateFlow()

    // ━━━ 批 SYNC V5：规则库后台自动更新（默认关，hook 侧经共享文件读取） ━━━
    private val _autoLibUpdate = MutableStateFlow(PreferenceManager.isAutoLibUpdate())
    val autoLibUpdate: StateFlow<Boolean> = _autoLibUpdate.asStateFlow()

    /** 自动更新开关的写互斥——快速连点时磁盘终态 = 最后一次点击 */
    private val autoLibUpdateMutex = Mutex()

    /**
     * 修复批（X-12）：写盘移到 IO 线程；共享文件写不进去时回滚界面并提示（与
     * setForceMono 同一契约）。此前在主线程写、忽略写入结果——界面显示已开，
     * hook 那边读到的仍是旧值。
     * 顺序是「先写共享文件、成功才落偏好」：任何结局下偏好、文件、界面三者一致。
     */
    fun setAutoLibUpdate(enabled: Boolean) {
        viewModelScope.launch {
            val written = autoLibUpdateMutex.withLock {
                withContext(Dispatchers.IO) {
                    // hook 进程读不到模块 prefs——共享文件是它唯一的读取面
                    io.github.deserthouse.opticon.engine.SharedIconStore.writeAutoLibUpdate(
                        getApplication(), enabled
                    )
                }
            }
            if (written == null) {
                _autoLibUpdate.value = PreferenceManager.isAutoLibUpdate()
                _toastEvent.value = getApplication<Application>().getString(
                    io.github.deserthouse.opticon.R.string.sync_write_failed
                )
                return@launch
            }
            PreferenceManager.setAutoLibUpdate(enabled)
            _autoLibUpdate.value = enabled
        }
    }

    private val _easterEggExpanded = MutableStateFlow(false)
    val easterEggExpanded: StateFlow<Boolean> = _easterEggExpanded.asStateFlow()

    private var versionTapCount = 0

    private val _shadeAppIconMode = MutableStateFlow(PreferenceManager.getShadeAppIconMode())
    val shadeAppIconMode: StateFlow<String> = _shadeAppIconMode.asStateFlow()

    fun setShadeAppIconMode(mode: String) {
        PreferenceManager.setShadeAppIconMode(getApplication(), mode)
        _shadeAppIconMode.value = mode
    }

    // ━━ #13 色彩策略矩阵：全局强制单色（默认关，写共享文件供 hook 读取） ━━
    // Q2c：readColorMode 文件读移 init 的 IO 块异步回填（毫秒级，首帧默认关）
    private val _forceMono = MutableStateFlow(false)
    val forceMono: StateFlow<Boolean> = _forceMono.asStateFlow()

    /** True when the policy file exists but could not be read (owner/EACCES):
     *  the switch then shows OFF without knowing the truth — surface that. */
    private val _forceMonoUnknown = MutableStateFlow(false)
    val forceMonoUnknown: StateFlow<Boolean> = _forceMonoUnknown.asStateFlow()

    /** A3（R2-03）：策略位写互斥——快速连点磁盘终态=最后一次点击 */
    private val colorWriteMutex = Mutex()

    /** A3：用户操作已越过 init 慢读数（见 init 回写守卫） */
    @Volatile private var statusSupersededByUser = false

    fun setForceMono(enabled: Boolean) {
        // Q2a：共享目录写盘（含 .nomedia/迁移检查）移出主线程
        viewModelScope.launch {
            val written = colorWriteMutex.withLock {
                withContext(Dispatchers.IO) {
                    io.github.deserthouse.opticon.engine.SharedIconStore.writeColorMode(
                        getApplication(), if (enabled) "force_mono" else "off"
                    )
                }
            }
            if (written == null) {
                // Optimistic flip would desync UI from storage — revert and tell.
                _toastEvent.value = getApplication<Application>().getString(
                    io.github.deserthouse.opticon.R.string.sync_write_failed
                )
                return@launch
            }
            statusSupersededByUser = true
            _forceMono.value = enabled
            _forceMonoUnknown.value = false  // a successful write is self-verifying
        }
    }

    fun setVerboseLogging(enabled: Boolean) {
        PreferenceManager.setVerboseLogging(enabled)
        TraceLogger.setLevel(if (enabled) TraceLogger.DEBUG else TraceLogger.INFO)
        _verboseLogging.value = enabled
    }

    fun setDynamicColor(enabled: Boolean) {
        PreferenceManager.setDynamicColor(enabled)
        dynamicColorFlow.value = enabled
    }

    /** M4：策略卡微调选项可见性（默认关=全自动；详情页进入时读取一次） */
    private val _showTuning = MutableStateFlow(PreferenceManager.isTuningOptionsVisible())
    val showTuning: StateFlow<Boolean> = _showTuning.asStateFlow()

    fun setShowTuning(visible: Boolean) {
        PreferenceManager.setTuningOptionsVisible(visible)
        _showTuning.value = visible
    }

    fun setMasterEnabled(enabled: Boolean) {
        val written = PreferenceManager.setModuleEnabled(enabled)
        if (!written) {
            // Optimistic flip would show OFF while the hook keeps replacing —
            // roll back and say so (same contract as setForceMono).
            _toastEvent.value = getApplication<Application>().getString(
                io.github.deserthouse.opticon.R.string.sync_write_failed
            )
            return
        }
        _masterEnabled.value = enabled
    }


    // ━━━ ANIA sync ━━━

    private fun ruleSyncStatus(ctx: Context, text: RuleSyncStatus.Text): String =
        if (text.args.isEmpty()) ctx.getString(text.resId) else ctx.getString(text.resId, *text.args)

    fun syncAnia() {
        if (_aniaSyncing.value) return
        val ctx = getApplication<Application>().applicationContext
        _aniaSyncing.value = true
        _aniaSyncFailed.value = false
        _aniaSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_preparing)
        val sourceUrl = PreferenceManager.getSourceUrl(_activeAniaSource.value)
        val sourceId = _activeAniaSource.value   // 用户点的就是这个源：同步中途按内容改格式时改的才是它
        // V3 (batch SYNC): route by the source's declared format, not url prefix
        val sourceFormat = PreferenceManager.getSourceFormat(_activeAniaSource.value)
        // 同步预计会走的格式。收尾时「旧版规则文件要不要导入」用的是同一个判断（X-21）；批 W1 之后同步中途可能
        // 改掉登记的格式，收尾以 SyncResult.usedFormat 为准（见 followUpFormat）
        val routedFormat = SubscriptionManager.resolveFormat(sourceFormat, sourceUrl ?: "")
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                SubscriptionManager.sync(ctx, sourceUrl, sourceFormat,
                    onProgress = { _aniaSyncFailed.value = false; _aniaSyncStatus.value = it },
                    onResult = { r ->
                        // R2-04：回调体异常就地兜底——此前逃逸异常被 NetworkExecutor
                        // 转译成"网络不可用"（失真）且 _aniaSyncing 恢复延迟
                        runCatching {
                        if (r.busy) {
                            // 已有同步在进行：不是失败，状态行不用错误色
                            _aniaSyncFailed.value = false
                            _aniaSyncStatus.value = r.errorMessage
                                ?: ctx.getString(io.github.deserthouse.opticon.R.string.sync_failed)
                        } else if (r.success && r.usedFormat != null && r.usedFormat != routedFormat) {
                            // 批 W1：同步中途按内容改了登记的格式（旧版 JSON → ANIP 资源包）并把同步做完了。
                            // 列表里的格式要跟着刷新：不刷新的话，同一页上点「编辑订阅源」还显示旧格式，
                            // 顺手保存就把它写回去了（对抗自查 F-6，2026-12-01）。收尾按实际走的格式
                            refreshSources()
                            finishAniaSync(ctx, routedFormat, r)
                        } else if (r.formatRepaired != null) {
                            // 批 W1：源的实际格式与登记不符，已经改好。不是失败——提示去另一个列表里同步，
                            // 列表与选中项跟着刷新（源离开通知图标源列表时选中项已回到内置源）
                            _aniaSyncFailed.value = false
                            _aniaSyncStatus.value = r.errorMessage
                                ?: ctx.getString(io.github.deserthouse.opticon.R.string.sync_failed)
                            refreshSources()
                        } else if (!r.success) {
                            _aniaSyncFailed.value = true
                            _aniaSyncStatus.value = r.errorMessage
                                ?: ctx.getString(io.github.deserthouse.opticon.R.string.sync_failed)
                        } else {
                            finishAniaSync(ctx, routedFormat, r)
                        }
                            _aniaSyncing.value = false
                        }.onFailure { e ->
                            TraceLogger.w(TAG, "ania sync callback failed: ${e.message}")
                            _aniaSyncFailed.value = true
                            _aniaSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_failed)
                            _aniaSyncing.value = false
                        }
                    },
                    sourceId = sourceId
                )
            }
        }
    }

    /**
     * 同步成功之后的收尾与状态行（在同步线程上调；调用方兜异常）。
     * 「已是最新」只核实共享目录里的镜像，缺了才补发；有新版本走完整收尾。两处都按同步实际走的格式判断。
     */
    private fun finishAniaSync(ctx: Context, routedFormat: io.github.deserthouse.opticon.domain.SourceFormat, r: SubscriptionManager.SyncResult) {
        if (!r.wasChanged) {
            _aniaSyncFailed.value = false
            // 上游没有新版本：快照没动。但共享目录里的镜像不一定还齐（被清掉、上一次收尾
            // 中途被杀、镜像时写失败）——先核实，缺了就补发（盲审 BU-02）。
            // 「…发布到通知栏没有完成——请再同步一次」这条恢复路径靠的就是它。
            val published = try {
                ruleSyncFinisher(ctx, followUpFormat(routedFormat, r)).repairIfNeeded()
            } catch (t: Throwable) {
                TraceLogger.w(TAG, "rule sync follow-up crashed: $t")
                false
            }
            _aniaSyncFailed.value = !published
            // 上游没有新版本：文案带上游版本（批 UP-U4）；旧版规则源没有版本可报，用原来的说法
            _aniaSyncStatus.value = if (published) {
                ruleSyncStatus(ctx, RuleSyncStatus.upToDate(r.iconCount, r.tag, r.versionTime))
            } else {
                ctx.getString(io.github.deserthouse.opticon.R.string.sync_anip_done_incomplete)
            }
            return
        }
        _aniaIconCount.value = r.iconCount
        // 收尾单独兜底（独立复审 D-04）：走到这里规则库已经同步成功，收尾
        // （镜像、撤销清理、版本戳）出异常不能报成「同步失败」。状态行也等收尾
        // 结束再写——此前状态行先说「已同步」，同步指示却还要转好几秒。
        val followUpOk = try {
            val followFormat = followUpFormat(routedFormat, r)
            finishRuleSync(ctx, followFormat, r.revokedPackages)
        } catch (t: Throwable) {
            TraceLogger.w(TAG, "rule sync follow-up crashed: $t")
            false
        }
        _aniaSyncFailed.value = !followUpOk
        _aniaSyncStatus.value = if (followUpOk) {
            ruleSyncStatus(ctx, RuleSyncStatus.done(r.iconCount, r.tag, r.versionTime))
        } else {
            ctx.getString(io.github.deserthouse.opticon.R.string.sync_anip_done_incomplete)
        }
    }

    /**
     * 规则库同步成功之后的收尾（在同步线程上）。四步与顺序在 [RuleSyncFinisher]（有测试）：
     * 读入旧版规则文件 → 镜像到共享目录 → 清掉被撤销的包的镜像 → 写撤销清单与规则版本戳。
     *
     * @return false = 规则库已同步，但镜像或撤销清理没有做完（版本戳照写）。
     */
    private fun finishRuleSync(ctx: Context, routedFormat: io.github.deserthouse.opticon.domain.SourceFormat, revoked: List<String>): Boolean =
        ruleSyncFinisher(ctx, routedFormat).finish(revoked)

    /**
     * 同步收尾按哪个格式判断。发起前算的那个（[syncAnia] 里的 routedFormat）在批 W1 之后可能过期：源的内容与登记
     * 不符时，同步会中途改掉登记的格式、按新格式做完。以同步实际走的格式为准（[SubscriptionManager.SyncResult.usedFormat]）。
     */
    private fun followUpFormat(
        routedBefore: io.github.deserthouse.opticon.domain.SourceFormat,
        result: SubscriptionManager.SyncResult
    ): io.github.deserthouse.opticon.domain.SourceFormat =
        io.github.deserthouse.opticon.engine.RuleSyncFollowUp.followUpFormat(routedBefore, result.usedFormat)

    /** 同步收尾的执行者（在同步线程上用）。镜像是否齐全以共享目录里的实际文件为准。 */
    private fun ruleSyncFinisher(ctx: Context, routedFormat: io.github.deserthouse.opticon.domain.SourceFormat): io.github.deserthouse.opticon.engine.RuleSyncFinisher {
        // 与应用启动入口共用 RuleLibraryLoader：旧版规则文件只在当前源确实是 Legacy JSON 时才导入（X-21）。
        // OI-02: skip apps the user has configured with a non-rules strategy —
        // a rules update must never silently replace their authored icon.
        val userAuthored = { pkg: String ->
            PreferenceManager.isMethodEnabled(pkg) &&
                PreferenceManager.getStrategy(pkg) != io.github.deserthouse.opticon.ui.state.IconStrategy.FANKES
        }
        val rulesDir = java.io.File(ctx.filesDir, "fankes_cache")
        return io.github.deserthouse.opticon.engine.RuleSyncFinisher(
            importLegacyRules = { io.github.deserthouse.opticon.engine.RuleLibraryLoader.load(ctx, routedFormat) },
            // 「已是最新」那条路只在内存里没有规则库时才读（2027-01-01 批 3 设备取证）
            isLibraryLoaded = { io.github.deserthouse.opticon.engine.IconLibEngine.isLoaded() },
            // Z4③（架构前置）：批量覆写共享产物与保存流水线互斥——这是 Coordinator 锁外最实际的交错写者
            withPipeline = { label, block ->
                io.github.deserthouse.opticon.engine.publish.PublishCoordinator.withPipelineBlocking(label) { block() }
            },
            mirrorAll = {
                io.github.deserthouse.opticon.engine.SharedIconStore.mirrorAllFromDir(ctx, rulesDir, userAuthored)
            },
            mirrorsPresent = {
                io.github.deserthouse.opticon.engine.SharedIconStore.ruleMirrorsPresent(rulesDir, userAuthored)
            },
            isCustomized = { pkg -> PreferenceManager.isMethodEnabled(pkg) },
            deleteMirror = { pkg -> io.github.deserthouse.opticon.engine.SharedIconStore.deleteIcon(ctx, pkg) },
            writeRevokedList = { list ->
                io.github.deserthouse.opticon.engine.SharedIconStore.writeRevokedPackages(ctx, list) != null
            },
            writeStamp = {
                io.github.deserthouse.opticon.engine.SharedIconStore.writeRulesStamp(ctx, System.currentTimeMillis()) != null
            },
            warn = { TraceLogger.w(TAG, it) },
            info = { TraceLogger.i(TAG, it) },
        )
    }

    // ━━━ PICP sync ━━━

    /** 首次同步应用图标库前的体积确认（修复批 X-09）。整库数百 MB。提示原先拼在状态行里，
     *  被下载线程的第一个进度回调立刻覆盖，用户从未见过。用户确认之后不再弹。 */
    private val _showPicpSizeConfirm = MutableStateFlow(false)
    val showPicpSizeConfirm: StateFlow<Boolean> = _showPicpSizeConfirm.asStateFlow()

    fun syncPicp() {
        if (_picpSyncing.value) return
        val ctx = getApplication<Application>().applicationContext
        // 待确认格式的源不能同步（修复批 X-02）：引导用户先编辑该源、选定格式
        if (PreferenceManager.getSourceFormat(_activePicpSource.value) ==
            io.github.deserthouse.opticon.domain.SourceFormat.UNSPECIFIED
        ) {
            _picpSyncFailed.value = true
            _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_format_unspecified)
            return
        }
        if (PreferenceManager.getSourceUrl(_activePicpSource.value) == null) {
            _picpSyncFailed.value = false
            _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_no_source)
            return
        }
        if (!PreferenceManager.isPicpSizeConfirmed()) {
            _showPicpSizeConfirm.value = true
            return
        }
        startPicpSync()
    }

    fun confirmPicpSize() {
        PreferenceManager.setPicpSizeConfirmed(true)
        _showPicpSizeConfirm.value = false
        startPicpSync()
    }

    fun dismissPicpSizeConfirm() {
        _showPicpSizeConfirm.value = false
    }

    private fun startPicpSync() {
        if (_picpSyncing.value) return
        val ctx = getApplication<Application>().applicationContext
        val sourceUrl = PreferenceManager.getSourceUrl(_activePicpSource.value)
        if (sourceUrl == null) {
            // 体积确认对话框开着的时候，选中的源被改掉了
            _picpSyncFailed.value = false
            _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_no_source)
            return
        }
        _picpSyncing.value = true
        _picpSyncFailed.value = false
        _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_preparing)
        // 取消 / 已有同步在进行：不是失败，状态行不用错误色
        fun settleNeutral(message: String) {
            _picpSyncFailed.value = false
            _picpSyncStatus.value = message
            _picpSyncing.value = false
        }
        // 回调在引擎的后台线程上执行：回调体异常就地兜底（与规则库同步的回调同一纪律，R2-04）——
        // 不兜的话应用直接崩溃，界面永远停在「同步中」
        fun settleFailed() {
            _picpSyncFailed.value = true
            _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_failed)
            _picpSyncing.value = false
        }
        PicpEngine.syncIndex(ctx, sourceUrl,
            onProgress = { _picpSyncFailed.value = false; _picpSyncStatus.value = it },
            onResult = { end ->
                runCatching {
                    when (end) {
                        is PicpEngine.SyncEnd.Success -> {
                            statusSupersededByUser = true
                            _picpSyncFailed.value = false
                            _picpCount.value = end.count
                            // After index sync, prefetch icons for installed apps
                            val installed = ctx.packageManager.getInstalledApplications(0)
                                .map { it.packageName.toString() }
                                .filter { it != ctx.packageName }
                            PicpEngine.prefetchForInstalled(ctx, installed,
                                onDone = { downloaded ->
                                    _picpSyncStatus.value = ctx.getString(io.github.deserthouse.opticon.R.string.sync_picp_done, end.count, downloaded)
                                    _picpSyncing.value = false
                                }
                            )
                        }
                        is PicpEngine.SyncEnd.Failed -> {
                            _picpSyncFailed.value = true
                            _picpSyncStatus.value = end.message
                            _picpSyncing.value = false
                        }
                        // 取消 / 已有同步在进行：不是失败，不以错误色显示（X-18）
                        is PicpEngine.SyncEnd.Cancelled -> settleNeutral(end.message)
                        is PicpEngine.SyncEnd.Busy -> settleNeutral(end.message)
                    }
                }.onFailure { e ->
                    TraceLogger.w(TAG, "picp sync callback failed: ${e.message}")
                    // 同步其实已经成功、只是收尾出错时，不把它说成失败
                    if (end is PicpEngine.SyncEnd.Success) {
                        _picpSyncing.value = false
                    } else {
                        settleFailed()
                    }
                }
            }
        )
    }

    // ━━━ Source management ━━━

    fun setActiveAniaSource(id: String) { PreferenceManager.setActiveAniaSourceId(id); _activeAniaSource.value = id }
    fun setActivePicpSource(id: String) { PreferenceManager.setActivePicpSourceId(id); _activePicpSource.value = id }

    fun startAddSource() { _showAddSource.value = true }
    fun dismissAddSource() { _showAddSource.value = false }
    fun startEditSource(source: PreferenceManager.SubscriptionSource) { _showEditSource.value = source }
    fun dismissEditSource() { _showEditSource.value = null }

    /** V3 (batch SYNC): format is a mandatory explicit choice — the URL does
     *  not determine the payload, so nothing is guessed on add. */
    fun addSource(name: String, url: String, description: String, format: io.github.deserthouse.opticon.domain.SourceFormat) {
        PreferenceManager.addCustomSource(name, url, description, format)
        refreshSources()
    }

    fun updateSource(
        id: String, name: String, url: String, description: String,
        format: io.github.deserthouse.opticon.domain.SourceFormat? = null
    ) {
        PreferenceManager.updateCustomSource(id, name, url, description, format)
        refreshSources()
    }

    /** V4 (batch SYNC): cooperative cancel of an in-flight PICP sync. The
     *  engine aborts download/extract and reports the cancelled outcome via
     *  the normal onResult path, which resets the UI state. */
    fun cancelPicpSync() {
        PicpEngine.syncCancel()
    }

    fun removeSource(id: String) {
        PreferenceManager.removeCustomSource(id)
        refreshSources()
    }

    fun restoreDefaultAnia() {
        PreferenceManager.restoreBuiltinSource("ania_raw")
        refreshSources()
    }

    fun restoreDefaultPicp() {
        PreferenceManager.restoreBuiltinSource("picp_github")
        refreshSources()
    }

    private fun refreshSources() {
        _aniaSources.value = PreferenceManager.getAniaSources()
        _picpSources.value = PreferenceManager.getPicpSources()
        // 选中指针也一起刷新：改格式、删除都可能让它回到内置源（修复批 X-14）——
        // 此前只有删除源时刷新，改格式后界面上的选中项与实际使用的源对不上。
        _activeAniaSource.value = PreferenceManager.getActiveAniaSourceId()
        _activePicpSource.value = PreferenceManager.getActivePicpSourceId()
        _showAddSource.value = false
        _showEditSource.value = null
    }

    fun dismissInfo() { _infoMessage.value = null }
    fun consumeToast() { _toastEvent.value = null }

    /** Q19：语言应用失败的用户可见反馈（此前只写 TraceLogger 静默）。 */
    fun notifyLocaleApplyFailed() {
        _toastEvent.value = getApplication<Application>().getString(
            io.github.deserthouse.opticon.R.string.locale_apply_failed
        )
    }

    /** 解锁后直接展开/收起（含 UI 上的 chevron 按钮），不再走彩蛋计数流程 */
    fun toggleEasterEgg() {
        _easterEggExpanded.value = !_easterEggExpanded.value
    }

    fun onVersionTapped() {
        // 已解锁：直接切换可见性，无 emoji 序列
        if (_emojiUnlocked.value) {
            toggleEasterEgg()
            return
        }
        versionTapCount++
        if (versionTapCount < EMOJI_UNLOCK_TAPS) {
            _toastEvent.value = "🐾"
            return
        }
        // 第 7 击：解锁并常驻（持久化），展开彩蛋区
        PreferenceManager.setEmojiUnlocked(true)
        _emojiUnlocked.value = true
        _easterEggExpanded.value = true
        _toastEvent.value = "🐺"
        versionTapCount = 0
    }

    /** 碎碎念二层彩蛋: 🍆×6 → 💦+1% 行常驻; 触发后再点 → 「一滴也没有了」 */
    fun onRambleTapped() {
        if (_rambleExtraShown.value) {
            _toastEvent.value = getApplication<Application>().getString(io.github.deserthouse.opticon.R.string.easter_egg_dry)
            return
        }
        rambleTapCount++
        if (rambleTapCount < EMOJI_UNLOCK_TAPS) {
            _toastEvent.value = "🍆"
            return
        }
        PreferenceManager.setRambleExtraShown(true)
        _rambleExtraShown.value = true
        _toastEvent.value = "💦"
        rambleTapCount = 0
    }

    private var rambleTapCount = 0
}
