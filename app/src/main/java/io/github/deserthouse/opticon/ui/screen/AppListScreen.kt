package io.github.deserthouse.opticon.ui.screen

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toPath
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.graphics.shapes.Morph
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.ui.component.ModernAppCard
import io.github.deserthouse.opticon.ui.session.EmptyKind
import io.github.deserthouse.opticon.ui.session.emptyFilterTitleRes
import io.github.deserthouse.opticon.ui.session.emptyKind
import io.github.deserthouse.opticon.ui.state.AppGroup
import io.github.deserthouse.opticon.ui.state.FilterMode
import io.github.deserthouse.opticon.ui.viewmodel.AppListViewModel
import io.github.deserthouse.opticon.ui.theme.MotionTokens
import io.github.deserthouse.opticon.ui.theme.OptShapes

/**
 * AppListScreen v0.4.0 — UI redesign
 *
 * Material 3 Expressive with layered surfaces (LSPosed Manager / SukiSU influence):
 *  - Hero header: module name + live status dot + description
 *  - Layered background: surfaceContainer base, cards (High) float on top
 *  - 24dp large-radius card groups with count badges
 *  - Full i18n (no hardcoded strings)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppListScreen(
    onNavigateToDetail: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    // 详情页「保存并离开」带回的一句话（OI26-13，2027-01-01），显示过一次就清掉
    saveResult: kotlinx.coroutines.flow.StateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    onSaveResultShown: () -> Unit = {},
    viewModel: AppListViewModel = viewModel()
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val state by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    val packageNameCopiedText = stringResource(R.string.package_name_copied)

    // Refresh statuses on every resume — returning from a detail page after
    // saving picks up new pills/compliance flags without a manual refresh.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshIconStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // Compact pinned title bar (serif wordmark + version badge). The status card
    // lives INSIDE the scrolling content so it hides itself while browsing. The
    // search bar + chips sit under the title bar and auto-hide on scroll down /
    // pop back on ANY pull-up.
    val scrollUp by listState.isScrollingUp()
    // ME-07：搜索聚焦或有词时，搜索入口保持稳定——不随滚动方向收起。
    var searchActive by remember { mutableStateOf(false) }
    val headerVisible by remember {
        derivedStateOf {
            searchActive || state.searchQuery.isNotEmpty() ||
                listState.firstVisibleItemIndex == 0 || scrollUp
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // 回到这一页时把详情页带回的那句话显示一次。先清再显示：显示挂起期间用户又进了详情页再回来，
    // 不会把同一句显示第二遍
    androidx.compose.runtime.LaunchedEffect(saveResult) {
        saveResult.collect { message ->
            if (!message.isNullOrBlank()) {
                onSaveResultShown()
                snackbarHostState.showSnackbar(message, withDismissAction = true)
            }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    // Tap the title bar to jump back to the top.
                    // Q13：触控目标补足 48dp 下限（D5 四问④）——不撑高顶栏视觉
                    // 视觉审查 V05（2026-12-11）：徽章显示什么按实测宽度定——字标、间距与完整版本放得下就照旧；
                    // 放不下（大字体、窄屏）就只留阶段名，不再把「v0.21.1-beta」截成「v0.21.」丢了 beta。
                    BoxWithConstraints(
                        modifier = Modifier.clip(OptShapes.medium).clickable {
                            scope.launch { listState.animateScrollToItem(0) }
                        }
                    ) {
                        val version = io.github.deserthouse.opticon.BuildConfig.VERSION_NAME
                        val density = LocalDensity.current
                        val fontFamilyResolver = LocalFontFamilyResolver.current
                        val layoutDirection = LocalLayoutDirection.current
                        val textMeasurer = rememberTextMeasurer()
                        val wordmarkStyle = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif
                        )
                        val badgeStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                        val gapPx = with(density) { 10.dp.roundToPx() }
                        // 与徽章文字两侧的 padding(horizontal = 6.dp) 同一种取整：各边分别取整再相加
                        val badgePaddingPx = with(density) { 6.dp.roundToPx() * 2 }
                        val available = constraints.maxWidth
                        val badge = remember(
                            available, version, wordmarkStyle, badgeStyle, density, fontFamilyResolver,
                            layoutDirection, textMeasurer, gapPx, badgePaddingPx
                        ) {
                            fun width(text: String, style: androidx.compose.ui.text.TextStyle) = textMeasurer.measure(
                                AnnotatedString(text), style, density = density,
                                fontFamilyResolver = fontFamilyResolver, layoutDirection = layoutDirection
                            ).size.width
                            titleBadge(
                                version, available, width("OptIcon", wordmarkStyle), gapPx,
                                width("v$version", badgeStyle) + badgePaddingPx,
                                width(shortBadgeText(version), badgeStyle) + badgePaddingPx
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            // 不给字标配 weight：这一行按内容收宽，点击区域与波纹范围和改动前一样
                            Text("OptIcon", style = wordmarkStyle)
                            Spacer(Modifier.width(10.dp))
                            if (badge !is TitleBadge.None) {
                                // Q18+补课：stage 解析收敛为可测函数；rc 与 beta 同为预发布配色
                                // （上游§9.6 一致性：应用内配色与 tag/Release.prerelease 一致，
                                //  rc 不得用正式色）
                                val stage = parseVersionStage(version)
                                val (badgeBg, badgeFg) = when (stage) {
                                    "alpha" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                                    "beta", "rc" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                                    else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                                }
                                Surface(shape = OptShapes.small, color = badgeBg) {
                                    Text(
                                        badge.text,
                                        style = badgeStyle,
                                        color = badgeFg,
                                        maxLines = 1,
                                        softWrap = false,
                                        // 短标签只说了阶段：完整版本留给读屏与关于页
                                        modifier = Modifier
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                            .semantics { contentDescription = "v$version" }
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.scanApps() }) {
                        Icon(Icons.Rounded.Refresh, stringResource(R.string.refresh))
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Rounded.Settings, stringResource(R.string.settings))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isScanning,
            onRefresh = { viewModel.scanApps() },
            state = pullState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(Modifier.fillMaxSize()) {
                // Search + chips pop back on any pull-up and hide when the
                // user scrolls down into the list.
                AnimatedVisibility(
                    visible = headerVisible,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column {
                        SearchField(
                            query = state.searchQuery,
                            onQueryChange = viewModel::setSearchQuery,
                            onActiveChange = { searchActive = it }
                        )
                        FilterChipRow(
                            current = state.filterMode,
                            onSelect = viewModel::setFilterMode
                        )
                    }
                }
                // O-3 (2026-10-03 audit): filter+group are pure functions of
                // these inputs — remember them so high-frequency recompositions
                // (search bar collapse/expand) don't re-run the full
                // filter+group pipeline every frame.
                val filtered = remember(state.apps, state.searchQuery, state.filterMode) {
                    viewModel.applySearchAndFilter(state.apps, state.searchQuery, state.filterMode)
                }
                val grouped = remember(filtered) { viewModel.buildGroups(filtered) }
                // 视觉审查 V04（2026-12-11）：结果整批变空、或从空变回来时，让列表整个换新——旧的应用项不再带着
                // animateItem 的退出动画留在原地，空态提示就不会压在正在淡出的卡片与包名上。非空之间切换
                // 不受影响，重排与进出的动画照旧。滚动位置在 listState 里，换新不丢。
                val showEmpty = filtered.isEmpty() && !state.isScanning
                key(showEmpty) {
                  LazyColumn(
                      state = listState,
                      contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                      modifier = Modifier.fillMaxSize()
                  ) {
                      item(key = "hero") {
                          if (searchActive || state.searchQuery.isNotEmpty()) {
                              // C2: while searching, results belong on the first
                              // screen — the dashboard (hero/stats) hides.
                          } else Column {
                              HeroStatusCard(
                                  active = state.lsposedActive,
                                  modifiedCount = state.apps.count { it.isUserModified },
                                  onClick = onNavigateToSettings
                              )
                              // 模块未激活时原来在卡片下面还有一句口号：用户 2026-12-21 批了删（审查 OI26-10）——
                              // 状态卡已经说明了情况，口号不帮用户做下一步
                          }
                      }
                      if (state.isScanning) {
                          item(key = "progress") {
                              ScanProgressBar(
                                  progress = state.scanProgress,
                                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                              )
                          }
                      }
                      if (showEmpty) {
                          item(key = "empty") {
                              // OI26-10：空态分清是搜索没匹配、筛选筛空了，还是能看到的应用本来就少
                              EmptyState(
                                  kind = emptyKind(state.searchQuery, state.filterMode, isVisibilityBlockedHeuristic(state.installedCount)),
                                  searchQuery = state.searchQuery,
                                  filter = state.filterMode,
                                  onClearSearch = { viewModel.setSearchQuery("") },
                                  // 只收起筛选，不动输入词——两个条件各有各上的重置入口
                                  onViewAll = { viewModel.setFilterMode(FilterMode.ALL) },
                                  modifier = Modifier.fillParentMaxWidth()
                              )
                          }
                      } else {
                          grouped.forEach { (group, apps) ->
                              // D02（RB-4）：空组不占整段标题
                              if (apps.isEmpty()) return@forEach
                              item(key = "header_${group.name}") {
                                  GroupHeader(group = group, count = apps.size)
                              }
                              items(apps, key = { it.packageName }) { entry ->
                                  ModernAppCard(
                                      // E3: M3E reordering — filter/search switches
                                      // glide instead of teleporting.
                                      modifier = Modifier.animateItem(),
                                      entry = entry,
                                      onClick = { onNavigateToDetail(entry.packageName) },
                                      onLongClick = {
                                          // 新的剪贴板接口里写入是挂起函数：与提示共用一个协程，写完再提示
                                          scope.launch {
                                              clipboard.setClipEntry(
                                                  ClipEntry(android.content.ClipData.newPlainText("OptIcon", entry.packageName))
                                              )
                                              snackbarHostState.showSnackbar(packageNameCopiedText)
                                          }
                                      }
                                  )
                              }
                          }
                      }
                }
                }
            }
        }
    }
}

/** True while the user is pulling the list UP (towards earlier content). */
@Composable
private fun LazyListState.isScrollingUp(): androidx.compose.runtime.State<Boolean> {
    var previousIndex by remember(this) { mutableStateOf(firstVisibleItemIndex) }
    var previousOffset by remember(this) { mutableStateOf(firstVisibleItemScrollOffset) }
    return remember(this) {
        derivedStateOf {
            if (previousIndex != firstVisibleItemIndex) {
                previousIndex > firstVisibleItemIndex
            } else {
                previousOffset >= firstVisibleItemScrollOffset
            }.also {
                previousIndex = firstVisibleItemIndex
                previousOffset = firstVisibleItemScrollOffset
            }
        }
    }
}

