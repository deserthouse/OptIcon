package io.github.deserthouse.opticon.ui.screen

import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import io.github.deserthouse.opticon.engine.IconPackEngine.PackCatalogue
import io.github.deserthouse.opticon.engine.IconPackEngine.PackIcon
import io.github.deserthouse.opticon.engine.IconPackEngine.PackOverview
import io.github.deserthouse.opticon.engine.PackSearch
import io.github.deserthouse.opticon.engine.PackSearch.GridRow
import io.github.deserthouse.opticon.engine.PackSearch.SectionLabel
import io.github.deserthouse.opticon.ui.session.PackChoice
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.theme.OptShapes
import io.github.deserthouse.opticon.util.TraceLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class Catalogue(val value: PackCatalogue?)
private data class Preview(val choice: PackChoice, val original: Bitmap?, val glyph: Bitmap?, val rejected: Boolean)

/** 网格这一刻的行，连同计数行要的数：命中数与它们带的映射数（折叠着的也算——计数行说的是命中了多少，不是画了多少）。
 *  还记着它是按哪个查询词、哪种展开状态算出来的：定位只能拿「和当前输入一致」的那一份算位置（审查 P2，2027-01-02）。 */
private data class GridRows(
    val rows: List<GridRow>, val hits: Int, val mappings: Int,
    val query: String, val unfolded: Boolean
)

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

/**
 * 图标包选图（批 5，2027-01-02「选图第二步」）：
 * - 顶栏写明「为 <应用名> 选图标」，不放换来源的下拉——换来源回详情页的来源行；一个包都没有时给「返回换来源」。
 * - 选包走底部面板（[PackSheet]）：包标、名字、2～3 枚小样（直接给本应用的图标排第一）、当前标记。
 * - 没有保存过的包时替用户定默认包（只装了一个 / 唯一直接匹配的），定不了先出面板；用户点过之后不再改动。
 * - 网格按段浏览（此应用 / 名称相近 / 包内分类 / 全部图标），搜索结果按命中原因分段，「更多组件匹配」默认折叠。
 * - 每个包一份可保存的会话（选中名、revision、查询词、滚动位置）；选中身份只有一个（包名 + drawable 名）。
 */
