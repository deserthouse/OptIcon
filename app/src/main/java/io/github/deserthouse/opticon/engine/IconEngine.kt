package io.github.deserthouse.opticon.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import io.github.deserthouse.opticon.util.PreferenceManager.IconMethod
import io.github.deserthouse.opticon.util.PreferenceManager.ManualBranch
import io.github.deserthouse.opticon.util.TraceLogger
import java.io.File

/**
 * IconEngine —— Icon baking core engine (5-strategy parallel)
 *
 * UI process bakes —— writes filesDir/baked/.
 * SystemUI Hook reads via IconContentProvider.
 */
object IconEngine {
    private const val TAG = "OptIcon/IconEngine"
    const val OUTPUT_SIZE = 96

    fun bakedPngFile(filesDir: File, pkg: String): File =
        File(File(filesDir, "baked").apply { mkdirs() }, "$pkg.png")

    fun bakedMetaFile(filesDir: File, pkg: String): File =
        File(File(filesDir, "baked").apply { mkdirs() }, "$pkg.meta")

    data class BakeResult(val bitmap: Bitmap?, val source: HitSource, val detail: String? = null)

    /**
     * OI-07: single shared adaptive-foreground bake used by BOTH the detail
     * ADAPTIVE_DECOMPOSE entry and the engine path — normalize → white →
     * optional scale, so the slider always consumes the same implementation.
     *
     * 前景层是一整块实心图时（有的应用把底色也画进了前景层，2026-12-01 设备实证：AdHammer 的前景层是一整块绿底），
     * 按透明度取轮廓只会得到一个实心方块。这时改按颜色对比把图形取出来（与扁平图标包同一套键控 [IconTint.glyphKeyWhite]），
     * 取不出来就不烘：[guard] 以 redraw guard 开头，详情页的预览与保存据此提示「换一个来源」（对抗自查 F-2）。
     */
    data class AdaptiveBake(val bitmap: Bitmap?, val guard: String? = null)

    fun bakeAdaptiveForeground(fg: Bitmap, scale: Float): Bitmap? = bakeAdaptiveForegroundResult(fg, scale).bitmap

    fun bakeAdaptiveForegroundResult(fg: Bitmap, scale: Float): AdaptiveBake {
        val block = IconNormalizer.isOpaqueBlock(
            { x, y -> (fg.getPixel(x, y) ushr 24) and 0xFF }, fg.width, fg.height
        )
        val keyed = if (block) {
            IconTint.glyphKeyWhite(fg)
                ?: return AdaptiveBake(null, "redraw guard: adaptive foreground is a solid block and its glyph could not be keyed")
        } else null
        val normalized = IconNormalizer.normalize(keyed ?: fg)
        keyed?.recycle()
        val white = if (keyed != null) normalized else IconTint.toWhite(normalized) ?: return AdaptiveBake(null)
        if (white !== normalized) normalized.recycle()
        val scaled = applyAdaptiveScale(white, scale)
        if (scaled !== white) white.recycle()
        return AdaptiveBake(scaled)
    }

    /** OI-07: scale application shared by adaptive paths (0.5..1.5, 1.0 = no-op). */
    fun applyAdaptiveScale(white: Bitmap, scale: Float): Bitmap =
        if (scale == RedrawParams.DEFAULT_SCALE) white
        else IconTint.scaleAndTintWhite(white, scale.coerceIn(0.5f, 1.5f), OUTPUT_SIZE) ?: white


    /**
     * Main bake entry. selectedIconPack only used when method==ICON_PACK.
     */
    fun bake(
        context: Context, packageName: String, method: IconMethod,
        branch: ManualBranch?, params: RedrawParams,
        localPath: String?, materialIconName: String?, emojiText: String?,
        selectedIconPack: String? = null,
        selectedPackIconDrawable: String? = null
    ): BakeResult {
        return when (method) {
            IconMethod.AUTO -> bakeAuto(context, packageName, params)
            IconMethod.REMOTE_SUB -> bakeRemote(packageName)
            IconMethod.ICON_PACK -> bakeIconPack(context, packageName, params, selectedIconPack, selectedPackIconDrawable)
            IconMethod.ADAPTIVE -> bakeAdaptive(context, packageName, params)
            IconMethod.SELF_FILTER -> bakeSelfFilter(context, packageName, params)
            IconMethod.MANUAL -> bakeManual(context, branch, params, localPath, materialIconName, emojiText)
        }
    }

    private fun bakeAuto(context: Context, pkg: String, params: RedrawParams): BakeResult {
        val lib = bakeRemote(pkg)
        if (lib.bitmap != null) return lib
        val pack = bakeIconPack(context, pkg, params, null, null)
        if (pack.bitmap != null) return pack
        val adaptive = bakeAdaptive(context, pkg, params)
        if (adaptive.bitmap != null) return adaptive
        return BakeResult(null, HitSource.AUTO_MISS)
    }

