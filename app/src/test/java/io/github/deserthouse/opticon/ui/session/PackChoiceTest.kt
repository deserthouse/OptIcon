package io.github.deserthouse.opticon.ui.session

import androidx.lifecycle.SavedStateHandle
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.engine.IconPackEngine.IconPackInfo
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class PackChoiceTest {
    private val choice = PackChoice("pack.a", "hammer", 42L)

    @Test
    fun aLegacyPackOnlyConfigKeepsAutoMatchWhileAManualPickMustStillBeVerifiable() {
        assertEquals(PackSaveCheck.AutoMatch, packSaveCheck(null, null))
        assertEquals(PackSaveCheck.AutoMatch, packSaveCheck("  ", choice))
        assertEquals(PackSaveCheck.Rejected, packSaveCheck("hammer", null))
        val verify = packSaveCheck("hammer", choice)
        assertTrue(verify is PackSaveCheck.Verify)
        assertEquals(choice, (verify as PackSaveCheck.Verify).choice)
    }

    @Test fun applyNeedsTheCurrentSuccessfulPreviewEvenForTheSameDrawableName() {
        assertTrue(choice.canApply(choice, rendered = true))
        assertFalse(choice.canApply(null, true))
        assertFalse(choice.canApply(choice, false))
        assertFalse(choice.canApply(choice.copy(pack = "pack.b"), true))
        assertFalse(choice.canApply(choice.copy(drawable = "other"), true))
        assertFalse(choice.canApply(choice.copy(revision = 43), true))
    }

    @Test fun disabledMissingRenamedAndIncompleteSourcesCannotPrepareAnything() {
        var calls = 0
        fun check(c: PackChoice, current: Long?, member: Boolean) =
            c.verified({ current }, { member }) { calls++ }
        assertNull(check(choice, null, true))
        assertNull(check(choice, 43, true))
        assertNull(check(choice, 42, false))
        assertNull(check(choice.copy(pack = ""), 42, true))
        assertNull(check(choice.copy(drawable = " "), 42, true))
        assertEquals(0, calls)
    }

    @Test fun replacementWhileBakingIsRejectedBeforePublication() {
        var revision: Long? = 42
        fun prepare(change: Long?) = choice.verified({ revision }, { true }) {
            revision = change
            "bitmap"
        }
        assertEquals("bitmap", prepare(42))
        assertNull(prepare(43))
        revision = 42
        assertNull(prepare(null))
    }

    @Test fun revisionIsBoundToTheDraftEvenIfThePackUpdatesDuringProcessDeath() {
        val handle = SavedStateHandle()
        val state = MutableStateFlow(AppDetailState())
        fun load(revision: Long): EditorDrafts {
            val pack = IconPackInfo(choice.pack, "Pack A", null, revision)
            val base = AppDetailState(packageName = "target", iconPacksLoaded = true, iconPacks = listOf(pack))
            return EditorDrafts(state, EditorSessionCore(), handle).also { it.load(base, AppIconConfig("target")) }
        }
        load(42).edit {
            it.copy(methodEnabled = true, strategy = IconStrategy.ASSET_IMPORT,
                assetSubStrategy = AssetSubStrategy.ICON_PACK, selectedIconPack = choice.pack,
                selectedPackIconDrawable = choice.drawable, selectedPackRevision = choice.revision)
        }
        val restored = load(43)
        assertEquals(choice, state.value.packChoice())
        restored.discard()
        load(43)
        assertNull(state.value.packChoice())
    }
}
