package io.github.deserthouse.opticon

import io.github.deserthouse.opticon.engine.RevisionCache
import io.github.deserthouse.opticon.engine.cached
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RevisionCacheTest {
    private data class Val(val n: Int)

    @Test
    fun `hits only for the same package and the same revision, and keeps the latest entry`() {
        val c = RevisionCache<Val>()
        val v = Val(1)
        assertNull(c.get("com.a", 10L))          // 还没放进去
        c.put("com.a", 10L, v)
        assertSame(v, c.get("com.a", 10L))
        assertNull(c.get("com.b", 10L))          // 别的包
        assertNull(c.get("com.a", 11L))          // 包更新了（版本戳变了）
        assertNull(c.get("com.a", null))         // 读不到版本戳：不当命中
        val v2 = Val(2)
        c.put("com.a", 12L, v2)
        assertNull(c.get("com.a", 10L))          // 只留最近一条
        assertSame(v2, c.get("com.a", 12L))
    }

    @Test
    fun `a failed read and an unknown revision are never cached`() {
        val c = RevisionCache<Val>()
        c.put("com.a", 10L, null)
        assertNull(c.get("com.a", 10L))
        c.put("com.a", null, Val(1))
        assertNull(c.get("com.a", null))
        assertNull(c.get("com.a", 10L))
    }

    @Test
    fun `cached loads once per package and revision, and again after a failure or an update`() {
        val c = RevisionCache<Val>()
        var loads = 0
        fun load(): Val? { loads++; return if (loads == 2) null else Val(loads) }
        val first = cached(c, "com.a", 10L, ::load)
        assertSame(first, cached(c, "com.a", 10L, ::load))
        assertEquals(1, loads)
        assertNull(cached(c, "com.b", 10L, ::load))
        assertEquals(2, loads)
        cached(c, "com.b", 10L, ::load)          // 上一次失败了：不命中，再读
        assertEquals(3, loads)
        cached(c, "com.b", 10L, ::load)          // 这一次成功：命中
        assertEquals(3, loads)
        cached(c, "com.b", 11L, ::load)          // 版本戳变了：再读
        assertEquals(4, loads)
        cached(c, "com.b", null, ::load)         // 读不到版本戳：每次都读
        cached(c, "com.b", null, ::load)
        assertEquals(6, loads)
    }
}
