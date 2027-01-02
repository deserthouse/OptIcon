package io.github.deserthouse.opticon.engine

/**
 * 按「包名 + 版本戳」记最近一次成功结果的进程内缓存（批 5，实测之后定的策略：Arcticons Black 的目录冷读要 1.5 秒上下，
 * 同一进程里再开选择器不该再读一遍）。版本戳 = 包的 lastUpdateTime（[IconPackEngine.currentRevision]）：包更新了自然失效，
 * 换包自然不命中。只缓存成功的结果——读失败每次都重试；读不到版本戳（包刚没了）不当命中。只留最近一条：目录有几 MB，
 * 用户在两个包之间来回换时各读一次，够了。
 */
internal class RevisionCache<T : Any> {
    private class Entry<T>(val pkg: String, val revision: Long, val value: T)

    @Volatile
    private var entry: Entry<T>? = null

    fun get(pkg: String, revision: Long?): T? {
        val e = entry ?: return null
        if (e.pkg != pkg || revision == null || e.revision != revision) return null
        return e.value
    }

    fun put(pkg: String, revision: Long?, value: T?) {
        if (value == null || revision == null) return
        entry = Entry(pkg, revision, value)
    }
}

/** 先问缓存，没有才调 [load]；结果（成功的）记进缓存。读目录与读选包小样都走这一处，接线由单测把门。 */
internal inline fun <T : Any> cached(cache: RevisionCache<T>, pkg: String, revision: Long?, load: () -> T?): T? =
    cache.get(pkg, revision) ?: load().also { cache.put(pkg, revision, it) }
