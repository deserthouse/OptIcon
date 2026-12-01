package io.github.deserthouse.opticon.hook

/**
 * 原始通知图标归档用的指纹：宽、高加一组抽样像素。
 *
 * 高频发通知的应用每次经过 createIcons 都会走到归档（ComplianceDetector.archiveOriginal）。
 * 原先每次都先把位图压成 PNG、再拿字节数和磁盘上的文件比——缓存命中（判定结果没变）时也照样压。
 * 现在按包记住上次归档的指纹：位图没变、文件还在，就不再压缩。
 */
object OriginalFingerprint {
    /** 每个方向取 12 个点（含两端），共 144 个采样点。 */
    const val GRID = 12

    /**
     * pixel(x, y) 返回该点的颜色；采样点总落在 [0, width - 1] × [0, height - 1] 之内。
     * 宽或高为 0 的位图返回的值只由另一维决定——调用方遇到这种位图直接跳过归档。
     */
    fun of(width: Int, height: Int, pixel: (Int, Int) -> Int): Long {
        var h = 1125899906842597L
        h = h * 31 + width
        h = h * 31 + height
        for (gy in 0 until GRID) {
            for (gx in 0 until GRID) {
                val x = if (width <= 1) 0 else gx * (width - 1) / (GRID - 1)
                val y = if (height <= 1) 0 else gy * (height - 1) / (GRID - 1)
                h = h * 1000003 + pixel(x, y)
            }
        }
        return h
    }

    /** 要不要重新写归档文件：指纹与上次归档的相同、文件还在，就不用写。 */
    fun shouldArchive(lastFingerprint: Long?, fingerprint: Long, fileExists: Boolean): Boolean =
        !(fileExists && lastFingerprint != null && lastFingerprint == fingerprint)
}