    private fun bakeRemote(pkg: String): BakeResult {
        val icon = IconLibEngine.lookup(pkg)
        return if (icon != null) BakeResult(icon, HitSource.REMOTE)
        else BakeResult(null, HitSource.AUTO_MISS, "remote subscription miss")
    }

    private fun bakeIconPack(context: Context, pkg: String, params: RedrawParams, selectedPack: String?, selectedDrawable: String?): BakeResult {
        // If user manually picked a drawable from the icon grid, use it directly
        if (selectedDrawable != null && selectedPack != null) {
            return bakeIconPackDrawable(context, pkg, selectedPack, selectedDrawable, params)
        }
        // Auto-match: try each installed pack
        val packs = IconPackEngine.listInstalledIconPacks(context)
        val target = if (selectedPack != null) packs.filter { it.packageName == selectedPack } else packs
        for (pack in target) {
            val result = IconPackEngine.extractForPackage(context, pack.packageName, pkg)
            if (result != null) return BakeResult(result, HitSource.ICONPACK, "${pack.label}")
        }
        return BakeResult(null, HitSource.AUTO_MISS, "icon pack miss")
    }

    private fun bakeIconPackDrawable(context: Context, targetPkg: String, iconPackPkg: String, drawableName: String, params: RedrawParams): BakeResult {
        try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val drawableId = packRes.getIdentifier(drawableName, "drawable", iconPackPkg)
            if (drawableId == 0) return BakeResult(null, HitSource.AUTO_MISS, "drawable not found: $drawableName")
            val drawable = packRes.getDrawable(drawableId, null) ?: return BakeResult(null, HitSource.AUTO_MISS, "drawable null")
            // #18: mirror IconPackEngine.extractForPackage — flat composed
            // icons need glyph keying, a plain alpha silhouette is a disc.
            val isAdaptive = drawable is android.graphics.drawable.AdaptiveIconDrawable
            val foreground = if (isAdaptive) {
                drawable.foreground
            } else {
                drawable
            }
            val bitmap = Bitmap.createBitmap(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            foreground.setBounds(0, 0, OUTPUT_SIZE, OUTPUT_SIZE)
            foreground.draw(canvas)
            val white = (if (isAdaptive) IconTint.toWhite(bitmap)
                         else IconTint.glyphKeyWhite(bitmap)) ?: return BakeResult(null, HitSource.AUTO_MISS, "glyph keying failed")
            if (bitmap !== white) bitmap.recycle()
            val scaled = IconTint.scaleAndTintWhite(white, params.scale.coerceIn(0.5f, 1.0f), OUTPUT_SIZE)
                ?: white
            return BakeResult(scaled, HitSource.ICONPACK_MANUAL, "$drawableName")
        } catch (e: Exception) {
            return BakeResult(null, HitSource.AUTO_MISS, "${e.message}")
        }
    }

    private fun bakeAdaptive(context: Context, pkg: String, params: RedrawParams): BakeResult {
        val extracted = AdaptiveIconExtractor.extractForegroundWhite(context, pkg)
            ?: return BakeResult(null, HitSource.AUTO_MISS, "adaptive miss")
        // OI-07: adaptive foreground occupancy genuinely varies (40%..full) —
        // shared scale helper keeps this path identical to the UI branch.
        val result = applyAdaptiveScale(extracted, params.scale)
        if (result !== extracted) extracted.recycle()
        return BakeResult(result, HitSource.ADAPTIVE)
    }

    internal fun bakeSelfFilter(context: Context, pkg: String, params: RedrawParams): BakeResult {
        val base = resolveAppBitmap(context, pkg) ?: return BakeResult(null, HitSource.AUTO_MISS, "cannot get app icon")
        val effParams = if (params.scale == RedrawParams.DEFAULT_SCALE) params.copy(scale = 0.8f) else params
        return when (val outcome = IconRedrawEngine.redraw(base, effParams)) {
            is IconRedrawEngine.RedrawOutcome.Ok -> {
                if (base !== outcome.bitmap) base.recycle()
                BakeResult(outcome.bitmap, HitSource.SELFFILTER)
            }
            is IconRedrawEngine.RedrawOutcome.Rejected -> {
                base.recycle()
                BakeResult(null, HitSource.AUTO_MISS, "self-filter guard: ${outcome.reason}")
            }
        }
    }

