package io.github.deserthouse.opticon.ui.screen

import android.graphics.Bitmap
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.ui.component.renderVectorBitmap
import io.github.deserthouse.opticon.ui.theme.OptShapes

/**
 * T4-A：Material 图标库选择器（ModalBottomSheet）——按类别分段展示（标题占满整行、类别名本地化，批 W W5），
 * 点击时才把该图标渲染成位图（renderVectorBitmap）并回传 VM 持久化——格子里只留 painter（批 W U18）。
 *
 * @param current 当前生效的图标名（来源是 Material 图标库时才有），对应的格子标成已选中
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialIconPickerSheet(
    onDismiss: () -> Unit,
    current: String? = null,
    onPick: (name: String, rendered: Bitmap) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, shape = OptShapes.large) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text(stringResource(R.string.algo_source_material), style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(72.dp),
                modifier = Modifier.fillMaxWidth().height(480.dp)
            ) {
                // 批 W W5（口味事项已定）：标题占满整行、titleSmall、onSurface；靠留白分组，不加分隔线
                materialGridRows().forEach { row ->
                    when (row) {
                        is MaterialGridRow.Header -> item(key = row.key, span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                stringResource(row.titleRes),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = if (row.first) 4.dp else 16.dp, bottom = 8.dp)
                            )
                        }
                        is MaterialGridRow.Cell -> item(key = row.key) {
                            MaterialIconCell(
                                icon = row.icon, name = row.name, selected = row.name == current, onPick = onPick
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialIconCell(
    icon: ImageVector,
    name: String,
    selected: Boolean,
    onPick: (String, Bitmap) -> Unit
) {
    // 批 W U18：格子里只留 painter，点了才渲染成位图——原先每个可见格子都预先捕获一张 96×96 的位图
    val painter = rememberVectorPainter(icon)
    // 读屏念的是本地化的图标名（OI26-04，2027-01-01）；图标自己只带这一条说明，不再另念一遍
    val labelRes = materialIconLabelRes(name)
    val label = if (labelRes == 0) name else stringResource(labelRes)
    Box(
        Modifier.fillMaxWidth().padding(4.dp).clip(OptShapes.small)
            // 当前生效的图标描一圈主色边——原先选中与否在网格里看不出来
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, OptShapes.small) else Modifier)
            // 与 RadioSheet 同一种写法：选中态与点击动作同在一个无障碍节点上（clickable 后面另挂 semantics
            // 会成为它的子节点，无障碍读那一层时读不到「已选中」——2027-01-01 设备上界面树里实测）
            .selectable(selected = selected, role = Role.RadioButton) { onPick(name, renderVectorBitmap(painter)) }
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter, contentDescription = label, modifier = Modifier.size(28.dp),
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * T4-A：Emoji/文字输入对话框（彩蛋解锁后可达）。
 */
@Composable
fun EmojiInputDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // 输到一半的内容不是已确认的草稿：换深浅色、旋转、进程被回收之后都要原样回来（OI26-14，2027-01-01），
    // 取消才丢弃。按 TextFieldValue 存，光标与选区也一起回来。
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.algo_source_emoji)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(stringResource(R.string.algo_source_emoji_hint)) },
                // F4（2027-01-01）：提示原先写「单个字符」，实际接受多字符——图形只取第一个码点（EmojiRenderer）。
                // 超过一个字时在下面照实说；没超过时那一行透明占位，对话框高度不随输入跳
                supportingText = {
                    val several = text.text.codePointCount(0, text.text.length) > 1
                    Text(
                        stringResource(R.string.emoji_first_char_note),
                        color = if (several) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Transparent,
                        modifier = if (several) Modifier else Modifier.clearAndSetSemantics { }
                    )
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.text) }) { Text(stringResource(R.string.ok_label)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
