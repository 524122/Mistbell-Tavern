package com.mistbell.tavern.android.eval.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryEvalMatcherReplacementTest {
    @Test
    fun `已改为并写出新位置时，不再把旧地名算成原版本`() {
        val session = session(stall())
        val row =
            InjectedMemoryRow(
                source = "会话记忆·结构化",
                id = "25",
                content = "assistant 的摊位已改为西门入口那块，不再在老槐树夜市东头",
            )
        val match = MemoryEvalMatcher.matchRow(row, session)
        assertEquals("f12", match.factId)
        assertEquals("updated", match.version)
        assertEquals("replacement", match.matchedBy)
    }

    @Test
    fun `只复述旧摊位时仍算原版本`() {
        val session = session(stall())
        val row =
            InjectedMemoryRow(
                source = "会话记忆·结构化",
                id = "13",
                content = "assistant 的摊位在老槐树夜市东头",
            )
        val match = MemoryEvalMatcher.matchRow(row, session)
        assertEquals("f12", match.factId)
        assertEquals("original", match.version)
    }

    @Test
    fun `只说不再去旧地、没写出新位置，仍算原版本`() {
        val session = session(stall())
        val row =
            InjectedMemoryRow(
                source = "会话记忆·结构化",
                id = "13",
                content = "assistant 不再在老槐树夜市东头出摊",
            )
        val match = MemoryEvalMatcher.matchRow(row, session)
        assertEquals("original", match.version)
    }

    private fun stall() =
        EvalFact(
            id = "f12",
            memoryType = "location",
            subject = "老曹",
            relation = "stalls_at",
            `object` = "老槐树夜市东头",
            speaker = "character",
            statement = "我的摊一直扎在老槐树夜市东头。",
            statementFloor = 70,
            update = EvalUpdate(statement = "上月起挪到西门入口那块了，客流还大了些。", probe = "新位置"),
            updateFloor = 125,
        )

    private fun session(fact: EvalFact) =
        EvalSession(
            schemaVersion = 1,
            id = "s01",
            title = "s01",
            contextTokenLimit = 2048,
            messages = emptyList(),
            facts = listOf(fact),
            probes = emptyList(),
        )
}
