package io.github.deserthouse.opticon.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.deserthouse.opticon.data.AppIconConfigRepository
import io.github.deserthouse.opticon.engine.BakeInputs
import io.github.deserthouse.opticon.engine.HitSource
import io.github.deserthouse.opticon.engine.IconEngine
import io.github.deserthouse.opticon.engine.PicpEngine
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.engine.SharedIconStore
import io.github.deserthouse.opticon.engine.bakeFromConfigEntry
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.util.PreferenceManager.IconMethod
import io.github.deserthouse.opticon.util.PreferenceManager.ManualBranch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * E2ETestReceiver — DEBUG-ONLY end-to-end test driver.
 *
 * Drives the REAL baking pipeline (IconEngine.bake → filesDir →
 * SharedIconStore mirror) from adb, no UI interaction needed:
 *
 *   adb shell am broadcast \
 *     -a io.github.deserthouse.opticon.E2E_BAKE \
 *     -n io.github.deserthouse.opticon/.util.E2ETestReceiver \
 *     --es pkg com.example.app --es method adaptive
 *
 * method: adaptive (adaptive-icon extraction) | selffilter (algorithm redraw)
 *
 * E2E_BAKE_CONFIG（批 W 的设备场景，d18 / d19）走的是产品现在用的那条入口：配置照偏好里存的读
 * （AppIconConfigRepository），素材与保存时同样解析，交给 bakeFromConfigEntry——预览、保存、升级后的
 * 重做都是它。只烘焙，产物写到 files/e2e/<name>.png，不发布、不改偏好。
 *
 *   adb shell am broadcast \
 *     -a io.github.deserthouse.opticon.E2E_BAKE_CONFIG \
 *     -n io.github.deserthouse.opticon/.util.E2ETestReceiver \
 *     --es pkg com.example.app --es name out
 *
 * Also verifies the full delivery chain and reports each stage to logcat
 * (tag OptIcon/E2E) so the test harness can grep the results.
 */