/**
 * Hero runtime status card (SukiSU-style): the first thing you see.
 * Active = primaryContainer + check badge; inactive = errorContainer +
 * alert badge, tap-through to Settings. The leading badge shape gently
 * morphs between two M3 Expressive shapes (MaterialShapes.morph).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeroStatusCard(active: Boolean?, modifiedCount: Int, onClick: () -> Unit) {
    val container by animateColorAsState(
        targetValue = when (active) {
            true -> MaterialTheme.colorScheme.primaryContainer
            false -> MaterialTheme.colorScheme.errorContainer
            null -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "heroContainer"
    )
    val contentColor = when (active) {
        true -> MaterialTheme.colorScheme.onPrimaryContainer
        false -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    // O-7 (2026-10-03 audit): the morph carries loading semantics — it cycles
    // only while the hook check is in flight (active == null) and settles on
    // the terminal shape once a verdict lands, instead of an infinite
    // rememberInfiniteTransition producing decorative frames forever.
    val morphProgress = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (active == null) {
            while (true) {
                morphProgress.animateTo(1f, tween(1300, easing = FastOutSlowInEasing))
                morphProgress.animateTo(0f, tween(1300, easing = FastOutSlowInEasing))
            }
        } else {
            // Terminal settle uses SLOW (600ms); the 1300ms half-cycle above
            // is a deliberate un-tokened value (no matching token, half of
            // the original 2600ms round trip).
            // Q12+S2(R2 自审)：仅终态→终态翻转重走形变；ping-pong 中途落
            // 结论时 progress<1，保持原位收敛（无条件 snapTo 反而打断平滑收敛）
            if (morphProgress.value >= 1f) morphProgress.snapTo(0f)
            morphProgress.animateTo(1f, tween(MotionTokens.SLOW, easing = FastOutSlowInEasing))
        }
    }
    val fromShape = when (active) {
        true -> MaterialShapes.Pill
        false -> MaterialShapes.Square
        null -> MaterialShapes.Oval
    }
    val toShape = when (active) {
        true -> MaterialShapes.Cookie9Sided
        false -> MaterialShapes.SoftBurst
        null -> MaterialShapes.Square
    }
    val morph = remember(active) { Morph(fromShape, toShape) }

    Surface(
        onClick = onClick,
        shape = OptShapes.large,
        color = container,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(56.dp)) {
                // M3 Expressive shape morph, drawn as a fitted path (bounds-normalized)
                Canvas(Modifier.size(56.dp)) {
                    val ap = morph.toPath(morphProgress.value).asAndroidPath()
                    val b = android.graphics.RectF()
                    ap.computeBounds(b, true)
                    val s = if (b.width() > 1e-6f && b.height() > 1e-6f)
                        minOf(size.width / b.width(), size.height / b.height()) else 1f
                    val m = android.graphics.Matrix()
                    m.setScale(s, s, b.centerX(), b.centerY())
                    m.postTranslate(size.width / 2f - b.centerX(), size.height / 2f - b.centerY())
                    ap.transform(m)
                    drawPath(ap.asComposePath(), contentColor.copy(alpha = 0.14f))
                }
                Icon(
                    when (active) {
                        true -> Icons.Rounded.Verified
                        false -> Icons.Rounded.ErrorOutline
                        null -> Icons.Rounded.HourglassEmpty
                    },
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = contentColor
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        when (active) {
                            true -> R.string.status_active
                            false -> R.string.status_inactive
                            null -> R.string.status_checking
                        }
                    ),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor
                )
                Text(
                    text = when {
                        active == null -> stringResource(R.string.hero_checking_subtitle)
                        active && modifiedCount > 0 -> stringResource(R.string.hero_active_subtitle, modifiedCount)
                        active -> stringResource(R.string.hero_active_generic)
                        else -> stringResource(R.string.hero_inactive_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.78f)
                )
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = stringResource(R.string.hero_status_cd),
                tint = contentColor.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onActiveChange: (Boolean) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.search_apps)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.cancel))
                }
            }
        },
        singleLine = true,
        shape = OptShapes.large,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedBorderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedBorderColor = MaterialTheme.colorScheme.primary
        ),
        modifier = Modifier
            .onFocusChanged { onActiveChange(it.isFocused) }
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterChipRow(
    current: FilterMode,
    onSelect: (FilterMode) -> Unit
) {
    val filters = listOf(
        FilterMode.ALL to stringResource(R.string.filter_all),
        FilterMode.MODIFIED to stringResource(R.string.filter_modified),
        FilterMode.ANIA_ADAPTED to stringResource(R.string.filter_ania),
        FilterMode.PICP_ADAPTED to stringResource(R.string.filter_picp),
        FilterMode.HAS_ADAPTIVE to stringResource(R.string.filter_adaptive)
    )
    Box(Modifier.fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 28.dp)
        ) {
        items(filters, key = { it.first }) { (mode, label) ->
            FilterChip(
                selected = current == mode,
                onClick = { onSelect(mode) },
                label = {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (current == mode) FontWeight.Bold else FontWeight.Normal
                    )
                },
                shape = OptShapes.large,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            )
        }
        }
        // ME-07+A09（F3-1）：渐隐重做——外层 matchParentSize 只借高度不绘制；
        // 末端 24dp 绘制层由内层承担（width 无法收窄 matchParentSize 的固定
        // 全宽约束，Constraints 实测 360→360，旧写法自始无效）。内层
        // fillMaxHeight 安全：父已被 matchParentSize 定尺寸，不会再撑高页面
        // （旧注释担心的撑高场景来自把内层直接挂 matchParentSize 容器）。
        // RTL 方向 TODO。
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(24.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0f),
                                MaterialTheme.colorScheme.surfaceContainer
                            )
                        )
                    )
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScanProgressBar(
    progress: Pair<Int, Int>,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        // E1: the M3E wavy indicator — a loading state is also an expression
        // surface; the linear bar was the one plain-M3 leftover.
        LinearWavyProgressIndicator(
            progress = { if (progress.second > 0) progress.first.toFloat() / progress.second else 0f },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "${progress.first} / ${progress.second}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}


@Composable
private fun GroupHeader(group: AppGroup, count: Int) {
    val label = when (group) {
        AppGroup.MODIFIED -> stringResource(R.string.group_modified)
        AppGroup.UNMODIFIED -> stringResource(R.string.group_unmodified)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = if (group == AppGroup.MODIFIED)
                MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.size(8.dp)
        ) {}
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (group == AppGroup.MODIFIED)
                MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = OptShapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/** Q18（补课）：版本 stage 解析——"0.18.0-alpha.1" → "alpha"；无预发布段 → ""（正式）。 */
