package io.github.deserthouse.opticon.ui.component

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.ui.session.EditorSessionCore
import io.github.deserthouse.opticon.ui.session.MissingReason
import io.github.deserthouse.opticon.ui.session.missingReasonTextRes
import io.github.deserthouse.opticon.ui.state.StatusBarMode
import kotlin.math.roundToInt
import io.github.deserthouse.opticon.ui.theme.OptShapes
import io.github.deserthouse.opticon.ui.theme.OptSpacing
import io.github.deserthouse.opticon.ui.theme.OptTypeAdjustments

@Composable
fun PreviewCard(
    bitmap: Bitmap?,
    mode: StatusBarMode,
    preview: EditorSessionCore.PreviewState,
    onToggleMode: () -> Unit,
    modifier: Modifier = Modifier,
    // OI26-03 / OI26-06（2027-01-01）：没有图可看时的下一步。函数参数排在两个字符串参数之前——调用方的尾随
    //  lambda 落不到它们上（后面的参数是 String，类型对不上会直接编译失败，不会悄悄错绑）；modifier 仍是第一个可选参数
    onPickSource: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onRetry: () -> Unit = {},
    // D02：当前结果来源归属标签（空=不显示）
    sourceTag: String = "",
    appName: String = ""
) {
    // A5.2（R2-06）：分态单源派生（此前 isRedrawing/rejected 双布尔散布）
    val isRedrawing = preview is EditorSessionCore.PreviewState.Updating
    val rejected = preview is EditorSessionCore.PreviewState.Rejected
    // D1: the preview simulates the REAL status bar, whose light/dark
    // appearance is a semantic constant, not a decoration. Deriving the bar
    // tones from the theme's surface ramp inverts in dark mode (the "dark
    // bar" rendered lighter than the "light" one) — fixed constant pairs,
    // foreground always paired to its background; the card frame itself
    // still follows the theme surface.
    val darkBar = PreviewSemanticBar.darkBg
    val lightBar = PreviewSemanticBar.lightBg
    // D05（RB-5）：颜色/透明度属 effects——不过冲（MediumBouncy 弹簧会让
    // 底色趋白回弹再稳定，AVD 录屏已观察）；改快速 tween 语义配对
    val bgColor by animateColorAsState(
        targetValue = if (mode == StatusBarMode.DARK) darkBar else lightBar,
        animationSpec = tween(durationMillis = io.github.deserthouse.opticon.ui.theme.MotionTokens.WASH),
        label = "previewBg"
    )
    // Foreground paired to the simulated bar's background, not to the theme.
    // §7.3(R2 风险3)：前景与底色共同进度过渡（此前前景瞬跳、底色过渡，
    // 过渡窗口内短暂低可辨）
    val labelColor by animateColorAsState(
        targetValue = if (mode == StatusBarMode.DARK) PreviewSemanticBar.darkFg else PreviewSemanticBar.lightFg,
        animationSpec = tween(durationMillis = io.github.deserthouse.opticon.ui.theme.MotionTokens.WASH),
        label = "previewFg"
    )

    Surface(
        // ME-06: no page-level horizontal indent inside reusable components —
        // the hosting page owns the 16dp margin (detail Column already pads).
        modifier = modifier
            .fillMaxWidth(),
        shape = OptShapes.medium,
        shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(bottom = 12.dp)) {
            // Header row
            PreviewHeader(
                title = stringResource(io.github.deserthouse.opticon.R.string.preview_title),
                modeLabel = stringResource(mode.labelRes),
                onToggleMode
            )

            val missing = preview as? EditorSessionCore.PreviewState.Missing
            val failed = preview as? EditorSessionCore.PreviewState.Failed
            val changeSource = stringResource(R.string.preview_action_change_source)
            when {
                // OI26-03（2027-01-01）：没有图可看的时候，模拟状态栏上只有一个问号、下面两行图例，都解释不了
                // 「为什么没有」。换成一句原因和对应的下一步；状态栏与图例只在有图时出现。
                missing != null -> PreviewWithoutImage(
                    icon = Icons.Rounded.Info,
                    message = if (missing.reason == MissingReason.NOT_IN_RULES) stringResource(R.string.preview_missing_not_in_rules, appName)
                              else stringResource(missingReasonTextRes(missing.reason)),
                    primary = if (missing.reason == MissingReason.RULES_NOT_SYNCED) {
                        stringResource(R.string.preview_action_sync_rules) to onOpenSettings
                    } else changeSource to onPickSource,
                    secondary = if (missing.reason == MissingReason.RULES_NOT_SYNCED) changeSource to onPickSource else null
                )
                // OI26-06：生成出异常。屏幕上原有的那张是上一个来源或上一组参数的图，ViewModel 已撤下
                failed != null -> PreviewWithoutImage(
                    icon = Icons.Rounded.ErrorOutline,
                    message = stringResource(R.string.preview_failed_hint),
                    primary = stringResource(R.string.preview_action_retry) to onRetry,
                    secondary = changeSource to onPickSource
                )
                // 拒绝生成又没有可看的剪影：同样只留一句说明（原先画一条带禁止符号的状态栏）
                rejected && bitmap == null -> PreviewWithoutImage(
                    icon = Icons.Rounded.Block,
                    error = true,
                    message = stringResource(R.string.preview_rejected_hint),
                    primary = changeSource to onPickSource,
                    secondary = null
                )
                // 生成中且没有旧图：一行等高的进度，不画空状态栏
                isRedrawing && bitmap == null -> Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(R.string.preview_generating),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {

            // Status bar simulation
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(88.dp)
                    .clip(OptShapes.medium)
                    .background(bgColor)
            ) {
                // Status bar decorations (time / signal / battery)
                StatusBarDecorations(labelColor)

                // Notification icon 22dp slot — centered, weight ensures no overlap with status text
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .border(
                                width = 1.dp,
                                color = labelColor.copy(alpha = 0.15f),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        // C08（X4）：进度判定先于旧图——旧结果存在时也应可见"正在更新"，
                        // 否则用户把旧参数的图当成当前结果
                        if (isRedrawing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = labelColor.copy(alpha = 0.6f)
                            )
                        } else if (bitmap != null) {
                            Canvas(modifier = Modifier.size(24.dp)) {
                                drawIcon(bitmap, labelColor)
                            }
                        } else if (rejected) {
                            // Q10：守卫拒绝——素材不可用，error 色调与"?"分态
                            Icon(
                                Icons.Rounded.Block,
                                contentDescription = stringResource(io.github.deserthouse.opticon.R.string.preview_rejected_hint),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        } else {
                            // D02：Missing 态问号；OV-01 修复——引导文案移出
                            // 40dp 圆形裁剪槽（槽内会截断长文本），与拒绝态
                            // 文案同放在预览卡下层区域
                            Text(
                                text = "?",
                                color = labelColor.copy(alpha = 0.3f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            // OV-01 的「Missing 态引导文案」已并入上面的无图分支（OI26-03，2027-01-01）
            // D02 补全：当前结果来源归属行
            if (!isRedrawing && !rejected && bitmap != null && sourceTag.isNotBlank()) {
                Text(
                    text = stringResource(io.github.deserthouse.opticon.R.string.preview_source_tag, sourceTag),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
            }
            // Q10：拒绝态文案——不可用素材的诚实引导（位于模拟栏与图例之间）
            if (rejected && !isRedrawing) {
                Text(
                    text = stringResource(
                        if (bitmap != null) io.github.deserthouse.opticon.R.string.pack_glyph_unavailable
                        else io.github.deserthouse.opticon.R.string.preview_rejected_hint
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }

            // Bottom legend — the fit is measured, not assumed: one row only while
            // both labels fit on one line each with a minimum gap between them,
            // otherwise the two entries stack and wrap instead of being cut to
            // their first few letters (visual audit V02). One row puts the first
            // entry at the start and the second at the end — the weight-split
            // columns of U-4 left only ~8 dp between them at the default
            // English width (visual review 2027-01-01).
            val legendIcon = stringResource(io.github.deserthouse.opticon.R.string.preview_legend_icon)
            val legendEdge = stringResource(io.github.deserthouse.opticon.R.string.preview_legend_edge)
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                val density = LocalDensity.current
                val fontFamilyResolver = LocalFontFamilyResolver.current
                val layoutDirection = LocalLayoutDirection.current
                val textMeasurer = rememberTextMeasurer()
                val legendStyle = MaterialTheme.typography.labelSmall
                val dotPx = with(density) { (8.dp + 4.dp).roundToPx() }
                val gapPx = with(density) { LegendGap.roundToPx() }
                val available = constraints.maxWidth
                val oneRow = remember(
                    available, legendIcon, legendEdge, legendStyle, density, fontFamilyResolver,
                    layoutDirection, textMeasurer, dotPx, gapPx
                ) {
                    fun width(label: String) = textMeasurer.measure(
                        AnnotatedString(label), legendStyle.copy(fontSize = LegendFontSize), maxLines = 1,
                        density = density, fontFamilyResolver = fontFamilyResolver,
                        layoutDirection = layoutDirection
                    ).size.width
                    legendsFitOneRow(available, width(legendIcon), width(legendEdge), dotPx, gapPx)
                }
                if (oneRow) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LegendDot(color = Color(0xFFFFFFFF), label = legendIcon)
                        LegendDot(color = Color(0xCCCCCCCC.toInt()), label = legendEdge)
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LegendDot(color = Color(0xFFFFFFFF), label = legendIcon, modifier = Modifier.fillMaxWidth(), wrap = true)
                        Spacer(modifier = Modifier.height(OptSpacing.rowInner))
                        LegendDot(color = Color(0xCCCCCCCC.toInt()), label = legendEdge, modifier = Modifier.fillMaxWidth(), wrap = true)
                    }
                }
            }
                } // 有图可看的分支（状态栏 + 来源 / 拒绝说明 + 图例）
            } // when
        }
    }
}

/** 预览卡没有图可看时的正文（OI26-03）：一句原因，下一步的主动作是实心按钮，其余是文字按钮；
 *  放不下时按钮各自换行（2.0 倍字体）。有图可看时不出现这张卡——状态栏和图例才是那时的内容。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewWithoutImage(
    icon: ImageVector,
    message: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>?,
    error: Boolean = false
) {
    val tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
            Spacer(Modifier.width(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Button(onClick = primary.second) { Text(primary.first) }
            secondary?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
        }
    }
}

/** 标题行放不放得下：标题、与模式组之间的最小间距、模式标签、标签与图标之间的间距、48 dp 的图标位，
 *  加起来不超过可用宽度。单位都是像素。 */
internal fun headerFitsOneRow(
    availablePx: Int,
    titlePx: Int,
    labelPx: Int,
    gapPx: Int,
    buttonPx: Int,
    labelGapPx: Int
): Boolean = titlePx + gapPx + labelPx + labelGapPx + buttonPx <= availablePx

/** 两条图例排成一行放不放得下：两段「色点 + 文字」加上中间的最小间隔，不超过可用宽度。
 *  单位都是像素。 */
internal fun legendsFitOneRow(
    availablePx: Int,
    firstLabelPx: Int,
    secondLabelPx: Int,
    dotPx: Int,
    gapPx: Int
): Boolean = dotPx + firstLabelPx + gapPx + dotPx + secondLabelPx <= availablePx

/**
 * 标题行。放得下就维持单行——标题在左，模式标签与图标在右，和改动前一样；放不下时标题独占一行，
 * 下一行是可换行的标签与图标（视觉审查 V02，2026-12-11）。
 *
 * 改动前这一行是「标题先量、标签再量、图标按钮最后」：大字体英文下标题占满一行余下的宽度，
 * 标签再挤掉 48 dp 的按钮，切换图标成了零宽。现在按实测宽度决定排法。
 */
@Composable
private fun PreviewHeader(title: String, modeLabel: String, onToggleMode: () -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        val density = LocalDensity.current
        val fontFamilyResolver = LocalFontFamilyResolver.current
        val layoutDirection = LocalLayoutDirection.current
        val textMeasurer = rememberTextMeasurer()
        val titleStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
        val labelStyle = MaterialTheme.typography.labelSmall
        // 标题与模式组之间的最小间距，加上模式组自己左侧留的 8 dp（波纹从标签左边一点开始）
        val gapPx = with(density) { (16.dp + 8.dp).roundToPx() }
        val buttonPx = with(density) { 48.dp.roundToPx() }
        val labelGapPx = with(density) { 8.dp.roundToPx() }
        val available = constraints.maxWidth
        val oneRow = remember(
            available, title, modeLabel, titleStyle, labelStyle, density, fontFamilyResolver,
            layoutDirection, textMeasurer, gapPx, buttonPx, labelGapPx
        ) {
            val titlePx = textMeasurer.measure(
                AnnotatedString(title), titleStyle, density = density,
                fontFamilyResolver = fontFamilyResolver, layoutDirection = layoutDirection
            ).size.width
            val labelPx = textMeasurer.measure(
                AnnotatedString(modeLabel), labelStyle, density = density,
                fontFamilyResolver = fontFamilyResolver, layoutDirection = layoutDirection
            ).size.width
            headerFitsOneRow(available, titlePx, labelPx, gapPx, buttonPx, labelGapPx)
        }
        if (oneRow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = titleStyle,
                    modifier = Modifier.weight(1f, fill = false)
                )
                ModeToggle(modeLabel, singleLine = true, onToggleMode)
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = title, style = titleStyle)
                // 模式组整体左移 8 dp：标签的左缘与上面的标题对齐
                Box(modifier = Modifier.offset(x = (-8).dp)) {
                    ModeToggle(modeLabel, singleLine = false, onToggleMode)
                }
            }
        }
    }
}

