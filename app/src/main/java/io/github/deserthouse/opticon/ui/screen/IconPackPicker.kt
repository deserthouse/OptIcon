package io.github.deserthouse.opticon.ui.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.IconEngine
import io.github.deserthouse.opticon.engine.IconPackEngine
import io.github.deserthouse.opticon.engine.IconPackEngine.IconPackInfo
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.ui.session.PackChoice
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.theme.OptShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class Catalogue(val icons: List<PackIcon>?)
private data class Preview(val choice: PackChoice, val original: Bitmap?, val glyph: Bitmap?, val rejected: Boolean)

@Composable
private fun ObservePacks(reload: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(context, owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) reload() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = reload()
        }
        val filter = IntentFilter().apply {
            addDataScheme("package")
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
}

@Composable
internal fun IconPackPicker(
    state: AppDetailState,
    onDismiss: () -> Unit,
    onSwitch: (AssetSubStrategy) -> Unit,
    onConfirm: (String, String, Long) -> Unit
) {
    val context = LocalContext.current
    var pkg by rememberSaveable { mutableStateOf(state.selectedIconPack) }
    var generation by remember { mutableIntStateOf(0) }
    val reload = { generation += 1 }
    ObservePacks(reload)

    // Reset to loading synchronously. A cancelled previous load must never supply the new grid.
    val packs by key(generation) {
        produceState<List<IconPackInfo>?>(null) {
            value = withContext(Dispatchers.IO) { IconPackEngine.listInstalledIconPacks(context) }
        }
    }
    val active = packs?.find { it.packageName == pkg }
    val catalogue by key(generation, active) {
        produceState<Catalogue?>(null) {
            if (active != null) value = withContext(Dispatchers.IO) {
                Catalogue(IconPackEngine.listAllIcons(context, active.packageName))
            }
        }
    }
    // One saveable namespace per pack. Never put bitmaps or a catalogue in the saved state.
    val sessions = rememberSaveableStateHolder()
    sessions.SaveableStateProvider(pkg.orEmpty()) {
        val saved = pkg != null && pkg == state.selectedIconPack
        var selected by rememberSaveable { mutableStateOf(state.selectedPackIconDrawable.takeIf { saved }) }
        var revision by rememberSaveable { mutableStateOf(state.selectedPackRevision.takeIf { saved }) }
        val icons = catalogue?.icons
        val choice = remember(active, catalogue, selected, revision) {
            val name = selected
            if (active != null && revision == active.revision && name != null &&
                icons?.any { it.drawableName == name } == true
            ) PackChoice(active.packageName, name, active.revision) else null
        }
        val preview by key(generation, choice, state.packageName, state.redrawParams.scale) {
            produceState<Preview?>(null) {
                if (choice != null) value = withContext(Dispatchers.IO) {
                    val original = IconPackEngine.loadIconPreview(context, choice.pack, choice.drawable, 96)
                    val result = IconEngine.bakeIconPack(
                        context, state.packageName, state.redrawParams, choice.pack, choice.drawable
                    )
                    val rejected = result.rejectedPackPreview != null
                    result.rejectedPackPreview?.recycle()
                    Preview(choice, original, result.bitmap, rejected)
                }
            }
        }
        val ready = choice?.canApply(preview?.choice, preview?.glyph != null && preview?.original != null) == true
        var checking by remember(generation, preview) { mutableStateOf(false) }
        LaunchedEffect(checking, preview) {
            if (!checking || choice == null || !ready) return@LaunchedEffect
            val valid = withContext(Dispatchers.IO) {
                IconPackEngine.currentRevision(context, choice.pack) == choice.revision
            }
            if (valid) onConfirm(choice.pack, choice.drawable, choice.revision) else reload()
        }

        val gridState = rememberSaveableStateHolder()
        var menu by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val selector: @Composable () -> Unit = {
            PackMenu(packs.orEmpty(), active, menu, { menu = it }) {
                menu = false
                if (it != pkg) {
                    focus.clearFocus()
                    pkg = it
                }
            }
        }
        PickerLayout(state, AssetSubStrategy.ICON_PACK, onDismiss, onSwitch, ready && !checking, { checking = true }) {
            if (active == null || icons.isNullOrEmpty()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (!packs.isNullOrEmpty()) selector()
                    val problem = when {
                        packs == null -> null
                        pkg != null && active == null -> stringResource(R.string.pack_not_available, pkg.orEmpty())
                        packs.isNullOrEmpty() -> stringResource(R.string.no_icon_packs_installed)
                        active == null -> return@Column
                        catalogue == null -> null
                        icons == null -> stringResource(R.string.pack_catalog_error)
                        else -> stringResource(R.string.no_icons_in_pack)
                    }
                    if (problem == null) LoadingPacks() else {
                        Text(problem, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = reload) { Text(stringResource(R.string.pack_reload)) }
                    }
                }
            } else {
                gridState.SaveableStateProvider("grid") {
                    PackGrid(state, active, icons, selector, { menu = true }, selected, choice, preview) { name ->
                        selected = name
                        revision = active.revision
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingPacks() {
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.packs_loading), Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun PackMenu(
    packs: List<IconPackInfo>,
    active: IconPackInfo?,
    expanded: Boolean,
    expand: (Boolean) -> Unit,
    onPick: (String) -> Unit
) {
    val context = LocalContext.current
    val launchable by key(active) {
        produceState(false) {
            value = active != null && withContext(Dispatchers.IO) {
                IconPackEngine.hasLaunchableActivity(context, active.packageName)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().clip(OptShapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClickLabel = stringResource(R.string.pack_change)) { expand(true) }
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                active?.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(32.dp)) }
                Text(active?.label ?: stringResource(R.string.select_icon_pack_hint), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.ArrowDropDown, null)
            }
            DropdownMenu(expanded, onDismissRequest = { expand(false) }) {
                packs.forEach { pack ->
                    val current = pack.packageName == active?.packageName
                    DropdownMenuItem(
                        text = { Text(pack.label) },
                        leadingIcon = { pack.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(28.dp)) } },
                        trailingIcon = { if (current) Icon(Icons.Filled.Check, null) },
                        modifier = Modifier.semantics { selected = current },
                        onClick = { onPick(pack.packageName) }
                    )
                }
            }
        }
        if (launchable && active != null) {
            IconButton(onClick = {
                try {
                    context.packageManager.getLaunchIntentForPackage(active.packageName)?.let(context::startActivity)
                } catch (_: android.content.ActivityNotFoundException) { /* removed after discovery */ }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.strategy_asset_open_pack_app)) }
        }
    }
}

