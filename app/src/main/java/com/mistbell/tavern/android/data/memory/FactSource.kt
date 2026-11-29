package com.mistbell.tavern.android.data.memory

/**
 * 单条事实的来源轮次（P4 第 1 步）。纯函数，不碰库。
 *
 * 抽取提示词给每轮标 `[轮 N]`，模型可回 `sourceTurn`。有效轮次写入该轮的
 * `related_message_ids`；缺字段、非法值、轮次对不上时回落为整批消息 id——
 * 不比现在「整批共用」差。
 *
 * 楼层号是会话消息按时间序的 1-based 下标（开场白是第 1 楼），给记忆项「来自第 N 楼」。
 */
internal object FactSource {
    /** 一轮抽取的消息 id 上限（用户楼 + 助手楼）。超过即视为整批回落，不拿来排除召回。 */
    const val PRECISE_SOURCE_MAX_IDS = 2

    fun turnHeading(indexFromOne: Int): String = "[轮 $indexFromOne]"

    fun labeledDialogue(turnBodies: List<String>): String =
        turnBodies.mapIndexed { index, body -> "${turnHeading(index + 1)}\n$body" }.joinToString("\n\n")

    fun parseSourceTurn(raw: String?): Int? = raw?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    fun parseSourceTurn(raw: Int?): Int? = raw?.takeIf { it > 0 }

    /**
     * [sourceTurn] 是 1-based 轮次。对得上且该轮有消息 id → 只用该轮；否则整批去重。
     */
    fun resolveMessageIds(
        sourceTurn: Int?,
        turnMessageIds: List<List<String>>,
    ): List<String> {
        val fromTurn =
            sourceTurn
                ?.let { turnMessageIds.getOrNull(it - 1) }
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                .orEmpty()
        if (fromTurn.isNotEmpty()) return fromTurn
        return turnMessageIds.flatten().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** 会话里第一条对得上的来源消息及其楼层（1-based）。都对不上则没有可跳转的楼。 */
    fun sourceFloor(
        relatedMessageIds: List<String>,
        orderedMessageIds: List<String>,
    ): Pair<String, Int>? {
        if (relatedMessageIds.isEmpty() || orderedMessageIds.isEmpty()) return null
        val floorById = HashMap<String, Int>(orderedMessageIds.size)
        orderedMessageIds.forEachIndexed { index, id -> floorById[id] = index + 1 }
        for (id in relatedMessageIds) {
            val floor = floorById[id] ?: continue
            return id to floor
        }
        return null
    }

    fun floorLabel(floor: Int?): String? = floor?.takeIf { it > 0 }?.let { "来自第 ${it} 楼" }

    /**
     * 被取代事实的来源楼，从往事回响里拿掉。
     *
     * 只认「一条轮次」那么短的 id 表（1 或 2 条：用户楼 ± 助手楼）。整批回落通常是
     * 6 个 id，排除会把同批里还有效的事实原文一起藏掉，所以不碰。
     */
    fun recallExcludeMessageIds(relatedIdLists: List<List<String>>): Set<String> =
        relatedIdLists
            .filter { it.size in 1..PRECISE_SOURCE_MAX_IDS }
            .flatten()
            .toSet()
}
