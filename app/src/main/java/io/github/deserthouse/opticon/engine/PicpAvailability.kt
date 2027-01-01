package io.github.deserthouse.opticon.engine

/** 图标库对这个应用处于哪种状态（OI26-07，2027-01-01）。按顺序判：库里有没有东西 → 这个包在不在库里 →
 *  文件读不读得出来。原先三种情况都写成「需下载」，新用户以为社区没适配、直接被带去提申请。 */
internal enum class PicpAvailability {
    /** 这台设备还没同步过图标库 */
    LIBRARY_NOT_SYNCED,
    /** 同步过了，库里没有这个应用——这时去提申请才有意义 */
    NOT_IN_LIBRARY,
    /** 索引里有，本地的图标文件缺失或解码失败 */
    UNREADABLE,
    /** 可以用 */
    READY,
}

/**
 * [indexedCount] 图标库里收录的包数；[inIndex] 这个包在不在索引里；[decodable] 读过一次的结果——
 * null 表示还没试过读文件（索引里有就先按可用显示，读了失败再改成读不出来）。
 */
internal fun picpAvailability(indexedCount: Int, inIndex: Boolean, decodable: Boolean?): PicpAvailability = when {
    indexedCount <= 0 -> PicpAvailability.LIBRARY_NOT_SYNCED
    !inIndex -> PicpAvailability.NOT_IN_LIBRARY
    decodable == false -> PicpAvailability.UNREADABLE
    else -> PicpAvailability.READY
}
