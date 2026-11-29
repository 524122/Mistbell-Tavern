package com.mistbell.tavern.android.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FactSourceTest {
    @Test
    fun `对话按轮标注，轮次从 1 起`() {
        val text =
            FactSource.labeledDialogue(
                listOf(
                    "User: 我叫墨轩\nAssistant: 记下了",
                    "User: 我改名叫林晚\nAssistant: 好",
                ),
            )
        assertEquals(
            "[轮 1]\nUser: 我叫墨轩\nAssistant: 记下了\n\n[轮 2]\nUser: 我改名叫林晚\nAssistant: 好",
            text,
        )
    }

    @Test
    fun `有效 sourceTurn 只取该轮消息 id`() {
        val turns =
            listOf(
                listOf("u1", "a1"),
                listOf("u2", "a2"),
                listOf("u3", "a3"),
            )
        assertEquals(listOf("u2", "a2"), FactSource.resolveMessageIds(2, turns))
    }

    @Test
    fun `缺轮次、越界、空轮都回落整批`() {
        val turns =
            listOf(
                listOf("u1", "a1"),
                listOf("u2", "a2"),
            )
        val whole = listOf("u1", "a1", "u2", "a2")
        assertEquals(whole, FactSource.resolveMessageIds(null, turns))
        assertEquals(whole, FactSource.resolveMessageIds(0, turns))
        assertEquals(whole, FactSource.resolveMessageIds(9, turns))
        assertEquals(listOf("u1"), FactSource.resolveMessageIds(2, listOf(listOf("u1"), emptyList())))
    }

    @Test
    fun `来源楼取 related 里第一条仍在会话中的消息`() {
        val ordered = listOf("greet", "u1", "a1", "u2", "a2")
        assertEquals("u2" to 4, FactSource.sourceFloor(listOf("u2", "a2"), ordered))
        assertEquals("a1" to 3, FactSource.sourceFloor(listOf("gone", "a1"), ordered))
        assertNull(FactSource.sourceFloor(listOf("gone"), ordered))
        assertNull(FactSource.sourceFloor(emptyList(), ordered))
    }

    @Test
    fun `楼层文案`() {
        assertEquals("来自第 1 楼", FactSource.floorLabel(1))
        assertEquals("来自第 12 楼", FactSource.floorLabel(12))
        assertNull(FactSource.floorLabel(null))
        assertNull(FactSource.floorLabel(0))
    }

    @Test
    fun `召回排除只拿精确来源楼，整批回落不动`() {
        val precise = listOf("u2", "a2")
        val wholeBatch = listOf("u1", "a1", "u2", "a2", "u3", "a3")
        assertEquals(setOf("u2", "a2"), FactSource.recallExcludeMessageIds(listOf(precise)))
        assertEquals(emptySet<String>(), FactSource.recallExcludeMessageIds(listOf(wholeBatch)))
        assertEquals(
            setOf("u1", "a1"),
            FactSource.recallExcludeMessageIds(listOf(listOf("u1", "a1"), wholeBatch)),
        )
    }

    @Test
    fun `sourceTurn 解析丢掉非正整数`() {
        assertEquals(3, FactSource.parseSourceTurn("3"))
        assertEquals(3, FactSource.parseSourceTurn(3))
        assertNull(FactSource.parseSourceTurn("0"))
        assertNull(FactSource.parseSourceTurn("-1"))
        assertNull(FactSource.parseSourceTurn("轮2"))
        assertNull(FactSource.parseSourceTurn(null as String?))
        assertNull(FactSource.parseSourceTurn(null as Int?))
    }
}
