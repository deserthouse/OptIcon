package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.engine.publish.PublishCoordinator
import io.github.deserthouse.opticon.engine.publish.PublishCore

internal enum class SaveResult { SAVED, FAILED, RECOVERY_PENDING }

internal data class PreparedIcon(val op: PublishCore.PendingOp, val detail: String)

/** 保存被挡下时该说哪一句：图标包「分不开图案」排在通用守卫之前，其余是没有可用图标。 */
internal fun saveBlockRes(rejectedPackPreview: Boolean, rejected: Boolean): Int = when {
    rejectedPackPreview -> R.string.pack_glyph_unavailable
    rejected -> R.string.save_blocked_guard
    else -> R.string.save_blocked_no_icon
}

/**
 * 从读取旧配置到清账始终只取一次管线锁。由 IO 线程调用，锁内不切线程，
 * 关闭时同样先记意图，交付确认后才写配置，配置提交后才清理私有文件。
 */
internal suspend fun saveEditorConfig(
    next: AppIconConfig,
    core: PublishCore,
    load: (String) -> AppIconConfig,
    commit: (AppIconConfig) -> Boolean,
    prepareIcon: (AppIconConfig) -> PreparedIcon?,
    afterCommit: (AppIconConfig) -> Unit
): SaveResult {
    val label = if (next.enabled) "save-enabled" else "save-disabled"
    return PublishCoordinator.withPipeline(label) {
        val old = load(next.pkg)
        val icon = if (next.enabled) prepareIcon(old) ?: return@withPipeline SaveResult.FAILED else null
        val op = icon?.op ?: core.prepareRemoval(next.pkg, old.toJson(), next.toJson())
            ?: return@withPipeline SaveResult.FAILED
        if (!core.record(op)) {
            // 只有启用的 prepare 写入了新私有图，移除在 record 之前仅做备份。
            if (icon != null && !core.compensate(op)) return@withPipeline SaveResult.RECOVERY_PENDING
            return@withPipeline SaveResult.FAILED
        }
        val delivered = if (op.removal) core.publishRemoval(op) else core.publish(op)
        if (!delivered || !commit(next)) {
            // commit 即使返回 false 也可能已经更新了内存中的偏好。两边都复原才清账。
            if (!core.compensate(op) || !commit(old)) return@withPipeline SaveResult.RECOVERY_PENDING
            core.complete(op)
            return@withPipeline SaveResult.FAILED
        }
        core.complete(op, icon?.detail)
        afterCommit(old)
        SaveResult.SAVED
    }
}