/** 标题上的模式切换：标签与图标整组可点，高度与图标位都不小于 48 dp；单行模式下标签不换行。 */
@Composable
private fun ModeToggle(modeLabel: String, singleLine: Boolean, onToggleMode: () -> Unit) {
    val action = stringResource(io.github.deserthouse.opticon.R.string.toggle_preview_mode)
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = action, role = Role.Button, onClick = onToggleMode)
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = modeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = if (singleLine) 1 else Int.MAX_VALUE,
            softWrap = !singleLine
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Brightness6,
                contentDescription = null,   // 动作由这一组的 clickable 说明，当前模式就是标签上的字
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatusBarDecorations(color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "12:00",
            color = color.copy(alpha = 0.7f),
            fontSize = 9.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            repeat(4) { i ->
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height((3 + i * 2).dp)
                        .padding(end = 1.dp)
                        // Q11 豁免：1dp 信号条微装饰形状，非容器形状，不入 token 表
                        .background(color.copy(alpha = 0.5f), RoundedCornerShape(1.dp))
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "100%",
                color = color.copy(alpha = 0.7f),
                fontSize = 9.sp
            )
        }
    }
}

private fun DrawScope.drawIcon(bitmap: Bitmap, tintColor: Color) {
    val img = bitmap.asImageBitmap()
    val canvasW = size.width
    val canvasH = size.height

    val scale = minOf(canvasW / img.width, canvasH / img.height)
    val drawW = img.width * scale
    val drawH = img.height * scale
    val offsetX = (canvasW - drawW) / 2f
    val offsetY = (canvasH - drawH) / 2f

    // OI-10: the compliance silhouette is pure white — without the tint it
    // vanished on light preview backgrounds. Tint it to the semantic
    // foreground color of the current preview mode.
    drawImage(
        image = img,
        dstOffset = IntOffset(offsetX.roundToInt(), offsetY.roundToInt()),
        dstSize = androidx.compose.ui.unit.IntSize(drawW.toInt(), drawH.toInt()),
        alpha = 1f,
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tintColor)
    )
}

