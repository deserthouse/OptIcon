package io.github.deserthouse.opticon.ui

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.deserthouse.opticon.ui.screen.AppDetailScreen
import io.github.deserthouse.opticon.ui.screen.AppListScreen
import io.github.deserthouse.opticon.ui.screen.SettingsScreen
import io.github.deserthouse.opticon.ui.theme.MotionTokens
import io.github.deserthouse.opticon.ui.theme.OptIconTheme
import io.github.deserthouse.opticon.ui.viewmodel.SettingsViewModel
import io.github.deserthouse.opticon.util.PreferenceManager
import io.github.deserthouse.opticon.util.TraceLogger

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PreferenceManager.init(applicationContext)
        // D2+A08（F1-4）：重启恢复——扫 pending_ops 按证据收敛未完成发布。
        // 进程级一次性任务，不挂 Activity 生命周期（裸线程与 PreferenceManager
        // 引导同款）；文件/MediaStore IO 不进主线程；配置收敛经仓库提交，
        // 与用户新保存由 PublishCore 的锁互斥。
        Thread {
            // C02（X2）：进程一次守卫——Activity 重建不再重复触发恢复；恢复整段
            // 与保存流水线经 PublishCoordinator 互斥
            if (!io.github.deserthouse.opticon.engine.publish.PublishCoordinator.beginRecoveryOnce()) return@Thread
            try {
                kotlinx.coroutines.runBlocking {
                    io.github.deserthouse.opticon.engine.publish.PublishCoordinator.withPipeline("startup-recovery") {
                        io.github.deserthouse.opticon.engine.PublishTransaction.recoverOnStartup(applicationContext) { cfg ->
                            io.github.deserthouse.opticon.data.AppIconConfigRepository.saveJson(cfg)
                        }
                    }
                }
            } catch (e: Exception) {
                TraceLogger.w("OptIcon/Main", "recoverOnStartup async: ${e.message}")
            }
            // RB-2：孤儿素材清扫（不被任何已提交配置引用 且 >24h；legacy $pkg.upload.png 同规则）
            try {
                io.github.deserthouse.opticon.data.AssetRepository.sweepOrphans(applicationContext)
            } catch (e: Exception) {
                TraceLogger.w("OptIcon/Main", "asset sweep: ${e.message}")
            }
            // 批 W3：烘焙配方升级后，把仍按旧配方做的自适应 / PICP 图标重做一遍（分批、与保存互斥）
            try {
                io.github.deserthouse.opticon.engine.RecipeRebake.runOnStartup(applicationContext)
            } catch (e: Exception) {
                TraceLogger.w("OptIcon/Main", "recipe rebake: ${e.message}")
            }
        }.start()
        TraceLogger.init(applicationContext, if (PreferenceManager.isVerboseLogging()) TraceLogger.DEBUG else TraceLogger.INFO)
        // Calibrate the theme switch from storage before the first frame so a
        // saved "off" never flashes dynamic colors at cold start.
        SettingsViewModel.dynamicColorFlow.value = PreferenceManager.isDynamicColor()
        enableEdgeToEdge()
        setContent {
            val dynamicColor by SettingsViewModel.dynamicColorFlow.collectAsState()
            OptIconTheme(dynamicColor = dynamicColor) { OptIconNavHost() }
        }
    }
}

private object Routes {
    const val LIST = "list"; const val DETAIL = "detail/{pkg}"; const val SETTINGS = "settings"
    fun detail(pkg: String) = "detail/${Uri.encode(pkg)}"
}

// Material shared-axis X transitions (M3 motion): short slide (¼ width) +
// slight scale-up on enter + fade, symmetric easing — replaces plain slide.
private val NAV_DURATION = MotionTokens.NORMAL
private val NAV_EASING = EaseOutCubic

private fun AnimatedContentTransitionScope<NavBackStackEntry>.enterPush(): EnterTransition =
    slideInHorizontally(tween(NAV_DURATION, easing = NAV_EASING)) { it / 4 } +
    scaleIn(tween(NAV_DURATION, easing = NAV_EASING), initialScale = 0.94f) +
    fadeIn(tween(NAV_DURATION, easing = NAV_EASING))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.exitPush(): ExitTransition =
    slideOutHorizontally(tween(NAV_DURATION, easing = NAV_EASING)) { -it / 4 } + fadeOut(tween(NAV_DURATION))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.enterPop(): EnterTransition =
    slideInHorizontally(tween(NAV_DURATION, easing = NAV_EASING)) { -it / 4 } +
    scaleIn(tween(NAV_DURATION, easing = NAV_EASING), initialScale = 0.94f) +
    fadeIn(tween(NAV_DURATION, easing = NAV_EASING))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.exitPop(): ExitTransition =
    slideOutHorizontally(tween(NAV_DURATION, easing = NAV_EASING)) { it / 4 } + fadeOut(tween(NAV_DURATION))

/** 列表页返回栈条目的 SavedStateHandle 里存「详情页保存结果」那句话的键（OI26-13）。 */
private const val DETAIL_SAVE_MESSAGE = "detail_save_message"

@Composable
fun OptIconNavHost() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()

    // Predictive back: navigation-compose 2.8+ NavHost handles the gesture
    // natively (cross-screen preview). Do NOT intercept with a custom
    // PredictiveBackHandler — that opts us out of the system preview.

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        NavHost(
            navController = navController, startDestination = Routes.LIST,
            enterTransition = { enterPush() }, exitTransition = { exitPush() },
            popEnterTransition = { enterPop() }, popExitTransition = { exitPop() }
        ) {
            composable(Routes.LIST) { entry ->
                AppListScreen(
                    onNavigateToDetail = { pkg -> navController.navigate(Routes.detail(pkg)) },
                    onNavigateToSettings = { navController.navigate(Routes.SETTINGS) },
                    // 详情页「保存并离开」带回的那句话（OI26-13，2027-01-01）放在列表页这个返回栈条目的
                    // SavedStateHandle 里：详情页自己的提示条随导航消失；放在这里，进程被回收后回来也还能显示一次
                    saveResult = entry.savedStateHandle.getStateFlow<String?>(DETAIL_SAVE_MESSAGE, null),
                    onSaveResultShown = { entry.savedStateHandle[DETAIL_SAVE_MESSAGE] = null }
                )
            }
            composable(route = Routes.DETAIL, arguments = listOf(navArgument("pkg") { type = NavType.StringType })) { entry ->
                val pkg = entry.arguments?.getString("pkg").orEmpty()
                AppDetailScreen(
                    packageName = pkg,
                    onNavigateBack = { navController.popBackStack() },
                    onSavedAndExit = { message ->
                        navController.previousBackStackEntry?.savedStateHandle?.set(DETAIL_SAVE_MESSAGE, message)
                        navController.popBackStack()
                    },
                    // 预览卡与图标库那一段的「去同步」：设置页压在详情页上面，返回时草稿与弹层打开态都还在
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(navController = navController)
            }
        }
    }
}
