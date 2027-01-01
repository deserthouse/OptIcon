package io.github.deserthouse.opticon.ui.screen

import android.content.ClipData
import android.content.Intent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import io.github.deserthouse.opticon.R
import kotlinx.coroutines.launch

/**
 * 打开外部链接的入口（OI26-07，2027-01-01）。打不开时不崩——没有浏览器、链接被系统拦下时，
 * `startActivity` 会抛异常；这时把地址放进剪贴板并提示一句，用户可以转到别处打开。
 * 调用方交出自己的 [SnackbarHostState]；提示与写入剪贴板共用一个协程（新接口里写入是挂起函数）。
 */
@Composable
internal fun rememberLinkOpener(snackbarHostState: SnackbarHostState): (String) -> Unit {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val failedText = stringResource(R.string.link_open_failed)
    return remember(context, clipboard, scope, snackbarHostState, failedText) {
        { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            } catch (e: Exception) {
                scope.launch {
                    runCatching { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("OptIcon", url))) }
                    snackbarHostState.showSnackbar(failedText, withDismissAction = true)
                }
            }
        }
    }
}