internal fun parseVersionStage(versionName: String): String =
    // 注意 substringBefore 的第二参是"未找到时的默认值"——传 "" 会把无点号的
    // 纯后缀（beta/rc）解析成空串落正式色（补课单测抓出的 Q18 实现缺陷）
    versionName.substringAfter('-', "").substringBefore('.')

/** 顶栏上的版本徽章显示什么。 */
internal sealed interface TitleBadge {
    val text: String
    data class Full(override val text: String) : TitleBadge
    data class Short(override val text: String) : TitleBadge
    data object None : TitleBadge { override val text: String get() = "" }
}

/** 徽章按实测宽度定（视觉审查 V05）：字标、间距与完整版本放得下就显示完整版本；放不下就只留短标签；
 *  连短标签也放不下就不显示（完整版本在关于页）。字标永远不被挤压。单位都是像素。 */
internal fun titleBadge(
    versionName: String,
    availablePx: Int,
    wordmarkPx: Int,
    gapPx: Int,
    fullPx: Int,
    shortPx: Int
): TitleBadge = when {
    wordmarkPx + gapPx + fullPx <= availablePx -> TitleBadge.Full("v$versionName")
    wordmarkPx + gapPx + shortPx <= availablePx -> TitleBadge.Short(shortBadgeText(versionName))
    else -> TitleBadge.None
}

