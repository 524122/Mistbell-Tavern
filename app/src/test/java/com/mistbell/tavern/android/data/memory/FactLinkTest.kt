package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import com.mistbell.tavern.android.service.MemoryExtractionService.MemoryCandidate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FactLinkTest {
    @Test
    fun `格式不对就不动旧记忆`() {
        assertTrue(FactLink.parse("不是 json").isEmpty())
        assertTrue(FactLink.parse("""{"triplets":[]}""").isEmpty())
    }

    @Test
    fun `合法编号写上 replaces，锁住的和取值相同的跳过`() {
        val mango = memory(5, "user", "afraid_of", "芒果")
        val locked = memory(8, "user", "likes", "浓茶").copy(editLocked = true)
        val fresh =
            listOf(
                candidate("user", "other", "已脱敏"),
                candidate("user", "likes", "浓茶"),
            )
        val links =
            FactLink.parse(
                """{"links":[{"new":0,"replaces":5},{"new":1,"replaces":8},{"new":9,"replaces":5}]}""",
            )
        val applied = FactLink.apply(fresh, links, listOf(mango, locked))
        assertEquals(5L, applied[0].replacesId)
        assertEquals(null, applied[1].replacesId)
    }

    @Test
    fun `作废的记忆不在对照列表里`() {
        val gone = memory(3, "user", "located_at", "柳河小区").copy(status = MemoryStatus.SUPERSEDED)
        assertTrue(FactLink.shownFacts(listOf(gone)).isEmpty())
    }

    private fun candidate(
        subject: String,
        relation: String,
        value: String,
    ) = MemoryCandidate(
        subject = subject,
        relation = relation,
        objValue = value,
        content = value,
        memoryType = "fact",
        importance = 0.7,
        tags = emptyList(),
        keywords = emptyList(),
    )

    private fun memory(
        id: Long,
        subject: String,
        relation: String,
        value: String,
    ) = StructuredMemory(
        id = id,
        ownerId = "eval-user",
        characterId = "eval-char",
        sessionId = "s01",
        memoryType = "fact",
        title = value,
        content = value,
        structuredData =
            Json.encodeToString(
                mapOf("subject" to subject, "relation" to relation, "object" to value),
            ),
        importance = 7,
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-01T00:00:00Z",
        lastAccessedAt = null,
    )
}