@Composable
internal fun IconPackPicker(
    state: AppDetailState,
    onDismiss: () -> Unit,
    onSwitch: (AssetSubStrategy) -> Unit,
    onChangeSource: () -> Unit,
    onConfirm: (String, String, Long) -> Unit
) {
    val context = LocalContext.current
    var pkg by rememberSaveable { mutableStateOf(state.selectedIconPack) }
    var generation by remember { mutableIntStateOf(0) }
    val reload = { generation += 1 }
    ObservePacks(reload)
    val createdAt = remember { System.currentTimeMillis() }

    // Reset to loading synchronously. A cancelled previous load must never supply the new grid.
    val packs by key(generation) {
        produceState<List<IconPackInfo>?>(null) {
            value = withContext(Dispatchers.IO) { IconPackEngine.listInstalledIconPacks(context) }
        }
    }
    // 每个包直接给本应用的图标、头几枚小样（默认选包与选包面板用）；只读 appfilter，比整份目录轻
    val overviews by key(generation, packs, state.packageName) {
        produceState<Map<String, PackOverview?>?>(null) {
            val list = packs ?: return@produceState
            value = withContext(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val map = list.associate { it.packageName to IconPackEngine.overview(context, it.packageName, state.packageName) }
                TraceLogger.d(IconPackEngine.PERF_TAG, "overviews ${list.size} packs in ${System.currentTimeMillis() - t0}ms")
                map
            }
        }
    }
    var picked by rememberSaveable { mutableStateOf(false) }   // 用户在面板里点过：之后不再替他定默认包
    var sheet by rememberSaveable { mutableStateOf(false) }
    var autoOpened by rememberSaveable { mutableStateOf(false) }
    // 默认选哪个包：已保存的包沿用（哪怕现在不可用，由下面报「暂不可用」）；没有才替用户定，定不了就先出选包面板（只自动出一次）
    LaunchedEffect(packs, overviews, picked) {
        val list = packs ?: return@LaunchedEffect
        if (picked || pkg != null || list.isEmpty()) return@LaunchedEffect
        // 只装了一个包：不必等小样读出来，立刻就定（同 PackSearch.defaultPack 的第一条）；等的这一下会让页面先空半秒
        if (list.size == 1) { pkg = list[0].packageName; return@LaunchedEffect }
        val o = overviews ?: return@LaunchedEffect
        val d = PackSearch.defaultPack(list.map { it.packageName }, o.filterValues { it?.match != null }.keys)
        if (d != null) pkg = d else if (!autoOpened) { autoOpened = true; sheet = true }
    }

    val active = packs?.find { it.packageName == pkg }
    val activeSince = remember(active) { System.currentTimeMillis() }   // 换包时重新计时
    val catalogue by key(generation, active) {
        produceState<Catalogue?>(null) {
            if (active != null) value = withContext(Dispatchers.IO) {
                Catalogue(IconPackEngine.loadCatalogue(context, active.packageName))
            }
        }
    }
    var loggedReady by remember(active) { mutableStateOf(false) }
    LaunchedEffect(catalogue) {
        if (catalogue != null && !loggedReady) {
            loggedReady = true
            val now = System.currentTimeMillis()
            TraceLogger.d(IconPackEngine.PERF_TAG,
                "catalogue ready: pack active ${now - activeSince}ms, picker open ${now - createdAt}ms")
        }
    }
    // One saveable namespace per pack. Never put bitmaps or a catalogue in the saved state.
    val sessions = rememberSaveableStateHolder()
    sessions.SaveableStateProvider(pkg.orEmpty()) {
        val saved = pkg != null && pkg == state.selectedIconPack
        var selected by rememberSaveable { mutableStateOf(state.selectedPackIconDrawable.takeIf { saved }) }
        var revision by rememberSaveable { mutableStateOf(state.selectedPackRevision.takeIf { saved }) }
        val icons = catalogue?.value?.icons
        val choice = remember(active, catalogue, selected, revision) {
            val name = selected
            if (active != null && revision == active.revision && name != null &&
                icons?.any { it.drawableName == name } == true
            ) PackChoice(active.packageName, name, active.revision) else null
        }
        val preview by key(generation, choice, state.packageName, state.redrawParams.scale) {
            produceState<Preview?>(null) {
                if (choice != null) value = withContext(Dispatchers.IO) {
                    val t0 = System.currentTimeMillis()
                    val original = IconPackEngine.loadIconPreview(context, choice.pack, choice.drawable, 96)
                    val t1 = System.currentTimeMillis()
                    val result = IconEngine.bakeIconPack(
                        context, state.packageName, state.redrawParams, choice.pack, choice.drawable
                    )
                    TraceLogger.d(IconPackEngine.PERF_TAG, "preview ${choice.drawable} load=${t1 - t0}ms bake=${System.currentTimeMillis() - t1}ms")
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
        val focus = LocalFocusManager.current
        val selector: @Composable () -> Unit = {
            PackChip(active, stringResource(R.string.select_icon_pack_hint)) { sheet = true }
        }
        val cat = catalogue?.value
        PickerLayout(
            state, AssetSubStrategy.ICON_PACK, onDismiss, onSwitch, ready && !checking, { checking = true },
            switchable = false
        ) {
            if (active == null || cat == null || cat.icons.isEmpty()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (!packs.isNullOrEmpty()) selector()
                    // 说哪一句由 PackSearch.catalogueProblem 决定（有单测）：还在读是 NONE、画加载圈，别和「读不出来」混（审查 P1）；
                    // 默认选谁还没定下来（小样在读）时也不说「先选一个包」（b5d 取证的连拍抓到它闪了半秒）
                    val problem = when (PackSearch.catalogueProblem(packs, pkg, active != null, catalogue != null, icons, overviews == null)) {
                        PackSearch.CatalogueProblem.NONE -> null
                        PackSearch.CatalogueProblem.NO_PACKS -> stringResource(R.string.no_icon_packs_installed)
                        PackSearch.CatalogueProblem.CHOOSE_PACK -> stringResource(R.string.pack_choose_prompt)   // 没替用户定、用户也没选
                        PackSearch.CatalogueProblem.PACK_UNAVAILABLE -> stringResource(R.string.pack_not_available, pkg.orEmpty())
                        PackSearch.CatalogueProblem.READ_FAILED -> stringResource(R.string.pack_catalog_error)
                        PackSearch.CatalogueProblem.EMPTY -> stringResource(R.string.no_icons_in_pack)
                    }
                    if (problem == null) {
                        LoadingPacks()
                    } else {
                        Text(problem, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        Row {
                            TextButton(onClick = reload) { Text(stringResource(R.string.pack_reload)) }
                            // 一个包都没有：这一页没有换来源的下拉，回详情页的来源列表去换
                            if (packs.isNullOrEmpty()) TextButton(onClick = onChangeSource) { Text(stringResource(R.string.pack_back_to_sources)) }
                        }
                    }
                }
            } else {
                gridState.SaveableStateProvider("grid") {
                    PackGrid(state, active, cat, selector, { sheet = true }, selected, choice, preview) { name ->
                        selected = name
                        revision = active.revision
                    }
                }
            }
        }
    }
    if (sheet && !packs.isNullOrEmpty()) {
        PackSheet(
            packs.orEmpty(), active, overviews,
            onPick = { picked = true; pkg = it; sheet = false },
            onDismiss = { sheet = false }
        )
    }
}

@Composable
private fun LoadingPacks() {
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.packs_loading), Modifier.padding(start = 8.dp))
    }
}

