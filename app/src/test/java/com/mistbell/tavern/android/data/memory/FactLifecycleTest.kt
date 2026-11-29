package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactLifecycleTest {
    @Test
    fun `同一键同一取值是重述，不写入`() {
        val ruling =
            FactLifecycle.rule(
                candidate("user", "name", "墨轩", "user 名叫墨轩"),
                listOf(snapshot(1, "user", "name", "墨轩", "user 的名字是墨轩")),
            )
        assertEquals(FactLifecycle.Action.SKIP_RESTATEMENT, ruling.action)
        assertEquals("user|name", ruling.factKey)
        assertTrue(ruling.supersedeIds.isEmpty())
    }

    @Test
    fun `称呼变体墨轩与墨轩大人按重述处理，不把旧名字作废`() {
        val ruling =
            FactLifecycle.rule(
                candidate("user", "name", "墨轩大人", "别人称 user 为墨轩大人"),
                listOf(snapshot(1, "user", "name", "墨轩", "user 的名字是墨轩")),
            )
        assertEquals(FactLifecycle.Action.SKIP_RESTATEMENT, ruling.action)
    }

    @Test
    fun `名字从墨轩改为林晚，作废旧条`() {
        val ruling =
            FactLifecycle.rule(
                candidate("user", "name", "林晚", "user 改名为林晚"),
                listOf(snapshot(7, "user", "name", "墨轩", "user 的名字是墨轩")),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(7L), ruling.supersedeIds)
    }

    @Test
    fun `门派从玉臀宗改为青云门，作废旧条`() {
        val ruling =
            FactLifecycle.rule(
                candidate("凌月璃", "member_of", "青云门", "凌月璃加入了青云门"),
                listOf(snapshot(3, "凌月璃", "member_of", "玉臀宗", "凌月璃是玉臀宗长老")),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(3L), ruling.supersedeIds)
    }

    @Test
    fun `told_user 的不同内容并存，不作废`() {
        val ruling =
            FactLifecycle.rule(
                candidate("艾琳", "told_user", "明天动身", "艾琳告诉 user 明天动身"),
                listOf(snapshot(2, "艾琳", "told_user", "欠 user 一次人情", "艾琳说欠 user 一次人情")),
            )
        assertEquals(FactLifecycle.Action.INSERT, ruling.action)
        assertTrue(ruling.supersedeIds.isEmpty())
    }

    @Test
    fun `has_item 的剑和盾并存`() {
        val ruling =
            FactLifecycle.rule(
                candidate("user", "has_item", "盾", "user 得到一面盾"),
                listOf(snapshot(4, "user", "has_item", "剑", "user 带着一把剑")),
            )
        assertEquals(FactLifecycle.Action.INSERT, ruling.action)
    }

    @Test
    fun `两条承诺并存`() {
        val ruling =
            FactLifecycle.rule(
                candidate("艾琳", "promised", "护送出城", "艾琳承诺护送出城"),
                listOf(snapshot(5, "艾琳", "promised", "偿还人情", "艾琳承诺偿还人情")),
            )
        assertEquals(FactLifecycle.Action.INSERT, ruling.action)
    }

    @Test
    fun `用户锁定的名字不被新抽取作废，新条写在旁边`() {
        val ruling =
            FactLifecycle.rule(
                candidate("user", "name", "林晚", "对话里又说 user 叫林晚"),
                listOf(snapshot(9, "user", "name", "墨轩", "user 的名字是墨轩").copy(editLocked = true)),
            )
        assertEquals(FactLifecycle.Action.INSERT_BESIDE_LOCK, ruling.action)
        assertTrue(ruling.supersedeIds.isEmpty())
    }

    @Test
    fun `没有三元组时近重复跳过，不相似则新增，并且不作废`() {
        val existing = snapshot(1, "", "", "", "user 的名字是墨轩，住在客栈楼上")
        val restatement =
            FactLifecycle.rule(
                candidate("", "", "", "user的名字是墨轩，住在客栈楼上。"),
                listOf(existing),
            )
        assertEquals(FactLifecycle.Action.SKIP_RESTATEMENT, restatement.action)
        assertEquals("", restatement.factKey)

        val fresh =
            FactLifecycle.rule(
                candidate("", "other", "随便", "程野在山巅气象站值夜"),
                listOf(existing),
            )
        assertEquals(FactLifecycle.Action.INSERT, fresh.action)
        assertTrue(fresh.supersedeIds.isEmpty())
    }

    @Test
    fun `relation 为 other 不生成键`() {
        assertEquals("", FactLifecycle.factKey("user", "other"))
        assertEquals("user|name", FactLifecycle.factKey("User", "name"))
    }

    @Test
    fun `从 structured_data 还原三元组后再判定更新`() {
        val memory =
            com.mistbell.tavern.android.data.api.model.StructuredMemory(
                id = 11,
                ownerId = "o",
                characterId = "c",
                sessionId = "s",
                memoryType = "identity",
                title = "名字",
                content = "user 的名字是墨轩",
                structuredData =
                    """{"subject":"user","relation":"name","object":"墨轩"}""",
                createdAt = "t",
                updatedAt = "t",
                lastAccessedAt = null,
            )
        val ruling =
            FactLifecycle.rule(
                candidate("user", "name", "林晚", "user 改名为林晚"),
                listOf(FactLifecycle.snapshotOf(memory)),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(11L), ruling.supersedeIds)
    }

    @Test
    fun `来源消息还在、来源未知、或用户锁定时不判失效`() {
        assertFalse(
            FactLifecycle.losesValidity(
                SourceType.AUTO_EXTRACT,
                editLocked = false,
                relatedMessageIds = listOf("a", "b"),
                liveMessageIds = setOf("b"),
            ),
        )
        assertTrue(
            FactLifecycle.losesValidity(
                SourceType.AUTO_EXTRACT,
                editLocked = false,
                relatedMessageIds = listOf("a", "b"),
                liveMessageIds = setOf("c"),
            ),
        )
        assertFalse(
            FactLifecycle.losesValidity(
                SourceType.AUTO_EXTRACT,
                editLocked = false,
                relatedMessageIds = emptyList(),
                liveMessageIds = emptySet(),
            ),
        )
        assertFalse(
            FactLifecycle.losesValidity(
                SourceType.MANUAL,
                editLocked = false,
                relatedMessageIds = listOf("a"),
                liveMessageIds = emptySet(),
            ),
        )
        assertFalse(
            FactLifecycle.losesValidity(
                SourceType.AUTO_EXTRACT,
                editLocked = true,
                relatedMessageIds = listOf("a"),
                liveMessageIds = emptySet(),
            ),
        )
    }

    private fun candidate(
        subject: String,
        relation: String,
        value: String,
        content: String,
    ) = FactLifecycle.Candidate(subject, relation, value, content)

    private fun snapshot(
        id: Long,
        subject: String,
        relation: String,
        value: String,
        content: String,
    ) = FactLifecycle.Snapshot(id, subject, relation, value, content, editLocked = false)
}
