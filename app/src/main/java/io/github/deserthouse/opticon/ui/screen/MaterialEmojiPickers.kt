package io.github.deserthouse.opticon.ui.screen

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.ui.component.renderVectorBitmap
import io.github.deserthouse.opticon.ui.theme.OptShapes

/**
 * T4-A：Material 图标库选择器（ModalBottomSheet）——按类别分段展示（标题占满整行、类别名本地化，批 W W5），
 * 点击时才把该图标渲染成位图（renderVectorBitmap）并回传 VM 持久化——格子里只留 painter（批 W U18）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialIconPickerSheet(
    onDismiss: () -> Unit,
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
                            MaterialIconCell(icon = row.icon, name = row.name, onPick = onPick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialIconCell(icon: ImageVector, name: String, onPick: (String, Bitmap) -> Unit) {
    // 批 W U18：格子里只留 painter，点了才渲染成位图——原先每个可见格子都预先捕获一张 96×96 的位图
    val painter = rememberVectorPainter(icon)
    Box(
        Modifier.fillMaxWidth().padding(4.dp).clip(OptShapes.small)
            .clickable { onPick(name, renderVectorBitmap(painter)) }.padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(painter, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.algo_source_emoji)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(stringResource(R.string.algo_source_emoji_hint)) }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.ok_label)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
