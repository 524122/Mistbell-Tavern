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
    fun `住址从柳河小区改为望江阁，作废旧条`() {
        val ruling =
            FactLifecycle.rule(
                candidate("小满", "lives_in", "望江阁", "十一我挪去江北的望江阁了，房租还便宜些。"),
                listOf(snapshot(4, "小满", "lives_in", "柳河小区", "我开春搬进柳河小区了，离夜市两站地。")),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(4L), ruling.supersedeIds)
    }

    @Test
    fun `同一人的两件物品并存，更新点名旧物时只作废那一件`() {
        val camera =
            FactLifecycle.rule(
                candidate("周航", "owns", "海鸥胶片机", "我抽屉里还有台海鸥胶片机。"),
                listOf(snapshot(6, "周航", "owns", "二手摩托", "我那辆二手摩托，风里雨里通勤全靠它。")),
            )
        assertEquals(FactLifecycle.Action.INSERT, camera.action)

        val scooter =
            FactLifecycle.rule(
                candidate("周航", "owns", "小电驴", "摩托上个月出手了，换了辆小电驴代步。"),
                listOf(
                    snapshot(6, "周航", "owns", "二手摩托", "我那辆二手摩托，风里雨里通勤全靠它。"),
                    snapshot(26, "周航", "owns", "海鸥胶片机", "我抽屉里还有台海鸥胶片机。"),
                ),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, scooter.action)
        assertEquals(listOf(6L), scooter.supersedeIds)
    }

    @Test
    fun `住址和摊位都是 located_at 时并存，点名旧地址才替换`() {
        val home = snapshot(4, "user", "located_at", "柳河小区", "user 开春搬进柳河小区，离夜市两站地。")
        val stall =
            FactLifecycle.rule(
                candidate("user", "located_at", "西门入口", "user 的摊位在西门入口那块。"),
                listOf(home),
            )
        assertEquals(FactLifecycle.Action.INSERT, stall.action)

        val moved =
            FactLifecycle.rule(
                candidate("user", "located_at", "望江阁", "user 的住处已改为望江阁，不再住柳河小区。"),
                listOf(home),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, moved.action)
        assertEquals(listOf(4L), moved.supersedeIds)
    }

    @Test
    fun `多值关系正文没写旧取值，标签点名才作废那一条`() {
        val home = snapshot(4, "user", "located_at", "柳河小区", "user 开春搬进柳河小区，离夜市两站地。")
        val stall = snapshot(5, "user", "located_at", "西门入口", "user 的摊位在西门入口那块。")
        val moved =
            FactLifecycle.rule(
                candidate(
                    "user",
                    "located_at",
                    "望江阁",
                    "user 十一挪去了江北的望江阁，房租还便宜些。",
                ).copy(linkNames = listOf("住址", "柳河小区", "望江阁")),
                listOf(home, stall),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, moved.action)
        assertEquals(listOf(4L), moved.supersedeIds)
    }

    @Test
    fun `那块表掉进海里，作废唯一的机械表`() {
        val watch =
            snapshot(6, "user", "has_item", "父亲留下的机械表", "user 戴的机械表是父亲留下的")
                .copy(tags = listOf("机械表", "父亲"))
        val ruling =
            FactLifecycle.rule(
                candidate(
                    "user",
                    "other",
                    "那块表上月检修时掉进海里，捞不回来了",
                    "user 的那块表上月检修时掉进海里，捞不回来了",
                ).copy(linkNames = listOf("手表", "掉进海里")),
                listOf(watch),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(6L), ruling.supersedeIds)
    }

    @Test
    fun `巡逻表改班不作废机械表，两块表都在时那块表也不猜`() {
        val watch = snapshot(6, "user", "has_item", "机械表", "user 戴着机械表")
        val rosterOnly =
            FactLifecycle.rule(
                candidate("user", "other", "后半夜双人", "user 说巡逻表改了，后半夜改成双人")
                    .copy(linkNames = listOf("巡逻表")),
                listOf(watch),
            )
        assertEquals(FactLifecycle.Action.INSERT, rosterOnly.action)

        val roster = snapshot(7, "user", "other", "巡逻表", "user 的巡逻表在后半夜")
        val ambiguous =
            FactLifecycle.rule(
                candidate("user", "other", "表掉了", "user 的那块表上月掉进海里了")
                    .copy(linkNames = listOf("手表")),
                listOf(watch, roster),
            )
        assertEquals(FactLifecycle.Action.INSERT, ambiguous.action)
    }

    @Test
    fun `改口里的短称呼旅社只作废长安旅社`() {
        val inn = snapshot(3, "user", "located_at", "长安旅社", "user 住在长安旅社")
        val stall = snapshot(4, "user", "located_at", "西门入口", "user 的摊位在西门入口")
        val moved =
            FactLifecycle.rule(
                candidate("user", "other", "广济客栈", "user 原先住的旅社已改为广济客栈")
                    .copy(linkNames = listOf("旅社", "广济客栈")),
                listOf(inn, stall),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, moved.action)
        assertEquals(listOf(3L), moved.supersedeIds)
    }

    @Test
    fun `replaces 点名编号时，即使关系改成 other 也只作废那一条`() {
        val watch = snapshot(6, "user", "has_item", "父亲留下的机械表", "user 戴的机械表是父亲留下的")
        val tea = snapshot(7, "user", "likes", "浓茶", "user 只喝浓茶")
        val ruling =
            FactLifecycle.rule(
                candidate(
                    "user",
                    "other",
                    "那块表掉进海里了",
                    "user 的表掉进海里，捞不回来了",
                ).copy(replacesId = 6),
                listOf(watch, tea),
            )
        assertEquals(FactLifecycle.Action.SUPERSEDE, ruling.action)
        assertEquals(listOf(6L), ruling.supersedeIds)
    }

    @Test
    fun `至今没换的铁签不作废`() {
        val skewer = snapshot(8, "assistant", "keeps", "老铁签", "assistant 用着老铁签")
        val ruling =
            FactLifecycle.rule(
                candidate("assistant", "other", "还在用", "assistant 一直用着那把签，至今没换"),
                listOf(skewer),
            )
        assertEquals(FactLifecycle.Action.INSERT, ruling.action)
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
    fun `同一标签的新说法盖过旧过敏，不同物品互不盖过`() {
        val allergy =
            snapshot(1, "user", "afraid_of", "芒果", "user 一沾芒果嘴唇就肿，查过了是芒果过敏")
        val recovered =
            snapshot(2, "user", "other", "脱敏了", "user 上月复查时大夫说脱敏了，小口尝没事")
        assertTrue(
            newerReplacesStatement(
                recovered,
                allergy,
                newerTags = listOf("过敏", "脱敏"),
                olderTags = listOf("过敏", "芒果"),
            ),
        )
        val cup = snapshot(3, "user", "owns", "铜杯", "user 有一只铜杯")
        val stove = snapshot(4, "user", "owns", "黑铁炉子", "user 有一口黑铁炉子")
        assertTrue(
            !newerReplacesStatement(
                stove,
                cup,
                newerTags = listOf("炉子"),
                olderTags = listOf("铜杯"),
            ),
        )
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
