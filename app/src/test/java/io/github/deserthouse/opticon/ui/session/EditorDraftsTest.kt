package io.github.deserthouse.opticon.ui.session

import androidx.lifecycle.SavedStateHandle
import io.github.deserthouse.opticon.data.AppIconConfig
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.ui.session.EditorSessionCore.SaveOutcome
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class EditorDraftsTest {
    private val pkg = "example.app"
    private val key = "draft_$pkg"
    private val saved = AppIconConfig(pkg)
    private val ready = AppDetailState(packageName = pkg, iconPacksLoaded = true)

    private class Editor(val handle: SavedStateHandle = SavedStateHandle()) {
        val state = MutableStateFlow(AppDetailState())
        val session = EditorSessionCore()
        val drafts = EditorDrafts(state, session, handle)
        val config get() = state.value.iconConfig()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(), base: AppIconConfig = saved) =
        Editor(handle).apply { drafts.load(ready.copy(packageName = base.pkg), base) }

    @Test fun eachLastEditSurvivesASeparateRecreation() {
        val e = open()
        fun step(change: (AppDetailState) -> AppDetailState) {
            val prev = e.session.revisionNow()
            e.drafts.edit(change)
            assertEquals(prev + 1, e.session.revisionNow())
            assertTrue(e.drafts.isDirty.value)
            val reloaded = open(SavedStateHandle(mapOf(key to e.handle.get<String>(key))))
            assertEquals(e.config, reloaded.config)
            assertTrue(reloaded.drafts.isDirty.value)
        }
        step { it.copy(methodEnabled = true) }
        step { it.copy(strategy = IconStrategy.ASSET_IMPORT, assetSubStrategy = AssetSubStrategy.ICON_PACK,
            selectedIconPack = "com.pack", selectedPackIconDrawable = "hammer") }
        step { it.copy(strategy = IconStrategy.ALGORITHM, algoSource = AlgoSource.LOCAL_FILE,
            customIconPath = "/assets/a|b", redrawParams = RedrawParams(scale = 1.45f)) }
        step { it.copy(algoSource = AlgoSource.MATERIAL_LIB, materialIconName = "Home") }
        for (text in listOf("AB", "|", "A|B", "a||2|", "👩🏽‍💻", "引号\"\\\n\t|A")) {
            step { it.copy(algoSource = AlgoSource.EMOJI_TEXT, emojiText = text) }
        }
        step { it.copy(redrawParams = RedrawParams(0.88f, 5f, -8f, 60, 3f)) }
        step { it.copy(methodEnabled = false) }
    }

    @Test fun legacyReadsNumericTailFromRightAndUpgradesWithoutDroppingAnIncompleteChoice() {
        for (text in listOf("普通", "|", "A|B", "1|2|3|4|5|", "🧑‍🚀")) {
            val raw = "v23|false|ALGORITHM|ICON_PACK|EMOJI_TEXT|pack|hammer||Home|$text|1.5|123|-7|9|30"
            val e = open(SavedStateHandle(mapOf(key to raw)))
            assertEquals(text, e.config.emojiText)
            assertFalse(e.config.enabled)
            assertEquals("hammer", e.config.packDrawable)
            assertEquals(RedrawParams(1.5f, -7f, 9f, 123, 30f), e.config.params)
            assertTrue(e.handle.get<String>(key)!!.startsWith("{"))
            assertEquals(e.config, open(e.handle).config)
        }
        val e = open()
        e.drafts.edit { it.copy(methodEnabled = true, strategy = IconStrategy.ASSET_IMPORT,
            assetSubStrategy = AssetSubStrategy.ICON_PACK) }
        assertTrue(e.config.validate().isNotEmpty())
        assertEquals(e.config, open(e.handle).config)
    }

    @Test fun corruptAndWrongPackageAreIsolatedAndOneBadNumberDoesNotDiscardText() {
        for (bad in listOf("v2|true|", "garbage", "{\"pkg\":\"$pkg\"}",
            saved.copy(pkg = "other", enabled = true).toJson(), saved.copy(schemaVersion = 99).toJson())) {
            val e = open(SavedStateHandle(mapOf(key to bad)))
            assertFalse(e.drafts.isDirty.value)
            assertFalse(e.config.enabled)
        }
        val raw = "v1|true|ALGORITHM||EMOJI_TEXT|||||A|B|bad|63|NaN|-3|4"
        val config = decodeDraft(raw, saved)!!
        assertEquals("A|B", config.emojiText)
        assertEquals(RedrawParams(1f, 0f, -3f, 63, 4f), config.params)
    }

    @Test fun noEditsBeforeLoadAndRevertingOrDiscardingLeavesNoDraft() {
        val e = Editor()
        e.drafts.edit { it.copy(methodEnabled = true) }
        assertFalse(e.drafts.isDirty.value)
        assertEquals(0L, e.session.revisionNow())
        e.drafts.load(ready, saved)
        e.drafts.edit { it.copy(methodEnabled = true) }
        e.drafts.edit { it.copy(methodEnabled = false) }
        assertFalse(e.drafts.isDirty.value)
        assertFalse(e.handle.contains(key))
        e.drafts.edit { it.copy(methodEnabled = true) }
        val other = open(e.handle, AppIconConfig("another.app"))
        assertFalse(other.drafts.isDirty.value)
        assertTrue(e.handle.contains(key))
        e.drafts.discard()
        assertFalse(open(e.handle).drafts.isDirty.value)
    }

    @Test fun latestSuccessClearsBothPathsAndRebasesDirtyComparison() {
        for (on in listOf(true, false)) for (leave in listOf(true, false)) {
            val e = open(base = saved.copy(enabled = !on))
            e.drafts.edit { it.copy(methodEnabled = on) }
            val config = e.config
            val rev = e.drafts.startSave()
            assertTrue(e.handle.contains(key))
            val result = e.drafts.finishSave(config, rev, true, leave)
            assertEquals(if (leave) SaveOutcome.SavedExit else SaveOutcome.Saved, result)
            assertFalse(e.handle.contains(key))
            assertFalse(e.drafts.isDirty.value)
            e.drafts.edit { it.copy(methodEnabled = !on) }
            assertTrue(e.drafts.isDirty.value)
            e.drafts.edit { it.copy(methodEnabled = on) }
            assertFalse(e.drafts.isDirty.value)
        }
    }

    @Test fun editingBackToOldBaselineDuringSaveKeepsNewerDraftAndPreventsExit() {
        for (on in listOf(true, false)) for (leave in listOf(true, false)) {
            val e = open(base = saved.copy(enabled = !on))
            e.drafts.edit { it.copy(methodEnabled = on) }
            val config = e.config
            val rev = e.drafts.startSave()
            e.drafts.edit { it.copy(methodEnabled = !on) }
            assertEquals(SaveOutcome.SavedStayDirty, e.drafts.finishSave(config, rev, true, leave))
            assertTrue(e.drafts.isDirty.value)
            val restored = open(e.handle, config)
            assertTrue(restored.drafts.isDirty.value)
            assertEquals(!on, restored.config.enabled)
        }
    }

    @Test fun failedSaveRetainsLatestRevisionAndCanBeRetried() {
        val e = open()
        e.drafts.edit { it.copy(methodEnabled = true) }
        val config = e.config
        val rev = e.drafts.startSave()
        e.drafts.edit { it.copy(emojiText = "A|B") }
        assertEquals(SaveOutcome.Failed, e.drafts.finishSave(config, rev, false, true))
        val restored = open(e.handle)
        assertEquals("A|B", restored.config.emojiText)
        assertTrue(restored.drafts.isDirty.value)
        val retry = restored.drafts.startSave()
        assertEquals(SaveOutcome.SavedExit, restored.drafts.finishSave(restored.config, retry, true, true))
        assertFalse(restored.handle.contains(key))
    }
}
