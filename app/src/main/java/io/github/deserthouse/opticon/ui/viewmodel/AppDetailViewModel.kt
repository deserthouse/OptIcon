package io.github.deserthouse.opticon.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.deserthouse.opticon.data.AssetRepository as AppIconAssetRepository
import io.github.deserthouse.opticon.data.AppIconConfigRepository
import io.github.deserthouse.opticon.engine.HitSource
import io.github.deserthouse.opticon.engine.IconEngine
import io.github.deserthouse.opticon.engine.IconLibEngine
import io.github.deserthouse.opticon.engine.IconNormalizer
import io.github.deserthouse.opticon.engine.IconPackEngine
import io.github.deserthouse.opticon.engine.IconRedrawEngine
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.IconTint
import io.github.deserthouse.opticon.engine.MaterialIconRenderer
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.network.NetworkExecutor
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.PublishTransaction
import io.github.deserthouse.opticon.ui.session.EditorDrafts
import io.github.deserthouse.opticon.ui.session.EditorSessionCore
import io.github.deserthouse.opticon.ui.session.EditorSessionCore.SaveOutcome
import io.github.deserthouse.opticon.ui.session.PackSaveCheck
import io.github.deserthouse.opticon.ui.session.PreparedIcon
import io.github.deserthouse.opticon.ui.session.SaveResult
import io.github.deserthouse.opticon.ui.session.iconConfig
import io.github.deserthouse.opticon.ui.session.missingReason
import io.github.deserthouse.opticon.ui.session.packChoice
import io.github.deserthouse.opticon.ui.session.packSaveCheck
import io.github.deserthouse.opticon.ui.session.saveBlockRes
import io.github.deserthouse.opticon.ui.session.saveEditorConfig
import io.github.deserthouse.opticon.ui.session.sourceIdentity
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.FlatSource
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import io.github.deserthouse.opticon.ui.state.StatusBarMode
import io.github.deserthouse.opticon.util.AppEntry
import io.github.deserthouse.opticon.util.AppInfoProvider
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.TraceLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class AppDetailViewModel(
    application: Application,
    savedStateHandle: androidx.lifecycle.SavedStateHandle
) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "OptIcon/AppDetailVM"
        private const val DEBOUNCE_MS = 300L
        private const val BAKED_DIR = "baked"
        private const val OUTPUT_SIZE = 96
        /** Q6：非 ALGORITHM 路径的 scale 有效域上界（引擎 applyAdaptiveScale coerce 口径） */
        private const val ADAPTIVE_SCALE_MAX = 1.5f
    }

    private val _state = MutableStateFlow(AppDetailState())
    private val session = EditorSessionCore()
    private val drafts = EditorDrafts(_state, session, savedStateHandle)
    val isDirty = drafts.isDirty

    fun discardDraft() = drafts.discard()

    private fun changeSource(change: (AppDetailState) -> AppDetailState) {
        session.bumpInput() // 旧来源的异步结果不可覆盖新选择
        editSource(change)
    }

    /** 一次可能改来源的编辑（换源、上传完成、选中 Material 图标）。落稿之后来源身份若变了，屏幕上
     *  那张图立刻标成「生成中」——不等 300 ms 防抖；否则这一小会儿里旧图配着新来源的名字，被当成
     *  当前结果（OI26-06，2027-01-01）。只动参数（拖滑杆）时身份不变，旧图照留。 */
    private fun editSource(change: (AppDetailState) -> AppDetailState) {
        val before = _state.value.sourceIdentity()
        drafts.edit(change)
        if (_state.value.sourceIdentity() != before) markUpdating()
    }

    private fun markUpdating() {
        _state.update { it.copy(previewState = EditorSessionCore.PreviewState.Updating(lastSourceTag = it.hitSource.name)) }
    }

    /** M4：当前 algo 来源图的输入分类（换图时自动分类+参数重置） */
    private val _algoInputClass = MutableStateFlow<IconRedrawEngine.InputClass?>(null)
    val algoInputClass: StateFlow<IconRedrawEngine.InputClass?> = _algoInputClass.asStateFlow()

    /** One-shot message when a save was altered by validation (e.g. kept off) */
    private val _saveFeedback = MutableStateFlow<String?>(null)
    val saveFeedback: StateFlow<String?> = _saveFeedback.asStateFlow()
    fun consumeSaveFeedback() { _saveFeedback.value = null }
    val state: StateFlow<AppDetailState> = _state.asStateFlow()

    private var redrawDebounceJob: Job? = null
    private var appBitmap: Bitmap? = null

    fun loadApp(packageName: String) {
        // C07（RB-3a）：幂等守卫内建于 EditorSessionCore——同 pkg 已激活即跳过
        if (!session.beginSession(packageName)) return
        // 仓库快照与草稿一起就绪后再开放编辑，避免加载结果覆盖第一笔操作。
        session.bumpInput()
        _state.value = AppDetailState(packageName = packageName)
        viewModelScope.launch {
            val context = getApplication<Application>().applicationContext
            val app = withContext(Dispatchers.IO) {
                try {
                    val pm = context.packageManager
                    val ai = pm.getApplicationInfo(packageName, 0)
                    AppEntry(
                        packageName = packageName,
                        appName = pm.getApplicationLabel(ai).toString(),
                        icon = pm.getApplicationIcon(ai),
                        isSystemApp = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                } catch (e: Exception) { null }
            } ?: run {
                // Q4：加载失败（应用被卸载/pm 异常）释放会话登记——重进同包名可重试，
                // 不再永久锁死在空白默认态
                session.abandonSession(packageName)
                _saveFeedback.value = getApplication<Application>().getString(
                    io.github.deserthouse.opticon.R.string.app_load_failed
                )
                return@launch
            }
            // H9 fix: clear previewBitmap before recycling appBitmap to prevent
            // Compose from drawing a recycled bitmap
            _state.update { it.copy(previewBitmap = null) }
            appBitmap?.recycle()
            appBitmap = drawableToBitmap(app.icon, OUTPUT_SIZE)

            val packs = withContext(Dispatchers.IO) { IconPackEngine.listInstalledIconPacks(context) }
            // 进程被回收之后详情页可能直接恢复，首页的 ViewModel 没机会先跑，内存里就没有规则库——预览查不到、
            // 保存也烘不出图，预览卡还会把「没载入」说成「还没同步」（2027-01-01 盲审 P1）。这里自己载入：
            // 载入过一次的跳过；确实没同步过的很快返回，预览卡照实说「还没同步规则库」
            withContext(Dispatchers.IO) {
                if (!IconLibEngine.isLoaded()) runCatching { loadRuleLibraryForActiveSource(context) }
            }
            // A06（F1-2）：详情页快照经仓库单一出口——加载与保存消费同一表示，
            // legacy method_ 键在此处自动迁移。
            val saved = withContext(Dispatchers.IO) { AppIconConfigRepository.load(packageName) }
            if (_state.value.packageName != packageName) return@launch
            drafts.load(
                _state.value.copy(
                    appName = app.appName, isSystemApp = app.isSystemApp,
                    iconPacksLoaded = true, iconPacks = packs,
                    emojiUnlocked = PreferenceManager.isEmojiUnlocked(),
                    colorOverride = io.github.deserthouse.opticon.engine.SharedIconStore.readColorOverride(packageName),
                    hasOriginalCaptured = io.github.deserthouse.opticon.engine.SharedIconStore.originalIconFile(packageName).exists()
                ),
                saved
            )

            // T-B2：capturedOriginalInUse 自描述重建——抓取原图与上传同走资产仓
            // （内容寻址，路径不可区分），以资产字节与系统抓取原图逐字节比对判定；
            // 原图文件已被清理时回落「上传图片」标签，不猜。
            val restored = _state.value
            if (restored.strategy == IconStrategy.ALGORITHM &&
                restored.algoSource == AlgoSource.LOCAL_FILE && restored.customIconPath != null
            ) {
                val assetPath = restored.customIconPath
                val gen = session.inputNow()
                viewModelScope.launch {
                    val same = withContext(Dispatchers.IO) {
                        runCatching {
                            val asset = java.io.File(assetPath)
                            val original = io.github.deserthouse.opticon.engine.SharedIconStore
                                .originalIconFile(restored.packageName)
                            asset.isFile && original.isFile && asset.readBytes().contentEquals(original.readBytes())
                        }.getOrDefault(false)
                    }
                    if (same && session.isCurrentInput(gen)) _state.update { it.copy(capturedOriginalInUse = true) }
                }
            }

            // R3-4(F03)：重进重建输入分类（元数据恢复）——微调面板按类渲染
            // 参数域，不重建会把透明边距类当默认类显示无效 threshold；
            // 只恢复分类，不触碰已保存参数
            if (restored.methodEnabled && restored.strategy == IconStrategy.ALGORITHM) {
                val clsGen = session.inputNow()
                viewModelScope.launch {
                    val cls = withContext(Dispatchers.IO) {
                        when (restored.algoSource) {
                            AlgoSource.SELF -> appBitmap?.let { bmp ->
                                val px = IntArray(bmp.width * bmp.height)
                                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                                IconRedrawEngine.classifyInput(px, bmp.width)
                            }
                            AlgoSource.LOCAL_FILE -> decodeFileOrUri(getApplication(), restored.customIconPath ?: "")?.let { bmp ->
                                val px = IntArray(bmp.width * bmp.height)
                                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                                IconRedrawEngine.classifyInput(px, bmp.width)
                            }
                            else -> null
                        }
                    }
                    if (session.isCurrentInput(clsGen)) _algoInputClass.value = cls
                }
            }

            // Auto-download PICP icon if available — no user tap required
            // C05（X4）：预取不写当前来源预览——仅当用户所选来源就是 PICP 时才
            // 联动 hitSource/previewBitmap，否则只入素材缓存待选
            // Q2（K11）：索引文件读取移 IO
            val hasPicp = withContext(Dispatchers.IO) { PicpEngine.hasIcon(packageName, context) }
            if (hasPicp) {
                withContext(Dispatchers.IO) {
                    val bmp = PicpEngine.downloadIcon(getApplication(), packageName)
                    if (bmp != null) {
                        val sel = _state.value
                        if (sel.strategy == IconStrategy.ASSET_IMPORT && sel.assetSubStrategy == AssetSubStrategy.PERFECT_ICONS) {
                            _state.update { it.copy(perfectIconsBitmap = bmp, previewBitmap = bmp, hitSource = HitSource.PICP, hitSourceResolved = true) }
                        } else {
                            _state.update { it.copy(perfectIconsBitmap = bmp) }
                        }
                    }
                }
            }

            decomposeAdaptiveIcon()
            computePreviewNow()
        }
    }

    /** Q6：跨策略 scale 域迁移——ALGORITHM（兼容重绘）允许 0.5..2.0，其余
     *  路径引擎侧 coerce 0.5..1.5；切换时按目标域钳制，消除滑杆显示值与
     *  生效值不一致（A13 要消除的"显示变化但结果不变"类残余洞）。 */
    private fun clampedScaleFor(strategy: IconStrategy, params: RedrawParams): RedrawParams =
        if (strategy == IconStrategy.ALGORITHM) params
        else params.copy(scale = params.scale.coerceIn(RedrawParams.SCALE_MIN, ADAPTIVE_SCALE_MAX))

    /** U-1（T-B2 复查）：策略域对齐的唯一实现——扁平列表使素材入口可从任意
     *  策略触达后，每个落稿点都必须把 strategy 带进目标域：clamp 按目标域、
     *  跨域时清即时预览/重置 hitSource、LOCAL_FILE 细分归属按域保留。
     *  用法：`_state.update { it.copy(<本操作自有字段>).alignedTo(TARGET) }`
     *  （先写自有字段，对齐语义最后覆盖公共字段；素材即时预览的调用点在
     *  alignedTo 之后回填，见 applyAssetSelection）。 */
    private fun AppDetailState.alignedTo(target: IconStrategy): AppDetailState {
        val changed = strategy != target
        return copy(
            strategy = target,
            redrawParams = clampedScaleFor(target, redrawParams),
            previewBitmap = if (changed) null else previewBitmap,
            hitSource = if (changed) HitSource.OTHER else hitSource,
            hitSourceResolved = if (changed) false else hitSourceResolved,
            capturedOriginalInUse = if (target == IconStrategy.ALGORITHM) capturedOriginalInUse else false
        )
    }

    fun setStrategy(strategy: IconStrategy) {
        changeSource { it.alignedTo(strategy) }
        debouncePreview()
    }

    /** B2（ME-03）：全屏素材选择器的原子回填——取消不落任何字段，
     *  确认一次写全（子策略+图标包+drawable+PICP 草稿素材）后统一刷新预览。 */
    fun applyAssetSelection(
        sub: AssetSubStrategy,
        iconPack: String?,
        drawable: String?,
        picpBitmap: Bitmap? = null,
        revision: Long? = null
    ) {
        changeSource {
            val newPicp = picpBitmap ?: it.perfectIconsBitmap
            it.copy(
                assetSubStrategy = sub,
                selectedIconPack = iconPack,
                selectedPackIconDrawable = drawable,
                selectedPackRevision = revision,
                perfectIconsBitmap = newPicp,
                capturedOriginalInUse = false
            )
                // U-1：目标域无条件对齐（clamp 0.5..1.5，跨域清即时预览）——
                // 旧实现按旧 strategy 分支 clamp，正是跨域缺口本体
                .alignedTo(IconStrategy.ASSET_IMPORT)
                // C05：PICP 即时预览在对齐清理后回填（有素材才回填）
                .let { s ->
                    if (sub == AssetSubStrategy.PERFECT_ICONS && newPicp != null)
                        s.copy(previewBitmap = newPicp, hitSource = HitSource.PICP, hitSourceResolved = true) else s
                }
        }
        if (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE) decomposeAdaptiveIcon()
        debouncePreview()
    }

    /** OI-13 分类体抽出（T-B2 与 applyFlatSource(SelfIcon) 共享）——
     *  对应用自身图标重分类，过期结果按 input 代丢弃。 */
    private fun reclassifySelfInput() {
        val gen = session.bumpInput()
        viewModelScope.launch {
            val pkg = _state.value.packageName
            val cls = withContext(Dispatchers.IO) {
                val ctx = getApplication<Application>()
                val d = try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }
                if (d == null) null
                else {
                    val bmp = drawableToBitmap(d, 96)
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    val r = IconRedrawEngine.classifyInput(px, bmp.width)
                    bmp.recycle()
                    r
                }
            }
            if (!session.isCurrentInput(gen)) return@launch   // 过期结果丢弃
            _algoInputClass.value = cls
        }
    }

    /** T-B2：扁平来源列表的组合落点——一次编辑 完成策略+来源切换。
     *  Upload/Picp/IconPack/MaterialLib/EmojiText 由 Screen 本地分发（launcher/
     *  选择器/弹层），此处只接直接落稿的四项；A3 竞态守卫按"组合动作=一次编辑"计。 */
    fun applyFlatSource(src: FlatSource) {
        when (src) {
            FlatSource.RulesLib -> setStrategy(IconStrategy.FANKES)
            FlatSource.AdaptiveDecompose -> {
                changeSource {
                    it.copy(
                        assetSubStrategy = AssetSubStrategy.ADAPTIVE_DECOMPOSE,
                        selectedIconPack = null, selectedPackIconDrawable = null,
                        capturedOriginalInUse = false
                    ).alignedTo(IconStrategy.ASSET_IMPORT)
                }
                decomposeAdaptiveIcon()
                debouncePreview()
            }
            FlatSource.SelfIcon -> {
                changeSource {
                    it.copy(algoSource = AlgoSource.SELF, capturedOriginalInUse = false, redrawParams = RedrawParams())
                        .alignedTo(IconStrategy.ALGORITHM)
                }
                reclassifySelfInput()
                debouncePreview()
            }
            FlatSource.CapturedOriginal -> useCapturedOriginal()
            else -> Unit // Screen 本地分发分支，不达此处
        }
    }

    fun setMethodEnabled(enabled: Boolean) {
        // 拨开之后来源要重算：关着时字段是 DISABLED，不能照搬到「开关开着」的那一句上
        drafts.edit { it.copy(methodEnabled = enabled, hitSourceResolved = it.hitSourceResolved && !enabled) }
        // 拨开后预览卡展开：先说「生成中」，不等 300 ms 防抖——否则「没有图的原因」那一版会先闪一下再换成结果（OI26-03）
        if (enabled) markUpdating()
        debouncePreview()
    }


    private fun decomposeAdaptiveIcon() {
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            val pkg = _state.value.packageName
            val result = withContext(Dispatchers.IO) { IconEngine.decomposeAdaptiveIcon(ctx, pkg) }
            if (result != null) {
                // C05（X4）：素材到达必须触发重算——旧实现只写字段，先行的预览
                // 停在 miss 直到用户再动参数
                _state.update { it.copy(adaptiveForeground = result.first, adaptiveBackground = result.second, isAdaptiveIcon = true) }
                debouncePreview()
            } else {
                _state.update { it.copy(isAdaptiveIcon = false) }
            }
        }
    }

    /** OI-13 补强（架构报告 §5）：分类协程的 generation 守卫——快速切换
     *  来源/素材时，晚到的旧分类结果不得回填覆盖新选择。 */
    /** A04（F2-1）+C06（X5）：上传图片=解码校验 → 转存 App 私有稳定副本 →
     *  原子切源。content URI 不直接进长期配置（重启/授权失效后不可读）；
     *  私有副本以 App 属主常读，重绘随时可用原色字节。 */
    fun applyUploadedIcon(uri: String) {
        val gen = session.bumpInput()
        // 解码、转存要花一点时间：这期间屏幕上的旧图标就不是当前选择的结果了，先标「生成中」（OI26-06）；
        // 解码失败会退回去重算，不会停在「生成中」
        markUpdating()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val app = getApplication<Application>()
                    // 原始字节全量读入（内容寻址需要）——文件量级，安全
                    val bytes: ByteArray = if (uri.startsWith("content://")) {
                        app.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() }
                            ?: return@withContext null
                    } else {
                        File(android.net.Uri.parse(uri).path ?: uri).takeIf { it.exists() }?.readBytes()
                            ?: return@withContext null
                    }
                    // K5（Z2）：采样解码——长边 ≤512，分类/副本/预览都不需要全分辨率
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        ?: return@withContext null
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    val classified = IconRedrawEngine.classifyInput(px, bmp.width)
                    // RB-2：资产仓统一导入（内容寻址+原子写；同字节复用）
                    val ref = AppIconAssetRepository.importAsset(app, bytes) ?: return@withContext null
                    bmp.recycle()
                    classified to ref.path
                } catch (e: Exception) {
                    // K4（Z2）：落盘/解码 IOException 不崩溃——保持旧选择
                    android.util.Log.w("OptIcon/AppDetailVM", "applyUploadedIcon: ${e.message}")
                    null
                }
            }
            if (!session.isCurrentInput(gen)) return@launch // 过期结果丢弃
            if (result == null) {
                _saveFeedback.value = getApplication<Application>().getString(
                    io.github.deserthouse.opticon.R.string.upload_decode_failed
                )
                computePreviewNow() // 选择没变：把刚才标成「生成中」的旧图算回来
                return@launch
            }
            val (classified, stablePath) = result
            // Q3：素材确实导入成功才置脏——失败路径（含解码失败）不留假脏，
            // 离开时不再误弹「未保存更改」
            // U-1：扁平列表使上传可从任意策略触达——落稿进 ALGORITHM 域
            editSource {
                it.copy(customIconPath = stablePath, algoSource = AlgoSource.LOCAL_FILE,
                    capturedOriginalInUse = false, redrawParams = autoParamsFor(classified))
                    .alignedTo(IconStrategy.ALGORITHM)
            }
            _algoInputClass.value = classified
            debouncePreview()
        }
    }

    /**
     * F05：使用抓取的原始通知图标作为重绘来源——转存到资产仓获取稳定引用，
     * 再走标准 LOCAL_FILE 路径（与上传同管道）。
     */
    fun useCapturedOriginal() {
        val pkg = _state.value.packageName
        val originalFile = io.github.deserthouse.opticon.engine.SharedIconStore.originalIconFile(pkg)
        if (!originalFile.exists()) {
            _saveFeedback.value = getApplication<Application>().getString(
                io.github.deserthouse.opticon.R.string.save_failed
            )
            return
        }
        val gen = session.bumpInput()
        markUpdating() // 同 applyUploadedIcon：转存期间旧图标不算当前结果；失败会重算回来
        viewModelScope.launch {
            val ref = withContext(Dispatchers.IO) {
                val bytes = runCatching { originalFile.readBytes() }.getOrNull() ?: return@withContext null
                AppIconAssetRepository.importAsset(getApplication(), bytes)
            }
            if (!session.isCurrentInput(gen)) return@launch
            if (ref == null) {
                _saveFeedback.value = getApplication<Application>().getString(
                    io.github.deserthouse.opticon.R.string.upload_decode_failed
                )
                computePreviewNow()
                return@launch
            }
            applyUploadedIconFromPath(ref.path, fromCaptured = true)
        }
    }

    private fun applyUploadedIconFromPath(path: String, fromCaptured: Boolean = false) {
        val gen = session.bumpInput()
        markUpdating()
        viewModelScope.launch {
            val classified = withContext(Dispatchers.IO) {
                decodeFileOrUri(getApplication(), path)?.let { bmp ->
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    IconRedrawEngine.classifyInput(px, bmp.width)
                }
            }
            if (!session.isCurrentInput(gen)) return@launch
            // U-1：同上传链——抓取原图亦可从任意策略触达，落稿进 ALGORITHM 域
            editSource {
                it.copy(customIconPath = path, algoSource = AlgoSource.LOCAL_FILE,
                    capturedOriginalInUse = fromCaptured,
                    redrawParams = classified?.let(::autoParamsFor) ?: it.redrawParams)
                    .alignedTo(IconStrategy.ALGORITHM)
            }
            _algoInputClass.value = classified
            debouncePreview()
        }
    }

    fun setCustomIconPath(path: String?) {
        editSource { it.copy(customIconPath = path, redrawParams = if (path == null) it.redrawParams else RedrawParams()) }
        debouncePreview()
        val gen = session.bumpInput()
        if (path == null) {
            _algoInputClass.value = null
            return
        }
        // M4 自动先行：换图即分类+自动参数重置（用户裁决的四条件之一）
        viewModelScope.launch {
            val cls = withContext(Dispatchers.IO) {
                decodeFileOrUri(getApplication(), path)?.let { bmp ->
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    val result = IconRedrawEngine.classifyInput(px, bmp.width)
                    bmp.recycle()
                    result
                }
            }
            if (!session.isCurrentInput(gen)) return@launch   // 过期结果丢弃
            _algoInputClass.value = cls
        }
    }

    /** 输入类 → 该类自动默认参数（M3 参数表；alpha 通路不消费 threshold，保持默认即可） */
    private fun autoParamsFor(cls: IconRedrawEngine.InputClass): RedrawParams = when (cls) {
        IconRedrawEngine.InputClass.TRANSPARENT_MARGIN -> RedrawParams()
        else -> RedrawParams()
    }

    /** 「恢复自动」：滑杆回到当前输入类的自动默认值 */
    fun restoreAutoParams() {
        // OI-13: no classification (SELF default) still restores — fall back to
        // the class-agnostic defaults instead of silently doing nothing.
        val cls = _algoInputClass.value
        drafts.edit { it.copy(redrawParams = if (cls != null) autoParamsFor(cls) else RedrawParams()) }
        debouncePreview()
    }

    /** #13 每应用色彩覆盖：null=继承全局, "mono"=强制单色, "color"=保持原色。
     *  立即写共享目录（hook 侧 mtime 缓存即时感知），不随保存流程。 */
    /** A3（R2-03）：色彩策略写互斥——快速连续切换时磁盘终态=最后一次点击，
     *  杜绝"UI 取最后完成者、磁盘取最后执行者"的顺序分离。 */
    private val colorWriteMutex = Mutex()

    fun setColorOverride(value: String?) {
        val ctx = getApplication<Application>()
        val pkg = _state.value.packageName
        // Q2：共享目录写盘（含 MediaStore/迁移检查）移出主线程；「立即生效」
        // 语义与 Coordinator 锁豁免口径不变。
        viewModelScope.launch {
            // A10（F2-4）：写入/删除结果决定 UI 显示值——失败保持旧值并如实反馈，
            // 不得出现"显示已切换但从未持久生效"。
            val ok = colorWriteMutex.withLock {
                withContext(Dispatchers.IO) {
                    if (value == null) {
                        io.github.deserthouse.opticon.engine.SharedIconStore.deleteColorOverride(ctx, pkg)
                    } else {
                        io.github.deserthouse.opticon.engine.SharedIconStore.writeColorOverride(ctx, pkg, value) != null
                    }
                }
            }
            if (ok) {
                _state.update { it.copy(colorOverride = value) }
            } else {
                _saveFeedback.value = ctx.getString(io.github.deserthouse.opticon.R.string.color_override_write_failed)
            }
        }
    }
    fun setEmojiText(text: String?) {
        // 文字是来源身份的一部分（见 editSource）：清空文字也算换来源，旧图立刻标「生成中」
        editSource { it.copy(emojiText = text) }
        debouncePreview()
    }
    /**
     * T4-A：选择 Material 图标——UI 侧已把 ImageVector 渲染为 Bitmap（Compose
     * 依赖在选择点解决），此处持久化为资产文件 + 切源；bake 读文件重绘。
     * T-B2：扁平列表可从任意策略进入——成功后策略域对齐 ALGORITHM（一次编辑）。
     */
    fun applyMaterialIcon(name: String, rendered: android.graphics.Bitmap) {
        val gen = session.bumpInput()
        markUpdating() // 同 applyUploadedIcon
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(ctx.filesDir, "assets").apply { mkdirs() }
                    val f = io.github.deserthouse.opticon.engine.MaterialIconRenderer.materialAssetPath(ctx, name)
                    f.outputStream().use { out -> rendered.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                    f.isFile
                }.getOrDefault(false)
            }
            if (!session.isCurrentInput(gen)) return@launch
            if (!ok) {
                _saveFeedback.value = ctx.getString(io.github.deserthouse.opticon.R.string.save_failed)
                computePreviewNow() // 选择没变：重算回来
                return@launch
            }
            editSource {
                it.copy(
                    materialIconName = name, algoSource = AlgoSource.MATERIAL_LIB,
                    capturedOriginalInUse = false
                ).alignedTo(IconStrategy.ALGORITHM)
            }
            debouncePreview()
        }
    }

    /** T-B2：Emoji 确认的组合落点——一次编辑 写字+切源+策略域对齐；
     *  空文本只清字不改源（沿用既有对话框语义）。 */
    fun applyEmojiText(text: String?) {
        if (text.isNullOrBlank()) {
            setEmojiText(null)
            return
        }
        changeSource {
            it.copy(
                emojiText = text, algoSource = AlgoSource.EMOJI_TEXT,
                capturedOriginalInUse = false
            ).alignedTo(IconStrategy.ALGORITHM)
        }
        debouncePreview()
    }

    fun setScale(v: Float) {
        drafts.edit { it.copy(redrawParams = it.redrawParams.copy(scale = v.coerceIn(RedrawParams.SCALE_MIN, RedrawParams.SCALE_MAX))) }
        debouncePreview()
    }
    fun setOffsetX(v: Float) {
        drafts.edit { it.copy(redrawParams = it.redrawParams.copy(offsetX = v.coerceIn(-RedrawParams.OFFSET_MAX, RedrawParams.OFFSET_MAX))) }
        debouncePreview()
    }
    fun setOffsetY(v: Float) {
        drafts.edit { it.copy(redrawParams = it.redrawParams.copy(offsetY = v.coerceIn(-RedrawParams.OFFSET_MAX, RedrawParams.OFFSET_MAX))) }
        debouncePreview()
    }
    fun setThreshold(v: Int) {
        // R2-02：与滑杆/引擎同域（10..150）
        drafts.edit { it.copy(redrawParams = it.redrawParams.copy(threshold = v.coerceIn(io.github.deserthouse.opticon.engine.RedrawParams.THRESHOLD_MIN, io.github.deserthouse.opticon.engine.RedrawParams.THRESHOLD_MAX))) }
        debouncePreview()
    }
    fun setRadius(v: Float) {
        drafts.edit { it.copy(redrawParams = it.redrawParams.copy(radius = v.coerceIn(0f, RedrawParams.RADIUS_MAX))) }
        debouncePreview()
    }

    fun showSheet() = _state.update { it.copy(sheetVisible = true) }
    fun hideSheet() = _state.update { it.copy(sheetVisible = false) }
    fun togglePreviewMode() { _state.update { it.copy(previewMode = if (it.previewMode == StatusBarMode.DARK) StatusBarMode.LIGHT else StatusBarMode.DARK) } }

    /** OI-03/OI-06: save lifecycle as observable state — no premature dirty
     *  clear, no silent delivery failure, no fire-and-forget navigation. */
    sealed interface SaveState {
        data object Idle : SaveState
        data object Saving : SaveState
        data object Saved : SaveState
        /** Saved and the caller asked to leave afterwards (unsaved-dialog path). */
        data object SavedAndExit : SaveState
        data object Failed : SaveState
    }

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    fun saveConfig(requestLeaveAfter: Boolean = false) {
        val s = _state.value
        if (!s.iconPacksLoaded || _saveState.value == SaveState.Saving) return
        val next = s.iconConfig()
        val revision = drafts.startSave()
        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            var source = HitSource.DISABLED
            var failure = R.string.save_failed
            var cleanupOk = true
            val result = try {
                withContext(Dispatchers.IO) {
                    saveEditorConfig(
                        next, PublishTransaction.coreOf(ctx),
                        AppIconConfigRepository::load, AppIconConfigRepository::save,
                        prepareIcon = prepare@{ old ->
                            val baked = if (s.strategy == IconStrategy.ASSET_IMPORT &&
                                s.assetSubStrategy == AssetSubStrategy.ICON_PACK
                            ) {
                                when (val check = packSaveCheck(s.selectedPackIconDrawable, s.packChoice())) {
                                    PackSaveCheck.AutoMatch -> bakeCurrentState(ctx, s)
                                    PackSaveCheck.Rejected -> {
                                        failure = R.string.pack_source_changed
                                        return@prepare null
                                    }
                                    is PackSaveCheck.Verify -> check.choice.verified(
                                        currentRevision = { IconPackEngine.currentRevision(ctx, check.choice.pack) },
                                        contains = {
                                            IconPackEngine.listAllIcons(ctx, check.choice.pack)
                                                ?.any { it.drawableName == check.choice.drawable } == true
                                        },
                                        read = { bakeCurrentState(ctx, s) }
                                    ) ?: run {
                                        failure = R.string.pack_source_changed
                                        return@prepare null
                                    }
                                }
                            } else bakeCurrentState(ctx, s)
                            val bitmap = baked.bitmap
                            if (bitmap == null) {
                                failure = saveBlockRes(baked.rejectedPackPreview != null, baked.rejected)
                                null
                            } else {
                                source = baked.source
                                PublishTransaction.prepare(ctx, next.pkg, bitmap, old.toJson(), next.toJson())
                                    ?.let { PreparedIcon(it, baked.detail ?: "saved") }
                            }
                        },
                        afterCommit = { old ->
                            if (!next.enabled) {
                                cleanupOk = runCatching { deleteBaked(next.pkg) }.getOrDefault(false)
                            } else {
                                val asset = old.customIconPath
                                if (asset != null && asset != next.customIconPath && _state.value.customIconPath != asset) {
                                    AppIconAssetRepository.sweepIfUnreferenced(ctx, asset)
                                }
                            }
                        }
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                TraceLogger.e(TAG, "saveConfig: unexpected failure", e)
                SaveResult.FAILED
            }

            val outcome = drafts.finishSave(next, revision, result == SaveResult.SAVED, requestLeaveAfter)
            if (outcome == SaveOutcome.Saved || outcome == SaveOutcome.SavedExit) {
                _state.update { it.copy(hitSource = source, hitSourceResolved = true) }
            }
            _saveState.value = when (outcome) {
                SaveOutcome.Failed -> SaveState.Failed
                SaveOutcome.SavedExit -> SaveState.SavedAndExit
                else -> SaveState.Saved
            }
            _saveFeedback.value = ctx.getString(when {
                result == SaveResult.RECOVERY_PENDING -> R.string.save_recovery_pending
                result == SaveResult.FAILED -> failure
                !cleanupOk -> R.string.save_disable_cleanup_failed
                outcome == SaveOutcome.SavedStayDirty -> R.string.save_partial_newer_draft
                next.enabled -> R.string.config_saved
                else -> R.string.config_saved_disabled
            })
        }
    }

    private fun debouncePreview() { redrawDebounceJob?.cancel(); redrawDebounceJob = viewModelScope.launch { delay(DEBOUNCE_MS); runPreview() } }
    private fun computePreviewNow() { redrawDebounceJob?.cancel(); redrawDebounceJob = viewModelScope.launch { runPreview() } }

    private suspend fun runPreview() {
        val gen = session.nextPreviewRound()
        val s = _state.value
        val pkgAtStart = s.packageName // RB-3b：会话切走后过期预览不回填
        // C08（X4）：关闭态不再画应用图标伪结果——契约回落=规则库/原生图标，
        // 启动图标轮廓不代表真实回落产物；空预览+既有关闭引导文案才是诚实表达
        if (!s.methodEnabled) { _state.update { it.copy(previewBitmap = null, previewState = EditorSessionCore.PreviewState.Missing(), hitSource = HitSource.DISABLED, hitSourceResolved = true) }; return }
        _state.update { it.copy(previewState = EditorSessionCore.PreviewState.Updating(lastSourceTag = s.hitSource.name)) }
        try {
            val ctx = getApplication<Application>().applicationContext
            // 规则库有没有同步过也在这一趟里读（锁内一次，不占主线程）——无图的原因要用它分「没同步」和「没收录」
            val (result, rulesLoaded) = withContext(Dispatchers.IO) {
                bakeCurrentState(ctx, s) to IconLibEngine.isLoaded()
            }
            if (!session.isLatestPreviewRound(gen)) return // C05：过期任务不回填
            if (_state.value.packageName != pkgAtStart) return // RB-3b：会话已切走
            // Q10（C08 残余）：守卫拒绝（不可用素材）不再与"未配置"共用"?"——
            // 预览走拒绝态，判定口径与保存侧 guardHit 一致
            val ps = when {
                result.rejected -> EditorSessionCore.PreviewState.Rejected(result.detail.orEmpty())
                result.bitmap != null -> EditorSessionCore.PreviewState.Current(result.source.name)
                // OI26-03：没有图时说清是哪一种没有，预览卡据此给下一步
                else -> EditorSessionCore.PreviewState.Missing(
                    missingReason(
                        s.strategy, s.assetSubStrategy, s.algoSource, s.selectedPackIconDrawable != null,
                        result.detail, rulesLoaded
                    )
                )
            }
            _state.update {
                it.copy(
                    previewBitmap = result.bitmap ?: result.rejectedPackPreview,
                    hitSource = result.source, hitSourceResolved = true, previewState = ps
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // C05：取消继续传播，不清除新任务的进行中状态
        } catch (e: Exception) {
            if (!session.isLatestPreviewRound(gen)) return
            TraceLogger.w("OptIcon/AppDetailVM", "runPreview failed: ${e.message}")
            // OI26-06（2027-01-01）：生成出异常时不再把屏幕上已有的图标成当前结果——它是上一个来源或上一组
            // 参数的图。旧图撤下、落失败态，预览卡给「重试」。A5.2：异常也必须落终态，否则 Updating 卡死。
            _state.update {
                it.copy(
                    previewBitmap = null, hitSource = HitSource.OTHER, hitSourceResolved = true,
                    previewState = EditorSessionCore.PreviewState.Failed(it.hitSource.name)
                )
            }
        }
    }

    /** 预览失败态的「重试」 */
    fun retryPreview() = computePreviewNow()

    /** 从设置页回来之后重算一次预览（2027-01-01 盲审 P2）：在设置里同步了规则库再回来，预览卡还停在
     *  「还没同步规则库」，下一张卡却已经写「已收录」。页面的打开状态没变、`loadApp` 不会再跑，由界面在回来时调这里。 */
    fun refreshPreview() = computePreviewNow()

    private fun bakeCurrentState(context: android.content.Context, s: AppDetailState): IconEngine.BakeResult {
        // A3（阶段 3）：统一烘焙入口——预览与保存共用同一生产路径。
        // VM 只负责从 UI 状态构造 config + inputs；引擎负责全部处理。
        val config = s.iconConfig()
        val inputs = io.github.deserthouse.opticon.engine.BakeInputs(
            adaptiveForeground = s.adaptiveForeground,
            perfectIconsBitmap = s.perfectIconsBitmap,
            hitSource = s.hitSource
        )
        return io.github.deserthouse.opticon.engine.bakeFromConfigEntry(context, config, inputs)
    }

    private fun bakeDir() = File(getApplication<Application>().filesDir, BAKED_DIR).apply {
        if (!exists()) mkdirs()
        // Make directory world-traversable so SystemUI (UID 1000) can access files inside
        setExecutable(true, false)
        setReadable(true, false)
    }
    private fun drawableToBitmap(d: Drawable, size: Int): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) return Bitmap.createScaledBitmap(d.bitmap, size, size, true)
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); d.setBounds(0, 0, size, size); d.draw(Canvas(b)); return b
    }

    /** V05+K2（Z2）：终态幂等删除——hook 只读共享 canonical 文件，它不存在即
     *  交付终态达成；私有位删除照常判定；仅实际残留报失败（假告警已修）。 */
    private fun deleteBaked(pkg: String): Boolean {
        val png = File(bakeDir(), "$pkg.png")
        val meta = File(bakeDir(), "$pkg.meta")
        val private1 = if (png.exists()) runCatching { png.delete() }.getOrDefault(false) else true
        val private2 = if (meta.exists()) runCatching { meta.delete() }.getOrDefault(false) else true
        val sharedGone = !io.github.deserthouse.opticon.engine.SharedIconStore.iconFile(pkg).exists()
        return sharedGone && private1 && private2
    }

    private fun decodeFileOrUri(context: android.content.Context, path: String): Bitmap? {
        return if (path.startsWith("content://")) {
            try { val uri = android.net.Uri.parse(path); context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
        } else { BitmapFactory.decodeFile(path) }
    }

    override fun onCleared() { super.onCleared(); redrawDebounceJob?.cancel() }

}
