package io.github.deserthouse.opticon.ui.screen

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.theme.OptShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// ME-03 (B2): full-screen asset picker.
// Browsing thousands of pack icons no longer lives in a 180dp nested
// window. The picker holds a DRAFT selection — cancel changes nothing,
// Apply commits atomically via ViewModel.applyAssetSelection.
// Perf measures kept: stable keys, 60ms decode debounce, LruCache,
// launcher-style ordering (sortPackIcons); one cell per drawable (aggregation upstream, 批 W4).
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetPickerScreen(
    state: AppDetailState,
    onDismiss: () -> Unit,
    onConfirm: (AssetSubStrategy, String?, String?, Bitmap?, Long?) -> Unit,
    // T-B2：扁平来源列表指定预选段（PICP/图标包直达）；null=沿用当前草稿段。
    // 只动初始值——草稿/Apply/Back 契约（V03/U-A1）原样保留。
    initialSub: AssetSubStrategy? = null
) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { onDismiss() }

    // ── Draft selection (cancel-safe) ──
    // V03（RB-3c）：可保存草稿态——旋转/回收后选择保留。
    // Bitmap(draftPicp)与图标列表不进 Bundle（按 ID 重载），保持 remember。
    var draftSubName by rememberSaveable { mutableStateOf(initialSub?.name ?: state.assetSubStrategy.name) }
    var draftPicp by remember { mutableStateOf(state.perfectIconsBitmap) }
    var picpLoading by remember { mutableStateOf(false) }
    var picpFailed by rememberSaveable { mutableStateOf(false) } // C11：下载失败可判读+可重试
    val scope = rememberCoroutineScope()
    // R2-13：loadApp 的 PICP 自动预取晚于选择器打开时补灌草稿（避免重复下载）
    LaunchedEffect(state.perfectIconsBitmap) {
        if (draftPicp == null) draftPicp = state.perfectIconsBitmap
    }

    // U-A1（ME-03 尾巴）：Apply 前草稿校验——各子策略必须有可产物的素材，
    // 否则禁用并说明；防止"应用一个空来源"把详情带回无效配置
    val sub = subOf(draftSubName)
    val switch: (AssetSubStrategy) -> Unit = { draftSubName = it.name }
    val pages = rememberSaveableStateHolder()
    pages.SaveableStateProvider(sub.name) {
        if (sub == AssetSubStrategy.ICON_PACK) {
            IconPackPicker(state, onDismiss, switch) { pack, drawable, revision ->
                onConfirm(sub, pack, drawable, draftPicp, revision)
            }
        } else {
            val ready = if (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE) state.isAdaptiveIcon == true
                else draftPicp != null
            PickerLayout(state, sub, onDismiss, switch, ready, onApply = {
                onConfirm(sub, state.selectedIconPack, state.selectedPackIconDrawable, draftPicp, state.selectedPackRevision)
            }) {
                if (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE) {
                    AdaptivePickerSection(state)
                } else {
                    PicpPickerSection(state, draftPicp, picpLoading, picpFailed) {
                        if (picpLoading) return@PicpPickerSection
                        picpLoading = true
                        picpFailed = false
                        scope.launch {
                            val bmp = withContext(Dispatchers.IO) { PicpEngine.downloadIcon(context, state.packageName) }
                            draftPicp = bmp
                            picpFailed = bmp == null
                            picpLoading = false
                        }
                    }
                }
            }
        }
    }
}

private fun subOf(name: String): AssetSubStrategy =
    runCatching { AssetSubStrategy.valueOf(name) }.getOrDefault(AssetSubStrategy.ADAPTIVE_DECOMPOSE)

private fun AssetSubStrategy.label() = when (this) {
    AssetSubStrategy.ADAPTIVE_DECOMPOSE -> R.string.asset_sub_adaptive
    AssetSubStrategy.PERFECT_ICONS -> R.string.asset_sub_picp
    AssetSubStrategy.ICON_PACK -> R.string.asset_sub_pack
}

