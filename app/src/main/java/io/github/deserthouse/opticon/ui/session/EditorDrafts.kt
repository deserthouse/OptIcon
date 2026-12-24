package io.github.deserthouse.opticon.ui.session

import androidx.lifecycle.SavedStateHandle
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.engine.publish.jsonGetString
import io.github.deserthouse.opticon.ui.session.EditorSessionCore.SaveOutcome
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

/** 预览、保存和进程回收共用同一份小值快照。位图和立即生效的颜色覆盖不入草稿。 */
internal fun AppDetailState.iconConfig() = AppIconConfig(
    pkg = packageName, enabled = methodEnabled, strategy = strategy,
    assetSubStrategy = assetSubStrategy, algoSource = algoSource,
    iconPackPkg = selectedIconPack, packDrawable = selectedPackIconDrawable,
    customIconPath = customIconPath, materialIconName = materialIconName,
    emojiText = emojiText, params = redrawParams
)

private fun AppDetailState.withConfig(c: AppIconConfig) = copy(
    methodEnabled = c.enabled, strategy = c.strategy,
    assetSubStrategy = c.assetSubStrategy ?: AssetSubStrategy.ADAPTIVE_DECOMPOSE,
    algoSource = c.algoSource ?: AlgoSource.SELF,
    selectedIconPack = c.iconPackPkg, selectedPackIconDrawable = c.packDrawable,
    customIconPath = c.customIconPath, materialIconName = c.materialIconName,
    emojiText = c.emojiText, redrawParams = c.params
)

/** 主线程串行调用。保存期间仍允许编辑，只有当前版本提交成功才能清稿。 */
internal class EditorDrafts(
    private val state: MutableStateFlow<AppDetailState>,
    private val session: EditorSessionCore,
    private val handle: SavedStateHandle
) {
    private val dirty = MutableStateFlow(false)
    val isDirty = dirty.asStateFlow()
    private var committed: AppIconConfig? = null
    private var saving = false

    fun load(base: AppDetailState, saved: AppIconConfig) {
        val initial = base.withConfig(saved)
        // 将仓库的可空默认值归一到界面实际使用的值，撤销最后一步就能回到干净状态。
        val baseline = initial.iconConfig()
        committed = baseline
        val raw = handle.get<String>("draft_${saved.pkg}")
        val restored = raw?.let { decodeDraft(it, baseline) }
        val config = restored ?: baseline
        val revision = restored?.let { handle.get<Long>("packRevision_${saved.pkg}") }
            ?: base.iconPacks.find { it.packageName == config.iconPackPkg }?.revision
        val current = initial.withConfig(config).copy(selectedPackRevision = revision)
        if (current.iconConfig() != baseline) session.touch()
        state.value = current
        remember(current)
    }

    fun edit(change: (AppDetailState) -> AppDetailState) {
        if (!state.value.iconPacksLoaded) return
        // StateFlow 可能重试 change，递增版本和写入 Bundle 只能在成功更新后做一次。
        val next = state.updateAndGet(change)
        session.touch()
        remember(next)
    }

    private fun remember(editor: AppDetailState) {
        val current = editor.iconConfig()
        val key = "draft_${current.pkg}"
        // 若用户在保存中改回旧值，稍后旧值将不再是基准，必须保留这次编辑。
        dirty.value = saving || current != committed
        if (dirty.value) {
            handle[key] = current.toJson()
            handle["packRevision_${current.pkg}"] = editor.selectedPackRevision
        } else discard()
    }

    fun startSave(): Long {
        saving = true
        return session.saveStarted()
    }

    fun finishSave(saved: AppIconConfig, revision: Long, ok: Boolean, leave: Boolean): SaveOutcome {
        saving = false
        val result = session.resolveSaveCompletion(revision, ok, leave)
        if (ok) committed = saved
        when (result) {
            SaveOutcome.Saved, SaveOutcome.SavedExit -> discard()
            SaveOutcome.SavedStayDirty -> dirty.value = true
            SaveOutcome.Failed -> remember(state.value)
        }
        return result
    }

    fun discard() {
        handle.remove<String>("draft_${state.value.packageName}")
        handle.remove<Long>("packRevision_${state.value.packageName}")
        dirty.value = false
    }
}

/** 旧格式的文本可以包含任意个 |。前九列固定，五个参数从尾端读，坏参数只回退该项。 */
internal fun decodeDraft(raw: String, base: AppIconConfig): AppIconConfig? {
    val c = if (raw.startsWith("{")) {
        if (!raw.endsWith("}") || jsonGetString(raw, "enabled")?.toBooleanStrictOrNull() == null) return null
        AppIconConfig.fromJson(raw)?.takeIf {
            it.pkg == base.pkg && it.schemaVersion == AppIconConfig.CURRENT_SCHEMA_VERSION
        } ?: return null
    } else {
        val parts = raw.split('|')
        if (parts.size < 15 || !parts[0].matches(Regex("v[0-9]+"))) return null
        val end = parts.size - 5
        base.copy(
            enabled = parts[1].toBooleanStrictOrNull() ?: return null,
            strategy = IconStrategy.entries.find { it.name == parts[2] } ?: return null,
            assetSubStrategy = AssetSubStrategy.entries.find { it.name == parts[3] } ?: base.assetSubStrategy,
            algoSource = AlgoSource.entries.find { it.name == parts[4] } ?: base.algoSource,
            iconPackPkg = parts[5].ifBlank { null }, packDrawable = parts[6].ifBlank { null },
            customIconPath = parts[7].ifBlank { null }, materialIconName = parts[8].ifBlank { null },
            emojiText = parts.subList(9, end).joinToString("|").ifBlank { null },
            params = RedrawParams(
                scale = parts[end].toFloatOrNull() ?: base.params.scale,
                threshold = parts[end + 1].toIntOrNull() ?: base.params.threshold,
                offsetX = parts[end + 2].toFloatOrNull() ?: base.params.offsetX,
                offsetY = parts[end + 3].toFloatOrNull() ?: base.params.offsetY,
                radius = parts[end + 4].toFloatOrNull() ?: base.params.radius
            )
        )
    }
    val p = c.params
    return c.copy(params = p.copy(
        scale = p.scale.takeIf { it.isFinite() } ?: base.params.scale,
        offsetX = p.offsetX.takeIf { it.isFinite() } ?: base.params.offsetX,
        offsetY = p.offsetY.takeIf { it.isFinite() } ?: base.params.offsetY,
        radius = p.radius.takeIf { it.isFinite() } ?: base.params.radius
    ).clamped())
}
