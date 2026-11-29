package com.mistbell.tavern.android.data.repository

import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.local.entity.StructuredMemoryEntity
import com.mistbell.tavern.android.eval.memory.EvalContext
import com.mistbell.tavern.android.eval.memory.EvalRuntime
import com.mistbell.tavern.android.eval.memory.FakeTavernDb
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 「它记得」面板恢复：invalid / superseded 写回 active，并清掉 superseded_by。 */
class StructuredMemoryRestoreTest {
    private val fakeDb = FakeTavernDb()
    private lateinit var repository: StructuredMemoryRepository

    @Before
    fun setUp() {
        val vectors = EvalRuntime.installSession(fakeDb)
        repository =
            StructuredMemoryRepository(
                EvalContext(),
                resetGate = {},
                db = fakeDb.db(),
                vectorMemoryService = vectors,
            )
    }

    @After
    fun tearDown() {
        EvalRuntime.restore()
    }

    @Test
    fun `失效记忆恢复后重新有效且清掉取代指针`() =
        runBlocking {
            fakeDb.db().structuredMemoryDao().insert(
                StructuredMemoryEntity(
                    id = 7,
                    ownerId = OWNER,
                    characterId = CHARACTER,
                    sessionId = SESSION,
                    memoryType = "event",
                    title = null,
                    content = "旧名字",
                    structuredData = null,
                    importance = 8,
                    tags = null,
                    keywords = null,
                    createdAt = "t",
                    updatedAt = "t",
                    lastAccessedAt = null,
                    relatedMessageIds = null,
                    status = MemoryStatus.INVALID,
                    supersededBy = 99,
                ),
            )

            repository.restoreMemory(7, OWNER, SESSION)

            val restored = repository.getMemoryById(7)
            assertEquals(MemoryStatus.ACTIVE, restored?.status)
            assertEquals(0L, restored?.supersededBy)
        }

    private companion object {
        const val OWNER = "local-user"
        const val CHARACTER = "c1"
        const val SESSION = "s1"
    }
}