@Composable
private fun PackGrid(
    state: AppDetailState,
    pack: IconPackInfo,
    icons: List<PackIcon>,
    selector: @Composable () -> Unit,
    switch: () -> Unit,
    selected: String?,
    choice: PackChoice?,
    preview: Preview?,
    onPick: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var locate by rememberSaveable { mutableStateOf(choice != null) }
    val grid = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val selectedFocus = remember { FocusRequester() }
    // 搜索期间保留上一份结果：每敲一个字都重置成空，网格会闪成加载圈（批 R2-01 修过的问题）。
    // 过期结果由 LaunchedEffect 随键取消挡住；换了包或目录重读（icons 变了）才回到加载态。
    var results by remember(icons, state.packageName, state.appName) { mutableStateOf<List<PackIcon>?>(null) }
    LaunchedEffect(icons, state.packageName, state.appName, query) {
        if (query.isNotEmpty()) delay(180)
        results = withContext(Dispatchers.Default) {
            IconPackEngine.sortPackIcons(icons, state.packageName, state.appName, query)
        }
    }
    val visible = results
    LaunchedEffect(visible, locate, choice) {
        if (visible == null || !locate) return@LaunchedEffect
        val index = visible.indexOfFirst { it.drawableName == choice?.drawable }
        if (index >= 0) {
            grid.scrollToItem(index)
            androidx.compose.runtime.withFrameNanos { }
            if (grid.layoutInfo.visibleItemsInfo.any { it.index == index }) selectedFocus.requestFocus()
        }
        locate = false
    }
    fun search(text: String) {
        query = text
        locate = false
        grid.requestScrollToItem(0)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tight = maxHeight < 300.dp
        val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val large = LocalDensity.current.fontScale > 1.35f
        val wide = maxWidth >= 520.dp && maxHeight < 330.dp
        Column(Modifier.fillMaxSize()) {
            if (!wide && (!tight || !ime)) selector()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (wide) Box(Modifier.weight(1f)) { selector() }
                OutlinedTextField(
                    value = query, onValueChange = ::search, singleLine = true,
                    placeholder = {
                        Text(stringResource(if (large || wide) R.string.pack_search_short else R.string.icon_pack_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isEmpty()) null else ({
                        IconButton(onClick = { search("") }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.pack_clear_query))
                        }
                    }),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.weight(1f).padding(vertical = if (tight) 2.dp else 6.dp)
                )
            }
            if (visible != null && !tight) {
                val mappings = remember(visible) { visible.sumOf { it.components.size } }
                val shown = if (visible.size == icons.size) "${icons.size}" else "${visible.size}/${icons.size}"
                Text(
                    stringResource(R.string.pack_icons_count, shown, mappings), Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    visible == null -> LoadingPacks()
                    visible.isEmpty() -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(stringResource(R.string.pack_no_results), style = MaterialTheme.typography.bodyMedium)
                        Row {
                            TextButton(onClick = { search("") }) { Text(stringResource(R.string.pack_clear_query)) }
                            TextButton(onClick = { focus.clearFocus(); switch() }) { Text(stringResource(R.string.pack_change)) }
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (tight) 92.dp else 112.dp),
                        state = grid,
                        contentPadding = PaddingValues(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(visible, key = { it.drawableName }) { icon ->
                            val picked = choice?.drawable == icon.drawableName
                            PickerIconCell(
                                icon, pack, picked, tight, if (picked) Modifier.focusRequester(selectedFocus) else Modifier,
                                onSelect = { onPick(icon.drawableName) }
                            )
                        }
                    }
                }
            }
            if (selected != null) {
                PreviewStrip(pack, selected, choice, preview, tight || large) {
                    focus.clearFocus()
                    query = ""
                    locate = true
                }
            } else if (!tight) {
                Text(
                    stringResource(R.string.pack_pick_hint), Modifier.padding(vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PreviewStrip(
    pack: IconPackInfo,
    name: String,
    choice: PackChoice?,
    preview: Preview?,
    compact: Boolean,
    locate: () -> Unit
) {
    val error = when {
        choice == null -> R.string.pack_source_changed
        preview == null -> null
        preview.rejected -> R.string.pack_glyph_rejected
        preview.glyph == null || preview.original == null -> R.string.pack_preview_error
        else -> null
    }
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.pack_selected, pack.label, name)
    Row(
        Modifier.fillMaxWidth().clip(OptShapes.medium)
            .background(if (error != null) colors.errorContainer else colors.secondaryContainer)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (preview?.original != null) {
            Image(preview.original.asImageBitmap(), stringResource(R.string.pack_original),
                Modifier.size(34.dp).clip(OptShapes.small).background(Color(0xFFBDBDBD)).padding(3.dp))
        }
        if (preview?.glyph != null) {
            val mask = preview.glyph.asImageBitmap()
            Image(mask, stringResource(R.string.preview_mode_dark),
                Modifier.size(34.dp).clip(OptShapes.small).background(Color(0xFF202124)).padding(4.dp))
            Image(mask, stringResource(R.string.preview_mode_light),
                Modifier.size(34.dp).clip(OptShapes.small).background(Color.White).padding(4.dp),
                colorFilter = ColorFilter.tint(Color(0xFF202124)))
        } else if (error == null) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        Text(
            when {
                error != null -> stringResource(error)
                compact -> name
                else -> label
            },
            Modifier.weight(1f).semantics {
                if (compact && error == null) contentDescription = label
            }, style = MaterialTheme.typography.labelMedium,
            color = if (error == null) colors.onSecondaryContainer else colors.onErrorContainer,
            maxLines = if (error != null) 3 else 2, overflow = TextOverflow.Ellipsis
        )
        if (choice != null) {
            IconButton(onClick = locate) {
                Icon(Icons.Rounded.MyLocation, stringResource(R.string.pack_locate))
            }
        }
    }
}

@Composable
private fun PickerIconCell(
    icon: PackIcon,
    pack: IconPackInfo,
    selected: Boolean,
    compact: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit
) {
    val context = LocalContext.current
    var preview by remember(pack, icon.drawableName) { mutableStateOf<Bitmap?>(null) }
    // 60ms debounce: cells flying past during a fling never cost a decode
    LaunchedEffect(pack, icon.drawableName) {
        delay(60)
        preview = IconPackEngine.loadIconPreviewCached(context, pack.packageName, icon.drawableName, 96, pack.revision)
    }
    Column(
        modifier.fillMaxWidth().clip(OptShapes.medium).semantics { this.selected = selected }
            .clickable(onClick = onSelect).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth().height(if (compact) 48.dp else 72.dp)
                .clip(OptShapes.small)
                // V08（Y5）+T-B2①：素材极性与主题解耦——固定浅画布上叠加
                // 微弱棋盘格纹理，白色/浅色素材的透明区域与画布底可辨
                .background(androidx.compose.ui.graphics.Color(0xFFF7F5FA))
                .drawBehind {
                    // 8px 棋盘格（与 AOSP 透明指示一致）；alpha 极低只提供纹理提示
                    val sq = 8.dp.toPx()
                    val light = androidx.compose.ui.graphics.Color(0xFFE8E6EF)
                    for (row in 0 until (size.height / sq).toInt() + 1) {
                        for (col in 0 until (size.width / sq).toInt() + 1) {
                            if ((row + col) % 2 == 0) {
                                drawRect(light, topLeft = Offset(col * sq, row * sq), size = Size(sq, sq))
                            }
                        }
                    }
                }
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, OptShapes.small) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            if (preview != null) {
                Image(preview!!.asImageBitmap(), icon.drawableName, Modifier.size(if (compact) 40.dp else 56.dp))
            }
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Check, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            icon.drawableName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
