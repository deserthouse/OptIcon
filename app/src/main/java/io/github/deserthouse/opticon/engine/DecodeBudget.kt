package io.github.deserthouse.opticon.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * DecodeBudget — 规则图标位图的两遍解码（长边不超过 [maxSide]）。
 *
 * 规则库里的 PNG 来自归档：官方通道的包经过核对，自定义源的包只有字节上限（单条目 1MB）——一个不到 1MB 的 PNG
 * 可以声明上万像素的边长，直接解码时 `BitmapFactory` 抛的是 `OutOfMemoryError`，调用方的 `catch (Exception)` 接不住，
 * 结果是应用崩溃循环（系统界面里走本地缓存兜底路径时同理）。通知栏读取路径上的几个解码点早就做了两遍解码
 * （先量尺寸，长边超过 256 就按 2 的幂缩小）；对抗自查（2026-11-29）发现 `IconLibEngine.lookup` 与
 * `HookLibSync.bitmapFor` 两处漏了，统一走这里。
 *
 * 缩放比是纯函数 [sampleSize]，单测在它身上；解码本身依赖 Android 图形，由设备套件覆盖。
 */
internal object DecodeBudget {

    /** 应用侧读规则图标（IconLibEngine.lookup）的长边上限：与烘焙路径的解码预算一致（BakeFromConfig，长边 ≤ 512）。 */
    const val LOOKUP_MAX_SIDE = 512

    /** 系统界面进程里读规则图标的长边上限：与通知栏读取路径上其余几个解码点一致。 */
    const val HOOK_MAX_SIDE = 256

    /**
     * 两遍解码的缩放比：2 的幂（`BitmapFactory` 只认 2 的幂），1 = 原尺寸。长边不超过 [maxSide] 时为 1；
     * 超过时取「长边 / 上限」的商的最高位——结果的长边落在上限与两倍上限之间（例如 800px、上限 256 → 缩 2 倍成 400px），
     * 与通知栏读取路径上原有几个解码点的算法相同。尺寸或上限不是正数时为 1。
     */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        val longest = maxOf(width, height)
        if (maxSide <= 0 || longest <= maxSide) return 1
        return Integer.highestOneBit(longest / maxSide).coerceAtLeast(1)
    }

    /** 两遍解码。文件不存在、量不出尺寸、解不出来 → null。 */
    fun decode(file: File, maxSide: Int): Bitmap? {
        return try {
            if (!file.isFile) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
                if (sample > 1) inSampleSize = sample
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Exception) {
            null
        }
    }
}