/** 短标签：预发布用阶段名（Beta / RC / Alpha），正式版用「v主版本.次版本」。 */
internal fun shortBadgeText(versionName: String): String {
    val stage = parseVersionStage(versionName)
    if (stage.isEmpty()) return "v" + versionName.split('.').take(2).joinToString(".")
    // rc 是两个字母的缩写，按首字母大写会成了「Rc」
    return if (stage == "rc") "RC" else stage.replaceFirstChar { it.uppercase() }
}

/** Q17（补课）：可见性阻断启发式（HyperOS 可见性修复遗产）——
 *  0..2 视为疑似阻断（0=完全阻断），≥3 视为正常。改判据必须同步更新注释与 HyperOS 案例。
 *  OI26-10 之后它只决定空态走「能看到的应用很少」这一支（给排查建议），不再把话说成已确认的拦截。 */
internal fun isVisibilityBlockedHeuristic(installedCount: Int): Boolean = installedCount in 0..2

/** 首页空态（OI26-10，2027-01-01）：按 [EmptyKind] 说清是哪一种空，并给各自的重置入口——
 *  搜索没匹配给「清空搜索」，筛选筛空了给「查看全部应用」，两个条件都有时两个入口都在。
 *  「清空搜索」不动筛选，「查看全部应用」不动输入词（清空输入不暗改筛选）。 */