/** Only the actions stay above the scroll area. Source switching also works at 200% font scale. */
@Composable
internal fun PickerLayout(
    state: AppDetailState,
    sub: AssetSubStrategy,
    onDismiss: () -> Unit,
    onSwitch: (AssetSubStrategy) -> Unit,
    canApply: Boolean,
    onApply: () -> Unit,
    content: @Composable () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val large = LocalDensity.current.fontScale > 1.35f
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)
            .safeDrawingPadding().padding(horizontal = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, stringResource(R.string.asset_picker_close))
            }
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier.clip(OptShapes.medium).clickable { menu = true }
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(
                            stringResource(if (large) sub.label() else R.string.asset_picker_title),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (!large) Text(
                            state.appName + " · " + stringResource(sub.label()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.source_change_title))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    AssetSubStrategy.entries.forEach { section ->
                        DropdownMenuItem(
                            text = { Text(stringResource(section.label())) },
                            trailingIcon = { if (section == sub) Icon(Icons.Filled.Check, null) },
                            onClick = { menu = false; onSwitch(section) }
                        )
                    }
                }
            }
            TextButton(enabled = canApply && state.iconPacksLoaded, onClick = onApply) {
                Text(stringResource(R.string.asset_picker_apply), maxLines = 1)
            }
        }
        content()
    }
}

@Composable
private fun AdaptivePickerSection(state: AppDetailState) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (state.isAdaptiveIcon == null) {
            Text(stringResource(R.string.processing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (state.isAdaptiveIcon == false) {
            Text(stringResource(R.string.strategy_asset_b_not_adaptive), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
        } else {
            Text(stringResource(R.string.strategy_asset_b_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    Text(stringResource(R.string.strategy_asset_b_foreground), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    if (state.adaptiveForeground != null) {
                        Image(state.adaptiveForeground!!.asImageBitmap(), "fg", Modifier.size(72.dp).clip(OptShapes.small))
                    }
                }
                Column {
                    Text(stringResource(R.string.strategy_asset_b_background), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    if (state.adaptiveBackground != null) {
                        Image(state.adaptiveBackground!!.asImageBitmap(), "bg", Modifier.size(72.dp).clip(OptShapes.small))
                    }
                }
            }
        }
    }
}

// ━━━ PICP (download to draft — commit only via Apply) ━━━
@Composable
private fun PicpPickerSection(
    state: AppDetailState,
    draftPicp: Bitmap?,
    loading: Boolean,
    failed: Boolean,
    onDownload: () -> Unit
) {
    val context = LocalContext.current
    // Q2（K11）：首次 hasIcon() 会整读 PICP 索引文件——IO 移出组合；
    // null=索引加载中，渲染空白位而非闪现"未收录"
    val hasPicp by produceState<Boolean?>(initialValue = null, state.packageName) {
        value = withContext(Dispatchers.IO) { PicpEngine.hasIcon(state.packageName, context) }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (hasPicp) {
            // S5：索引加载中给占位，不渲染空白段
            null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.packs_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            true -> {
            if (draftPicp != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(draftPicp.asImageBitmap(), "picp", Modifier.size(72.dp).clip(OptShapes.small))
                    Text(stringResource(R.string.asset_picp_ready), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }
            OutlinedButton(onClick = onDownload, enabled = !loading, modifier = Modifier.fillMaxWidth(), shape = OptShapes.medium) {
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(stringResource(if (failed) R.string.picp_download_retry else R.string.asset_picp_download))
            }
            if (failed) {
                Text(
                    stringResource(R.string.picp_download_failed),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            }
            else -> {
            Card(Modifier.fillMaxWidth(), shape = OptShapes.medium, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.strategy_picp_not_downloaded), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    // T0：未同步死端引导——告诉用户去设置同步（此前只提"去项目提交"，
                    // 用户第一次进来会撞死端）
                    Text(stringResource(R.string.picp_go_to_settings), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.strategy_picp_submit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PicpEngine.FEEDBACK_URL))) }, modifier = Modifier.fillMaxWidth(), shape = OptShapes.small) {
                        Text(stringResource(R.string.strategy_picp_submit_btn))
                    }
                }
            }
            }
        }
    }
}
