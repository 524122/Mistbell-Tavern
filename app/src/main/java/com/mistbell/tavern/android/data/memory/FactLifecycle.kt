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
 * 键是「谁 + 哪种关系」，值不进键。同一键上取值变了：单值关系作废未锁定的旧条；
 * [FactLifecycle.MULTI_VALUE_RELATIONS] 里的关系默认并存，只有新正文点名了某条旧取值时才作废那一条。
 * 没有三元组时只做近重复跳过，绝不把旧条判成更新。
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
     * 同一主体可以同时成立多条的关系（规范化后）。其余有键关系都是单值：
     * 新取值到来时作废未锁定的旧条。`other` 不生成键，走无键去重。
     *
     * 多值关系里如果新正文点名了某条旧取值，只作废那一条，旁边的不同取值留着。
     */
    val MULTI_VALUE_RELATIONS: Set<String> =
        setOf(
            "owns",
            "locatedat",
            "likes",
            "dislikes",
            "prefers",
            "has",
            "keeps",
            "plans",
            "witnessed",
            "collects",
            "tolduser",
            "hasitem",
            "promised",
            "confirmed",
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
        /** 抽取给出的 tags / aliases。正文没写旧取值时，靠这里点名才作废多值关系里的那一条。 */
        val linkNames: List<String> = emptyList(),
        /** 提示词「已有事实」里的编号。模型点名要替换的那一条。 */
        val replacesId: Long? = null,
    )

    data class Snapshot(
        val id: Long,
        val subject: String,
        val relation: String,
        val value: String,
        val content: String,
        val editLocked: Boolean,
        val storedFactKey: String = "",
        val tags: List<String> = emptyList(),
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
        val multi = normalize(candidate.relation) in MULTI_VALUE_RELATIONS
        val sameKeyTargets =
            when {
                blank || duplicate || restated || key.isEmpty() || sameKey.isEmpty() -> emptyList()
                multi -> sameKey.filter { linkedValueChange(candidate, it, sameKey) }
                else -> sameKey
            }
        val pointed =
            if (blank || duplicate || restated || candidate.replacesId == null) {
                emptyList()
            } else {
                active.filter { snapshot ->
                    snapshot.id == candidate.replacesId &&
                        !snapshot.editLocked &&
                        !valuesEquivalent(candidate.value, snapshot.value)
                }
            }
        val targets =
            if (blank || duplicate || restated) {
                sameKeyTargets
            } else {
                (sameKeyTargets + paraphraseTargets(candidate, active) + pointed).distinctBy { it.id }
            }
        val action =
            when {
                blank || duplicate || restated -> Action.SKIP_RESTATEMENT
                targets.isEmpty() -> Action.INSERT
                targets.any { it.editLocked } -> Action.INSERT_BESIDE_LOCK
                else -> Action.SUPERSEDE
            }
        val supersedeIds = if (action == Action.SUPERSEDE) targets.map { it.id } else emptyList()
        return Ruling(action, key, supersedeIds)
    }

    /**
     * 自动记忆的来源消息全部不在了 → 失效。来源未知、用户锁定、非自动抽取，都不猜。
     * 精确来源（一轮 1–2 条 id）删光就失效；整批回落要这批 id 全没才失效。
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
            tags = memory.tags,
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
/**
 * 多值关系里，新说法点名了哪条旧取值。
 * 旧取值里一段至少两字、并且没有出现在同键的其他取值里，又出现在新正文或 tags/aliases 里，就只作废这一条。
 */
private fun linkedValueChange(
    candidate: FactLifecycle.Candidate,
    snapshot: FactLifecycle.Snapshot,
    siblings: List<FactLifecycle.Snapshot>,
): Boolean {
    val oldValue = FactLifecycle.normalize(snapshot.value)
    val newContent =
        FactLifecycle.normalize(candidate.content + candidate.linkNames.joinToString(""))
    if (oldValue.length < FactLifecycle.MIN_CONTAINMENT_CHARS || newContent.isEmpty()) return false
    val others =
        siblings
            .filter { it.id != snapshot.id }
            .map { FactLifecycle.normalize(it.value) }
    for (length in oldValue.length downTo FactLifecycle.MIN_CONTAINMENT_CHARS) {
        for (start in 0..oldValue.length - length) {
            val piece = oldValue.substring(start, start + length)
            if (piece.none { it in '\u4e00'..'\u9fff' }) continue
            if (others.any { it.contains(piece) }) continue
            if (newContent.contains(piece)) return true
        }
    }
    return false
}

private const val SHORT_NAME_MIN = 2
private const val SHORT_NAME_MAX = 8

private val CHANGE_CUES =
    listOf(
        "已改为",
        "不再",
        "换成",
        "改成",
        "换了",
        "出手",
        "散架",
        "搬走",
        "挪去",
        "挪到",
        "搬去",
        "退了",
        "散了",
        "丢了",
        "掉进",
        "不修了",
        "分手",
    )

private val ANAPHOR =
    Regex("""[那这][块个辆只把件台条间座位张本根支副]([\u4e00-\u9fff]{1,2})""")

/**
 * 改口没沿用同一个 relation、也没写全旧取值时，仍作废对得上的那一条。
 * 只认两样：短称呼互相包含（旅社 ⊂ 长安旅社），或「那块表」这类指示词对上唯一一条以该字结尾的旧称呼。
 * 对上不止一条就不动，避免「巡逻表」误伤「机械表」。
 */
