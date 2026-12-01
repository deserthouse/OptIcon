package io.github.deserthouse.opticon.ui.screen

/**
 * 描述里的项目地址（源列表的行下链接、「⋮」菜单里的「Project page」）。
 *
 * 约定是「描述的最后一行是地址」：以 http:// 或 https:// 开头、中间没有空白。自定义源的描述只按这个约定取——
 * 地址写在句子中间时它就是一句说明，不另渲染成链接（与改动之前一致）。
 *
 * 内置源的介绍另加一条兜底（[findInline]）：资源文件里写真换行时，Android 会把它折成空格——内置通知图标源的
 * 介绍曾经就是这样，编译出来是一整行，按行取地址取不到，菜单里也就没有「Project page」（2026-12-01 设备套件 d24
 * 抓到）。所以最后一行不是地址时，再在正文里找最后一个 http(s) 地址（句末的标点不算地址的一部分）。
 *
 * @param findInline 最后一行不是地址时，要不要在正文里找地址（只给内置源用）。
 */
internal fun descriptionLink(description: String?, findInline: Boolean = false): String? {
    if (description.isNullOrBlank()) return null
    val lastLine = description.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: return null
    if (isWebUrl(lastLine)) return lastLine
    if (!findInline) return null
    return Regex("""https?://[^\s]+""").findAll(description).lastOrNull()?.value
        ?.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '，', '。', '；', '：', '！', '？', '）', '】')
        ?.takeIf { it.isNotEmpty() }
}

/** 一整行是不是一个网页地址：只认 http / https，中间不能有空白（「http-only mirror」这种说明文字不算）。 */
internal fun isWebUrl(line: String): Boolean =
    (line.startsWith("http://") || line.startsWith("https://")) && line.length > "https://".length && line.none { it.isWhitespace() }