    private fun bakeManual(
        context: Context, branch: ManualBranch?, params: RedrawParams,
        localPath: String?, materialIconName: String?, emojiText: String?
    ): BakeResult {
        return when (branch) {
            ManualBranch.LOCAL_FILE -> {
                if (localPath.isNullOrBlank()) return BakeResult(null, HitSource.AUTO_MISS, "no file selected")
                val src = decodeFileOrUri(context, localPath) ?: return BakeResult(null, HitSource.AUTO_MISS, "file decode failed")
                val white = IconTint.toWhite(src) ?: return BakeResult(null, HitSource.AUTO_MISS, "tint failed")
                if (src !== white) src.recycle()
                BakeResult(white, HitSource.MANUAL, "local upload")
            }
            ManualBranch.MATERIAL_LIB -> {
                // T4-A：此死分支随统一烘焙入口废弃——bakeFromConfigEntry 的
                // bakeMaterialLib 读持久化资产位图。保留枚举分支防意外调用。
                BakeResult(null, HitSource.AUTO_MISS, "material: use bakeFromConfigEntry")
            }
            ManualBranch.EMOJI_TEXT -> {
                if (emojiText.isNullOrBlank()) return BakeResult(null, HitSource.AUTO_MISS, "no text entered")
                val bmp = EmojiRenderer.renderToWhiteBitmap(emojiText)
                if (bmp != null) BakeResult(bmp, HitSource.MANUAL, "emoji text")
                else BakeResult(null, HitSource.AUTO_MISS, "emoji render failed")
            }
            null -> BakeResult(null, HitSource.AUTO_MISS, "no branch selected")
        }
    }

    /** Decode a file path OR content:// URI to Bitmap */
    private fun decodeFileOrUri(context: Context, path: String): Bitmap? {
        return if (path.startsWith("content://")) {
            try {
                val uri = android.net.Uri.parse(path)
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) { null }
        } else {
            BitmapFactory.decodeFile(path)
        }
    }

    private fun resolveAppBitmap(context: Context, pkg: String): Bitmap? {
        return try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            val drawable = pm.getApplicationIcon(ai)
            val bmp = Bitmap.createBitmap(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, OUTPUT_SIZE, OUTPUT_SIZE)
            drawable.draw(canvas)
            bmp
        } catch (e: Exception) { TraceLogger.w(TAG, "resolveAppBitmap($pkg): ${e.message}"); null }
    }

    fun hasLibIcon(pkgName: String): Boolean = IconLibEngine.hasIcon(pkgName)

    /** Bake an icon pack drawable directly (for manual selection from icon grid). Used by ViewModel directly. */
    fun bakeIconPackViaDrawable(context: Context, targetPkg: String, iconPackPkg: String, drawableName: String, params: RedrawParams): BakeResult {
        return try {
            val packRes = context.packageManager.getResourcesForApplication(iconPackPkg)
            val drawableId = packRes.getIdentifier(drawableName, "drawable", iconPackPkg)
            if (drawableId == 0) return BakeResult(null, HitSource.AUTO_MISS, "drawable not found")
            val drawable = packRes.getDrawable(drawableId, null) ?: return BakeResult(null, HitSource.AUTO_MISS, "drawable null")
            val foreground = if (drawable is android.graphics.drawable.AdaptiveIconDrawable) drawable.foreground else drawable
            val bitmap = Bitmap.createBitmap(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            foreground.setBounds(0, 0, OUTPUT_SIZE, OUTPUT_SIZE)
            foreground.draw(canvas)
            val white = IconTint.toWhite(bitmap) ?: return BakeResult(null, HitSource.AUTO_MISS, "tint failed")
            if (bitmap !== white) bitmap.recycle()
            val scaled = IconTint.scaleAndTintWhite(white, params.scale.coerceIn(0.5f, 1.0f), OUTPUT_SIZE) ?: white
            // K7（Z3）：scaleAndTintWhite 恒返回新位图——white 成孤儿即回收
            if (scaled !== white) white.recycle()
            // V01（Y3）：成功出口返回实际产物——旧实现丢弃 scaled 返回 null，
            // 手选图标包"浏览/Apply 全对但保存必拒"（AVD 复核 V01 断路）
            BakeResult(scaled, HitSource.ICONPACK_MANUAL, "$drawableName")
        } catch (e: Exception) { BakeResult(null, HitSource.AUTO_MISS, "${e.message}") }
    }

    /**
     * 拆解原生 AdaptiveIcon 为前景层 (Logo) 与背景层 (底色) 两个 Bitmap。
     * 非自适应图标返回 null。
     */
    fun decomposeAdaptiveIcon(context: Context, pkg: String): Pair<Bitmap, Bitmap>? {
        return try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            val icon = pm.getApplicationIcon(ai)
            if (icon !is android.graphics.drawable.AdaptiveIconDrawable) return null
            val fg = drawableToBitmap(icon.foreground, OUTPUT_SIZE)
            try {
                val bg = drawableToBitmap(icon.background, OUTPUT_SIZE)
                Pair(fg, bg)
            } catch (e: Exception) {
                fg.recycle()
                null
            }
        } catch (e: Exception) { null }
    }

    private fun drawableToBitmap(d: android.graphics.drawable.Drawable, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        return b
    }
}
