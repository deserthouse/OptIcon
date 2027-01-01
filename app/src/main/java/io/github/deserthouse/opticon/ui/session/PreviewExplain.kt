package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.BakeDetail
import io.github.deserthouse.opticon.ui.state.AlgoSource
import io.github.deserthouse.opticon.ui.state.AppDetailState
import io.github.deserthouse.opticon.ui.state.AssetSubStrategy
import io.github.deserthouse.opticon.ui.state.IconStrategy

/** 预览没有图的原因（OI26-03，2027-01-01）。原先「规则库没同步」「库里没有这个应用」「还没选素材」
 *  共用一句「选择来源后在这里预览」——用户没法判断该去同步、该换来源，还是该去申请适配。
 *  public：[EditorSessionCore.PreviewState.Missing] 带着它，而预览卡是公开组件。 */
enum class MissingReason {
    /** 规则库一次都没同步过：去同步 */
    RULES_NOT_SYNCED,
    /** 规则库同步过了，里面没有这个应用 */
    NOT_IN_RULES,
    /** 这个来源还没选素材：没选图标包里的图、没上传图片、没输入文字 */
    SOURCE_NOT_READY,
    /** 选过的素材在本地读不出来了：图标包里的那张图没了、上传的文件丢了、解码失败、图标库素材缺失 */
    ASSET_UNREADABLE,
    /** 应用图标不支持分层拆解 */
    NOT_ADAPTIVE,
}

/** 素材读不出来的那几种烘焙结局。字面量以引擎的 [BakeDetail] 为准。 */
private val UNREADABLE_DETAILS = setOf(
    BakeDetail.FILE_DECODE_FAILED,
    BakeDetail.MATERIAL_ASSET_MISSING,
    BakeDetail.MATERIAL_ASSET_DECODE_FAILED,
    BakeDetail.EMOJI_RENDER_FAILED,
    BakeDetail.DRAWABLE_NOT_FOUND,
    BakeDetail.MISSING_FOREGROUND,
    BakeDetail.PICP_NOT_FETCHED,
)

/**
 * 按当前的选择和烘焙结局判断没有图的原因。只做分类，不读盘：
 * [rulesLoaded] 是「这个进程里已经载入过一份规则库」，由调用方从 IconLibEngine 取。
 * 拒绝生成（守卫拦下）不归这里——那是 [EditorSessionCore.PreviewState.Rejected]，不是无图。
 */
internal fun missingReason(
    strategy: IconStrategy,
    sub: AssetSubStrategy?,
    algoSource: AlgoSource?,
    hasPackChoice: Boolean,
    detail: String?,
    rulesLoaded: Boolean,
): MissingReason = when (strategy) {
    IconStrategy.FANKES -> if (rulesLoaded) MissingReason.NOT_IN_RULES else MissingReason.RULES_NOT_SYNCED
    IconStrategy.ASSET_IMPORT -> when (sub) {
        // 前景层取不到（应用图标不是自适应的）是说「不支持」；取到了却没烘出图（着色失败）是素材这一侧的问题，
        // 都不是「还没选」——选了分层拆解就是选了来源（2027-01-01 盲审）
        AssetSubStrategy.ADAPTIVE_DECOMPOSE ->
            if (detail == BakeDetail.NOT_ADAPTIVE) MissingReason.NOT_ADAPTIVE else MissingReason.ASSET_UNREADABLE
        AssetSubStrategy.PERFECT_ICONS -> MissingReason.ASSET_UNREADABLE
        // 选了包里的某一张还读不出来 = 素材失效；没选过 = 还没选
        AssetSubStrategy.ICON_PACK ->
            if (hasPackChoice) MissingReason.ASSET_UNREADABLE else MissingReason.SOURCE_NOT_READY
        null -> MissingReason.SOURCE_NOT_READY
    }
    IconStrategy.ALGORITHM -> {
        val nothingPicked = when (algoSource) {
            AlgoSource.LOCAL_FILE -> detail == BakeDetail.NO_FILE
            AlgoSource.MATERIAL_LIB -> detail == BakeDetail.NO_MATERIAL_ICON
            AlgoSource.EMOJI_TEXT -> detail == BakeDetail.NO_EMOJI_TEXT
            // 自身图标不需要选素材：没有图不是「还没选」
            AlgoSource.SELF, null -> false
        }
        if (nothingPicked) MissingReason.SOURCE_NOT_READY else MissingReason.ASSET_UNREADABLE
    }
}

/** 每一种原因对应的那句话。[MissingReason.NOT_IN_RULES] 的句子带应用名，调用方自己填。 */
internal fun missingReasonTextRes(reason: MissingReason): Int = when (reason) {
    MissingReason.RULES_NOT_SYNCED -> R.string.preview_missing_rules_not_synced
    MissingReason.NOT_IN_RULES -> R.string.preview_missing_not_in_rules
    MissingReason.SOURCE_NOT_READY -> R.string.preview_missing_hint
    MissingReason.ASSET_UNREADABLE -> R.string.preview_missing_asset_unreadable
    MissingReason.NOT_ADAPTIVE -> R.string.preview_missing_not_adaptive
}

/** 「来源身份」：这些字段里任何一个变了，屏幕上已有的那张图就不再对应当前的选择（OI26-06）。
 *  滑杆等参数不在其中——参数变化时旧图留着、标成「上次预览」即可。 */
internal fun AppDetailState.sourceIdentity(): List<Any?> = listOf(
    strategy.name, assetSubStrategy.name, algoSource.name,
    selectedIconPack, selectedPackIconDrawable, customIconPath, materialIconName, emojiText, capturedOriginalInUse
)
