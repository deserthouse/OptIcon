package io.github.deserthouse.opticon.ui.screen

import android.graphics.Bitmap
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import io.github.deserthouse.opticon.engine.PicpAvailability
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.picpAvailability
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
// sectioned browse and grouped search (PackSearch, 批 5); one cell per drawable (aggregation upstream, 批 W4).
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetPickerScreen(
    state: AppDetailState,
    onDismiss: () -> Unit,
    onConfirm: (AssetSubStrategy, String?, String?, Bitmap?, Long?) -> Unit,
    // T-B2：扁平来源列表指定预选段（PICP/图标包直达）；null=沿用当前草稿段。
    // 只动初始值——草稿/Apply/Back 契约（V03/U-A1）原样保留。
    initialSub: AssetSubStrategy? = null,
    // OI26-07（2027-01-01）：图标库没同步 / 本地图标读不出来时，从这里去设置页同步。回来时本页的打开态、
    // 选中的分段、详情页的草稿都还在（rememberSaveable + 各自的 ViewModel），索引重新读一遍。
    onOpenSettings: () -> Unit = {},
    // 批 5：图标包页一个包都没有时的「返回换来源」——回详情页并直接打开来源列表（这一页不放换来源的下拉）
    onChangeSource: () -> Unit = onDismiss
) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { onDismiss() }
    // 外链打不开时的提示（没有浏览器、或被系统拦下）；选择器是整页 Column，没有 Scaffold，提示挂在布局的底部
    val snackbarHostState = remember { SnackbarHostState() }
    val openLink = rememberLinkOpener(snackbarHostState)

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
            IconPackPicker(state, onDismiss, switch, onChangeSource) { pack, drawable, revision ->
                onConfirm(sub, pack, drawable, draftPicp, revision)
            }
        } else {
            val ready = if (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE) state.isAdaptiveIcon == true
                else draftPicp != null
            PickerLayout(
                state, sub, onDismiss, switch, ready,
                onApply = {
                    onConfirm(sub, state.selectedIconPack, state.selectedPackIconDrawable, draftPicp, state.selectedPackRevision)
                },
                snackbarHostState = snackbarHostState
            ) {
                if (sub == AssetSubStrategy.ADAPTIVE_DECOMPOSE) {
                    AdaptivePickerSection(state)
                } else {
                    // 去设置页之前先把「读不出来」的标记清掉：同步完回来这一页重新组合，标记还留着的话会一直说文件读不出来
                    // （盲审 P2，2027-01-01）；没同步就回来，再点「获取素材」失败时会重新标上
                    PicpPickerSection(state, draftPicp, picpLoading, picpFailed, { picpFailed = false; onOpenSettings() }, openLink) {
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
    // 外链打不开等提示挂在布局底部（OI26-07）；null = 这一页没有要提示的事
    snackbarHostState: SnackbarHostState? = null,
    // 批 5：图标包页 switchable = false——标题写明「为 <应用名> 选图标」，不放换来源的下拉（换来源回详情页的来源行）
    switchable: Boolean = true,
    content: @Composable () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val large = LocalDensity.current.fontScale > 1.35f
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)
            .safeDrawingPadding().padding(horizontal = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, stringResource(R.string.asset_picker_close))
            }
            if (switchable) Box(Modifier.weight(1f)) {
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
            } else {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.pack_pick_for, state.appName),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(enabled = canApply && state.iconPacksLoaded, onClick = onApply) {
                Text(stringResource(R.string.asset_picker_apply), maxLines = 1)
            }
        }
        content()
    }
    snackbarHostState?.let { SnackbarHost(it, Modifier.align(Alignment.BottomCenter)) }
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
/** 图标库这一段的正文（OI26-07，2027-01-01）：先说清现在处于哪种情况，再给对路的下一步。
 *  没同步 → 主按钮「去设置同步」；同步过、库里没有这个应用 → 这时才给「提交申请」；索引里有、本地文件读不出来 →
 *  重新同步。原先三种情况都是一句「本地暂无」加一个「去 GitHub 提交申请」，新用户以为社区确认没适配。 */
@Composable
private fun PicpPickerSection(
    state: AppDetailState,
    draftPicp: Bitmap?,
    loading: Boolean,
    failed: Boolean,
    onOpenSettings: () -> Unit,
    openLink: (String) -> Unit,
    onFetch: () -> Unit
) {
    val context = LocalContext.current
    // Q2（K11）：首次读 PICP 索引是整读文件——IO 移出组合；null=索引加载中，渲染占位而非闪现"没有"
    val indexed by produceState<PicpAvailability?>(initialValue = null, state.packageName) {
        value = withContext(Dispatchers.IO) {
            picpAvailability(PicpEngine.getIndexedCount(context), PicpEngine.hasIcon(state.packageName, context), null)
        }
    }
    // 索引里有、读了一次没读出来 = 文件缺失或坏了（文件这一层只有点过「获取素材」才知道）
    val availability = if (indexed == PicpAvailability.READY && failed) PicpAvailability.UNREADABLE else indexed
    val sizeHint = stringResource(R.string.picp_sync_size_hint)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (availability) {
            // S5：索引加载中给占位，不渲染空白段
            null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.packs_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PicpAvailability.LIBRARY_NOT_SYNCED -> PicpStatusCard(
                message = stringResource(R.string.picp_library_not_synced),
                hint = sizeHint,
                actionLabel = stringResource(R.string.picp_go_to_settings_btn),
                onAction = onOpenSettings
            )
            PicpAvailability.NOT_IN_LIBRARY -> PicpStatusCard(
                message = stringResource(R.string.picp_not_in_library, state.appName),
                hint = stringResource(R.string.picp_request_hint),
                actionLabel = stringResource(R.string.strategy_picp_submit_btn),
                onAction = { openLink(PicpEngine.FEEDBACK_URL) },
                // 库同步过、没有这个应用：外链的申请是次级动作，不做成实心的主动作
                primary = false
            )
            PicpAvailability.UNREADABLE -> PicpStatusCard(
                message = stringResource(R.string.picp_unreadable),
                hint = sizeHint,
                actionLabel = stringResource(R.string.picp_resync),
                onAction = onOpenSettings,
                error = true
            )
            PicpAvailability.READY -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draftPicp != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Image(draftPicp.asImageBitmap(), "picp", Modifier.size(72.dp).clip(OptShapes.small))
                        Text(stringResource(R.string.asset_picp_ready), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
                OutlinedButton(onClick = onFetch, enabled = !loading, modifier = Modifier.fillMaxWidth(), shape = OptShapes.medium) {
                    if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.asset_picp_download))
                }
            }
        }
    }
}

/** 图标库不可用时的那张卡：一句现状（error 时用错误色）、一个整宽的动作，下面一行补充说明。
 *  应用内的下一步（去设置同步）是实心按钮；把人带去应用外的（提交申请）是描边按钮（primary = false）。 */
@Composable
private fun PicpStatusCard(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    hint: String? = null,
    error: Boolean = false,
    primary: Boolean = true
) {
    Card(Modifier.fillMaxWidth(), shape = OptShapes.medium, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                message, style = MaterialTheme.typography.bodyMedium,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            if (primary) {
                Button(onClick = onAction, modifier = Modifier.fillMaxWidth(), shape = OptShapes.medium) {
                    Text(actionLabel)
                }
            } else {
                OutlinedButton(onClick = onAction, modifier = Modifier.fillMaxWidth(), shape = OptShapes.medium) {
                    Text(actionLabel)
                }
            }
            hint?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