@Composable
private fun EmptyState(
    kind: EmptyKind,
    searchQuery: String,
    filter: FilterMode,
    onClearSearch: () -> Unit,
    onViewAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val searching = kind == EmptyKind.SEARCH || kind == EmptyKind.SEARCH_AND_FILTER
    val filtering = kind == EmptyKind.FILTER || kind == EmptyKind.SEARCH_AND_FILTER
    val titleRes = when (kind) {
        EmptyKind.SEARCH, EmptyKind.SEARCH_AND_FILTER -> R.string.empty_search_title
        EmptyKind.FILTER -> emptyFilterTitleRes(filter)
        EmptyKind.FEW_APPS -> R.string.empty_few_apps_title
        EmptyKind.NO_APPS -> R.string.empty_no_apps_title
    }
    val bodyRes = when (kind) {
        EmptyKind.SEARCH -> R.string.empty_search_body
        EmptyKind.SEARCH_AND_FILTER -> R.string.empty_search_filter_body
        EmptyKind.FILTER -> R.string.empty_filter_body
        EmptyKind.FEW_APPS -> R.string.empty_few_apps_body
        EmptyKind.NO_APPS -> R.string.empty_no_apps_body
    }
    val filterLabel = stringResource(
        when (filter) {
            FilterMode.ALL -> R.string.filter_all
            FilterMode.MODIFIED -> R.string.filter_modified
            FilterMode.ANIA_ADAPTED -> R.string.filter_ania
            FilterMode.PICP_ADAPTED -> R.string.filter_picp
            FilterMode.HAS_ADAPTIVE -> R.string.filter_adaptive
        }
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.padding(32.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(96.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    when {
                        searching -> Icons.Rounded.Search
                        filtering -> Icons.Rounded.FilterList
                        else -> Icons.Rounded.Apps
                    },
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (searching) stringResource(titleRes, searchQuery) else stringResource(titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            // 带筛选条件名的那一句只有「搜索 + 筛选」用得到；「筛选筛空」的标题已经点名了筛选条件
            text = if (kind == EmptyKind.SEARCH_AND_FILTER) stringResource(bodyRes, filterLabel)
            else stringResource(bodyRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        // D02（RB-4）：搜索无结果给就地重置——不再只有通用说明
        if (searching) {
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.TextButton(
                onClick = onClearSearch,
                shape = OptShapes.medium
            ) {
                Text(
                    stringResource(R.string.search_clear_button),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
        if (filtering) {
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.TextButton(
                onClick = onViewAll,
                shape = OptShapes.medium
            ) {
                Text(
                    stringResource(R.string.empty_view_all),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
