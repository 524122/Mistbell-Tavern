package com.mistbell.tavern.android.eval.memory

import com.mistbell.tavern.android.data.api.ChatMessage
import com.mistbell.tavern.android.data.api.LlmClient
import com.mistbell.tavern.android.data.api.LlmConfig
import com.mistbell.tavern.android.data.api.withCallOverrides
import com.mistbell.tavern.android.data.memory.FactLink
import com.mistbell.tavern.android.data.local.entity.CharacterEntity
import com.mistbell.tavern.android.data.local.entity.SessionEntity
import com.mistbell.tavern.android.data.repository.SessionMutationLocks
import com.mistbell.tavern.android.data.repository.StructuredMemoryRepository
import com.mistbell.tavern.android.data.vector.VectorMemoryService
import com.mistbell.tavern.android.service.MemoryExtractionService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * 真实模型抽取输出录制（发版探针的证据来源之一；只在配置了环境变量时运行）。
 *
 * - 只在 `MISTBELL_EVAL_API_KEY` 存在时运行，否则 Assume 跳过；
 * - 提示词用真实的 [MemoryExtractionService.buildMemoryExtractionPrompt] 与 [buildDialogueText]，
 *   网络调用走真实的 [LlmClient.chat]，采样参数与生产抽取完全一致（温度 0.2 / 输出预算 4096 /
 *   关 thinking，与 MemoryExtractionService.extractMemoryCandidatesWithLLM 同款覆盖）；
 * - 输出写 `app/src/sharedTest/resources/eval/memory/extraction-recording.json`，支持断点续录
 *   （提示词摘要一致的已有批次跳过）；
 * - **密钥只从环境变量读，绝不写入任何文件或日志**（录制文件只有 model + 摘要 + 原始响应）。
 */
class MemoryExtractionRecorderTest {
    private companion object {
        /** 与生产 MemoryExtractionService NO_REASONING_SUFFIX 逐字一致（空正文重试用；源为 private，故镜像） */
        const val NO_REASONING_SUFFIX =
            "\n\n注意：直接输出上述 JSON，不要输出任何思考、分析或解释过程。"

        /** 抽取采样覆盖：与生产 extractMemoryCandidatesWithLLM 的 withCallOverrides 完全一致 */
        const val EXTRACTION_TEMPERATURE = 0.2
        const val EXTRACTION_MAX_TOKENS = 4096

        /** 与 MemoryEvalDriver 回放落库用的 owner / 角色一致，记忆编号才能对上。 */
        const val EVAL_OWNER = "eval-user"
        const val EVAL_CHARACTER = "eval-char"
    }

    /** 环境变量解析结果（密钥只在内存，不落日志） */
    private data class RecorderEnv(
        val apiKey: String,
        val baseUrl: String,
        val model: String,
        val sessionFilter: Set<String>?,
        val concurrency: Int,
        val recordingFile: File,
    )

    private data class RecordJob(
        val sessionId: String,
        val batch: MemoryEvalBatches.EvalBatch,
    )

    @Test
    fun `录制真实模型抽取输出`() =
        runBlocking {
            val env = resolveEnvOrAssumeSkip()
            val loaded = MemoryEvalFixtures.load(JvmEvalResources.resolver())
            val sessions = sessionsToRecord(loaded, env)
            val recording = loadExistingRecording(env.recordingFile)
            val jobs = pendingJobs(sessions, recording)
            println(
                "抽取录制：${jobsTotal(sessions)} 批（已录 ${jobsTotal(sessions) - jobs.size}，本次录制 ${jobs.size}），" +
                    "按会话顺序，model=${env.model}，输出=${env.recordingFile}",
            )
            val merged = recordAll(env, sessions, recording)
            writeRecording(env.recordingFile, merged, jobs.size)
        }

