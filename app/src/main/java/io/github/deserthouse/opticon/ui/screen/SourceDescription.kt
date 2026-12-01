package io.github.deserthouse.opticon.ui.screen

/**
 * 描述里的项目地址（源列表的行下链接、「⋮」菜单里的「Project page」）。
 *
 * 约定是「描述的最后一行以 http 开头」。但资源文件里写真换行时，Android 会把它折成空格——内置通知图标源的介绍
 * 曾经就是这样，编译出来是一整行，按行取地址取不到，菜单里也就没有「Project page」（2026-12-01 设备套件 d24 抓到）。
 * 所以最后一行不是地址时，再在正文里找最后一个 http(s) 地址。
 */
internal fun descriptionLink(description: String?): String? {
    if (description.isNullOrBlank()) return null
    val lastLine = description.lineSequence().lastOrNull { it.isNotBlank() }?.trim()
    if (lastLine != null && lastLine.startsWith("http")) return lastLine
    return Regex("""https?://[^\s]+""").findAll(description).lastOrNull()?.value
}