/** 图例文字的字号：labelSmall 的行高配 10 sp 的字。 */
private val LegendFontSize = 10.sp

/** 两条图例排成一行时，中间至少留这么宽。 */
private val LegendGap = 24.dp

/** 拉丁文字：小写字母的中线在基线上方大约这么多（Roboto 的 x 字高是 0.53 em，取一半）。 */
private const val X_CENTER_FRACTION = 0.26f

/** 汉字（及假名、全角标点）：字面的中心在基线上方大约这么多。汉字比小写字母高，按拉丁算色点会偏低。 */
private const val CJK_CENTRE_FRACTION = 0.38f

/** 色点对齐文字的哪条线：文字里有汉字、假名或全角标点就按字面的中心，否则按小写字母的中线。 */
internal fun legendCentreFraction(label: String): Float =
    if (label.any { c ->
            val code = c.code
            code in 0x2E80..0x9FFF || code in 0xAC00..0xD7AF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF
        }) CJK_CENTRE_FRACTION else X_CENTER_FRACTION

/** 图例的一条。wrap = false 时只有一行（放得下才这么排，见 legendsFitOneRow）；wrap = true 时文字换行，
 *  色点对齐第一行文字的视觉中线。 */
@Composable
private fun LegendDot(color: Color, label: String, modifier: Modifier = Modifier, wrap: Boolean = false) {
    // 色点的中心落在第一条文字的视觉中线上：拉丁文字是小写字母的中线，汉字是字面的中心（见 legendCentreFraction）。
    // 按行框居中是不够的：字比行高小得多时（2.0 倍字体下 10 sp 的字落在 32 sp 的行里），色点会比字母的中线
    // 高出约 3 dp（视觉审查 2027-01-01）。基线在排之前先量出来，第一帧就在对的位置上。
    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val layoutDirection = LocalLayoutDirection.current
    val textMeasurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val dotTop = remember(label, style, density, fontFamilyResolver, layoutDirection, textMeasurer) {
        with(density) {
            val lineHeight = style.lineHeight.takeOrElse { OptTypeAdjustments.hintLine }
            // 量不出基线（空文字）时退回行框居中
            val centered = ((lineHeight.toPx() - 8.dp.toPx()) / 2f).coerceAtLeast(0f)
            val baseline = if (label.isEmpty()) null else textMeasurer.measure(
                AnnotatedString(label), style.copy(fontSize = LegendFontSize), maxLines = 1,
                density = density, fontFamilyResolver = fontFamilyResolver, layoutDirection = layoutDirection
            ).firstBaseline
            val top = if (baseline == null || baseline.isNaN()) centered
                      else baseline - legendCentreFraction(label) * LegendFontSize.toPx() - 8.dp.toPx() / 2f
            top.coerceAtLeast(0f).toDp()
        }
    }
    Row(modifier = modifier, verticalAlignment = Alignment.Top) {
        // E4: the white dot sits on a white card — a 1dp variant outline
        // keeps both legend swatches visible in light theme.
        Box(modifier = Modifier.padding(top = dotTop)) {
            Surface(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = CircleShape
                    ),
                color = color
            ) {}
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = LegendFontSize,
            modifier = if (wrap) Modifier.weight(1f, fill = false) else Modifier,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            overflow = if (wrap) androidx.compose.ui.text.style.TextOverflow.Clip
                       else androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

/** D1: semantic constants for the simulated status bar. Foreground is
 *  always paired to its background — these describe how a real status bar
 *  looks in each mode and must not ride the theme's surface ramp. */
/** 预览语义色（深/浅状态栏底-前景对）——微调面板固定预览头同源复用（A11） */
internal object PreviewSemanticBar {
    val darkBg = Color(0xFF141318)
    val darkFg = Color(0xFFF2EFF4)
    val lightBg = Color(0xFFF4F2F7)
    val lightFg = Color(0xFF1C1B20)
}
