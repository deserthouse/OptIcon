package io.github.deserthouse.opticon.ui.component

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * VectorCapture —— 把 Compose 的矢量 Painter 渲染成 Android Bitmap（T4-A）。
 *
 * ImageVector 的 Painter 体系只在 Compose 里建（engine 层无 Compose 依赖），Material 图标在**选择时**
 * 渲染成位图、持久化为资产文件；bake 路径读持久化文件重绘，进程重启后无需再次组合即可重烘焙。
 *
 * 这个函数本身不是 Composable：onClick 里不能调用 Composable 函数，而「点了才渲染」正是要放在那里
 * （批 W U18：选择器原先每个可见格子都预先捕获一张 96×96 的位图，现在格子里只留 painter）。
 * painter 由格子在组合期用 rememberVectorPainter 建好。密度 1、从左到右、不裁剪、用矢量自带的颜色。
 */
fun renderVectorBitmap(painter: VectorPainter, sizePx: Int = 96): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp.asImageBitmap())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(sizePx.toFloat(), sizePx.toFloat())) {
        with(painter) { draw(Size(sizePx.toFloat(), sizePx.toFloat())) }
    }
    return bmp
}