    /** 环境变量齐备才继续；缺 MISTBELL_EVAL_API_KEY 时 Assume 跳过（密钥不进异常消息之外的位置） */
    private fun resolveEnvOrAssumeSkip(): RecorderEnv {
        val apiKey = System.getenv("MISTBELL_EVAL_API_KEY")
        Assume.assumeTrue(
            "未设置 MISTBELL_EVAL_API_KEY，跳过抽取录制。录制方法：export MISTBELL_EVAL_API_KEY=… " +
                "MISTBELL_EVAL_BASE_URL=… MISTBELL_EVAL_MODEL=…（可选 MISTBELL_EVAL_SESSIONS=s01,s02、" +
                "MISTBELL_EVAL_CONCURRENCY=4）后运行本测试。",
            !apiKey.isNullOrBlank(),
        )
        val baseUrl = requireNotNull(System.getenv("MISTBELL_EVAL_BASE_URL")) { "缺少 MISTBELL_EVAL_BASE_URL" }
        val model = requireNotNull(System.getenv("MISTBELL_EVAL_MODEL")) { "缺少 MISTBELL_EVAL_MODEL" }
        val sessionFilter =
            System.getenv("MISTBELL_EVAL_SESSIONS")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
        val concurrency = (System.getenv("MISTBELL_EVAL_CONCURRENCY")?.toIntOrNull() ?: 4).coerceAtLeast(1)
        return RecorderEnv(apiKey, baseUrl, model, sessionFilter, concurrency, recordingFile())
    }

    /** 提示词依赖生产代码的取库路径（自定义抽取提示词设置）；装一个空设置的替身库即得到默认模板。
     *  落库前先种下角色和会话，否则归属校验拒绝写入。 */
    private suspend fun setupExtractionService(sessionId: String): MemoryExtractionService {
        val fakeDb = FakeTavernDb()
        val vectorMemoryService: VectorMemoryService = EvalRuntime.installSession(fakeDb)
        val database = fakeDb.db()
        val now = "2026-01-01T00:00:00Z"
        database.characterDao().upsert(
            CharacterEntity(
                id = EVAL_CHARACTER,
                name = "eval-char",
                role = "assistant",
                description = "",
                personality = "",
                scenario = "",
                firstMes = "",
                mesExample = "",
                color = "",
                avatarData = "",
                worldBookId = "",
                dataJson = "",
            ),
        )
        database.sessionDao().upsert(
            SessionEntity(
                id = sessionId,
                ownerId = EVAL_OWNER,
                characterId = EVAL_CHARACTER,
                title = sessionId,
                createdAt = now,
                updatedAt = now,
                messageCount = 0,
                providerId = "",
                modelId = "",
                worldBookId = "",
                summaryJson = "",
                enableLongTermMemory = true,
            ),
        )
        val repository =
            StructuredMemoryRepository(
                context = EvalContext(),
                resetGate = {},
                db = database,
                vectorMemoryService = vectorMemoryService,
            )
        return MemoryExtractionService(EvalContext(), repository)
    }

    private fun sessionsToRecord(
        loaded: LoadedFixtures,
        env: RecorderEnv,
    ): List<EvalSession> {
        Assume.assumeTrue("夹具不可用（${loaded.summary}）", loaded.sessions.isNotEmpty())
        val sessions =
            env.sessionFilter?.let { filter -> loaded.sessions.filter { it.id in filter } } ?: loaded.sessions
        Assume.assumeTrue(
            "MISTBELL_EVAL_SESSIONS=${env.sessionFilter} 与夹具无交集（可用：${loaded.sessions.map { it.id }}）",
            sessions.isNotEmpty(),
        )
        return sessions
    }

    private fun jobsTotal(sessions: List<EvalSession>): Int = batchesOf(sessions).size

    private fun batchesOf(sessions: List<EvalSession>): List<MemoryEvalBatches.EvalBatch> =
        sessions.flatMap { MemoryEvalBatches.planBatches(it) }

    private fun loadExistingRecording(file: File): ExtractionRecording =
        if (!file.isFile) {
            ExtractionRecording()
        } else {
            runCatching { ExtractionRecordingCodec.decode(file.readText()) }
                .getOrElse {
                    println("已有录制文件损坏（${it.message}），重新录制全部批次")
                    ExtractionRecording()
                }
        }

    /** 断点续录：只录提示词摘要不在已有录制里的批次 */
    private fun pendingJobs(
        sessions: List<EvalSession>,
        recording: ExtractionRecording,
    ): List<RecordJob> =
        sessions
            .flatMap { session ->
                MemoryEvalBatches.planBatches(session).map { batch -> RecordJob(session.id, batch) }
            }
            .filter { (sessionId, batch) -> recording.batch(sessionId, batch.index) == null }