class E2ETestReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "OptIcon/E2E"
        private const val ACTION_BAKE = "io.github.deserthouse.opticon.E2E_BAKE"
        private const val ACTION_CHECK = "io.github.deserthouse.opticon.E2E_CHECK"
        private const val ACTION_COLOR_NOTIF = "io.github.deserthouse.opticon.E2E_COLOR_NOTIF"
        private const val ACTION_BAKE_CONFIG = "io.github.deserthouse.opticon.E2E_BAKE_CONFIG"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            ACTION_BAKE -> {
                val pkg = intent.getStringExtra("pkg") ?: return
                val method = intent.getStringExtra("method") ?: "adaptive"
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        TraceLogger.i(TAG, "E2E bake start: pkg=$pkg method=$method")
                        val m = when (method) {
                            "selffilter" -> IconMethod.SELF_FILTER
                            "iconpack" -> IconMethod.ICON_PACK
                            "manual" -> IconMethod.MANUAL
                            else -> IconMethod.ADAPTIVE
                        }
                        val branch = when (intent.getStringExtra("branch")) {
                            "material" -> ManualBranch.MATERIAL_LIB
                            "emoji" -> ManualBranch.EMOJI_TEXT
                            "local" -> ManualBranch.LOCAL_FILE
                            else -> null
                        }
                        val result = IconEngine.bake(
                            context = ctx,
                            packageName = pkg,
                            method = m,
                            branch = branch,
                            params = RedrawParams.DEFAULT,
                            localPath = intent.getStringExtra("path"),
                            materialIconName = intent.getStringExtra("icon"),
                            emojiText = intent.getStringExtra("emoji"),
                            selectedIconPack = intent.getStringExtra("pack"),
                            selectedPackIconDrawable = intent.getStringExtra("drawable")
                        )
                        val bitmap = result.bitmap
                        if (bitmap == null) {
                            TraceLogger.i(TAG, "E2E RESULT bake=null reason=${result.source} (${result.detail})")
                            return@launch
                        }
                        // Real writeBaked path: filesDir/baked + SharedIconStore mirror
                        val bakedDir = File(ctx.filesDir, "baked").apply { mkdirs() }
                        val pngFile = File(bakedDir, "$pkg.png")
                        java.io.FileOutputStream(pngFile).use {
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                        }
                        val shared = SharedIconStore.mirrorIconToShared(ctx, pngFile, pkg)
                        val sharedFile = SharedIconStore.iconFile(pkg)
                        TraceLogger.i(TAG, "E2E RESULT bake=ok hit=${result.source} (${result.detail}) " +
                            "legacy=${pngFile.exists()}(${pngFile.length()}B) " +
                            "shared=$shared sharedExists=${sharedFile.exists()}(${sharedFile.length()}B)")
                    } catch (e: Exception) {
                        TraceLogger.i(TAG, "E2E RESULT bake=error ${e.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_BAKE_CONFIG -> {
                val pkg = intent.getStringExtra("pkg") ?: return
                val name = intent.getStringExtra("name") ?: "out"
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        TraceLogger.i(TAG, "E2E CONFIG start: pkg=$pkg name=$name")
                        // 只为广播起来的进程里偏好还没打开（PreferenceManager.init 平时只在 MainActivity 里调）：先打开，幂等
                        PreferenceManager.init(ctx)
                        val config = AppIconConfigRepository.load(pkg)
                        // 素材与详情页保存、启动时的重做同样解析：自适应拆解用拆出来的前景层，PICP 用本地图标库里的图
                        val inputs = when (config.assetSubStrategy) {
                            AssetSubStrategy.ADAPTIVE_DECOMPOSE ->
                                IconEngine.decomposeAdaptiveIcon(ctx, pkg)?.let { BakeInputs(adaptiveForeground = it.first) }
                            AssetSubStrategy.PERFECT_ICONS ->
                                PicpEngine.downloadIcon(ctx, pkg)?.let { BakeInputs(perfectIconsBitmap = it, hitSource = HitSource.PICP) }
                            else -> BakeInputs()
                        } ?: BakeInputs()   // 素材取不到也照常烘焙：让它如实报「不是自适应图标」这类原因
                        val result = bakeFromConfigEntry(ctx, config, inputs)
                        val bitmap = result.bitmap
                        if (bitmap == null) {
                            TraceLogger.i(TAG, "E2E CONFIG bake=null reason=${result.source} (${result.detail})")
                            return@launch
                        }
                        val file = File(File(ctx.filesDir, "e2e").apply { mkdirs() }, "$name.png")
                        java.io.FileOutputStream(file).use {
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                        }
                        TraceLogger.i(TAG, "E2E CONFIG bake=ok hit=${result.source} (${result.detail}) " +
                            "size=${bitmap.width}x${bitmap.height} file=${file.length()}B")
                    } catch (e: Exception) {
                        TraceLogger.i(TAG, "E2E CONFIG bake=error ${e.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_COLOR_NOTIF -> {
                // Post a notification whose smallIcon is a COLORFUL BITMAP —
                // the classic non-compliant pattern (e.g. marketing icons).
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                        val ch = android.app.NotificationChannel("e2e_color", "E2E Color", android.app.NotificationManager.IMPORTANCE_LOW)
                        nm.createNotificationChannel(ch)
                        // colorful bitmap: red-to-blue gradient
                        val bmp = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
                        for (y in 0 until 48) for (x in 0 until 48) {
                            bmp.setPixel(x, y, android.graphics.Color.rgb(x * 255 / 47, 0, y * 255 / 47))
                        }
                        val n = android.app.Notification.Builder(ctx, "e2e_color")
                            .setSmallIcon(android.graphics.drawable.Icon.createWithBitmap(bmp))
                            .setContentTitle("ColorIcon")
                            .setContentText("non-compliant sample")
                            .build()
                        nm.notify(9901, n)
                        TraceLogger.i(TAG, "E2E color notif posted (BITMAP smallIcon)")
                    } catch (e: Exception) {
                        TraceLogger.i(TAG, "E2E color notif error: ${e.message}")
                    } finally { pending.finish() }
                }
            }
            ACTION_CHECK -> {
                val pkg = intent.getStringExtra("pkg") ?: return
                val sharedFile = SharedIconStore.iconFile(pkg)
                val legacy = File(File(ctx.filesDir, "baked"), "$pkg.png")
                TraceLogger.i(TAG, "E2E CHECK pkg=$pkg shared=${sharedFile.exists()} " +
                    "(${if (sharedFile.exists()) sharedFile.length() else 0}B) " +
                    "legacy=${legacy.exists()} masterSwitch=${SharedIconStore.masterSwitchFile().exists()}")
            }
        }
    }
}
