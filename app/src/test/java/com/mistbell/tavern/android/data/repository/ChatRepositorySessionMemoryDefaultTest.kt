package com.mistbell.tavern.android.data.repository

import com.mistbell.tavern.android.data.local.AppDatabase
import com.mistbell.tavern.android.data.local.entity.SettingsEntity
import com.mistbell.tavern.android.eval.memory.EvalContext
import com.mistbell.tavern.android.eval.memory.EvalRuntime
import com.mistbell.tavern.android.eval.memory.FakeTavernDb
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * P4 新会话默认开记忆：createSession 未指定时写入显式 true；全局回退写入显式 false；
 * 调用方显式值压过默认。存量 null 不在本路径（升级前的行原样保留）。
 */
class ChatRepositorySessionMemoryDefaultTest {
    private val fakeDb = FakeTavernDb()
    private lateinit var database: AppDatabase
    private lateinit var repository: ChatRepository

    @Before
    fun setUp() {
        runBlocking {
            EvalRuntime.installSession(fakeDb)
            database = fakeDb.db()
            repository = ChatRepository(EvalContext())
        }
    }

    @After
    fun tearDown() {
        EvalRuntime.restore()
    }

    @Test
    fun `新会话未指定时写入显式开启`() =
        runBlocking {
            val id = repository.createSession(OWNER, CHARACTER, title = "新对话")
            assertEquals(true, database.sessionDao().getById(id)?.enableLongTermMemory)
        }

    @Test
    fun `全局回退时新会话写入显式关闭`() =
        runBlocking {
            database.settingsDao().upsert(
                SettingsEntity(ChatSettingsResolver.KEY_SESSION_MEMORY_DEFAULT_ON, "0"),
            )
            val id = repository.createSession(OWNER, CHARACTER, title = "新对话")
            assertEquals(false, database.sessionDao().getById(id)?.enableLongTermMemory)
        }

    @Test
    fun `调用方显式关闭压过默认开启`() =
        runBlocking {
            val id =
                repository.createSession(
                    OWNER,
                    CHARACTER,
                    title = "新对话",
                    enableLongTermMemory = false,
                )
            assertEquals(false, database.sessionDao().getById(id)?.enableLongTermMemory)
        }

    @Test
    fun `调用方显式开启在回退开关下仍写入 true_运行时由总闸暂停`() =
        runBlocking {
            database.settingsDao().upsert(
                SettingsEntity(ChatSettingsResolver.KEY_SESSION_MEMORY_DEFAULT_ON, "0"),
            )
            val id =
                repository.createSession(
                    OWNER,
                    CHARACTER,
                    enableLongTermMemory = true,
                )
            val session = database.sessionDao().getById(id)
            assertEquals(true, session?.enableLongTermMemory)
            assertEquals(
                false,
                ChatSettingsResolver.longTermMemoryRuntimeEnabled(session, "0"),
            )
        }

    private companion object {
        const val OWNER = "local-user"
        const val CHARACTER = "c1"
    }
}
