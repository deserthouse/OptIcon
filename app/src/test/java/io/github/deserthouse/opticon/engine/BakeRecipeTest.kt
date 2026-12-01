package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** 烘焙配方版本与「哪些图标要重做」（批 W3）。产物在测试里用普通对象代替 Android 位图。 */
class BakeRecipeTest {

    private class Baked(val pkg: String)

    private fun adaptive(pkg: String = "com.a", enabled: Boolean = true) =
        AppIconConfig(pkg = pkg, enabled = enabled, strategy = IconStrategy.ASSET_IMPORT, assetSubStrategy = AssetSubStrategy.ADAPTIVE_DECOMPOSE)
    private val picp = AppIconConfig(pkg = "com.p", enabled = true, strategy = IconStrategy.ASSET_IMPORT, assetSubStrategy = AssetSubStrategy.PERFECT_ICONS)

    @Test
    fun `adaptive and PICP icons baked with an old recipe are redone, nothing else is`() {
        assertTrue(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, AssetSubStrategy.ADAPTIVE_DECOMPOSE, recipeInMeta = 0))
        assertTrue(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, AssetSubStrategy.PERFECT_ICONS, recipeInMeta = 1))
        // 已经是当前配方
        assertFalse(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, AssetSubStrategy.ADAPTIVE_DECOMPOSE, recipeInMeta = BakeRecipe.CURRENT))
        assertFalse(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, AssetSubStrategy.PERFECT_ICONS, recipeInMeta = BakeRecipe.CURRENT + 1))
        // 没启用
        assertFalse(BakeRecipe.needsRebake(false, IconStrategy.ASSET_IMPORT, AssetSubStrategy.ADAPTIVE_DECOMPOSE, recipeInMeta = 0))
        // 图标包条目、没选子策略、规则库图标
        assertFalse(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, AssetSubStrategy.ICON_PACK, recipeInMeta = 0))
        assertFalse(BakeRecipe.needsRebake(true, IconStrategy.ASSET_IMPORT, null, recipeInMeta = 0))
        assertFalse(BakeRecipe.needsRebake(true, IconStrategy.FANKES, null, recipeInMeta = 0))
        // 手选的本地图 / 表情 / Material 图标：不经过归一化，不重做
        for (src in AlgoSource.values()) {
            assertFalse(src.name, BakeRecipe.needsRebake(true, IconStrategy.ALGORITHM, null, recipeInMeta = 0))
            assertTrue(src.name.isNotEmpty())
        }
    }

    @Test
    fun `meta text carries the recipe and old meta reads as recipe 0`() {
        val text = BakeRecipe.metaText("decompose foreground")
        assertEquals(BakeRecipe.CURRENT, BakeRecipe.parse(text))
        assertEquals("decompose foreground", io.github.deserthouse.opticon.engine.publish.jsonGetString(text, "detail"))
        assertEquals(2, BakeRecipe.parse(BakeRecipe.metaText("x", recipe = 2)))
        assertEquals(0, BakeRecipe.parse(null))
        assertEquals(0, BakeRecipe.parse("saved"))                       // 旧格式：一行来源说明
        assertEquals(0, BakeRecipe.parse("{\"detail\":\"saved\"}"))       // 有 JSON、没有配方字段
        assertEquals(0, BakeRecipe.parse("{\"recipe\":\"soon\"}"))
    }

    @Test
    fun `rebake runs per batch inside the pipeline and leaves failures untouched`() = runBlocking {
        val manual = AppIconConfig(pkg = "com.m", enabled = true, strategy = IconStrategy.ALGORITHM, algoSource = AlgoSource.LOCAL_FILE, customIconPath = "/x.png")
        val configs = listOf(adaptive("com.a1"), picp, manual, adaptive("com.fresh"), adaptive("com.off", enabled = false), adaptive("com.a2"))
        val recipe = mapOf("com.fresh" to BakeRecipe.CURRENT)       // fresh 的 meta 已是当前配方
        val insideLock = ArrayList<String>()
        val yields = AtomicInteger()
        val pipelineTags = ArrayList<String>()

        val outcome = RecipeRebake(
            loadConfigs = { configs },
            recipeOf = { recipe[it] ?: 0 },
            bake = { cfg -> if (cfg.pkg == "com.a2") null else Baked(cfg.pkg) },   // a2 烘焙失败
            publish = { cfg, baked, detail -> insideLock += "${cfg.pkg}:${baked.pkg}:$detail"; true },
            withPipeline = { by, block -> pipelineTags += by; block() },
            yieldBetweenBatches = { yields.incrementAndGet() },
            batchSize = 2,
        ).run()

        assertEquals(listOf("com.a1", "com.p", "com.a2"), outcome.candidates)   // 手选 / 新配方 / 未启用的不在名单里
        assertEquals(listOf("com.a1", "com.p"), outcome.rebaked)
        assertEquals(listOf("com.a2"), outcome.failed)
        assertTrue(outcome.changed)
        assertEquals(listOf("recipe-rebake", "recipe-rebake"), pipelineTags)     // 3 个候选、每批 2 个 → 2 批
        assertEquals(2, yields.get())
        // 烘焙失败的那个没有走到发布
        assertEquals(listOf("com.a1:com.a1:recipe ${BakeRecipe.CURRENT}: rebaked", "com.p:com.p:recipe ${BakeRecipe.CURRENT}: rebaked"), insideLock)
    }

    @Test
    fun `an app the user changed while the rebake was waiting is left alone`() = runBlocking {
        // 对抗自查 F-1：批与批之间让出的空档里，用户把 com.b 改成了图标包、把 com.c 关掉了——
        // 轮到它们时按当前配置再判一次，不拿启动时记下的旧配置去覆盖用户刚保存的
        val live = linkedMapOf("com.a" to adaptive("com.a"), "com.b" to adaptive("com.b"), "com.c" to adaptive("com.c"))
        val baked = ArrayList<String>()
        val outcome = RecipeRebake(
            loadConfigs = { live.values.toList() }, recipeOf = { 0 },
            bake = { cfg -> Baked(cfg.pkg) },
            publish = { cfg, _, _ -> baked += cfg.pkg; true },
            withPipeline = { _, block -> block() },
            yieldBetweenBatches = {
                live["com.b"] = adaptive("com.b").copy(assetSubStrategy = AssetSubStrategy.ICON_PACK)
                live["com.c"] = adaptive("com.c", enabled = false)
            },
            batchSize = 1,
        ).run()
        assertEquals(listOf("com.a"), outcome.rebaked)
        assertEquals(listOf("com.b", "com.c"), outcome.skipped)
        assertEquals(listOf("com.a"), baked)   // 改过 / 关掉的那两个既没烘焙也没发布
        assertTrue(outcome.failed.isEmpty())
    }

    @Test
    fun `an app removed from the enabled list while the rebake was waiting is left alone`() = runBlocking {
        val live = linkedMapOf("com.a" to adaptive("com.a"), "com.b" to adaptive("com.b"))
        val baked = ArrayList<String>()
        val outcome = RecipeRebake(
            loadConfigs = { live.values.toList() }, recipeOf = { 0 },
            bake = { cfg -> Baked(cfg.pkg) },
            publish = { cfg, _, _ -> baked += cfg.pkg; true },
            withPipeline = { _, block -> block() },
            yieldBetweenBatches = { live.remove("com.b") },
            batchSize = 1,
        ).run()
        assertEquals(listOf("com.a"), outcome.rebaked)
        assertEquals(listOf("com.b"), outcome.skipped)
        assertEquals(listOf("com.a"), baked)
    }

    @Test
    fun `a bake exception or a publish failure is reported and does not stop the other apps`() = runBlocking {
        val configs = listOf(adaptive("com.a1"), picp, adaptive("com.a3"), adaptive("com.boom"))
        val outcome = RecipeRebake(
            loadConfigs = { configs }, recipeOf = { 0 },
            bake = { cfg -> if (cfg.pkg == "com.boom") error("decode failed") else Baked(cfg.pkg) },
            publish = { cfg, _, _ -> cfg.pkg != "com.p" },
            withPipeline = { _, block -> block() },
            batchSize = 10,
        ).run()
        assertEquals(listOf("com.a1", "com.a3"), outcome.rebaked)
        assertEquals(listOf("com.p", "com.boom"), outcome.failed)
    }

    @Test
    fun `nothing to do means no pipeline entry`() = runBlocking {
        val entered = AtomicInteger()
        val outcome = RecipeRebake(
            loadConfigs = { emptyList() }, recipeOf = { 0 }, bake = { Baked("x") },
            publish = { _, _, _ -> true },
            withPipeline = { _, block -> entered.incrementAndGet(); block() },
        ).run()
        assertFalse(outcome.changed)
        assertEquals(0, entered.get())
    }
}