/** 当前包那一行：点了打开选包面板。 */
@Composable
private fun PackChip(active: IconPackInfo?, hint: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(OptShapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = stringResource(R.string.pack_change), onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        active?.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(32.dp)) }
        Text(active?.label ?: hint, Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Rounded.ArrowDropDown, null)
    }
}

/** 选包面板：每行包标、名字（重名时补包名）、2～3 枚小样（直接给本应用的排第一）、当前标记；包多时可搜。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PackSheet(
    packs: List<IconPackInfo>,
    active: IconPackInfo?,
    overviews: Map<String, PackOverview?>?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val launchable by key(active) {
        produceState(false) {
            value = active != null && withContext(Dispatchers.IO) {
                IconPackEngine.hasLaunchableActivity(context, active.packageName)
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = OptShapes.large) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.pack_sheet_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            if (packs.size > 6) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(stringResource(R.string.pack_sheet_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isEmpty()) null else ({
                        IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, stringResource(R.string.pack_clear_query)) }
                    }),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }
            val q = query.trim().lowercase()
            val shown = packs.filter { q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
            val duplicateLabels = packs.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(shown, key = { it.packageName }) { pack ->
                    PackRow(pack, current = pack.packageName == active?.packageName,
                        showPackage = pack.label in duplicateLabels, overview = overviews?.get(pack.packageName), onPick = { onPick(pack.packageName) })
                }
                if (shown.isEmpty()) item("none") {
                    Text(stringResource(R.string.pack_no_matching_packs), Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            // 打开图标包应用是次级动作：只在当前包能启动时给
            if (launchable && active != null) {
                TextButton(onClick = { openPackApp(context, active.packageName) }) {
                    Text(stringResource(R.string.strategy_asset_open_pack_app))
                }
            }
        }
    }
}

private fun openPackApp(context: Context, pkg: String) {
    try {
        context.packageManager.getLaunchIntentForPackage(pkg)?.let(context::startActivity)
    } catch (_: ActivityNotFoundException) { /* removed after discovery */ }
}

