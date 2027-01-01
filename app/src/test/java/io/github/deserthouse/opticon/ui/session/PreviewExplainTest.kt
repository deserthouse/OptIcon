package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.BakeDetail
import io.github.deserthouse.opticon.engine.RedrawParams
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** OI26-03（2027-01-01）：预览没有图的原因分类；OI26-06：「来源身份」变了才算换来源。 */
class PreviewExplainTest {

    @Test
    fun `rule library never synced is a different answer from app missing from a synced library`() {
        assertEquals(
            MissingReason.RULES_NOT_SYNCED,
            missingReason(IconStrategy.FANKES, null, null, false, "fankes rules miss", rulesLoaded = false)
        )
        assertEquals(
            MissingReason.NOT_IN_RULES,
            missingReason(IconStrategy.FANKES, null, null, false, "fankes rules miss", rulesLoaded = true)
        )
    }

    @Test
    fun `adaptive extraction has its own reason and other asset misses depend on whether a choice was made`() {
        assertEquals(
            MissingReason.NOT_ADAPTIVE,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.ADAPTIVE_DECOMPOSE, null, false, BakeDetail.NOT_ADAPTIVE, true)
        )
        assertEquals(
            MissingReason.ASSET_UNREADABLE,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.ADAPTIVE_DECOMPOSE, null, false, "decompose tint failed", true)
        )
        assertEquals(
            MissingReason.SOURCE_NOT_READY,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.ICON_PACK, null, hasPackChoice = false, detail = "icon pack miss", rulesLoaded = true)
        )
        assertEquals(
            MissingReason.ASSET_UNREADABLE,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.ICON_PACK, null, hasPackChoice = true, detail = "icon pack miss", rulesLoaded = true)
        )
        assertEquals(
            MissingReason.ASSET_UNREADABLE,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.ICON_PACK, null, true, BakeDetail.DRAWABLE_NOT_FOUND, true)
        )
        assertEquals(
            MissingReason.ASSET_UNREADABLE,
            missingReason(IconStrategy.ASSET_IMPORT, AssetSubStrategy.PERFECT_ICONS, null, false, BakeDetail.PICP_NOT_FETCHED, true)
        )
    }

    @Test
    fun `algorithm inputs tell nothing-picked-yet apart from an input that went bad`() {
        fun algo(source: AlgoSource?, detail: String?) =
            missingReason(IconStrategy.ALGORITHM, null, source, false, detail, true)
        assertEquals(MissingReason.SOURCE_NOT_READY, algo(AlgoSource.LOCAL_FILE, BakeDetail.NO_FILE))
        assertEquals(MissingReason.SOURCE_NOT_READY, algo(AlgoSource.MATERIAL_LIB, BakeDetail.NO_MATERIAL_ICON))
        assertEquals(MissingReason.SOURCE_NOT_READY, algo(AlgoSource.EMOJI_TEXT, BakeDetail.NO_EMOJI_TEXT))
        assertEquals(MissingReason.ASSET_UNREADABLE, algo(AlgoSource.LOCAL_FILE, BakeDetail.FILE_DECODE_FAILED))
        assertEquals(MissingReason.ASSET_UNREADABLE, algo(AlgoSource.MATERIAL_LIB, BakeDetail.MATERIAL_ASSET_MISSING))
        assertEquals(MissingReason.ASSET_UNREADABLE, algo(AlgoSource.EMOJI_TEXT, BakeDetail.EMOJI_RENDER_FAILED))
        // 自身图标不需要选素材：没有图不能说成「还没选」
        assertEquals(MissingReason.ASSET_UNREADABLE, algo(AlgoSource.SELF, "cannot get app icon"))
    }

    @Test
    fun `every reason has its own sentence`() {
        val sentences = MissingReason.entries.map { missingReasonTextRes(it) }
        assertEquals(MissingReason.entries.size, sentences.toSet().size)
        assertEquals(R.string.preview_missing_hint, missingReasonTextRes(MissingReason.SOURCE_NOT_READY))
    }

    @Test
    fun `source identity follows the source, not the tuning`() {
        val base = AppDetailState(
            strategy = IconStrategy.ALGORITHM, algoSource = AlgoSource.MATERIAL_LIB,
            materialIconName = "Chat", redrawParams = RedrawParams()
        )
        // 只拖滑杆：身份不变，旧图可以留着
        assertEquals(
            base.sourceIdentity(),
            base.copy(redrawParams = base.redrawParams.copy(scale = base.redrawParams.scale + 0.1f)).sourceIdentity()
        )
        // 换 Material 图标、换策略、换图标包：身份变了
        assertNotEquals(base.sourceIdentity(), base.copy(materialIconName = "Star").sourceIdentity())
        assertNotEquals(base.sourceIdentity(), base.copy(strategy = IconStrategy.FANKES).sourceIdentity())
        assertNotEquals(base.sourceIdentity(), base.copy(selectedIconPack = "icon.pack").sourceIdentity())
        assertNotEquals(base.sourceIdentity(), base.copy(capturedOriginalInUse = true).sourceIdentity())
    }
}