    /**
     * 按会话、按批次顺序录。每批落库后再拼下一批的「已有事实」，编号与回放一致。
     * 已有批次若摘要仍对得上，只重放落库、不再请求。任一失败就停该会话，避免后面的提示词对不上。
     */
    private suspend fun recordAll(
        env: RecorderEnv,
        sessions: List<EvalSession>,
        existing: ExtractionRecording,
    ): ExtractionRecording {
        val recorded = existing.batches.mapValues { it.value.toMutableMap() }.toMutableMap()
        val failures = AtomicInteger(0)
        val config =
            LlmConfig(
                baseUrl = env.baseUrl,
                apiKey = env.apiKey,
                model = env.model,
                type = "openai",
                streamingEnabled = false,
            ).withCallOverrides(
                temperature = EXTRACTION_TEMPERATURE,
                maxTokens = EXTRACTION_MAX_TOKENS,
                // MiniMax M3.1 Flash 拒绝 thinking=disabled（400），设 MISTBELL_EVAL_DISABLE_THINKING=0 跳过。
                disableThinking = System.getenv("MISTBELL_EVAL_DISABLE_THINKING") != "0",
            )
        for (evalSession in sessions) {
            val extractionService = setupExtractionService(evalSession.id)
            val session =
                RecordSession(env, extractionService, config, recorded, failures) {
                    checkpoint(env.recordingFile, recorded)
                }
            for (batch in MemoryEvalBatches.planBatches(evalSession)) {
                val failed = session.record(RecordJob(evalSession.id, batch))
                if (failed) break
            }
        }
        assertTrue("有 ${failures.get()} 个批次录制失败，不写录制文件（重跑可断点续录）", failures.get() == 0)
        return ExtractionRecording(
            schemaVersion = 1,
            model = env.model,
            batches = recorded.mapValues { it.value.toMap() },
        )
    }