private fun paraphraseTargets(
    candidate: FactLifecycle.Candidate,
    active: List<FactLifecycle.Snapshot>,
): List<FactLifecycle.Snapshot> {
    val blob = FactLifecycle.normalize(candidate.content + candidate.linkNames.joinToString(""))
    if (CHANGE_CUES.none { blob.contains(FactLifecycle.normalize(it)) }) return emptyList()
    val subject = FactLifecycle.normalize(candidate.subject)
    if (subject.isEmpty()) return emptyList()
    val fresh = shortFactNames(candidate.value, candidate.linkNames)
    val pool =
        active.filter {
            !it.editLocked && FactLifecycle.normalize(it.subject) == subject &&
                !FactLifecycle.valuesEquivalent(candidate.value, it.value)
        }
    val contained = uniqueContainment(pool, fresh)
    val pointed = uniqueAnaphor(pool, candidate.content)
    return (contained + pointed).distinctBy { it.id }
}

private fun uniqueContainment(
    pool: List<FactLifecycle.Snapshot>,
    fresh: List<String>,
): List<FactLifecycle.Snapshot> {
    val groups = linkedMapOf<String, MutableList<FactLifecycle.Snapshot>>()
    for (old in pool) {
        val hit = containedName(shortFactNames(old.value, old.tags), fresh) ?: continue
        groups.getOrPut(hit) { mutableListOf() }.add(old)
    }
    return groups.values.filter { it.size == 1 }.map { it.first() }
}

private fun containedName(
    older: List<String>,
    fresh: List<String>,
): String? {
    for (left in older) {
        for (right in fresh) {
            if (left != right && (left.contains(right) || right.contains(left))) {
                return if (left.length <= right.length) left else right
            }
        }
    }
    return null
}

private fun uniqueAnaphor(
    pool: List<FactLifecycle.Snapshot>,
    content: String,
): List<FactLifecycle.Snapshot> {
    val groups = linkedMapOf<String, MutableList<FactLifecycle.Snapshot>>()
    for (old in pool) {
        val noun = anaphorNoun(content, shortFactNames(old.value, old.tags)) ?: continue
        groups.getOrPut(noun) { mutableListOf() }.add(old)
    }
    return groups.values.filter { it.size == 1 }.map { it.first() }
}

private fun anaphorNoun(
    content: String,
    names: List<String>,
): String? {
    for (match in ANAPHOR.findAll(content)) {
        val noun = match.groupValues[1]
        val shortened = if (noun.length == 2 && names.none { it.endsWith(noun) }) noun.take(1) else noun
        if (shortened.isNotEmpty() && names.any { it.endsWith(shortened) }) return shortened
    }
    return null
}

private fun shortFactNames(
    value: String,
    extras: Collection<String>,
): List<String> {
    val names = LinkedHashSet<String>()
    fun add(raw: String) {
        val normalized = FactLifecycle.normalize(raw)
        if (normalized.length in SHORT_NAME_MIN..SHORT_NAME_MAX) names.add(normalized)
    }
    add(value)
    extras.forEach(::add)
    return names.filter { it != "user" && it != "assistant" }
}

private val GENERIC_FACT_TAGS =
    setOf("健康", "生活", "日常", "对话", "其他", "事实", "事件", "笔记", "偏好", "关系")

private fun sameSubject(left: String, right: String): Boolean {
    val a = FactLifecycle.normalize(left)
    val b = FactLifecycle.normalize(right)
    return a.isNotEmpty() && a == b
}

/**
 * 较新的一条是否盖过较旧的说法。
 * 同一单值键、正文点名了旧取值，或两边打了同一个具体标签（例如都标了「过敏」），旧说法不再注入。
 */
internal fun newerReplacesStatement(
    newer: FactLifecycle.Snapshot,
    older: FactLifecycle.Snapshot,
    newerTags: Collection<String>,
    olderTags: Collection<String>,
): Boolean {
    if (!sameSubject(newer.subject, older.subject)) return false
    val oldValue = FactLifecycle.normalize(older.value)
    val newContent = FactLifecycle.normalize(newer.content)
    if (
        oldValue.length >= FactLifecycle.MIN_CONTAINMENT_CHARS &&
        newContent.contains(oldValue) &&
        !FactLifecycle.valuesEquivalent(newer.value, older.value)
    ) {
        return true
    }
    val keyNewer = FactLifecycle.factKey(newer.subject, newer.relation)
    val keyOlder = FactLifecycle.factKey(older.subject, older.relation)
    val multi = FactLifecycle.normalize(newer.relation) in FactLifecycle.MULTI_VALUE_RELATIONS
    if (keyNewer.isNotEmpty() && keyNewer == keyOlder && !multi) return true
    val subjectTag = FactLifecycle.normalize(newer.subject)
    val shared =
        newerTags.map { FactLifecycle.normalize(it) }.toSet() intersect
            olderTags.map { FactLifecycle.normalize(it) }.toSet()
    return shared.any { it.length >= 2 && it != subjectTag && it !in GENERIC_FACT_TAGS } &&
        !FactLifecycle.valuesEquivalent(newer.value, older.value)
}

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
