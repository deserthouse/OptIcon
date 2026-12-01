package io.github.deserthouse.opticon.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/**
 * Shared icon normalization for asset-import strategies (PICP / adaptive decompose).
 *
 * Android adaptive/layered icons usually leave a lot of transparent padding around
 * the actual logo. Trimming that padding and scaling the content to a consistent
 * output size makes previews look uniform and avoids tiny foreground blobs.
 *
 * 批 W3（U06）：输出统一为 targetSize × targetSize 的透明画布，内容的几何中心对齐画布中心。
 * 此前输出的是「内容尺寸」的非正方形位图、由系统各自缩放；内容边按「alpha > 0」裁，自适应图标
 * 自带的低 alpha 光晕会把包围盒撑大——烘焙出 86×86 的产物，内容却偏在左上（审查 V-01：内容中心
 * (32.5, 31.0)，画布中心 (42.5, 42.5)）。现在：
 * - 内容边 = alpha ≥ [CONTENT_ALPHA_MIN] 的像素的包围盒，向外扩 1px（保住抗锯齿边）；
 *   低 alpha 的光晕不参与定位，也不单独删除；
 * - 等比缩放，长边 = targetSize × insetRatio（默认 0.9 × 96 = 86px，不变）；
 * - 画在居中位置（对称留白）。规则库图标与重绘输出不经过这里。
 */
object IconNormalizer {

    const val OUTPUT_SIZE = 96
    const val INSET_RATIO = 0.9f
    /** 认作「内容」的最低不透明度（0~255）。 */
    const val CONTENT_ALPHA_MIN = 32
    /** 包围盒向外扩的像素数（保住抗锯齿边）。 */
    const val EDGE_MARGIN = 1
    /** 不透明的像素占到这个比例以上，就当「整张图都是实的」（应用把底色也画进了自适应图标的前景层）。 */
    const val OPAQUE_BLOCK_MIN = 0.9f
    /** 判「实心」时算作不透明的最低 alpha。与 [IconTint.glyphKeyWhite] 统计主色的门槛（> 128）一致：
     *  半透明的光晕（alpha 40~120）铺满画布的前景层不算实心——按颜色键控时它的像素不计入主色，
     *  真正的图形反而会被当成底色抠掉（对抗自查 F-3，2026-12-01）。 */
    const val OPAQUE_ALPHA_MIN = 128

    /**
     * 这张图是不是一整块实心的图：不透明（alpha > [OPAQUE_ALPHA_MIN]）的像素占 [OPAQUE_BLOCK_MIN] 以上。
     * 自适应图标的前景层有的应用连底色一起画了进去（2026-12-01 设备实证：AdHammer 的前景层是一整块绿底）——
     * 这时按透明度取轮廓得到的是一个实心方块，不能当通知图标。
     */
    internal fun isOpaqueBlock(
        alphaAt: (x: Int, y: Int) -> Int, w: Int, h: Int,
        limit: Float = OPAQUE_BLOCK_MIN
    ): Boolean {
        if (w <= 0 || h <= 0) return false
        var opaque = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (alphaAt(x, y) > OPAQUE_ALPHA_MIN) opaque++
        }
        return opaque.toFloat() / (w * h) >= limit
    }

    /** 内容的包围盒（闭区间）：[left, top, right, bottom]。一个像素都不到阈值时返回 null。 */
    internal fun contentBounds(
        alphaAt: (x: Int, y: Int) -> Int, w: Int, h: Int,
        minAlpha: Int = CONTENT_ALPHA_MIN
    ): IntArray? {
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (alphaAt(x, y) >= minAlpha) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return if (maxX < minX) null else intArrayOf(minX, minY, maxX, maxY)
    }

    /** 包围盒向外扩 [margin]，裁在图内：[left, top, right, bottom]（闭区间）。 */
    internal fun expandToBounds(bounds: IntArray, w: Int, h: Int, margin: Int = EDGE_MARGIN): IntArray =
        intArrayOf(
            max(0, bounds[0] - margin), max(0, bounds[1] - margin),
            min(w - 1, bounds[2] + margin), min(h - 1, bounds[3] + margin)
        )

    /** 画布上的落位（像素，浮点）。 */
    data class Placement(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    /**
     * 内容（包围盒 [contentW] × [contentH]）等比缩放到长边 = targetSize × insetRatio，包围盒的中心
     * 落在画布中心。要画的裁剪区是 [cropW] × [cropH]，包围盒中心在裁剪区里的坐标是 ([cx], [cy])——
     * 裁剪区在图边被截断时包围盒中心就不在裁剪区正中，按中心算落位才居中。
     */
    internal fun fitCentered(
        contentW: Int, contentH: Int, cropW: Int, cropH: Int, cx: Float, cy: Float,
        targetSize: Int = OUTPUT_SIZE, insetRatio: Float = INSET_RATIO
    ): Placement {
        val usable = (targetSize * insetRatio).toInt()
        val scale = minOf(usable.toFloat() / max(1, contentW), usable.toFloat() / max(1, contentH))
        val w = max(1f, cropW * scale)
        val h = max(1f, cropH * scale)
        val left = targetSize / 2f - cx * scale
        val top = targetSize / 2f - cy * scale
        return Placement(left, top, left + w, top + h)
    }

    /**
     * 裁掉透明边、等比缩放、居中画到 targetSize × targetSize 的透明画布上（见类说明）。
     *
     * @param insetRatio 内容长边占画布边长的比例（默认 0.9，四周各留约 5%），图标不贴通知图标安全区的边。
     */
    fun normalize(bitmap: Bitmap, targetSize: Int = OUTPUT_SIZE, insetRatio: Float = INSET_RATIO): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val output = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        if (w <= 0 || h <= 0) return output
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val alpha = { x: Int, y: Int -> pixels[y * w + x] ushr 24 }
        // 没有一个像素到得了阈值（极淡的图）：退回按「有一点不透明」找，免得把整张图丢掉
        val box = contentBounds(alpha, w, h) ?: contentBounds(alpha, w, h, minAlpha = 1) ?: return output // 全透明：空画布
        val crop = expandToBounds(box, w, h)
        val cropW = crop[2] - crop[0] + 1
        val cropH = crop[3] - crop[1] + 1
        val cx = (box[0] + box[2]) / 2f - crop[0]
        val cy = (box[1] + box[3]) / 2f - crop[1]
        val p = fitCentered(box[2] - box[0] + 1, box[3] - box[1] + 1, cropW, cropH, cx, cy, targetSize, insetRatio)
        val source = Bitmap.createBitmap(bitmap, crop[0], crop[1], cropW, cropH)
        Canvas(output).drawBitmap(
            source, null, RectF(p.left, p.top, p.right, p.bottom),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FLAG_FILTER_BITMAP)
        )
        if (source !== bitmap) source.recycle()
        return output
    }
}
