package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import com.mistbell.tavern.android.service.MemoryExtractionJson
import com.mistbell.tavern.android.service.MemoryExtractionService.MemoryCandidate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 抽取之后的对照：新说法是否替换某一条已有事实。
 * 只接受 `{"links":[{"new":0,"replaces":5}]}`。格式不对就返回空，不改旧记忆。
 */
internal object FactLink {
    data class Link(
        val newIndex: Int,
        val replacesId: Long,
    )

    private const val SHOWN_LIMIT = 40

    /** 与抽取提示词「已有事实」同一窗口：仍有效的，编号最大的 40 条。 */
    fun shownFacts(memories: List<StructuredMemory>): List<StructuredMemory> =
        memories
            .filter { it.status == MemoryStatus.ACTIVE }
            .sortedBy { it.id }
            .takeLast(SHOWN_LIMIT)

    fun prompt(
        existing: List<StructuredMemory>,
        news: List<MemoryCandidate>,
    ): String {
        val facts =
            shownFacts(existing).joinToString("\n") { memory ->
                val snap = FactLifecycle.snapshotOf(memory)
                "#${memory.id} ${snap.subject} | ${snap.relation} | ${snap.value}"
            }
        val fresh =
            news.mapIndexed { index, candidate ->
                "$index. ${candidate.subject} | ${candidate.relation} | ${candidate.objValue} | ${candidate.content}"
            }.joinToString("\n")
        return """
            只判断新说法有没有替换已有事实。只输出 JSON，不要解释。
            {"links":[{"new":0,"replaces":5}]}
            new 是新说法序号，replaces 是已有事实编号。对不上的不要写。没有替换就输出 {"links":[]}。

            已有事实
            $facts

            新说法
            $fresh
            """.trimIndent()
    }

    /** 整段不像约定格式时返回空列表。 */
    fun parse(raw: String): List<Link> {
        if (raw.isBlank()) return emptyList()
        val root =
            runCatching { MemoryExtractionJson.cleanup(raw) }
                .getOrNull()
                ?.let { cleaned ->
                    runCatching { kotlinx.serialization.json.Json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
                }
                ?: return emptyList()
        val links = root["links"] as? JsonArray ?: return emptyList()
        return links.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val newIndex = intOf(obj, "new") ?: return@mapNotNull null
            val replacesId = longOf(obj, "replaces") ?: return@mapNotNull null
            if (replacesId <= 0) return@mapNotNull null
            Link(newIndex, replacesId)
        }
    }

    /**
     * 只接受：序号在范围内、编号在给出的已有事实里、没被用户锁住、新旧取值不同。
     * 同一条新说法或同一条旧事实只保留第一次。
     */
    fun apply(
        candidates: List<MemoryCandidate>,
        links: List<Link>,
        existing: List<StructuredMemory>,
    ): List<MemoryCandidate> {
        val allowed = shownFacts(existing).filter { !it.editLocked }.associateBy { it.id }
        val usedNew = mutableSetOf<Int>()
        val usedOld = mutableSetOf<Long>()
        val chosen = linkedMapOf<Int, Long>()
        for (link in links) {
            if (link.newIndex in usedNew || link.replacesId in usedOld) continue
            val candidate = candidates.getOrNull(link.newIndex) ?: continue
            val old = allowed[link.replacesId] ?: continue
            val oldValue = FactLifecycle.snapshotOf(old).value
            if (FactLifecycle.valuesEquivalent(candidate.objValue, oldValue)) continue
            usedNew += link.newIndex
            usedOld += link.replacesId
            chosen[link.newIndex] = link.replacesId
        }
        if (chosen.isEmpty()) return candidates
        return candidates.mapIndexed { index, candidate ->
            val replacesId = chosen[index] ?: return@mapIndexed candidate
            candidate.copy(replacesId = replacesId)
        }
    }

    private fun intOf(
        obj: JsonObject,
        key: String,
    ): Int? {
        val primitive = runCatching { obj[key]?.jsonPrimitive }.getOrNull() ?: return null
        return primitive.intOrNull ?: primitive.contentOrNull?.trim()?.toIntOrNull()
    }

    private fun longOf(
        obj: JsonObject,
        key: String,
    ): Long? {
        val primitive = runCatching { obj[key]?.jsonPrimitive }.getOrNull() ?: return null
        return primitive.contentOrNull?.trim()?.toLongOrNull()
            ?: primitive.intOrNull?.toLong()
    }
}