@Composable
private fun PackRow(
    pack: IconPackInfo,
    current: Boolean,
    showPackage: Boolean,
    overview: PackOverview?,
    onPick: () -> Unit
) {
    val direct = overview?.match
    val samples = (listOfNotNull(direct) + overview?.samples.orEmpty().filter { it != direct }).take(3)
    Row(
        Modifier.fillMaxWidth().clip(OptShapes.medium)
            // 选中态与点击动作同在一个无障碍节点上（同 MaterialIconCell 的写法）
            .selectable(selected = current, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = 64.dp).padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(44.dp).clip(OptShapes.small).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            pack.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(40.dp)) }
        }
        Column(Modifier.weight(1f)) {
            Text(pack.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showPackage) Text(pack.packageName, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            samples.forEach { name ->
                key(pack.packageName, name) { SampleThumb(pack, name, direct = name == direct) }
            }
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (current) Icon(Icons.Filled.Check, stringResource(R.string.pack_current), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SampleThumb(pack: IconPackInfo, name: String, direct: Boolean) {
    val context = LocalContext.current
    var bitmap by remember(pack.packageName, pack.revision, name) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pack.packageName, pack.revision, name) {
        bitmap = IconPackEngine.loadIconPreviewCached(context, pack.packageName, name, 48, pack.revision)
    }
    val desc = if (direct) stringResource(R.string.pack_direct_match) else null
    Box(
        Modifier.size(28.dp).clip(OptShapes.small).background(MaterialTheme.colorScheme.surfaceVariant)
            .then(if (direct) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, OptShapes.small) else Modifier)
            .semantics { if (desc != null) contentDescription = desc },
        contentAlignment = Alignment.Center
    ) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(24.dp).padding(2.dp)) }
    }
}