    /** 一次录制运行的可变会话状态（并发录制共用；recorded 的写入在锁内） */
    private class RecordSession(
        val env: RecorderEnv,
        val extractionService: MemoryExtractionService,
        val config: LlmConfig,
        val recorded: MutableMap<String, MutableMap<String, RecordedBatch>>,
        val failures: AtomicInteger,
        val checkpoint: () -> Unit,
    ) {
        /**
         * 单批：先按已有记忆拼提示词。摘要对得上的旧响应直接落库。
         * @return 这一批失败（调用方应停止该会话）
         */
        suspend fun record(job: RecordJob): Boolean {
            val turns = dialogueTurns(job)
            val dialogue = extractionService.buildDialogueText(turns)
            if (!extractionService.shouldExtractMemory(dialogue)) return false
            val prompt =
                extractionService.buildMemoryExtractionPrompt(
                    dialogue,
                    extractionService.knownFactsForSession(EVAL_OWNER, job.sessionId),
                )
            val prior = recorded[job.sessionId]?.get(job.batch.index.toString())
            val reused = prior != null && prior.promptDigest == promptDigest(prompt)
            val response =
                if (reused) {
                    prior.rawResponse
                } else {
                    chatWithBlankRetry(prompt, job) ?: return true
                }
            val parsed = extractionService.parseAndValidateCandidates(response)
            val memories = extractionService.memoriesForSession(EVAL_OWNER, job.sessionId)
            val factLinks =
                if (reused) {
                    prior.factLinks
                } else {
                    requestFactLinks(parsed, memories, job)
                }
            val candidates = FactLink.apply(parsed, FactLink.parse(factLinks), memories)
            if (candidates.isNotEmpty()) {
                SessionMutationLocks.withSessionLock(job.sessionId) {
                    extractionService.saveCandidatesLocked(
                        candidates = candidates,
                        ownerId = EVAL_OWNER,
                        characterId = EVAL_CHARACTER,
                        sessionId = job.sessionId,
                        turns = turns,
                    )
                }
            }
            if (!reused) {
                val done =
                    synchronized(recorded) {
                        recorded
                            .getOrPut(job.sessionId) { mutableMapOf() }
                            .put(
                                job.batch.index.toString(),
                                RecordedBatch(promptDigest(prompt), response, factLinks),
                            )
                        checkpoint()
                        recorded.values.sumOf { it.size }
                    }
                println("已录 $done 批：会话 ${job.sessionId} 第 ${job.batch.index} 批")
                System.out.flush()
            }
            return false
        }

        /** 对照失败或格式不对就当没有替换，不让这一批抽取作废。 */
        private suspend fun requestFactLinks(
            candidates: List<MemoryExtractionService.MemoryCandidate>,
            memories: List<com.mistbell.tavern.android.data.api.model.StructuredMemory>,
            job: RecordJob,
        ): String {
            if (candidates.isEmpty() || FactLink.shownFacts(memories).isEmpty()) return ""
            return try {
                val linkConfig = config.withCallOverrides(maxTokens = 512)
                val raw =
                    LlmClient.chat(
                        linkConfig,
                        listOf(ChatMessage(role = "user", content = FactLink.prompt(memories, candidates))),
                    )
                if (FactLink.parse(raw).isEmpty() && raw.isNotBlank() && !raw.contains("\"links\"")) {
                    ""
                } else {
                    raw
                }
            } catch (e: Exception) {
                val detail = e.message?.replace(Regex("sk-[A-Za-z0-9]+"), "sk-***")?.take(120).orEmpty()
                println("对照跳过：会话 ${job.sessionId} 第 ${job.batch.index} 批（${e::class.java.simpleName}）$detail")
                System.out.flush()
                ""
            }
        }

        private fun dialogueTurns(job: RecordJob): List<MemoryExtractionService.DialogueTurn> =
            job.batch.turns.map {
                MemoryExtractionService.DialogueTurn(
                    userMessage = it.userText,
                    assistantMessage = it.assistantText,
                    messageIds =
                        listOf(
                            "rec-${job.sessionId}-${it.userFloor}",
                            "rec-${job.sessionId}-${it.assistantFloor}",
                        ),
                )
            }

        private suspend fun chatWithBlankRetry(
            prompt: String,
            job: RecordJob,
        ): String? =
            try {
                val first = LlmClient.chat(config, listOf(ChatMessage(role = "user", content = prompt)))
                if (first.isNotBlank()) first else retryAfterBlank(prompt)
            } catch (e: Exception) {
                failures.incrementAndGet()
                val detail = e.message?.replace(Regex("sk-[A-Za-z0-9]+"), "sk-***")?.take(180).orEmpty()
                println("录制失败：会话 ${job.sessionId} 第 ${job.batch.index} 批（${e::class.java.simpleName}）$detail")
                System.out.flush()
                null
            }

        /** 与生产 requestExtraction 的空正文重试一致：提示词后追加重试压制语 */
        private suspend fun retryAfterBlank(prompt: String): String =
            LlmClient.chat(config, listOf(ChatMessage(role = "user", content = prompt + NO_REASONING_SUFFIX)))
    }

    /** 录制文件位置：sharedTest 资源目录（可用 MISTBELL_EVAL_RECORDING 覆盖） */
    private fun recordingFile(): File {
        System.getenv("MISTBELL_EVAL_RECORDING")?.let { return File(it) }
        return File(MemoryEvalRepo.root(), "app/src/sharedTest/resources/${MemoryEvalFixtures.RECORDING_PATH}")
    }

    /** 每录完一批就落盘，进程被停掉后重跑能断点续录。调用方须已持有 recorded 锁。 */
    private fun checkpoint(
        file: File,
        recorded: Map<String, Map<String, RecordedBatch>>,
    ) {
        if (recorded.isEmpty()) return
        writeRecording(
            file,
            ExtractionRecording(
                schemaVersion = 1,
                model = System.getenv("MISTBELL_EVAL_MODEL").orEmpty(),
                batches = recorded.mapValues { it.value.toMap() },
            ),
            newBatches = recorded.values.sumOf { it.size },
        )
    }

    /** 原子写：临时文件 + rename（与 PendingExtractionStore 同一纪律）；没有新录批次就不写 */
    private fun writeRecording(
        file: File,
        recording: ExtractionRecording,
        newBatches: Int,
    ) {
        if (newBatches == 0) {
            println("所有批次已录制（断点续录：无新增）。")
            return
        }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(ExtractionRecordingCodec.encode(recording))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
        println("录制完成：${file.absolutePath}（${recording.batches.values.sumOf { it.size }} 批）")
    }
}
