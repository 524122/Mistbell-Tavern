package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.SourceType
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 事实生命周期的判定（P4 第 2 步）。纯函数，不碰库。
 *
 * 键是「谁 + 哪种关系」，值不进键。同一键上取值变了，且关系在 [FactLifecycle.MUTABLE_RELATIONS] 里，
 * 未锁定的有效旧条才转为 superseded。没有三元组时只做近重复跳过，绝不把旧条判成更新。
 *
 * 召回块（消息原文的向量 / 词法）不在这里。现有 `related_message_ids` 仍是整批消息，
 * 用来排除来源楼会误伤同批里的新事实。那一步等来源按轮拆开再做。
 */
internal object FactLifecycle {
    /** 与抽取去重原先的 Jaccard 门槛相同。只用于「没有三元组」的近重复。 */
    const val RESTATEMENT_SIMILARITY = 0.85

    /** 较短取值 / 较长取值达到这个比例，且互相包含，才把称呼变体当成同一取值。 */
    const val CONTAINMENT_RATIO = 0.5

    const val MIN_CONTAINMENT_CHARS = 2

    /** 无键去重里，互相包含算同一条的最短字数。沿用抽取侧旧门槛。 */
    const val MIN_CONTAINMENT_DUPLICATE_CHARS = 8

    /**
     * 单值、会变的关系。规范化之后的形式（去掉标点与下划线）。
     *
     * 不在表里的关系允许多条并存：`told_user`、`has_item`、`promised`、`confirmed`、`other`。
     * `other` 另外不生成键。
     */
    val MUTABLE_RELATIONS: Set<String> =
        setOf(
            "name",
            "likes",
            "dislikes",
            "prefers",
            "wants",
            "boundary",
            "afraidof",
            "locatedat",
            "memberof",
            "roleis",
            "titleis",
        )

    enum class Action {
        /** 不写入。同一键同一取值，或没有键但正文近重复。 */
        SKIP_RESTATEMENT,

        /** 写入，不改旧条。 */
        INSERT,

        /** 写入，并把 [Ruling.supersedeIds] 里的有效旧条标成 superseded。 */
        SUPERSEDE,

        /** 同一键上有用户锁定的旧条。写入新条，旧条保持有效。 */
        INSERT_BESIDE_LOCK,
    }

    data class Candidate(
        val subject: String,
        val relation: String,
        val value: String,
        val content: String,
    )

    data class Snapshot(
        val id: Long,
        val subject: String,
        val relation: String,
        val value: String,
        val content: String,
        val editLocked: Boolean,
        val storedFactKey: String = "",
    )

    data class Ruling(
        val action: Action,
        val factKey: String,
        val supersedeIds: List<Long> = emptyList(),
    )

    fun rule(
        candidate: Candidate,
        active: List<Snapshot>,
    ): Ruling {
        val key = factKey(candidate.subject, candidate.relation)
        val sameKey = if (key.isEmpty()) emptyList() else active.filter { effectiveKey(it) == key }
        val blank = key.isEmpty() && normalize(candidate.content).isEmpty()
        val duplicate = key.isEmpty() && active.any { noKeyDuplicate(candidate.content, it.content) }
        val restated = key.isNotEmpty() && sameKey.any { valuesEquivalent(candidate.value, it.value) }
        val mutable = normalize(candidate.relation) in MUTABLE_RELATIONS
        val action =
            when {
                blank || duplicate || restated -> Action.SKIP_RESTATEMENT
                key.isEmpty() || sameKey.isEmpty() || !mutable -> Action.INSERT
                sameKey.any { it.editLocked } -> Action.INSERT_BESIDE_LOCK
                else -> Action.SUPERSEDE
            }
        val supersedeIds = if (action == Action.SUPERSEDE) sameKey.map { it.id } else emptyList()
        return Ruling(action, key, supersedeIds)
    }

    /**
     * 自动记忆的来源消息全部不在了 → 失效。来源未知、用户锁定、非自动抽取，都不猜。
     * 调用方尚未接入删除路径：`related_message_ids` 仍是整批，接早了会在删掉一批里
     * 任意一条时什么都不做（要全部消失才失效），但面板还没有「失效」一栏。
     */
    fun losesValidity(
        sourceType: String,
        editLocked: Boolean,
        relatedMessageIds: List<String>,
        liveMessageIds: Set<String>,
    ): Boolean {
        val autoAndUnlocked =
            !editLocked &&
                sourceType == SourceType.AUTO_EXTRACT &&
                relatedMessageIds.isNotEmpty()
        return autoAndUnlocked && relatedMessageIds.none { it in liveMessageIds }
    }

