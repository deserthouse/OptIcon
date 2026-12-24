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
