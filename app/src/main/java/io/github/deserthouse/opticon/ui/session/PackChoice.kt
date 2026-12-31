package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.ui.state.AppDetailState

/** A name is meaningful only inside the version of the pack the user saw. */
internal data class PackChoice(val pack: String, val drawable: String, val revision: Long) {
    fun canApply(preview: PackChoice?, rendered: Boolean) = rendered && preview == this

    /** Recheck after reading the external resources. Nothing may be published inside [read]. */
    inline fun <T> verified(currentRevision: () -> Long?, contains: () -> Boolean, read: () -> T): T? {
        if (pack.isBlank() || drawable.isBlank() || currentRevision() != revision || !contains()) return null
        val result = read()
        return result.takeIf { currentRevision() == revision }
    }
}

internal fun AppDetailState.packChoice(): PackChoice? {
    return PackChoice(
        selectedIconPack ?: return null,
        selectedPackIconDrawable ?: return null,
        selectedPackRevision ?: return null
    )
}

/** 保存前怎么核对图标包来源。 */
internal sealed interface PackSaveCheck {
    /** 旧版本留下的「只选了包、没选具体的图」：走自动匹配，没有可核对的对象。 */
    data object AutoMatch : PackSaveCheck

    /** 手选过具体的图，但它所属的那一版已经不在了（包被卸载、停用或更新过）。 */
    data object Rejected : PackSaveCheck

    /** 手选过具体的图：读图前后都要确认包还是用户当时看到的那一版。 */
    data class Verify(val choice: PackChoice) : PackSaveCheck
}

internal fun packSaveCheck(selectedDrawable: String?, choice: PackChoice?): PackSaveCheck = when {
    selectedDrawable.isNullOrBlank() -> PackSaveCheck.AutoMatch
    choice == null -> PackSaveCheck.Rejected
    else -> PackSaveCheck.Verify(choice)
}
