package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionMemoryPanelTest {
    @Test
    fun `四栏按本轮_其余有效_失效_有楼可跳拆开`() {
        val used = memory(1, MemoryStatus.ACTIVE, "本轮")
        val other = memory(2, MemoryStatus.ACTIVE, "别的有效")
        val superseded = memory(3, MemoryStatus.SUPERSEDED, "旧名")
        val invalid = memory(4, MemoryStatus.INVALID, "来源没了")
        val sections =
            SessionMemoryPanel.partition(
                allInSession = listOf(used, other, superseded, invalid),
                usedThisTurn = listOf(used),
                sourceFloorMemoryIds = setOf(1L, 3L),
            )

        assertEquals(listOf(1L), sections.usedThisTurn.map { it.id })
        assertEquals(listOf(2L), sections.otherActive.map { it.id })
        assertEquals(listOf(3L, 4L), sections.inactive.map { it.id })
        assertEquals(listOf(1L, 3L), sections.sourceJumpIds)
    }

    @Test
    fun `本轮条目不重复出现在全部有效里`() {
        val used = memory(1, MemoryStatus.ACTIVE, "本轮也是有效")
        val sections =
            SessionMemoryPanel.partition(
                allInSession = listOf(used),
                usedThisTurn = listOf(used),
                sourceFloorMemoryIds = emptySet(),
            )
        assertEquals(emptyList<StructuredMemory>(), sections.otherActive)
        assertEquals(emptyList<Long>(), sections.sourceJumpIds)
    }

    @Test
    fun `状态文案`() {
        assertEquals("有效", SessionMemoryPanel.statusLabel(MemoryStatus.ACTIVE))
        assertEquals("已被取代", SessionMemoryPanel.statusLabel(MemoryStatus.SUPERSEDED))
        assertEquals("已失效", SessionMemoryPanel.statusLabel(MemoryStatus.INVALID))
    }

    private fun memory(
        id: Long,
        status: String,
        content: String,
    ) = StructuredMemory(
        id = id,
        ownerId = "u",
        characterId = "c",
        sessionId = "s",
        memoryType = "event",
        title = null,
        content = content,
        structuredData = null,
        importance = 5,
        createdAt = "t",
        updatedAt = "t",
        lastAccessedAt = null,
        status = status,
    )
}
