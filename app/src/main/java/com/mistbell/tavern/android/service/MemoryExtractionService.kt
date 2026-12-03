package com.mistbell.tavern.android.service

import android.content.Context
import android.util.Log
import com.mistbell.tavern.android.TavernApplication
import com.mistbell.tavern.android.data.api.ChatMessage
import com.mistbell.tavern.android.data.api.LlmClient
import com.mistbell.tavern.android.data.api.LlmConfig
import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import com.mistbell.tavern.android.data.api.withCallOverrides
import com.mistbell.tavern.android.data.memory.FactLifecycle
import com.mistbell.tavern.android.data.memory.FactLink
import com.mistbell.tavern.android.data.memory.FactSource
import com.mistbell.tavern.android.data.repository.SessionMutationLocks
import com.mistbell.tavern.android.data.repository.StructuredMemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.math.min

class MemoryExtractionService(
    private val context: Context,
    private val structuredMemoryRepository: StructuredMemoryRepository,
) {
    private val db = TavernApplication.instance.container.database

    companion object {
        private const val TAG = "MemoryExtraction"
        private const val MIN_DIALOGUE_LENGTH = 30
        private const val MIN_MEMORY_CONTENT_LENGTH = 10
        private const val MIN_IMPORTANCE_SCORE = 0.5 // 降低阈值，让更多内容有机会被保存

        /** 空正文重试时追加：部分模型会把输出预算全花在思考过程上，导致 JSON 正文为空 */
        private const val NO_REASONING_SUFFIX =
            "\n\n注意：直接输出上述 JSON，不要输出任何思考、分析或解释过程。"

        private const val KNOWN_FACT_LIMIT = 40
        private const val KNOWN_FACT_VALUE_CHARS = 40

        /** 提示词末尾的「已有事实」。编号是记忆 id，模型用 replaces 点名。只列仍有效的，最多 40 条，取编号最大的。 */
        internal fun knownFactsBlock(memories: List<StructuredMemory>): String {
            val lines =
                memories
                    .filter { it.status == MemoryStatus.ACTIVE }
                    .sortedBy { it.id }
                    .takeLast(KNOWN_FACT_LIMIT)
                    .mapNotNull { knownFactLine(it) }
            if (lines.isEmpty()) return ""
            return buildString {
                appendLine("## 已有事实")
                appendLine(
                    "若新事实替换下面某一条，在该 triplet 加 \"replaces\": 编号。relation 沿用那一条，object 只写新取值。没有替换就不要写 replaces。",
                )
                append(lines.joinToString("\n"))
            }
        }

        private fun knownFactLine(memory: StructuredMemory): String? {
            val data = memory.structuredData ?: return null
            val obj = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
            val subject = obj["subject"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val relation = obj["relation"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val value = obj["object"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (subject.isEmpty() && value.isEmpty()) return null
            return "#${memory.id} ${oneLine(subject)} | ${oneLine(relation)} | ${oneLine(value).take(KNOWN_FACT_VALUE_CHARS)}"
        }

        private fun oneLine(text: String): String = text.replace("|", " ").replace("\n", " ").trim()
    }

    /** 一轮待抽取对话：群聊"让TA继续"等场景没有用户消息，userMessage 为空串 */
    data class DialogueTurn(
        val userMessage: String,
        val assistantMessage: String,
        val messageIds: List<String>,
    )

    /** 阶段 2 的落库结果：实际保存条数 + 出锁后要执行的向量收尾（慢 embedding 不占用会话锁） */
    data class SaveResult(
        val savedCount: Int,
        val vectorFollowUps: List<StructuredMemoryRepository.VectorFollowUp>,
    )

    private data class ExtractionWrite(
        val ownerId: String,
        val characterId: String,
        val sessionId: String,
        val turns: List<DialogueTurn>,
    )

    // 多轮合并抽取：ChatRepository 攒满若干轮后一次性传入，摊薄每轮一次 LLM 调用的固定开销。
    //
    // 两阶段拆分的默认组合（抽取慢、保存快）：
    // 1) [extractValidatedCandidates]：LLM 抽取 + 纯函数质量增强，不碰库；
    // 2) 保存：自行取会话锁，锁内去重 + Room 落库（无嵌套死锁），向量收尾在锁外执行。
    // ChatRepository.launchMemoryExtraction 持有调用方锁时改用 [saveCandidatesLocked]。
    suspend fun extractAndSaveMemories(
        turns: List<DialogueTurn>,
        ownerId: String,
        characterId: String,
        sessionId: String,
        config: LlmConfig?,
    ): Int {
        val candidates = extractValidatedCandidates(turns, ownerId, config)
        if (candidates.isEmpty()) return 0
        val result =
            SessionMutationLocks.withSessionLock(sessionId) {
                saveCandidatesLocked(
                    candidates = candidates,
                    ownerId = ownerId,
                    characterId = characterId,
                    sessionId = sessionId,
                    turns = turns,
                )
            }
        structuredMemoryRepository.runVectorFollowUps(result.vectorFollowUps)
        return result.savedCount
    }

    /**
     * 阶段 1（慢，锁外）：LLM 抽取 + 质量校验/增强。**不碰库**——会话可能正被删除，
     * 一切有状态的检查都留给阶段 2（调用方在会话锁内做存在性复查）。
     *
     * [ownerId] 现阶段不参与计算（去重已移至保存阶段按会话查库），参数刻意保留以免
     * 调用方/测试签名变动。
     *
     * @return 通过质量校验的候选（未做去重；去重依赖库内现状，属阶段 2）
     */
    suspend fun extractValidatedCandidates(
        turns: List<DialogueTurn>,
        ownerId: String,
        config: LlmConfig?,
        sessionId: String? = null,
    ): List<MemoryCandidate> =
        withContext(Dispatchers.IO) {
            val dialogueText = buildDialogueText(turns)

            Log.d(TAG, "Extraction start: turns=${turns.size}")
            if (!shouldExtractMemory(dialogueText)) {
                Log.d(TAG, "Skipped by quick quality check")
                return@withContext emptyList()
            }

            if (config == null) {
                Log.w(TAG, "No LLM config available, skipping LLM extraction")
                return@withContext emptyList()
            }

            try {
                val knownFacts =
                    if (sessionId.isNullOrBlank()) {
                        ""
                    } else {
                        knownFactsForSession(ownerId, sessionId)
                    }
                val candidates = extractMemoryCandidatesWithLLM(dialogueText, config, knownFacts)
                if (candidates.isEmpty()) {
                    Log.d(TAG, "No memory candidates returned")
                    return@withContext emptyList()
                }
                linkAgainstKnownFacts(candidates, ownerId, sessionId, config)
            } catch (e: Exception) {
                Log.e(TAG, "Memory extraction failed: ${e.message}", e)
                // 让持久化抽取队列感知失败并保留 inflight 批次；若在这里吞掉异常，
                // ChatRepository 会误以为批次已处理，随后 ack，网络失败的记忆将永久丢失。
                throw e
            }
        }

    /**
     * 阶段 2（快，**调用方必须已持有该 sessionId 的会话锁**——如 ChatRepository
     * launchMemoryExtraction 的保存临界区）：会话内去重 + 逐条 Room 落库。
     *
     * 去重只查**当前会话**的既有记忆——跨会话查重正是"会话 A 的对话被会话 B 的抽取批次
     * 判重丢掉的根因。保存失败累计即抛异常（由调用方 nack 重试）。
     *
     * 向量层零触碰：重要性达标的记忆以 [StructuredMemoryRepository.VectorFollowUp] 返回，
     * 由调用方**出锁后**交给 StructuredMemoryRepository.runVectorFollowUps（慢 embedding
     * 不占会话锁，且写前复查源记忆/会话仍在）。
     *
     * @return 保存结果（条数 + 锁外向量收尾待办）
     */
    suspend fun saveCandidatesLocked(
        candidates: List<MemoryCandidate>,
        ownerId: String,
        characterId: String,
        sessionId: String,
        turns: List<DialogueTurn>,
    ): SaveResult {
        val live =
            structuredMemoryRepository.getMemoriesByOwnerAndSession(ownerId, sessionId).toMutableList()

        var savedCount = 0
        var saveFailures = 0
        val followUps = mutableListOf<StructuredMemoryRepository.VectorFollowUp>()
        val write = ExtractionWrite(ownerId, characterId, sessionId, turns)

        for (candidate in candidates) {
            try {
                val action = writeCandidate(candidate, write, live, followUps)
                if (action == null) continue
                savedCount++
                Log.d(TAG, "Saved memory candidate #$savedCount ($action)")
            } catch (e: Exception) {
                saveFailures++
                Log.e(TAG, "Failed to save memory: ${e.message}", e)
            }
        }

        if (saveFailures > 0) {
            check(saveFailures == 0) { "$saveFailures memory candidates failed to save" }
        }

        Log.d(TAG, "Memory save complete: ${candidates.size} candidates, $savedCount saved")
        return SaveResult(savedCount = savedCount, vectorFollowUps = followUps)
    }

    private suspend fun writeCandidate(
        candidate: MemoryCandidate,
        write: ExtractionWrite,
        live: MutableList<StructuredMemory>,
        followUps: MutableList<StructuredMemoryRepository.VectorFollowUp>,
    ): FactLifecycle.Action? {
        val ruling = rulingFor(candidate, live)
        if (ruling.action == FactLifecycle.Action.SKIP_RESTATEMENT) return null
        val memory =
            convertToMemoryDomain(
                candidate = candidate,
                ownerId = write.ownerId,
                characterId = write.characterId,
                sourceSessionId = write.sessionId,
                turns = write.turns,
            ).copy(factKey = ruling.factKey)
        val (memoryId, createFollowUps) =
            structuredMemoryRepository.saveExtractedLocked(memory, ruling.supersedeIds)
        followUps.addAll(createFollowUps)
        retireInBatch(live, ruling.supersedeIds, memoryId)
        live.add(memory.copy(id = memoryId, status = MemoryStatus.ACTIVE))
        return ruling.action
    }

    private fun rulingFor(
        candidate: MemoryCandidate,
        existing: List<StructuredMemory>,
    ): FactLifecycle.Ruling =
        FactLifecycle.rule(
            candidate =
                FactLifecycle.Candidate(
                    subject = candidate.subject,
                    relation = candidate.relation,
                    value = candidate.objValue,
                    content = candidate.content,
                    linkNames = candidate.tags + candidate.aliases,
                    replacesId = candidate.replacesId,
                ),
            active =
                existing
                    .filter { it.status == MemoryStatus.ACTIVE }
                    .map { FactLifecycle.snapshotOf(it) },
        )

    private fun retireInBatch(
        existing: MutableList<StructuredMemory>,
        supersededIds: List<Long>,
        memoryId: Long,
    ) {
        val superseded = supersededIds.toSet()
        for (index in existing.indices) {
            if (existing[index].id !in superseded) continue
            existing[index] =
                existing[index].copy(
                    status = MemoryStatus.SUPERSEDED,
                    supersededBy = memoryId,
                )
        }
    }

    // 多轮拼接：轮间空行分隔；无用户消息的轮次（群聊"让TA继续"）省略 User 行
    // internal：记忆评测回放按应用真实拼法重放批次（与其余管线共用同一实现）
    internal fun buildDialogueText(turns: List<DialogueTurn>): String {
        val bodies =
            turns.map { turn ->
                if (turn.userMessage.isBlank()) {
                    "Assistant: ${turn.assistantMessage}"
                } else {
                    "User: ${turn.userMessage}\nAssistant: ${turn.assistantMessage}"
                }
            }
        return FactSource.labeledDialogue(bodies)
    }

    // internal：评测回放需与生产路径共用同一道快速质量闸（短/低质对话在真实链路里不会触发抽取）。
    // 判定式改写为布尔合取（与原有三个提前返回逐值等价：长度不足 / 用户行低质 / 内容占比不足）。
    internal fun shouldExtractMemory(message: String): Boolean {
        val trimmed = message.trim()
        val longEnough = trimmed.length >= MIN_DIALOGUE_LENGTH

        val userLine =
            trimmed
                .lineSequence()
                .firstOrNull { it.startsWith("User:") }
                ?.removePrefix("User:")
                ?.trim()
                .orEmpty()

        val userLineLowQuality = userLine.isNotBlank() && lowQualityPatterns.any { it.matches(userLine) }

        val contentChars = trimmed.count { it.isLetterOrDigit() || it.isCjk() }
        val contentRatio = contentChars.toDouble() / trimmed.length
        return longEnough && !userLineLowQuality && contentRatio >= 0.3
    }

    private suspend fun extractMemoryCandidatesWithLLM(
        dialogueText: String,
        llmConfig: LlmConfig,
        knownFacts: String,
    ): List<MemoryCandidate> {
        val prompt = buildMemoryExtractionPrompt(dialogueText, knownFacts)
        // 本次调用的采样覆盖显式进入 requestOverrides（Gemini 的键由 withCallOverrides 转成
        // generationConfig），避免持久化 request 里的旧 max_tokens/maxOutputTokens 把 4096 压回旧值。
        val config =
            llmConfig.withCallOverrides(
                // 抽取温度低（结构化任务）；输出预算必须容纳「最多 3 条 triplet + tags/aliases」
                // 的完整 JSON：过小的预算会让 JSON 写到一半被截断，解析失败后整轮 0 条（静默丢记忆）
                temperature = 0.2,
                maxTokens = 4096,
                // 关闭思考模式（DeepSeek OpenAI 格式 {"thinking":{"type":"disabled"}}）：
                // 实测抽取单轮 4K 输出里约 3.5K 是思维链，且思考还会吃光预算导致正文为空；
                // 抽取是纯结构化任务，关掉思考 = 省输出 token + 根治空正文重试。
                // 网关不认该参数时 LlmClient 自动回退为不发送（见 chat()）
                disableThinking = true,
            )

        val response = requestExtraction(config, prompt)
        return parseAndValidateCandidates(response)
    }

    /** 抽取之后的短对照。格式不对或调用失败就保持原候选，不改旧记忆。 */
    private suspend fun linkAgainstKnownFacts(
        candidates: List<MemoryCandidate>,
        ownerId: String,
        sessionId: String?,
        llmConfig: LlmConfig,
    ): List<MemoryCandidate> {
        if (sessionId.isNullOrBlank()) return candidates
        val memories = memoriesForSession(ownerId, sessionId)
        if (FactLink.shownFacts(memories).isEmpty()) return candidates
        val raw =
            try {
                val config =
                    llmConfig.withCallOverrides(
                        temperature = 0.2,
                        maxTokens = 512,
                        disableThinking = true,
                    )
                requestExtraction(config, FactLink.prompt(memories, candidates))
            } catch (e: Exception) {
                Log.w(TAG, "Fact link skipped: ${e.message}")
                return candidates
            }
        return FactLink.apply(candidates, FactLink.parse(raw), memories)
    }

    /**
     * 原始响应 → 解析 + 质量校验后的候选（[extractMemoryCandidatesWithLLM] 与记忆评测回放
     * 共用的唯一入口：评测把"LLM 调用"替换成录制输出/ORACLE 合成输出，解析与质量过滤
     * 仍走生产实现）。不碰库、不发网络；空白响应按"无候选"处理（与原行为一致）。
     */
    internal suspend fun parseAndValidateCandidates(rawResponse: String): List<MemoryCandidate> {
        val parsed =
            if (rawResponse.isBlank()) {
                Log.w(TAG, "LLM returned blank content (empty/truncated-at-budget response)")
                emptyList()
            } else {
                parseMemoryExtractionResult(rawResponse).also { parsed ->
                    // 诊断只记结构特征（长度/形状），不记响应正文——响应派生自用户聊天内容（隐私）
                    Log.d(
                        TAG,
                        "LLM response diag: len=${rawResponse.length}, triplets=${parsed.size}, " +
                            "startsWithBrace=${rawResponse.trimStart().startsWith('{')}, " +
                            "endsWithBrace=${rawResponse.trimEnd().endsWith('}')}, " +
                            "codeFenced=${rawResponse.contains("```")}",
                    )
                }
            }
        if (parsed.isEmpty()) return emptyList()

        val validated = validateAndEnhanceCandidates(parsed)
        if (validated.isEmpty()) {
            Log.d(TAG, "No candidates survived quality validation")
        }
        return validated
    }

    /**
     * 发起抽取请求。首次返回**空正文**（输出预算被思考过程吃光的典型形态：finish_reason=length
     * 且 content 为空）时重试一次，并在提示词后追加"直接输出 JSON"的压制语——
     * 否则该轮记忆整轮丢失，且用户侧完全无感。
     */
    private suspend fun requestExtraction(
        config: LlmConfig,
        prompt: String,
    ): String {
        val first = LlmClient.chat(config, listOf(ChatMessage(role = "user", content = prompt)))
        if (first.isNotBlank()) return first

        Log.w(TAG, "Blank content on first attempt; retrying with no-reasoning instruction")
        return try {
            LlmClient.chat(
                config,
                listOf(ChatMessage(role = "user", content = prompt + NO_REASONING_SUFFIX)),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Retry after blank content failed: ${e.message}")
            first
        }
    }

    // internal：录制测试要用同一份提示词生成抽取输出，回放时再校验提示词摘要一致
    internal suspend fun memoriesForSession(
        ownerId: String,
        sessionId: String,
    ): List<StructuredMemory> = structuredMemoryRepository.getMemoriesByOwnerAndSession(ownerId, sessionId)

    internal suspend fun knownFactsForSession(
        ownerId: String,
        sessionId: String,
    ): String = knownFactsBlock(memoriesForSession(ownerId, sessionId))

    internal suspend fun buildMemoryExtractionPrompt(
        dialogueText: String,
        knownFacts: String = "",
    ): String {
        val customPrompt =
            withContext(Dispatchers.IO) {
                db.settingsDao().getValue("memory_extraction_prompt")
            }
        val template =
            customPrompt
                ?.takeIf { it.contains("%s") }
                ?.takeUnless { looksMojibake(it) }
                ?: getDefaultPrompt()

        val filled = template.replace("%s", dialogueText)
        return if (knownFacts.isBlank()) filled else "$filled\n\n$knownFacts"
    }

    private fun getDefaultPrompt(): String {
        return """
            你是对话记忆提取器。分析下方对话，提取值得长期保存的事实。

            **输出纯 JSON（无 Markdown、无解释）：**
            {
              "triplets": [
                {
                  "subject": "实体名（user/角色/地点/物品/组织）",
                  "relation": "关系类型",
                  "object": "取值",
                  "memoryType": "类型",
                  "importance": 0.0,
                  "tags": ["2-6个关键词"],
                  "aliases": ["0-4个别名/同义说法"],
                  "rawText": "10-80字第三人称陈述",
                  "sourceTurn": 1,
                  "replaces": null
                }
              ]
            }

            **relation 可选值：**
            name, likes, dislikes, prefers, wants, boundary, afraid_of, promised, located_at, member_of, role_is, has_item, title_is, told_user, confirmed, other

            **memoryType 可选值：**
            fact, event, emotion, core, preference, identity, relationship, goal, note, character_info, item, location

            **提取规则：**
            1. **只留以后还会用到的事实**：身份、稳定偏好、长期边界、关系、目标、承诺、已确认设定、会改变后续行为的事件
            2. **不要提取**：没有具体专名的场面闲聊。谁今晚来没来、谁和好了、随手送了几串、随口编的歌谣、客套、天气、临时情绪、空泛承诺、纯状态栏（HP/坐标/姿势）、把同一事实换个说法再说一遍
            3. **要提取的一次性事件**：带具体人名、地名、职业、物品、病症或数字的事要留下，哪怕只发生过一次。例如举灯牌求婚、搬家、换工作、确诊过敏
            4. **relation**：必须先用上面名单里的词。对不上就丢掉这条，不要用 other 充数。other 只在这条事实值得长期记住、名单里确实没有对应关系时使用，整段最多 1 条
            5. **改口**：每条 triplet 都必须有 replaces。没有替换写 null。文末「已有事实」里有被换掉的那一条时，replaces 写它的编号，relation 沿用那一条，object 只写新取值，不要再输出旧条。rawText 写出旧取值、新取值和「已改为」
            6. **格式**：
               - object 用原话里的完整取值，不要缩写或改写。职业写「小学美术老师」不要写成「美术」；住址写全小区名；物品写全名称
               - rawText 用第三人称陈述，主语 user 保留英文，并且必须原样包含 object，以及原句里的地名、数字、物品名
               - 一条记忆一个原子事实，不要合并
               - 方括号内的设定信息要提取（地名/身份/境界/职位）
            7. **特殊处理**：
               - 角色告诉 user 某事 → relation 用 told_user
               - user 自述或已确认 → 视为 user 属性
            8. **数量**：这一小段最多 3 条。没有要留的事实就返回空数组
            9. **来源**：对话片段按 [轮 N] 标注。每条事实加 sourceTurn 为该事实出现的轮次 N（从 1 起）。不确定就省略该字段。

            **importance 标尺（只给决定要留的条目）：**
            - 0.85-1.0：重大创伤、生死、誓言、核心身份
            - 0.7-0.85：身份、长期边界、明确目标、关键承诺
            - 0.5-0.7：稳定偏好、重要关系、持续影响的设定

            **示例：**
            "我叫墨轩" → {"subject":"user","relation":"name","object":"墨轩","memoryType":"identity","importance":0.9,"tags":["名字","身份"],"aliases":["墨轩","名字"],"rawText":"user 的名字是墨轩","sourceTurn":1}

            "我不喜欢被叫主人" → {"subject":"user","relation":"boundary","object":"不喜欢被叫主人","memoryType":"preference","importance":0.8,"tags":["称呼","边界"],"aliases":["主人","称呼偏好"],"rawText":"user 不喜欢被叫主人"}

            "[凌月璃♀人族-玉臀宗长老-元婴]" → {"subject":"凌月璃","relation":"member_of","object":"玉臀宗","memoryType":"character_info","importance":0.75,"tags":["玉臀宗","长老","元婴"],"aliases":["凌月璃","玉臀宗长老"],"rawText":"凌月璃是玉臀宗长老，元婴期修为"}

            "艾琳说：我欠你一次人情" → {"subject":"艾琳","relation":"told_user","object":"欠 user 一次人情","memoryType":"relationship","importance":0.7,"tags":["人情","承诺"],"aliases":["欠人情"],"rawText":"艾琳说欠 user 一次人情"}

            "我在城南小学教书，教的是美术" → {"subject":"user","relation":"role_is","object":"小学美术老师","memoryType":"identity","importance":0.75,"tags":["职业","城南小学"],"aliases":["美术老师"],"rawText":"user 在城南小学教书，教的是美术","sourceTurn":1}

            "我搬出柳河小区，现在住望江阁"（已有事实 #4 是柳河小区）→ {"subject":"user","relation":"located_at","object":"望江阁","memoryType":"location","importance":0.7,"tags":["住址","柳河小区","望江阁"],"aliases":["柳河小区","望江阁"],"rawText":"user 的住处已改为望江阁，不再住柳河小区","sourceTurn":2,"replaces":4}

            "芒果我以前过敏，上月复查说脱敏了" → {"subject":"user","relation":"afraid_of","object":"已脱敏","memoryType":"fact","importance":0.75,"tags":["过敏","芒果","已脱敏"],"aliases":["芒果","已脱敏"],"rawText":"user 对芒果过敏，已改为上月复查说已脱敏","sourceTurn":2}

            "上礼拜有个小伙在摊前举灯牌求婚" → {"subject":"小伙","relation":"other","object":"举灯牌求婚","memoryType":"event","importance":0.6,"tags":["灯牌","求婚"],"aliases":["灯牌"],"rawText":"有个小伙在摊前举灯牌求婚","sourceTurn":1}

            "昨晚吵架的小情侣和好了，男方买了十串" → 不提取

            无可提取内容返回 {"triplets": []}

            **对话片段：**
            %s
            """.trimIndent()
    }

    private fun parseMemoryExtractionResult(rawJson: String): List<MemoryCandidate> {
        val cleanJson = MemoryExtractionJson.cleanup(rawJson)
        parseCandidates(cleanJson)?.let { return it }

        // 截断抢救：响应被 max_tokens 砍断时（部分网关输出上限约 1K token，提预算也无效），
        // 截断点之前仍是合法 JSON 前缀——剪到最后一个完整的 triplet 对象再解析一次，
        // 保住已完成的条目，而不是整轮丢光（此前每次截断都静默产出 0 条）
        val salvaged = MemoryExtractionJson.salvageTruncated(cleanJson) ?: return emptyList()
        val result = parseCandidates(salvaged)
        if (result != null) {
            Log.w(TAG, "Response truncated by output limit; salvaged ${result.size} complete candidates")
        }
        return result ?: emptyList()
    }

    /** 解析 JSON 为候选列表；解析失败返回 null（与"解析成功但无候选"区分，供截断抢救判断） */
    private fun parseCandidates(cleanJson: String): List<MemoryCandidate>? {
        return try {
            val root = Json.parseToJsonElement(cleanJson)
            val triplets =
                when (root) {
                    // 直接是数组
                    is kotlinx.serialization.json.JsonArray -> root
                    // triplets 不是数组（缺键/为 null/被写成对象）时按"无候选"处理，不抛异常
                    is kotlinx.serialization.json.JsonObject ->
                        root["triplets"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
                    else -> return emptyList()
                }
            triplets.mapNotNull { triplet ->
                runCatching {
                    val obj = triplet.jsonObject
                    val subject = obj["subject"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val relation = obj["relation"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val objectValue = obj["object"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val rawText = obj["rawText"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val content = rawText.ifBlank { buildContentFromParts(subject, relation, objectValue) }
                    val memoryType =
                        normalizeMemoryType(
                            obj["memoryType"]?.jsonPrimitive?.contentOrNull
                                ?: obj["type"]?.jsonPrimitive?.contentOrNull
                                ?: "fact",
                        )

                    MemoryCandidate(
                        subject = subject,
                        relation = relation,
                        objValue = objectValue,
                        content = content,
                        memoryType = memoryType,
                        importance = obj["importance"]?.jsonPrimitive?.doubleOrNull ?: 0.5,
                        tags =
                            obj["tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                                ?.filter { it.isNotBlank() }
                                ?: emptyList(),
                        aliases =
                            obj["aliases"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                                ?.filter { it.isNotBlank() }
                                ?.distinct()
                                ?: emptyList(),
                        keywords =
                            buildList {
                                add(subject)
                                add(relation)
                                add(objectValue)
                                obj["aliases"]?.jsonArray?.forEach { alias ->
                                    alias.jsonPrimitive.contentOrNull?.trim()?.let { add(it) }
                                }
                            }.filter { it.isNotBlank() }.distinct(),
                        sourceTurn = MemoryExtractionJson.readSourceTurn(obj),
                        replacesId = MemoryExtractionJson.readReplaces(obj),
                    )
                }.getOrNull()
            }
        } catch (e: Exception) {
            // 注意：不主动记录 rawJson 正文，避免 LLM 响应（含聊天上下文）进入日志
            Log.e(TAG, "Failed to parse memory extraction result: ${e.message}")
            null
        }
    }

    /**
     * 质量校验与增强（纯函数，不碰库）：内容清洗、重要性增强、关键词 enriching、
     * 最低重要度过滤。去重不在这里做——去重依赖库内现状，属保存阶段（会话锁内）。
     */
    private suspend fun validateAndEnhanceCandidates(candidates: List<MemoryCandidate>): List<MemoryCandidate> {
        return candidates
            .mapNotNull { candidate ->
                val normalized =
                    candidate.copy(
                        content = sanitizeMemoryContent(candidate.content),
                        memoryType = normalizeMemoryType(candidate.memoryType),
                    )
                if (!isUsableMemoryContent(normalized.content)) return@mapNotNull null

                val enhanced =
                    enhanceImportance(normalized)
                        .copy(keywords = enrichKeywords(normalized).distinct().take(8))

                if (enhanced.importance < MIN_IMPORTANCE_SCORE) return@mapNotNull null
                enhanced
            }
            .distinctBy { normalizeForCompare(it.content) }
    }

    private fun convertToMemoryDomain(
        candidate: MemoryCandidate,
        ownerId: String,
        characterId: String,
        sourceSessionId: String,
        turns: List<DialogueTurn>,
    ): StructuredMemory {
        val now = Instant.now().toString()
        // 优先使用自然语言描述作为标题，避免机械拼接的不自然感
        val title =
            candidate.content.take(50).ifBlank {
                generateTitle(candidate.subject, candidate.relation, candidate.objValue)
            }
        val importanceScore = (candidate.importance * 10).toInt().coerceIn(1, 10)

        return StructuredMemory(
            id = 0,
            ownerId = ownerId,
            characterId = characterId,
            // 会话内长期记忆：一切抽取落库的记忆都归属产生它的会话（owner + session），
            // 归属创建时确定、之后不可变；不再按 profile 类落角色级
            sessionId = sourceSessionId,
            title = title,
            content = candidate.content,
            memoryType = candidate.memoryType,
            importance = importanceScore,
            tags = candidate.tags.take(8),
            keywords = candidate.keywords.take(8),
            structuredData =
                Json.encodeToString(
                    mapOf(
                        "subject" to candidate.subject,
                        "relation" to candidate.relation,
                        "object" to candidate.objValue,
                    ),
                ),
            createdAt = now,
            updatedAt = now,
            lastAccessedAt = now,
            accessCount = 0,
            relatedMessageIds = FactSource.resolveMessageIds(candidate.sourceTurn, turns.map { it.messageIds }),
            sourceType = "auto_extract",
        )
    }

    private fun isUsableMemoryContent(content: String): Boolean {
        if (content.length < MIN_MEMORY_CONTENT_LENGTH || content.length > 160) return false
        if (content.contains("User:", ignoreCase = true) || content.contains("Assistant:", ignoreCase = true)) {
            return false
        }
        if (lowQualityPatterns.any { it.matches(content.trim()) }) return false

        val contentChars = content.count { it.isLetterOrDigit() || it.isCjk() }
        if (contentChars.toDouble() / content.length < 0.4) return false

        // 移除过严的英文内容过滤，让LLM决定内容是否值得保存
        return true
    }

    private fun sanitizeMemoryContent(content: String): String {
        return content
            .replace(Regex("\\s+"), " ")
            .replace("（（", "（")
            .replace("））", "）")
            .trim()
            .trim('。', '.', ',', '，', ';', '；')
    }

    private fun enhanceImportance(candidate: MemoryCandidate): MemoryCandidate {
        val content = candidate.content.lowercase()
        var importance = candidate.importance.coerceIn(0.0, 1.0)

        if (highValueKeywords.any { content.contains(it.lowercase()) }) {
            importance = min(1.0, importance + 0.1)
        }
        if (healthKeywords.any { content.contains(it.lowercase()) }) {
            importance = min(1.0, importance + 0.15)
        }
        if (candidate.memoryType in identityLikeTypes) {
            importance = min(1.0, importance + 0.08)
        }

        return candidate.copy(importance = importance)
    }

    private fun enrichKeywords(candidate: MemoryCandidate): List<String> {
        val generated =
            extractTokens(
                "${candidate.subject} ${candidate.relation} ${candidate.objValue} ${candidate.content}",
            )
        return candidate.keywords + candidate.tags + generated
    }

    private fun tokenSetForSimilarity(text: String): Set<String> {
        val tokens = linkedSetOf<String>()
        Regex("""[\u4e00-\u9fff]+|[a-z0-9_]+""").findAll(text.lowercase()).forEach { match ->
            val value = match.value
            if (value.any { it.isCjk() }) {
                if (value.length <= 3) {
                    tokens.add(value)
                } else {
                    value.windowed(2).forEach { tokens.add(it) }
                    value.windowed(3).forEach { tokens.add(it) }
                }
            } else if (value.length >= 3) {
                tokens.add(value)
            }
        }
        return tokens
    }

    private fun extractTokens(text: String): List<String> {
        return tokenSetForSimilarity(text)
            .filter { it.length in 2..16 }
            .take(12)
    }

    private fun normalizeForCompare(text: String): String {
        return text
            .lowercase()
            .replace(Regex("[\\s\\p{Punct}，。！？、；：“”‘’（）【】《》]+"), "")
            .trim()
    }

    private fun normalizeMemoryType(rawType: String): String {
        val type = rawType.trim().lowercase()
        return when (type) {
            "character_info", "identity", "preference", "relationship", "event",
            "core", "goal", "emotion", "item", "location", "fact", "note",
            -> type
            "profile", "user_info", "userinfo" -> "character_info"
            "boundary", "like", "dislike" -> "preference"
            "place" -> "location"
            "object" -> "item"
            else -> "fact"
        }
    }

    private fun buildContentFromParts(
        subject: String,
        relation: String,
        obj: String,
    ): String {
        return listOf(subject, relation, obj)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
    }

    private fun generateTitle(
        subject: String,
        relation: String,
        obj: String,
    ): String {
        return when {
            subject.isNotBlank() && relation.isNotBlank() && obj.isNotBlank() -> "$subject $relation $obj"
            subject.isNotBlank() && relation.isNotBlank() -> "$subject $relation"
            subject.isNotBlank() && obj.isNotBlank() -> "$subject - $obj"
            else -> subject.ifBlank { "记忆" }
        }.take(100)
    }

    private fun looksMojibake(text: String): Boolean {
        val signals = listOf("浣犳", "璁板繂", "鎻愬彇", "涓嶈", "鍙", "鈥", "�")
        return signals.count { text.contains(it) } >= 2
    }

    private fun containsChineseSignal(text: String): Boolean {
        return text.any { it.isCjk() }
    }

    private fun Char.isCjk(): Boolean = this in '\u4e00'..'\u9fff'

    private val lowQualityPatterns =
        listOf(
            Regex("""^(你好|谢谢|再见|好的|好|嗯+|哦+|啊+|哈哈+|笑+)[。！？!.?,，]*$""", RegexOption.IGNORE_CASE),
            Regex("""^(hi|hello|thanks|bye|ok|okay|yeah|nope|yes|no)[。！？!.?,，]*$""", RegexOption.IGNORE_CASE),
            Regex("""^[\p{Punct}\s，。！？、；：“”‘’（）【】《》]+$"""),
            Regex("""^(哈|哈哈|hhh|lol|lmao)+$""", RegexOption.IGNORE_CASE),
        )

    private val highValueKeywords =
        setOf(
            "过敏", "禁忌", "不能", "必须", "重要", "拒绝", "讨厌", "喜欢",
            "名字", "叫", "家人", "父母", "孩子", "家庭", "目标", "计划",
            "承诺", "边界", "不会", "不想", "allergic", "allergy", "cannot",
            "must", "important", "family", "parent", "child", "children",
        )

    private val healthKeywords =
        setOf(
            "过敏", "疾病", "生病", "药", "医院", "健康", "创伤", "allergic", "health", "trauma",
        )

    private val identityLikeTypes =
        setOf(
            "character_info",
            "identity",
            "preference",
            "relationship",
            "core",
            "goal",
        )

    data class MemoryCandidate(
        val subject: String,
        val relation: String,
        val objValue: String,
        val content: String,
        val memoryType: String,
        val importance: Double,
        val tags: List<String>,
        val keywords: List<String>,
        val sourceTurn: Int? = null,
        val aliases: List<String> = emptyList(),
        val replacesId: Long? = null,
    )
}

/**
 * 记忆抽取响应的 JSON 清洗与截断抢救（纯函数，无 Android 依赖，便于 JVM 单测）。
 *
 * 现实约束：部分网关/模型的**输出上限固定且偏小**——实测 deepseek-v4-flash 在请求
 * max_tokens=4096 的情况下仍于约 1K token 处返回 finish_reason=length。因此不能指望
 * "一次拿到完整 JSON"；截断点之前是合法 JSON 前缀，必须能抢救出已完成的条目，
 * 否则整轮静默产出 0 条（这正是长期记忆"从不入库"的根因）。
 */
internal object MemoryExtractionJson {
    /** triplet 上的来源轮次：数字或数字字符串；缺键/非法由调用方按整批回落。 */
    fun readSourceTurn(obj: kotlinx.serialization.json.JsonObject): Int? {
        val element = obj["sourceTurn"] ?: obj["source_turn"] ?: return null
        val primitive = runCatching { element.jsonPrimitive }.getOrNull() ?: return null
        return FactSource.parseSourceTurn(primitive.intOrNull) ?: FactSource.parseSourceTurn(primitive.contentOrNull)
    }

    /** triplet 上的 replaces：已有事实编号。缺键或非法则不点名。 */
    fun readReplaces(obj: kotlinx.serialization.json.JsonObject): Long? {
        val element = obj["replaces"] ?: return null
        val primitive = runCatching { element.jsonPrimitive }.getOrNull() ?: return null
        return primitive.contentOrNull?.trim()?.toLongOrNull()
            ?: primitive.intOrNull?.toLong()
            ?: primitive.doubleOrNull?.toLong()
    }

    /** 剥代码围栏、剥离 JSON 前后的说明文字/推理残留、去掉尾随逗号 */
    fun cleanup(rawJson: String): String {
        var s = rawJson.trim()
        if (s.startsWith("```json")) s = s.removePrefix("```json").trim()
        if (s.startsWith("```")) s = s.removePrefix("```").trim()
        if (s.endsWith("```")) s = s.removeSuffix("```").trim()

        // 夹带说明文字（或推理残留）时截取 JSON 主体：首个容器字符 → 末个同级收口字符
        val containerStart = listOf(s.indexOf('{'), s.indexOf('[')).filter { it >= 0 }.minOrNull()
        if (containerStart != null && containerStart > 0) s = s.substring(containerStart)
        val closing =
            if (s.startsWith("{")) {
                '}'
            } else if (s.startsWith("[")) {
                ']'
            } else {
                null
            }
        if (closing != null) {
            val end = s.lastIndexOf(closing)
            if (end >= 0 && end < s.length - 1) s = s.substring(0, end + 1)
        }

        s = s.replace(Regex(",\\s*\\}"), "}")
        s = s.replace(Regex(",\\s*\\]"), "]")
        return s
    }

    /**
     * 截断抢救：剪到最后一个完整的 triplet 对象并补齐收口括号。
     * 无法抢救（结构不是 triplet 数组 / 没有可收口的完整对象）时返回 null。
     */
    fun salvageTruncated(cleanJson: String): String? {
        val arrayStart = cleanJson.indexOf('[')
        if (arrayStart < 0) return null
        val lastObjectEnd = cleanJson.lastIndexOf('}')
        if (lastObjectEnd <= arrayStart) return null
        // 数组外层是否有 triplets 包装，决定补 "]" 还是 "]}"
        val wrapped = cleanJson.lastIndexOf("\"triplets\"", arrayStart) >= 0
        return cleanJson.substring(0, lastObjectEnd + 1) + if (wrapped) "]}" else "]"
    }
}
