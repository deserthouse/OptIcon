package io.github.deserthouse.opticon.hook

/**
 * 图标文件名 → 包名。共享目录与模块目录里的图标都叫「<包名>.opticon」或「<包名>.png」；
 * 同一批目录里还有开关、版本戳这类控制文件（master_switch.opticon / auto_lib_update.opticon /
 * rules_stamp.opticon），它们不是图标。判据取「去掉后缀之后像个包名」：至少两段，每段以字母开头、
 * 只含字母数字下划线。不是这两种后缀、或去掉后缀不像包名的，返回 null。
 *
 * 2026-11-30（批 W U20）：预加载原来只按后缀挑候选，把三个控制文件也算进去；模块目录下的 PNG
 * 又因为后缀解析写错（先去 .opticon，没去掉就当作已经得到包名）永远解析不出包名，永远预加载不到。
 */
object IconFileName {
    private val SEGMENT = Regex("[A-Za-z][A-Za-z0-9_]*")
    private val ICON_SUFFIXES = listOf(".opticon", ".png")

    fun isIconFile(fileName: String): Boolean = ICON_SUFFIXES.any { fileName.endsWith(it) }

    internal fun isAppPackage(name: String): Boolean =
        '.' in name && name.split('.').all { SEGMENT.matches(it) }

    /** 文件名 → 包名；不是图标文件，或去掉后缀不像包名时为 null。 */
    fun packageOf(fileName: String): String? {
        if (!isIconFile(fileName)) return null
        val base = ICON_SUFFIXES.first { fileName.endsWith(it) }.let { fileName.removeSuffix(it) }
        return base.takeIf(::isAppPackage)
    }
}
