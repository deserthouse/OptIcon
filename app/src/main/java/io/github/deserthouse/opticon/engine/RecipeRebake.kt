package io.github.deserthouse.opticon.engine

import android.content.Context
import android.graphics.Bitmap
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.data.AppIconConfigRepository
import io.github.deserthouse.opticon.engine.publish.PublishCoordinator
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.TraceLogger
import kotlinx.coroutines.runBlocking

/**
 * 按配方版本重做已发布的图标（批 W3「让修复到达已有用户」）：升级后首次启动，把仍按旧配方烘焙的
 * 「自适应拆解」与「PICP」应用重做一遍。烘焙失败的不动原文件；发布失败由发布流水线自己的补偿恢复。
 *
 * 每一批都在发布流水线的锁里做（与保存互斥），批与批之间让出——用户这时保存不会被挡太久。
 * 依赖全部注入：名单判定、分批、失败处置这些接线在 JVM 里可测（先例 SyncRound / RuleSyncFinisher）。
 * 产物类型做成类型参数：生产是 Bitmap，测试里 Android 位图造不出来，换成一个普通对象。
 */
class RecipeRebake<T>(
    private val loadConfigs: () -> List<AppIconConfig>,
    private val recipeOf: (String) -> Int,
    private val bake: (AppIconConfig) -> T?,
    private val publish: (AppIconConfig, T, String) -> Boolean,
    private val withPipeline: suspend (String, suspend () -> Unit) -> Unit,
    private val yieldBetweenBatches: suspend () -> Unit = {},
    private val batchSize: Int = 4,
    private val log: (String) -> Unit = {},
) {
    data class Outcome(val candidates: List<String>, val rebaked: List<String>, val failed: List<String>) {
        val changed: Boolean get() = rebaked.isNotEmpty()
    }

    suspend fun run(): Outcome {
        val todo = loadConfigs()
            .filter { BakeRecipe.needsRebake(it.enabled, it.strategy, it.assetSubStrategy, recipeOf(it.pkg)) }
        val rebaked = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (batch in todo.chunked(batchSize.coerceAtLeast(1))) {
            withPipeline("recipe-rebake") {
                for (cfg in batch) {
                    // 烘焙抛异常与返回空同样处理：这个应用跳过，原文件不动
                    val bitmap = try { bake(cfg) } catch (_: Exception) { null }
                    val ok = bitmap != null && publish(cfg, bitmap, "recipe ${BakeRecipe.CURRENT}: rebaked")
                    if (ok) rebaked += cfg.pkg else failed += cfg.pkg
                }
            }
            yieldBetweenBatches()
        }
        if (todo.isNotEmpty()) {
            log("recipe rebake: ${rebaked.size} redone, ${failed.size} kept as-is" +
                (if (failed.isEmpty()) "" else " (${failed.joinToString()})"))
        }
        return Outcome(todo.map { it.pkg }, rebaked, failed)
    }

    companion object {
        private const val TAG = "OptIcon/RecipeRebake"

        /** 升级后首次启动调用一次（进程内）。阻塞执行——只能在后台线程上调。 */
        fun runOnStartup(context: Context) {
            try {
                val app = context.applicationContext
                runBlocking {
                    RecipeRebake<Bitmap>(
                        loadConfigs = { PreferenceManager.enabledPackages().map { AppIconConfigRepository.load(it) } },
                        recipeOf = { pkg ->
                            BakeRecipe.parse(IconEngine.bakedMetaFile(app.filesDir, pkg).takeIf { it.isFile }?.readText())
                        },
                        bake = { cfg -> rebakeInputs(app, cfg)?.let { bakeFromConfigEntry(app, cfg, it).bitmap } },
                        publish = { cfg, bitmap, detail -> republish(app, cfg, bitmap, detail) },
                        withPipeline = { by, block -> PublishCoordinator.withPipeline(by) { block() } },
                        yieldBetweenBatches = { kotlinx.coroutines.delay(300) },
                        log = { TraceLogger.i(TAG, it) },
                    ).run()
                }
            } catch (e: Exception) {
                TraceLogger.w(TAG, "runOnStartup: ${e.message}")
            }
        }

        /** 与详情页保存时同一套素材：自适应拆解用拆出来的前景层，PICP 用本地图标库里取到的图。 */
        private fun rebakeInputs(context: Context, cfg: AppIconConfig): BakeInputs? = try {
            when (cfg.assetSubStrategy) {
                AssetSubStrategy.ADAPTIVE_DECOMPOSE ->
                    IconEngine.decomposeAdaptiveIcon(context, cfg.pkg)?.let { BakeInputs(adaptiveForeground = it.first) }
                AssetSubStrategy.PERFECT_ICONS ->
                    PicpEngine.downloadIcon(context, cfg.pkg)?.let { BakeInputs(perfectIconsBitmap = it, hitSource = HitSource.PICP) }
                else -> null
            }
        } catch (_: Exception) {
            null
        }

        /** 重做只换图标产物，配置不变：prepare → record → publish → complete；任一步失败按保存的同一套补偿恢复。 */
        private fun republish(context: Context, cfg: AppIconConfig, bitmap: Bitmap, detail: String): Boolean {
            return try {
                val json = cfg.toJson()
                val op = PublishTransaction.prepare(context, cfg.pkg, bitmap, json, json) ?: return false
                if (!PublishTransaction.recordIntent(context, op)) {
                    PublishTransaction.compensate(context, op)
                    return false
                }
                if (!PublishTransaction.publish(context, op)) {
                    PublishTransaction.compensate(context, op)
                    return false
                }
                PublishTransaction.complete(context, op, detail)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