    fun snapshotOf(memory: StructuredMemory): Snapshot {
        val triple = tripleFromStructuredData(memory.structuredData)
        return Snapshot(
            id = memory.id,
            subject = triple?.subject.orEmpty(),
            relation = triple?.relation.orEmpty(),
            value = triple?.value.orEmpty(),
            content = memory.content,
            editLocked = memory.editLocked,
            storedFactKey = memory.factKey,
        )
    }

    fun factKey(
        subject: String,
        relation: String,
    ): String {
        val normalizedSubject = normalize(subject)
        val normalizedRelation = normalize(relation)
        val usable =
            normalizedSubject.isNotEmpty() &&
                normalizedRelation.isNotEmpty() &&
                normalizedRelation != "other"
        return if (usable) "$normalizedSubject|$normalizedRelation" else ""
    }

    fun valuesEquivalent(
        left: String,
        right: String,
    ): Boolean {
        val a = normalize(left)
        val b = normalize(right)
        val short = if (a.length <= b.length) a else b
        val long = if (a.length <= b.length) b else a
        val alias =
            a.isNotEmpty() &&
                b.isNotEmpty() &&
                short.length >= MIN_CONTAINMENT_CHARS &&
                long.contains(short) &&
                short.length.toDouble() / long.length >= CONTAINMENT_RATIO
        return a == b || alias
    }

    /**
     * 没有三元组时的近重复：正文互相包含（较短一侧至少 8 字），或字块 Jaccard 超过 [RESTATEMENT_SIMILARITY]。
     * 这条路径不产生 [Action.SUPERSEDE]。
     */
    fun noKeyDuplicate(
        left: String,
        right: String,
    ): Boolean {
        val a = normalize(left)
        val b = normalize(right)
        val contained =
            a.isNotEmpty() &&
                b.isNotEmpty() &&
                a.length >= MIN_CONTAINMENT_DUPLICATE_CHARS &&
                (a.contains(b) || b.contains(a))
        val similar =
            a.isNotEmpty() &&
                b.isNotEmpty() &&
                contentSimilarity(left, right) > RESTATEMENT_SIMILARITY
        return contained || similar
    }

    /** 与抽取侧历史去重同一套字块 Jaccard。公开给判定使用，避免两套相似度。 */
    fun contentSimilarity(
        left: String,
        right: String,
    ): Double {
        val words1 = factTokenSet(normalize(left))
        val words2 = factTokenSet(normalize(right))
        val union = words1.union(words2).size
        return if (union == 0) 0.0 else words1.intersect(words2).size.toDouble() / union
    }

    fun normalize(text: String): String =
        text
            .lowercase()
            .replace(Regex("[\\s\\p{Punct}，。！？、；：“”‘’（）【】《》]+"), "")
            .trim()

    private fun effectiveKey(snapshot: Snapshot): String {
        val parsed = factKey(snapshot.subject, snapshot.relation)
        return if (parsed.isNotEmpty()) parsed else snapshot.storedFactKey
    }

    private data class FactTriple(
        val subject: String,
        val relation: String,
        val value: String,
    )

    private fun tripleFromStructuredData(json: String?): FactTriple? {
        if (json.isNullOrBlank()) return null
        return try {
            val obj = Json.parseToJsonElement(json).jsonObject
            val subject = obj["subject"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val relation = obj["relation"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val value = obj["object"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (subject.isBlank() && relation.isBlank()) null else FactTriple(subject, relation, value)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * 字块切分放在对象外。detekt 对 object 的函数数门槛是 11（到数即报），
 * 判定本身已经占满，相似度的私有切分不能再塞进去。
 */
private const val CJK_RUN_MAX_WHOLE = 3
private const val CJK_BIGRAM = 2
private const val CJK_TRIGRAM = 3
private const val ASCII_TOKEN_MIN = 3

private fun factTokenSet(normalized: String): Set<String> {
    val tokens = linkedSetOf<String>()
    Regex("""[\u4e00-\u9fff]+|[a-z0-9]+""").findAll(normalized).forEach { match ->
        addFactToken(tokens, match.value)
    }
    return tokens
}

private fun addFactToken(
    tokens: MutableSet<String>,
    value: String,
) {
    val cjk = value.any { it in '\u4e00'..'\u9fff' }
    when {
        cjk && value.length <= CJK_RUN_MAX_WHOLE -> tokens.add(value)
        cjk -> addCjkWindows(tokens, value)
        value.length >= ASCII_TOKEN_MIN -> tokens.add(value)
    }
}

private fun addCjkWindows(
    tokens: MutableSet<String>,
    value: String,
) {
    value.windowed(CJK_BIGRAM).forEach { tokens.add(it) }
    value.windowed(CJK_TRIGRAM).forEach { tokens.add(it) }
}
