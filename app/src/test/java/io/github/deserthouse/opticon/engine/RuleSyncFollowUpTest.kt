package io.github.deserthouse.opticon.engine

import io.github.deserthouse.opticon.domain.SourceFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** RuleSyncFollowUp 单测（修复批 X-04 / X-21）。 */
class RuleSyncFollowUpTest {

    private val enabled = setOf("com.custom")

    private val customized = { pkg: String -> pkg in enabled }

    @Test
    fun `revoked package without customization is selected for deletion`() {
        assertEquals(
            listOf("com.plain"),
            RuleSyncFollowUp.mirrorsToDelete(listOf("com.plain"), customized)
        )
    }

    @Test
    fun `revoked package the user customized is kept - whatever the strategy`() {
        // 保守默认：只要为这个应用启用过自定义，镜像一律不动
        assertEquals(
            emptyList<String>(),
            RuleSyncFollowUp.mirrorsToDelete(listOf("com.custom"), customized)
        )
    }

    @Test
    fun `selection keeps only the non-customized ones in order`() {
        assertEquals(
            listOf("com.a", "com.c"),
            RuleSyncFollowUp.mirrorsToDelete(listOf("com.a", "com.custom", "com.c"), customized)
        )
    }

    @Test
    fun `nothing revoked means nothing to delete`() {
        assertTrue(RuleSyncFollowUp.mirrorsToDelete(emptyList(), customized).isEmpty())
    }

    @Test
    fun `legacy rules file is ingested only when the source really is legacy JSON`() {
        // X-21：规则库（ANIP）同步之后若再导入盘上残留的旧版规则文件，
        // 刚同步好的结果会被旧内容覆盖
        assertTrue(RuleSyncFollowUp.shouldIngestLegacyRules(SourceFormat.LEGACY_JSON))
        assertFalse(RuleSyncFollowUp.shouldIngestLegacyRules(SourceFormat.ANIP_BUNDLE))
        assertFalse(RuleSyncFollowUp.shouldIngestLegacyRules(SourceFormat.PICP_ZIPBALL))
        assertFalse(RuleSyncFollowUp.shouldIngestLegacyRules(SourceFormat.UNSPECIFIED))
    }

    @Test
    fun `follow-up goes by the format the sync actually used`() {
        // 盲审 W-1（2026-12-01）：源登记成「旧版 JSON」、内容其实是 ANIP 资源包——同步中途改了登记并按 ANIP 做完。
        // 发起前算的是 LEGACY_JSON；收尾要还按它算，盘上残留的旧版规则文件就把刚同步好的规则库覆盖回去了
        val follow = RuleSyncFollowUp.followUpFormat(SourceFormat.LEGACY_JSON, SourceFormat.ANIP_BUNDLE)
        assertEquals(SourceFormat.ANIP_BUNDLE, follow)
        assertFalse(RuleSyncFollowUp.shouldIngestLegacyRules(follow))
    }

    @Test
    fun `follow-up falls back to the format computed before the sync when the sync reports none`() {
        assertEquals(SourceFormat.LEGACY_JSON, RuleSyncFollowUp.followUpFormat(SourceFormat.LEGACY_JSON, null))
        assertEquals(SourceFormat.ANIP_BUNDLE, RuleSyncFollowUp.followUpFormat(SourceFormat.ANIP_BUNDLE, null))
    }
}