@Composable
private fun PackGrid(
    state: AppDetailState,
    pack: IconPackInfo,
    catalogue: PackCatalogue,
    selector: @Composable () -> Unit,
    switchPack: () -> Unit,
    selected: String?,
    choice: PackChoice?,
    preview: Preview?,
    onPick: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var locate by rememberSaveable { mutableStateOf(choice != null) }
    var unfolded by rememberSaveable(query) { mutableStateOf(false) }   // 「更多组件匹配」展开与否；换一个查询词回到默认
    val grid = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val selectedFocus = remember { FocusRequester() }
    val icons = catalogue.icons
    // 搜索期间保留上一份结果：每敲一个字都重置成空，网格会闪成加载圈（批 R2-01 修过的问题）。
    // 过期结果由 LaunchedEffect 随键取消挡住；换了包或目录重读（icons 变了）才回到加载态。
    var result by remember(icons, state.packageName, state.appName) { mutableStateOf<GridRows?>(null) }
    LaunchedEffect(icons, state.packageName, state.appName, query, unfolded) {
        if (query.isNotEmpty()) delay(180)
        val q = query
        val t0 = System.currentTimeMillis()
        result = withContext(Dispatchers.Default) {
            if (q.isEmpty()) GridRows(PackSearch.browseRows(PackSearch.browse(catalogue, state.packageName, state.appName)),
                icons.size, icons.sumOf { it.components.size }, q, unfolded)
            else {
                val hits = PackSearch.search(icons, state.packageName, state.appName, q)
                val rows = PackSearch.searchRows(hits, q, unfolded)
                GridRows(rows, hits.size, hits.sumOf { it.icon.components.size }, q, unfolded)
            }
        }
        TraceLogger.d(IconPackEngine.PERF_TAG, "rows q='${q.take(24)}' ${result?.rows?.size} rows in ${System.currentTimeMillis() - t0}ms")
    }
    val visible = result
    // 定位：滚到选中图标第一次出现的那一行；在屏幕上就把读屏焦点移过去。
    // 手上的结果还是按上一个查询词算的就先等（定位请求留着，这一份到了再定位）——搜索结果换成浏览分段之后行的位置全变，
    // 拿旧结果算要么滚错要么找不到，找不到还把请求消耗掉，点了跟没点一样（审查 P2，2027-01-02；决定在 PackSearch.locateIndex，有单测）
    var targetIndex by remember { mutableIntStateOf(-1) }
    LaunchedEffect(visible, locate, choice) {
        if (visible == null || !locate) return@LaunchedEffect
        val index = PackSearch.locateIndex(visible.rows, visible.query, visible.unfolded, query, unfolded, choice?.drawable)
        if (index == PackSearch.LOCATE_WAIT) return@LaunchedEffect
        if (index >= 0) {
            targetIndex = index
            grid.scrollToItem(index)
            withFrameNanos { }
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
                val shown = if (visible.hits == icons.size) "${icons.size}" else "${visible.hits}/${icons.size}"
                Text(
                    stringResource(R.string.pack_icons_count, shown, visible.mappings), Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    visible == null -> LoadingPacks()
                    visible.rows.isEmpty() -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(stringResource(R.string.pack_no_results), style = MaterialTheme.typography.bodyMedium)
                        Row {
                            TextButton(onClick = { search("") }) { Text(stringResource(R.string.pack_clear_query)) }
                            TextButton(onClick = { focus.clearFocus(); switchPack() }) { Text(stringResource(R.string.pack_change)) }
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (tight) 92.dp else 112.dp),
                        state = grid,
                        contentPadding = PaddingValues(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        visible.rows.forEachIndexed { index, row ->
                            when (row) {
                                // Compose 的网格没有吸顶标题（LazyList 才有；两版 foundation 的字节码里都没有）——同 Material 图标库那样占满一整行
                                is GridRow.Heading -> item(key = row.key, contentType = "heading", span = { GridItemSpan(maxLineSpan) }) {
                                    SectionHeading(row, large)
                                }
                                is GridRow.Folded -> item(key = row.key, contentType = "folded", span = { GridItemSpan(maxLineSpan) }) {
                                    FoldRow(row.count) { unfolded = true }
                                }
                                is GridRow.Icon -> item(key = row.key, contentType = "icon") {
                                    val picked = choice?.drawable == row.icon.drawableName
                                    PickerIconCell(
                                        row.icon, pack, picked, tight,
                                        if (picked && index == targetIndex) Modifier.focusRequester(selectedFocus) else Modifier,
                                        onSelect = { onPick(row.icon.drawableName) }
                                    )
                                }
                            }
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

/** 段标题：占满整行、只占一行（大字体下不带数量）。 */
@Composable
private fun SectionHeading(row: GridRow.Heading, large: Boolean) {
    val title = when (row.label) {
        SectionLabel.EXACT -> stringResource(R.string.pack_section_exact)
        SectionLabel.NAME -> stringResource(R.string.pack_section_name)
        SectionLabel.APP -> stringResource(R.string.pack_section_app)
        SectionLabel.COMPONENT -> stringResource(R.string.pack_section_component)
        SectionLabel.LOOSE -> stringResource(R.string.pack_section_loose)
        SectionLabel.THIS_APP -> stringResource(R.string.pack_section_this_app)
        SectionLabel.SIMILAR_NAME -> stringResource(R.string.pack_section_similar)
        SectionLabel.CATEGORY -> row.category?.takeIf { it.isNotBlank() } ?: stringResource(R.string.pack_category_uncategorized)
        SectionLabel.ALL -> stringResource(R.string.pack_section_all)
    }
    Text(
        if (large) title else stringResource(R.string.pack_section_count, title, row.count),
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

/** 折叠着的「更多组件匹配」：整行可点（≥ 48dp），点了展开这一组。 */
@Composable
private fun FoldRow(count: Int, onUnfold: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(OptShapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = stringResource(R.string.pack_unfold), onClick = onUnfold)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.pack_section_count, stringResource(R.string.pack_section_component_more), count),
            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Icon(Icons.Rounded.ExpandMore, null)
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
