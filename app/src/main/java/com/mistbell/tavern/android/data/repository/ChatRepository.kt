package com.mistbell.tavern.android.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.mistbell.tavern.android.TavernApplication
import com.mistbell.tavern.android.data.api.ChatMessage
import com.mistbell.tavern.android.data.api.LlmClient
import com.mistbell.tavern.android.data.api.LlmConfig
import com.mistbell.tavern.android.data.api.model.*
import com.mistbell.tavern.android.data.local.AppDatabase
import com.mistbell.tavern.android.data.local.entity.*
import com.mistbell.tavern.android.data.mvu.MvuVariableKeys
import com.mistbell.tavern.android.data.prompt.PromptBuilder
import com.mistbell.tavern.android.extension.ExtensionRegistry
import com.mistbell.tavern.android.extension.ReplyHookContext
import com.mistbell.tavern.android.extension.TavernEvent
import com.mistbell.tavern.android.extension.TavernEventBus
import com.mistbell.tavern.android.service.MemoryExtractionService
import com.mistbell.tavern.android.util.parseGroupSpeaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.UUID

/**
 * 「记忆可见 v0」（docs/ROADMAP.md P2 第 4 项）：一轮回复**实际注入**的会话记忆清单。
 *
 * 数据与本次发送的提示词装配**同源**（`PromptTrace.recallDiagnostics` 的注入清单，记录点在
 * token 裁剪与去重之后），在 assistant 消息落库之后发布——聊天界面据此在该条 AI 回复下方
 * 显示「记得 N 件」轻标记。**不落库**：事件只进内存，进程重启后旧消息不再显示标记（v0 已知限制）。
 *
 * 语义：结构化记忆 id 为空时不发布（没有结构化记忆就没有标记，召回的历史消息行是另一类只读信息，
 * 不构成标记）；记忆关闭、本轮无注入、回复失败/取消（无落库）都走不到发布点，自然没有事件。
 */
data class InjectedMemoriesEvent(
    val ownerId: String,
    val sessionId: String,
    /** 本次回复落库的 assistant 消息 id（继续/swipe 是同一条消息的新内容） */
    val assistantMessageId: String,
    /** 实际注入的结构化记忆 id（字符串化的 structured_memory.id） */
    val structuredMemoryIds: List<String>,
    /** 实际注入的召回历史行对应的消息 id（只读展示用，与结构化记忆分开） */
    val recallMessageIds: List<String>,
)

class ChatRepository(private val context: Context) {
    private val db get() = TavernApplication.instance.container.database
    private val settingsRepo = SettingsRepository()
    private val structuredMemoryRepo = StructuredMemoryRepository(context)
    private val memoryExtractionService = MemoryExtractionService(context, structuredMemoryRepo)
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 「记忆可见 v0」事件总线：replay=0 + extraBufferCapacity，tryEmit 永不挂起也永不失败，
    // 无订阅者（如 TavernHelper 触发的后台生成）时事件被丢弃——标记本来只服务于当前聊天页
    private val _injectedMemoriesEvents =
        MutableSharedFlow<InjectedMemoriesEvent>(extraBufferCapacity = DEFAULT_INJECTED_MEMORIES_BUFFER)
    val injectedMemoriesEvents: SharedFlow<InjectedMemoriesEvent> = _injectedMemoriesEvents

    /** 锁内：来源消息全部不在的自动记忆标成 invalid。 */
    private suspend fun invalidateOrphanedMemoriesLocked(
        ownerId: String,
        sessionId: String,
    ): List<StructuredMemoryRepository.VectorFollowUp> {
        val live = db.messageDao().idsBySession(sessionId, ownerId).toSet()
        return structuredMemoryRepo.invalidateOrphanedMemoriesLocked(ownerId, sessionId, live)
    }

    /**
     * 发布「本轮注入的记忆」事件（五个生成路径在回复成功落库后调用）。
     *
     * 只认发送时**那一次装配**的注入清单（`buildPromptTrace` 的 recallDiagnostics），绝不事后
     * 重算：重算时的访问次数、记忆库都可能已变，与实际发送给模型的内容对不上。结构化 id 为空
     * 即不发布（见 [InjectedMemoriesEvent] 的语义说明）。
     */
    private fun publishInjectedMemoriesIfAny(
        promptTrace: PromptBuilder.PromptTrace,
        ownerId: String,
        sessionId: String,
        assistantMessageId: String,
    ) {
        val structuredIds = promptTrace.recallDiagnostics?.injectedStructuredMemoryIds.orEmpty()
        if (structuredIds.isEmpty()) return
        _injectedMemoriesEvents.tryEmit(
            InjectedMemoriesEvent(
                ownerId = ownerId,
                sessionId = sessionId,
                assistantMessageId = assistantMessageId,
                structuredMemoryIds = structuredIds,
                recallMessageIds = promptTrace.recallDiagnostics?.injectedRecallMessageIds.orEmpty(),
            ),
        )
    }

    companion object {
        // 消息窗口默认大小（v16 性能修复）：首屏只观察最新 200 条，更旧消息由 loadOlderMessages 按页补加载
        const val DEFAULT_MESSAGE_WINDOW = 200

        // 「记忆可见」事件缓冲：同一时刻至多一条生成在途，几格余量足够订阅者短暂迟到
        private const val DEFAULT_INJECTED_MEMORIES_BUFFER = 8

        // 群聊推动语（continueGroupChat）：由 ChatRepository 作为 system 消息传给 PromptBuilder
        // （classic 路径不涉及）；文案要求"让最合适的下一位角色自然接话"
        internal const val GROUP_CONTINUE_NUDGE = "（请让最合适的下一位角色自然接话，保持对话推进）"
    }

    /**
     * 待抽取缓冲挂在 AppContainer 上，而不是本实例的字段。
     *
     * 两层原因：每个聊天页都会新建一个 ChatRepository，缓冲若随实例走就会各攒一半、谁也攒不满；
     * 且缓冲需要落盘，进程被杀后重启还能接着攒（原实现只活在内存里，未满一批的轮次会丢）。
     */
    private val pendingExtractionStore get() = TavernApplication.instance.container.pendingExtractionStore

    // --- Local-first reads ---

    // 域映射与 distinctUntilChanged 的按值比较都可能有开销，统一切到 Default 线程，
    // 避免阻塞 Room 回调线程或收集方（主线程）
    fun observeCharacters(): Flow<List<Character>> {
        return db.characterDao().getAll().map { entities ->
            entities.map { it.toDomain() }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    fun observeSessions(
        ownerId: String,
        characterId: String,
    ): Flow<List<SessionSummary>> {
        return db.sessionDao().getByCharacter(ownerId, characterId).map { entities ->
            entities.map { it.toDomain() }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    fun observeRecentSessions(ownerId: String): Flow<List<SessionSummary>> {
        return db.sessionDao().getRecent(ownerId).map { entities ->
            entities.map { it.toDomain() }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    // 消息窗口观察：只取最新 limit 条（DESC 查询反转回 ASC 展示），长会话不再全表加载。
    // Message 是 data class，distinctUntilChanged 按值去重，过滤 Room 无效化导致的多余重发。
    // 会话级语义（跨代理契约 2）：characterId 参数仅为调用方兼容保留，不再下传 DAO——
    // 会话是消息的完整归属单元，character_id 仅作说话方元数据（群聊），观察窗口按
    // (session_id, owner_id) 全量取，群聊 NPC 消息与主角色消息同窗可见。
    fun observeMessages(
        ownerId: String,
        characterId: String,
        sessionId: String,
        limit: Int = DEFAULT_MESSAGE_WINDOW,
    ): Flow<List<Message>> {
        return db.messageDao().getLatestBySession(sessionId, ownerId, limit).map { entities ->
            entities.map { it.toDomain() }.asReversed()
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    // 上滚加载更旧一页：一次性挂起查询（非流）。修复3：游标为复合游标（窗口最旧一条的
    // created_at + id），与 DAO 的 (created_at DESC, id DESC) 排序构成全序，
    // 同 created_at 的并列消息不会被 LIMIT 切开永久丢失。
    // 会话级语义（跨代理契约 2）：characterId 参数仅为调用方兼容保留，不再下传 DAO。
    suspend fun loadOlderMessages(
        sessionId: String,
        ownerId: String,
        characterId: String,
        beforeCreatedAt: String,
        beforeId: String,
        limit: Int,
    ): List<Message> {
        return withContext(Dispatchers.IO) {
            db.messageDao()
                .getOlderBySession(sessionId, ownerId, beforeCreatedAt, beforeId, limit)
                .map { it.toDomain() }
                .asReversed()
        }
    }

    suspend fun getActiveSessionId(
        ownerId: String,
        characterId: String,
    ): String {
        val sessions = db.sessionDao().getByCharacter(ownerId, characterId).first()
        return sessions.firstOrNull()?.id ?: ""
    }

    // --- Write operations (local-first + optional sync) ---

    suspend fun sendMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        message: String,
        worldBookId: String = "",
        onPartial: ((String) -> Unit)? = null,
        // 群聊上下文（跨代理契约 4）：group 模式由 VM 传入（含 @提及 解析出的 targetSpeakerId）；
        // null = classic 模式（或未传时按会话 mode 兜底构建），提示词与归属行为与改动前完全一致
        groupContext: GroupChatContext? = null,
    ): Message {
        return withContext(Dispatchers.IO) {
            val msgId = UUID.randomUUID().toString()
            val userMsg =
                Message(
                    id = msgId,
                    role = "user",
                    content = message,
                    thinking = null,
                    createdAt = java.time.Instant.now().toString(),
                    memoryIds = null,
                    swipes = null,
                    swipeIndex = 0,
                )

            // 1+2. 用户消息落库与会话计数/标题/updatedAt 回写收进同一 Room 事务：
            // 并发发送/撤销时计数不再丢（读会话发生在消息已写入之后，事务体内天然有序）。
            // 事件发射与向量任务启动留在事务外——事务只包这两步写库，不改变原有时序。
            db.withTransaction {
                saveUserMessageAndSyncSessionCount(
                    db = db,
                    ownerId = ownerId,
                    characterId = characterId,
                    sessionId = sessionId,
                    userMessage = MessageEntity.fromDomain(userMsg, sessionId, ownerId, characterId),
                    titleSeed = message,
                )
            }
            TavernEventBus.emit(TavernEvent.MessageSent(ownerId, characterId, sessionId, msgId))

            // 1.5. 源插入与恢复意图已由同一 Room 事务记录；后台恢复器自行在锁外 embedding、
            // 锁内核验版本，删除/回滚后的旧任务不会把消息写回索引。
            backgroundScope.launch {
                storeUserMessageVector(
                    content = message,
                    ownerId = ownerId,
                    characterId = characterId,
                    sessionId = sessionId,
                    messageId = msgId,
                )
            }

            // 3. Try to get AI response via LLM（共享生成路径：requestAndPersistReply）
            // 会话三元组收拢（owner + 主角色 + 会话）：落库/取消路径共用，避免私有 API 参数爆炸
            val scope = SessionScope(ownerId, characterId, sessionId)
            // 流式累计缓冲，作用域覆盖整个 try，取消时据此判断是否已有部分回复
            val sb = StringBuilder()
            // 群聊上下文作用域覆盖 try/catch：取消路径也需据此做归属解析（群聊部分回复剥前缀）
            var effectiveGroupContext: GroupChatContext? = null
            try {
                effectiveGroupContext = resolveGroupContext(ownerId, characterId, sessionId, groupContext)
                requestAndPersistReply(
                    request =
                        GenerationRequest(
                            ownerId = ownerId,
                            characterId = characterId,
                            sessionId = sessionId,
                            userMessage = message,
                            userMessageId = msgId,
                            groupContext = effectiveGroupContext,
                        ),
                    sb = sb,
                    onPartial = onPartial,
                )
            } catch (e: CancellationException) {
                // 用户主动停止生成：不同于网络失败，不回滚用户消息。
                // 已收到部分回复则落库并回写计数，然后向上抛出取消。
                // 取消路径统一（跨代理契约 3）：群聊先做与成功路径 persistAssistantReply 相同的
                // splitThinking + parseGroupSpeaker 归属解析再落库；classic 行为不变（原文落库）。
                // effectiveGroupContext 尚未构建时（取消发生在提示词组装前）按会话兜底重建
                if (sb.isNotEmpty()) {
                    val cancelSpeakerNames =
                        effectiveGroupContext?.speakerNames
                            ?: loadGroupContext(ownerId, characterId, sessionId)?.speakerNames
                    persistPartialReplyOnCancel(
                        partialReply = sb.toString(),
                        scope = scope,
                        speakerNames = cancelSpeakerNames,
                    )
                }
                throw e
            } catch (e: Exception) {
                // LLM 调用/收尾失败：保留已落库的用户消息（本地写入已成功，用户重发即可重试），
                // 不把"远端生成失败"当"本地写入失败"回滚。会话计数/标题已随用户消息落库，
                // 保留后天然一致；已异步写入的向量因消息仍在而保持有效。
                android.util.Log.e("ChatRepository", "sendMessage generation failed, user message kept: $msgId", e)
                throw e
            }
        }
    }

    /**
     * 一次共享生成请求的全部定位参数（sendMessage / generateReply 各自构造，与 SessionScope
     * 同思路收对象治 LongParameterList）。
     */
    private data class GenerationRequest(
        val ownerId: String,
        val characterId: String,
        val sessionId: String,
        val userMessage: String,
        val userMessageId: String?,
        val groupContext: GroupChatContext?,
    )

    /**
     * 「请求 LLM + 落库回复」共享生成路径（sendMessage 与 generateReply 复用，纯提取重构）：
     * LLM 配置校验（未配置抛错——与提取前一致，由调用方上报错误并保留已落库的用户消息）→
     * 提示词装配 → GenerationStarted/Ended 严格配对发射 → collectReply 流式收集 →
     * persistAssistantReply 公共尾部（Append 语义：计数 +1 + 记忆提取）。
     *
     * 配对语义与提取前一致：Started 发出后，collectReply/persistAssistantReply 成功、失败
     * 或取消都在 finally 补发 Ended（酒馆助手 generate 契约要求失败也成对发射）。
     * 取消/异常向上抛出，由调用方按各自语义处理（sendMessage 保留用户消息、取消时落库部分
     * 回复；generateReply 落库部分回复、无用户消息可保留）。
     */
    private suspend fun requestAndPersistReply(
        request: GenerationRequest,
        sb: StringBuilder,
        onPartial: ((String) -> Unit)?,
    ): Message {
        val llmConfig = loadLlmConfig(request.sessionId)
        if (llmConfig.baseUrl.isBlank() || llmConfig.apiKey.isBlank()) {
            throw Exception("LLM 未配置：请在设置中配置 API 密钥")
        }
        // 装配走 buildPromptTrace（buildPrompt 本就是它的 segments.map { it.message }，逐字节等价），
        // 拿到 trace 是为了在回复落库后发布「本轮注入的记忆」事件（发送时那一次装配的清单）
        val promptTrace =
            PromptBuilder.buildPromptTrace(
                db,
                PromptBuilder.PromptRequest(
                    ownerId = request.ownerId,
                    characterId = request.characterId,
                    sessionId = request.sessionId,
                    userMessage = request.userMessage,
                    currentMessageId = request.userMessageId,
                    groupContext = request.groupContext,
                    contextTokenLimitOverride = llmConfig.contextTokenLimit,
                ),
            )
        val promptMessages = promptTrace.segments.map { it.message }
        TavernEventBus.emit(TavernEvent.GenerationStarted(request.sessionId))
        try {
            collectReply(llmConfig, promptMessages, sb, onPartial)
            // 公共尾部：群聊归属解析 + 落库 + 向量化 + 计数回写 + 记忆提取
            // （classic 时 speakerNames 为 null，归属/内容与改动前逐字节一致）
            val persisted =
                persistAssistantReply(
                    fullReply = sb.toString(),
                    scope = SessionScope(request.ownerId, request.characterId, request.sessionId),
                    speakerNames = request.groupContext?.speakerNames,
                    mode =
                        ReplyTailMode.Append(
                            userMessageForMemory = request.userMessage,
                            userMessageId = request.userMessageId,
                        ),
                )
            // 回复成功落库才发布；取消/失败路径没落库，事件对不存在的消息没有意义
            if (persisted.persisted) {
                publishInjectedMemoriesIfAny(
                    promptTrace = promptTrace,
                    ownerId = request.ownerId,
                    sessionId = request.sessionId,
                    assistantMessageId = persisted.message.id,
                )
            }
            return persisted.message
        } finally {
            // 成功/失败/取消统一在此收尾，与 GenerationStarted 严格配对
            TavernEventBus.emit(TavernEvent.GenerationEnded(request.sessionId))
        }
    }

    // 群聊上下文解析（sendMessage / generateReply 共用）：VM 已传 groupContext 时直接使用；
    // 未传时按会话 mode + 参与者列表查角色名。参与者空名单兜底（minor 修复）：VM 首帧竞态
    // 可能传入 speakerNames 为空 map 的 groupContext（参与者尚未加载完成），此时按会话重建
    // 一次，防止整轮群聊退化为无说话方表（历史无前缀、回复无法归属）。
    private suspend fun resolveGroupContext(
        ownerId: String,
        characterId: String,
        sessionId: String,
        groupContext: GroupChatContext?,
    ): GroupChatContext? {
        var effective = groupContext ?: loadGroupContext(ownerId, characterId, sessionId)
        if (effective?.speakerNames?.isEmpty() == true) {
            effective = loadGroupContext(ownerId, characterId, sessionId) ?: effective
        }
        return effective
    }

    /**
     * 酒馆助手 generate 兼容入口（TavernHelper.generate()）：不插入用户消息、不改会话标题，
     * 直接以当前会话历史请求一次 LLM 回复并经共享路径落库（自动推进类玩法的核心）。
     * 与 sendMessage 共用 [requestAndPersistReply]：GenerationStarted/Ended 严格配对——
     * 离线或失败同样成对发射（失败在异常抛出前补 Ended），脚本可据此复位"生成中"状态。
     * 记忆提取走 Append 尾部但无用户消息参与（与 continueGroupChat 同语义）。
     * 取消语义与 continueGroupChat 一致：已收到的部分回复仍落库后上抛取消。
     */
    suspend fun generateReply(
        ownerId: String,
        characterId: String,
        sessionId: String,
        onPartial: ((String) -> Unit)? = null,
        groupContext: GroupChatContext? = null,
    ): Message =
        withContext(Dispatchers.IO) {
            val scope = SessionScope(ownerId, characterId, sessionId)
            val effectiveGroupContext = resolveGroupContext(ownerId, characterId, sessionId, groupContext)
            val sb = StringBuilder()
            try {
                requestAndPersistReply(
                    request =
                        GenerationRequest(
                            ownerId = ownerId,
                            characterId = characterId,
                            sessionId = sessionId,
                            // 无新用户消息：PromptBuilder 对空白 userMessage 不追加「当前消息」段
                            userMessage = "",
                            userMessageId = null,
                            groupContext = effectiveGroupContext,
                        ),
                    sb = sb,
                    onPartial = onPartial,
                )
            } catch (e: CancellationException) {
                // 与 continueGroupChat 同语义：用户停止生成时已收到的部分回复仍落库（无回滚链）
                if (sb.isNotEmpty()) {
                    persistPartialReplyOnCancel(
                        partialReply = sb.toString(),
                        scope = scope,
                        speakerNames = effectiveGroupContext?.speakerNames,
                    )
                }
                throw e
            }
        }

    /**
     * 群聊推动（跨代理契约 4）：不插入用户消息，注入系统级推动语让最合适的下一位角色接话。
     * 回复归属解析/落库/向量化/会话计数回写与 sendMessage 共用 persistAssistantReply 公共尾部。
     *
     * @param worldBookId 预留参数（与 sendMessage 一致，实际世界书由 PromptBuilder 按会话/角色解析）
     *
     * 函数体在会话锁改造前即为 61 行（阈值 60），仅超 1 行；拆分取消/异常路径风险高于收益，豁免。
     */
    @Suppress("LongMethod")
    suspend fun continueGroupChat(
        ownerId: String,
        characterId: String,
        sessionId: String,
        worldBookId: String = "",
        onPartial: ((String) -> Unit)? = null,
    ): Message {
        return withContext(Dispatchers.IO) {
            // 仅群聊会话可推动；classic 会话直接报错（UI 由 groupMode 门控，此处双保险）
            val groupContext =
                loadGroupContext(ownerId, characterId, sessionId)
                    ?: error("会话不存在或不是群聊模式，无法推动群聊")
            var insertedAssistantId: String? = null
            val scope = SessionScope(ownerId, characterId, sessionId)
            val sb = StringBuilder()
            try {
                val llmConfig = loadLlmConfig(sessionId)
                check(llmConfig.baseUrl.isNotBlank() && llmConfig.apiKey.isNotBlank()) {
                    "LLM 未配置：请在设置中配置 API 密钥"
                }
                val promptTrace =
                    PromptBuilder.buildPromptTrace(
                        db,
                        PromptBuilder.PromptRequest(
                            ownerId = ownerId,
                            characterId = characterId,
                            sessionId = sessionId,
                            // 无新用户消息；推动语作为 system 注入（groupNudge 非 null 时 PromptBuilder 不追加用户消息）
                            userMessage = "",
                            groupContext = groupContext,
                            groupNudge = GROUP_CONTINUE_NUDGE,
                            contextTokenLimitOverride = llmConfig.contextTokenLimit,
                        ),
                    )
                collectReply(llmConfig, promptTrace.segments.map { it.message }, sb, onPartial)
                // 公共尾部：归属解析/落库/计数回写与 sendMessage 完全一致；本轮无用户消息参与记忆提取
                val assistantMsg =
                    persistAssistantReply(
                        fullReply = sb.toString(),
                        scope = scope,
                        speakerNames = groupContext.speakerNames,
                        mode = ReplyTailMode.Append(userMessageForMemory = "", userMessageId = null),
                    )
                insertedAssistantId = assistantMsg.message.id
                if (assistantMsg.persisted) {
                    publishInjectedMemoriesIfAny(promptTrace, ownerId, sessionId, assistantMsg.message.id)
                }

                return@withContext assistantMsg.message
            } catch (e: CancellationException) {
                // 用户主动停止生成：已收到部分回复则落库并回写计数。
                // 取消路径统一（跨代理契约 3）：群聊部分回复先做与 persistAssistantReply 一致的
                // splitThinking + parseGroupSpeaker 归属解析再落库（复用 persistPartialReplyOnCancel）
                if (sb.isNotEmpty()) {
                    persistPartialReplyOnCancel(
                        partialReply = sb.toString(),
                        scope = scope,
                        speakerNames = groupContext.speakerNames,
                    )
                }
                throw e
            } catch (e: Exception) {
                // LLM 调用或收尾失败：无用户消息可回滚，仅删除已插入的助手回复并按真实行数重算计数。
                // Room 删除放进会话锁（同 sendMessage 回滚的理由）
                SessionMutationLocks.withSessionLock(sessionId) {
                    db.withTransaction {
                        insertedAssistantId?.let { db.messageDao().deleteById(it) }
                        val sessionForRollback = db.sessionDao().get(sessionId, ownerId, characterId)
                        if (sessionForRollback != null) {
                            db.sessionDao().upsert(
                                sessionForRollback.copy(
                                    messageCount = db.messageDao().getBySession(sessionId, ownerId).first().size,
                                ),
                            )
                        }
                    }
                }
                throw e
            }
        }
    }

    suspend fun undoLastMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
    ) {
        withContext(Dispatchers.IO) {
            // 事务保证删除与计数回写原子完成，避免中途失败导致计数漂移。
            // 放进会话锁：删除源消息与抽取保存的版本复核 + 落库临界区互斥
            val deletedMessageId =
                SessionMutationLocks.withSessionLock(sessionId) {
                    db.withTransaction {
                        val messages = db.messageDao().getBySession(sessionId, ownerId).first()
                        if (messages.isNotEmpty()) {
                            db.messageDao().deleteById(messages.last().id)
                            val session = db.sessionDao().get(sessionId, ownerId, characterId)
                            if (session != null) {
                                db.sessionDao().upsert(session.copy(messageCount = messages.size - 1))
                            }
                        }
                        messages.lastOrNull()?.id
                    }
                }
            deletedMessageId?.let { deleteMessageVectors(it) }
            val remainingIds = db.messageDao().getBySession(sessionId, ownerId).first().mapTo(HashSet()) { it.id }
            prunePendingExtractionTurns(sessionId, remainingIds)
            val followUps =
                SessionMutationLocks.withSessionLock(sessionId) {
                    invalidateOrphanedMemoriesLocked(ownerId, sessionId)
                }
            structuredMemoryRepo.runVectorFollowUps(followUps)
        }
    }

    suspend fun backtrackToMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageId: String,
    ) {
        withContext(Dispatchers.IO) {
            val messages = db.messageDao().getBySession(sessionId, ownerId).first()
            val idx = messages.indexOfFirst { it.id == messageId }
            if (idx >= 0) {
                // 放进会话锁：截断删除源消息与抽取保存的版本复核 + 落库临界区互斥
                SessionMutationLocks.withSessionLock(sessionId) {
                    db.messageDao().deleteAfter(sessionId, messageId, ownerId)
                }
                messages.drop(idx + 1).forEach { deleteMessageVectors(it.id) }
                prunePendingExtractionTurns(sessionId, messages.take(idx + 1).mapTo(HashSet()) { it.id })
                val followUps =
                    SessionMutationLocks.withSessionLock(sessionId) {
                        invalidateOrphanedMemoriesLocked(ownerId, sessionId)
                    }
                structuredMemoryRepo.runVectorFollowUps(followUps)
            }
        }
    }

    /**
     * 编辑任意一条消息的主文本（长按菜单「编辑」）：只改 content，保留 id/role/createdAt/
     * swipes/thinking 等其余字段（读出实体后 copy）；行数不变，会话 messageCount 不回写。
     *
     * 同 id 内容变更的落库与换 swipe/续写同构：Room upsert 放进会话锁，与抽取保存的
     * 版本复核互斥（编辑后签名失配的轮次会在保存时被整轮作废）；锁内复查会话与目标消息
     * 仍在——已删则放弃。向量一致性留锁外：先 deleteMessageVectors 清旧向量（登记删除
     * 意图兜底在途 embedding），再后台重建新向量——user/assistant 两类消息都有对应的
     * 恢复入口（storeUserMessageVector / storeAssistantMessageVector，恢复器统一以 Room
     * 当前版本为正文来源），因此编辑后两个角色都重建向量，不做"仅清理"的降级。
     */
    suspend fun editMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageId: String,
        newContent: String,
    ) {
        withContext(Dispatchers.IO) {
            val edited =
                SessionMutationLocks.withSessionLock(sessionId) {
                    val session = db.sessionDao().getById(sessionId)
                    if (session == null || session.ownerId != ownerId) return@withSessionLock null
                    val entity =
                        db.messageDao().getById(messageId, sessionId, ownerId)
                            ?: return@withSessionLock null
                    db.messageDao().upsert(entity.copy(content = newContent))
                    entity.copy(content = newContent)
                } ?: return@withContext
            deleteMessageVectors(messageId)
            backgroundScope.launch {
                if (edited.role == "user") {
                    storeUserMessageVector(
                        content = newContent,
                        ownerId = ownerId,
                        characterId = edited.characterId.ifBlank { characterId },
                        sessionId = sessionId,
                        messageId = messageId,
                    )
                } else {
                    storeAssistantMessageVector(
                        content = newContent,
                        ownerId = ownerId,
                        characterId = edited.characterId.ifBlank { characterId },
                        sessionId = sessionId,
                        messageId = messageId,
                        // 同一条消息正文被覆盖，属替换而非新增：不解除删除意图的话新向量会被压住
                        replacePrevious = true,
                    )
                }
            }
        }
    }

    /**
     * 删除任意单条消息（长按菜单「删除」）：与「撤回」（仅末条 user）、「回溯到这里」
     * （删目标之后全部）并存的第三种删除粒度。
     *
     * 事务保证单条删除与计数自愈回写原子完成（计数按真实行数重算，不依赖增量加减，
     * 同 persistAssistantReply 的 Replace 尾部）；放进会话锁（同 undoLastMessage 的理由）。
     * 向量删除留在锁外——删除意图机制（addIfAllowed 提交时闸门）兜底在途写入；
     * 待抽取缓冲同步修剪：引用了已删消息的轮次整轮剔除。
     */
    suspend fun deleteMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageId: String,
    ) {
        withContext(Dispatchers.IO) {
            val deleted =
                SessionMutationLocks.withSessionLock(sessionId) {
                    db.withTransaction {
                        val target = db.messageDao().getById(messageId, sessionId, ownerId)
                        if (target == null) {
                            false
                        } else {
                            db.messageDao().deleteById(messageId)
                            val session = db.sessionDao().get(sessionId, ownerId, characterId)
                            if (session != null) {
                                db.sessionDao().upsert(
                                    session.copy(
                                        messageCount =
                                            db.messageDao().getBySession(sessionId, ownerId).first().size,
                                    ),
                                )
                            }
                            true
                        }
                    }
                }
            if (!deleted) return@withContext
            deleteMessageVectors(messageId)
            val remainingIds =
                db.messageDao().getBySession(sessionId, ownerId).first().mapTo(HashSet()) { it.id }
            prunePendingExtractionTurns(sessionId, remainingIds)
            val followUps =
                SessionMutationLocks.withSessionLock(sessionId) {
                    invalidateOrphanedMemoriesLocked(ownerId, sessionId)
                }
            structuredMemoryRepo.runVectorFollowUps(followUps)
        }
    }

    suspend fun regenerateMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageId: String,
        onPartial: ((String) -> Unit)? = null,
    ) {
        withContext(Dispatchers.IO) {
            val msg = db.messageDao().getById(messageId, sessionId, ownerId) ?: return@withContext
            if (msg.role != "assistant") return@withContext
            val scope = SessionScope(ownerId, characterId, sessionId)

            // 先取上下文与配置，任何删除都在拿到新回复成功之后，避免旧消息丢失而新回复没来
            // （会话级读取：群聊 NPC 消息与主角色消息同窗，均在可追溯的用户消息范围内）
            val userMessages = db.messageDao().getBySession(sessionId, ownerId).first()
            val lastUserMsg =
                userMessages.lastOrNull { it.role == "user" }
                    ?: throw IllegalStateException("没有可重新生成的用户消息")
            val llmConfig = loadLlmConfig(sessionId)
            if (llmConfig.baseUrl.isBlank() || llmConfig.apiKey.isBlank()) {
                throw IllegalStateException("LLM 未配置：请在设置中配置 API 密钥")
            }

            // 群聊对齐（跨代理契约 4）：group 会话按 loadGroupContext 构建群聊上下文传 buildPrompt，
            // 提示词行为（规范块、历史说话方前缀、当前消息前缀）与 sendMessage/continueGroupChat 一致；
            // classic 会话 groupContext 为 null，提示词与改动前完全一致
            val session = db.sessionDao().get(sessionId, ownerId, characterId)
            val groupContext =
                if (session?.mode == SESSION_MODE_GROUP) {
                    loadGroupContext(ownerId, characterId, sessionId)
                } else {
                    null
                }

            // excludeFromMessageId：截断目标消息及其之后的历史，
            // 保证正要被替换的旧回复不进入上下文（否则模型会复述旧答案）
            val promptTrace =
                PromptBuilder.buildPromptTrace(
                    db,
                    PromptBuilder.PromptRequest(
                        ownerId = ownerId,
                        characterId = characterId,
                        sessionId = sessionId,
                        userMessage = lastUserMsg.content,
                        currentMessageId = lastUserMsg.id,
                        excludeFromMessageId = messageId,
                        groupContext = groupContext,
                        contextTokenLimitOverride = llmConfig.contextTokenLimit,
                    ),
                )
            val prompt = promptTrace.segments.map { it.message }
            val sb = StringBuilder()
            val replacedMessageIds =
                userMessages
                    .dropWhile { it.id != messageId }
                    .map { it.id }
            // 生成事件配对补齐（P2）：regenerate 直接 collectReply 不经 requestAndPersistReply，
            // 全程不发射 generation_started/ended——页面脚本与脚本包监听收不到。对齐共享路径
            // 语义：进入收集前 Started；成功/失败/取消（finally）Ended 严格成对（含落库，
            // ended 监听方读到的是已落库的新回复）；取消时部分回复落库的既有逻辑不动。
            TavernEventBus.emit(TavernEvent.GenerationStarted(sessionId))
            try {
                try {
                    collectReply(llmConfig, prompt, sb, onPartial)
                } catch (e: CancellationException) {
                    // 用户主动停止重新生成：不触发失败回滚。
                    // 已收到部分回复则按替换事务落库（群聊先做与成功路径一致的归属解析，
                    // 复用 persistPartialReplyOnCancel，勿复制粘贴）；空则直接上抛取消。
                    if (sb.isNotEmpty()) {
                        persistPartialReplyOnCancel(
                            partialReply = sb.toString(),
                            scope = scope,
                            speakerNames = groupContext?.speakerNames,
                            replaceFromMessageId = messageId,
                        )
                    }
                    throw e
                }

                // 成功拿到新回复：落库复用 persistAssistantReply 公共尾部（跨代理契约 4）——
                // 归属解析 + 替换事务（删目标及其后、落新消息、按真实行数回写计数）+ 向量化。
                // 已知残留：被替换的旧消息向量没有按消息删除的接口，暂无法清理（见 ROADMAP 向量双写一致性问题）
                val persisted =
                    persistAssistantReply(
                        fullReply = sb.toString(),
                        scope = scope,
                        speakerNames = groupContext?.speakerNames,
                        mode = ReplyTailMode.Replace(fromMessageId = messageId),
                    )
                replacedMessageIds.forEach { deleteMessageVectors(it) }
                // 替换语义：落库的是一条**新 id** 的消息，事件按新消息发布（旧消息的标记随之失效——
                // 旧 id 已不在消息流里，映射里的旧条目自然不可达）
                if (persisted.persisted) {
                    publishInjectedMemoriesIfAny(promptTrace, ownerId, sessionId, persisted.message.id)
                }
            } finally {
                // 成功/失败/取消统一在此收尾，与 GenerationStarted 严格成对
                TavernEventBus.emit(TavernEvent.GenerationEnded(sessionId))
            }
        }
    }

    suspend fun continueMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        onPartial: ((String) -> Unit)? = null,
    ) {
        withContext(Dispatchers.IO) {
            val messages = db.messageDao().getBySession(sessionId, ownerId).first()
            val target =
                messages.lastOrNull { it.role == "assistant" }
                    ?: error("没有可继续的助手消息")
            val lastUser =
                messages.lastOrNull { it.role == "user" && it.createdAt < target.createdAt }
                    ?: error("没有可继续的用户消息")
            val config = loadLlmConfig(sessionId)
            check(config.baseUrl.isNotBlank() && config.apiKey.isNotBlank()) { "LLM 未配置：请在设置中配置 API 密钥" }
            val promptTrace =
                PromptBuilder.buildPromptTrace(
                    db,
                    PromptBuilder.PromptRequest(
                        ownerId = ownerId,
                        characterId = characterId,
                        sessionId = sessionId,
                        userMessage = "请自然地继续上一条助手回复，不要重复已经说过的内容。",
                        groupContext = loadGroupContext(ownerId, characterId, sessionId),
                        contextTokenLimitOverride = config.contextTokenLimit,
                    ),
                )
            val prompt = promptTrace.segments.map { it.message }
            val sb = StringBuilder()
            try {
                collectReply(config, prompt, sb, onPartial)
            } catch (e: CancellationException) {
                if (sb.isNotEmpty()) appendContinuation(target, sb.toString(), ownerId, characterId, sessionId)
                throw e
            }
            // 续写是同一条消息（target.id）的内容合并：合并成功落库后按同 id 发布注入事件
            if (appendContinuation(target, sb.toString(), ownerId, characterId, sessionId)) {
                publishInjectedMemoriesIfAny(promptTrace, ownerId, sessionId, target.id)
            }
        }
    }

    // 本函数的体量/分支在会话锁改造前已超阈值；拆分需要改动取消路径与 swipe 生成路径的
    // 控制流（安全风险高于收益），豁免并在后续专项重构中处理。
    @Suppress("LongMethod", "LongParameterList", "CyclomaticComplexMethod")
    suspend fun swipeMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageId: String,
        direction: String,
        onPartial: ((String) -> Unit)? = null,
    ) {
        withContext(Dispatchers.IO) {
            val entity =
                requireNotNull(db.messageDao().getById(messageId, sessionId, ownerId)) { "消息不存在" }
            require(entity.role == "assistant") { "只有助手消息支持 swipe" }
            val existing = decodeStringList(entity.swipesJson).ifEmpty { listOf(entity.content) }.toMutableList()
            val thinkingSwipes = decodeStringList(entity.thinkingSwipesJson).toMutableList()
            val currentIndex = entity.swipeIndex.coerceIn(0, existing.lastIndex)
            // Keep imported/legacy swipe arrays index-aligned with their thinking text.
            while (thinkingSwipes.size < existing.size) {
                val index = thinkingSwipes.size
                thinkingSwipes += if (index == currentIndex) entity.thinking.orEmpty() else ""
            }
            if (thinkingSwipes.size > existing.size) {
                thinkingSwipes.subList(existing.size, thinkingSwipes.size).clear()
            }
            val step = if (direction.equals("left", ignoreCase = true)) -1 else 1
            val nextIndex = currentIndex + step
            if (nextIndex in existing.indices) {
                // 换 swipe 是"同 id 消息内容变更"：Room upsert 放进会话锁，与抽取保存的
                // 版本复核互斥（签名失配的轮次会在保存时被整轮作废）；锁内复查会话仍在——
                // 删除方先拿到锁则放弃写入，不复活已删数据。
                // 向量删除/重写留在锁外——删除意图机制（addIfAllowed 提交时闸门）兜底在途写入。
                val persisted =
                    SessionMutationLocks.withSessionLock(sessionId) {
                        val session = db.sessionDao().getById(sessionId)
                        if (session == null || session.ownerId != ownerId) return@withSessionLock false
                        db.messageDao().upsert(
                            entity.copy(
                                content = existing[nextIndex],
                                thinking = thinkingSwipes.getOrNull(nextIndex).orEmpty().ifBlank { null },
                                swipeIndex = nextIndex,
                                swipesJson = encodeStringList(existing),
                                thinkingSwipesJson = encodeStringList(thinkingSwipes),
                            ),
                        )
                        true
                    }
                if (!persisted) return@withContext
                deleteMessageVectors(messageId)
                storeAssistantMessageVector(
                    existing[nextIndex],
                    ownerId,
                    entity.characterId.ifBlank { characterId },
                    sessionId,
                    messageId,
                )
                return@withContext
            }
            val lastUser =
                db.messageDao().getBySession(sessionId, ownerId).first()
                    .lastOrNull { it.role == "user" && it.createdAt < entity.createdAt }
                    ?: error("没有可用于生成替代回复的用户消息")
            val config = loadLlmConfig(sessionId)
            check(config.baseUrl.isNotBlank() && config.apiKey.isNotBlank()) { "LLM 未配置：请在设置中配置 API 密钥" }
            val promptTrace =
                PromptBuilder.buildPromptTrace(
                    db,
                    PromptBuilder.PromptRequest(
                        ownerId = ownerId,
                        characterId = characterId,
                        sessionId = sessionId,
                        userMessage = lastUser.content,
                        currentMessageId = lastUser.id,
                        excludeFromMessageId = messageId,
                        groupContext = loadGroupContext(ownerId, characterId, sessionId),
                        contextTokenLimitOverride = config.contextTokenLimit,
                    ),
                )
            val prompt = promptTrace.segments.map { it.message }
            val sb = StringBuilder()
            try {
                collectReply(config, prompt, sb, onPartial)
            } catch (e: CancellationException) {
                // A stopped swipe still owns a valid partial candidate. Persist it
                // before propagating cancellation so Room and the UI stay aligned.
                if (sb.isNotEmpty()) {
                    val (partialContent, partialThinking, partialCharacterId) =
                        resolveReplyAttribution(
                            sb.toString(),
                            loadGroupContext(ownerId, characterId, sessionId)?.speakerNames,
                            characterId,
                        )
                    if (partialContent.isNotBlank() || !partialThinking.isNullOrBlank()) {
                        persistSwipeCandidate(
                            entity,
                            existing,
                            thinkingSwipes,
                            step,
                            partialContent,
                            partialThinking,
                            partialCharacterId,
                            ownerId,
                            characterId,
                            sessionId,
                        )
                    }
                }
                throw e
            }
            val (newContent, newThinking, storedCharacterId) =
                resolveReplyAttribution(
                    sb.toString(),
                    loadGroupContext(ownerId, characterId, sessionId)?.speakerNames,
                    characterId,
                )
            if (newContent.isBlank() && newThinking.isNullOrBlank()) return@withContext
            // swipe 是同一条消息（entity.id）的新候选：候选成功落库后按同 id 发布注入事件
            // （取消路径落库的部分候选不发布——本轮没有完整生成，见 persistPartialReplyOnCancel 同语义）
            if (
                persistSwipeCandidate(
                    entity,
                    existing,
                    thinkingSwipes,
                    step,
                    newContent,
                    newThinking,
                    storedCharacterId,
                    ownerId,
                    characterId,
                    sessionId,
                )
            ) {
                publishInjectedMemoriesIfAny(promptTrace, ownerId, sessionId, entity.id)
            }
        }
    }

    // 参数即一条 swipe 候选落库所需的全部上下文（收对象只会把同一批字段在调用方再拼一遍），
    // 函数先于本轮改造存在，豁免。

    /**
     * 一条 swipe 候选落库。@return 是否真的写进了库（会话/目标消息已消失则整段放弃，
     * 调用方据此决定是否发布「本轮注入的记忆」事件）。
     */
    @Suppress("LongParameterList")
    private suspend fun persistSwipeCandidate(
        entity: MessageEntity,
        existing: MutableList<String>,
        thinkingSwipes: MutableList<String>,
        step: Int,
        content: String,
        thinking: String?,
        storedCharacterId: String,
        ownerId: String,
        characterId: String,
        sessionId: String,
    ): Boolean {
        if (step > 0) {
            existing += content
            thinkingSwipes += thinking.orEmpty()
        } else {
            existing.add(0, content)
            thinkingSwipes.add(0, thinking.orEmpty())
        }
        while (thinkingSwipes.size < existing.size) thinkingSwipes += ""
        if (thinkingSwipes.size > existing.size) {
            thinkingSwipes.subList(existing.size, thinkingSwipes.size).clear()
        }
        val newIndex = if (step > 0) existing.lastIndex else 0
        // 新生成 swipe 候选落库（同 id 内容变更）：Room upsert 放进会话锁，与抽取保存的
        // 版本复核互斥；锁内复查会话与目标消息仍在（慢 LLM 期间会话可能已被删、消息可能
        // 已被清空/回退）——失效则整段放弃（含向量重写），不复活已删数据。
        // 向量删除/重写留在锁外——删除意图机制兜底在途写入。
        val persisted =
            SessionMutationLocks.withSessionLock(sessionId) {
                val session = db.sessionDao().getById(sessionId)
                if (session == null || session.ownerId != ownerId) return@withSessionLock false
                if (db.messageDao().getById(entity.id, sessionId, ownerId) == null) {
                    return@withSessionLock false
                }
                db.messageDao().upsert(
                    entity.copy(
                        characterId = storedCharacterId,
                        content = content,
                        thinking = thinking,
                        swipesJson = encodeStringList(existing),
                        swipeIndex = newIndex,
                        thinkingSwipesJson = encodeStringList(thinkingSwipes),
                    ),
                )
                true
            }
        if (!persisted) return false
        deleteMessageVectors(entity.id)
        storeAssistantMessageVector(
            content = content,
            ownerId = ownerId,
            characterId = storedCharacterId.ifBlank { characterId },
            sessionId = sessionId,
            messageId = entity.id,
            // 这是"同一条消息换了 swipe 内容"的替换写入：上面那次删除会登记删除意图，
            // 不解除的话新 swipe 的向量会被永久压住
            replacePrevious = true,
        )
        return true
    }

    suspend fun clearConversation(
        ownerId: String,
        // 会话级删除以 (owner, session) 为键，主角色不再参与向量过滤（群聊 NPC 向量须一并清除）；
        // 保留参数位以免破坏调用方签名
        @Suppress("UnusedParameter") characterId: String,
        sessionId: String,
    ) {
        withContext(Dispatchers.IO) {
            // 整段放入会话锁：与在途的记忆保存、消息向量化互斥，删除期间不会有新写入落地
            SessionMutationLocks.withSessionLock(sessionId) {
                pendingExtractionStore.discard(sessionId)
                // 与 deleteSession 对称：清空连本会话的结构化记忆一起清掉——
                // 旧记忆留在库里只会被召回注入一个"什么都没发生过"的提示词
                structuredMemoryRepo.deleteMemoriesBySession(ownerId, sessionId)
                // 会话级 MVU 变量随会话清空一并删除（settings 表的 ext.mvu.* 键）
                MvuVariableKeys.deleteSessionKeys(db.settingsDao(), sessionId)
                // 会话级删除：群聊 NPC 消息与主角色消息同属一个归属单元，一并清空
                val messageIds = db.messageDao().idsBySession(sessionId, ownerId)
                db.messageDao().deleteBySession(sessionId, ownerId)
                deleteSessionVectors(ownerId, sessionId, messageIds)
            }
        }
    }

    // 体量因本轮锁内复查从阈值下升到 68 行；合并逻辑（swipes 对齐 + 锁内 upsert）强耦合，
    // 拆分需引入参数对象且收益有限，豁免。
    @Suppress("LongMethod")
    /**
     * 续写合并落库。@return 是否真的写进了库（空续写、会话/目标消息已消失均为 false——
     * 调用方据此决定是否发布「本轮注入的记忆」事件，没落库就不该有标记）。
     */
    private suspend fun appendContinuation(
        target: MessageEntity,
        rawReply: String,
        ownerId: String,
        characterId: String,
        sessionId: String,
    ): Boolean {
        val (continuation, continuationThinking, storedCharacterId) =
            resolveReplyAttribution(
                rawReply,
                loadGroupContext(ownerId, characterId, sessionId)?.speakerNames,
                characterId,
            )
        if (continuation.isBlank() && continuationThinking.isNullOrBlank()) return false
        val mergedContent =
            listOf(target.content.trimEnd(), continuation.trimStart())
                .filter { it.isNotBlank() }
                .joinToString("\n")
        val mergedThinking =
            listOfNotNull(
                target.thinking?.takeIf { it.isNotBlank() },
                continuationThinking,
            ).joinToString("\n\n").ifBlank { null }
        val swipes = decodeStringList(target.swipesJson).toMutableList()
        val thinkingSwipes = decodeStringList(target.thinkingSwipesJson).toMutableList()
        if (swipes.isNotEmpty()) {
            val currentIndex = target.swipeIndex.coerceIn(0, swipes.lastIndex)
            while (thinkingSwipes.size < swipes.size) thinkingSwipes += ""
            if (thinkingSwipes.size > swipes.size) thinkingSwipes.subList(swipes.size, thinkingSwipes.size).clear()
            swipes[currentIndex] = mergedContent
            thinkingSwipes[currentIndex] = mergedThinking.orEmpty()
        }
        // 续写是"同 id 消息内容合并变更"：Room upsert 放进会话锁，与抽取保存的
        // 版本复核互斥；锁内复查会话与目标消息仍在（慢 LLM 期间会话可能已被删、消息可能
        // 已被清空/回退）——失效则整段放弃（含向量重写），不复活已删数据。
        // 向量替换写入留在锁外——删除意图机制兜底在途写入。
        val persisted =
            SessionMutationLocks.withSessionLock(sessionId) {
                val session = db.sessionDao().getById(sessionId)
                if (session == null || session.ownerId != ownerId) return@withSessionLock false
                if (db.messageDao().getById(target.id, sessionId, ownerId) == null) {
                    return@withSessionLock false
                }
                db.messageDao().upsert(
                    target.copy(
                        characterId = storedCharacterId,
                        content = mergedContent,
                        thinking = mergedThinking,
                        swipesJson =
                            if (swipes.isEmpty()) {
                                target.swipesJson
                            } else {
                                encodeStringList(swipes)
                            },
                        thinkingSwipesJson =
                            if (thinkingSwipes.isEmpty()) {
                                target.thinkingSwipesJson
                            } else {
                                encodeStringList(thinkingSwipes)
                            },
                    ),
                )
                true
            }
        if (persisted) {
            deleteMessageVectors(target.id)
            storeAssistantMessageVector(
                content = mergedContent,
                ownerId = ownerId,
                characterId = storedCharacterId,
                sessionId = sessionId,
                messageId = target.id,
                // 同上：继续生成是"合并进同一条消息"，属于替换而非新增
                replacePrevious = true,
            )
            db.sessionDao().get(sessionId, ownerId, characterId)?.let { session ->
                db.sessionDao().upsert(session.copy(updatedAt = java.time.Instant.now().toString()))
            }
        }
        return persisted
    }

    private fun decodeStringList(jsonText: String): List<String> =
        try {
            if (jsonText.isBlank()) emptyList() else Json.decodeFromString<List<String>>(jsonText)
        } catch (_: Exception) {
            emptyList()
        }

    private fun encodeStringList(values: List<String>): String =
        Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()),
            values,
        )

    // 未指定时按全局默认写入显式 true/false（P4 新会话默认开记忆）；调用方传入的显式值优先
    suspend fun createSession(
        ownerId: String,
        characterId: String,
        title: String = "",
        providerId: String = "",
        enableLongTermMemory: Boolean? = null,
        worldBookId: String = "",
    ): String {
        return withContext(Dispatchers.IO) {
            val sessionId = UUID.randomUUID().toString()
            val now = java.time.Instant.now().toString()

            // 如果没有指定 providerId，取 api_configs 默认配置（会话 providerId 存 ApiConfig.id）
            val actualProviderId =
                if (providerId.isBlank()) {
                    db.apiConfigDao().getDefault()?.id ?: ""
                } else {
                    providerId
                }

            val resolvedLtm =
                ChatSettingsResolver.newSessionLongTermMemory(
                    enableLongTermMemory,
                    db.settingsDao().getValue(ChatSettingsResolver.KEY_SESSION_MEMORY_DEFAULT_ON),
                )

            val session =
                SessionEntity(
                    id = sessionId,
                    ownerId = ownerId,
                    characterId = characterId,
                    title = title,
                    createdAt = now,
                    updatedAt = now,
                    messageCount = 0,
                    providerId = actualProviderId,
                    modelId = "",
                    worldBookId = worldBookId,
                    summaryJson = "",
                    enableLongTermMemory = resolvedLtm,
                    participantCharacterIdsJson = SessionEntity.encodeParticipantCharacterIds(listOf(characterId)),
                )
            db.sessionDao().upsert(session)
            sessionId
        }
    }

    suspend fun deleteSession(
        ownerId: String,
        characterId: String,
        sessionId: String,
    ) {
        withContext(Dispatchers.IO) {
            // 整段放入会话锁：与在途的记忆保存（LLM 抽取落库）、消息向量化互斥——
            // 锁内执行期间不会有新写入落地，删除完成后在途任务的锁内复查会发现会话已消失
            SessionMutationLocks.withSessionLock(sessionId) {
                // 待抽取缓冲同步丢弃：源消息都要没了，留着只会在以后 drain 时抽出悬空记忆
                pendingExtractionStore.discard(sessionId)
                // 删除该会话的所有记忆
                db.memoryDao().deleteBySession(ownerId, characterId, sessionId)
                structuredMemoryRepo.deleteMemoriesBySession(ownerId, sessionId)
                // 会话级 MVU 变量随会话一并删除（settings 表的 ext.mvu.* 键），否则已删
                // 会话的变量会永久残留、重建同 id 会话（如备份恢复）还会意外继承旧变量
                MvuVariableKeys.deleteSessionKeys(db.settingsDao(), sessionId)
                val messageIds = db.messageDao().idsBySession(sessionId, ownerId)
                db.vectorMemoryDao().deleteBySession(ownerId, sessionId)
                deleteSessionVectors(ownerId, sessionId, messageIds)
                android.util.Log.d("ChatRepository", "Deleted memories for session: $sessionId")

                // 删除消息和会话（会话级删除，含群聊 NPC 消息）
                db.messageDao().deleteBySession(sessionId, ownerId)
                db.sessionDao().delete(sessionId, ownerId, characterId)
            }
        }
    }

    // --- Helpers ---

    // 收集完整回复：流式开 → SSE 逐增量累计，onPartial 每次回调累计全文供 UI 渲染；流式关 → 整包返回不调 onPartial。
    // sb 由调用方持有（作用域覆盖其 try/catch），取消/异常路径可据此判断并保存部分回复。
    private suspend fun collectReply(
        llmConfig: LlmConfig,
        promptMessages: List<ChatMessage>,
        sb: StringBuilder,
        onPartial: ((String) -> Unit)?,
    ) {
        if (llmConfig.streamingEnabled) {
            val thinking = StringBuilder()
            val content = StringBuilder()
            LlmClient.chatStreamWithThinking(llmConfig, promptMessages).collect { delta ->
                if (!delta.thinking.isNullOrBlank()) thinking.append(delta.thinking)
                if (delta.text.isNotEmpty()) content.append(delta.text)
                sb.replace(0, sb.length, formatReply(content.toString(), thinking.toString()))
                onPartial?.invoke(sb.toString())
            }
        } else {
            val response = LlmClient.chatWithThinking(llmConfig, promptMessages)
            sb.append(formatReply(response.text, response.thinking))
        }
    }

    /** 将协议层分离出的思维链重新编码为现有消息存储格式。 */
    private fun formatReply(
        content: String,
        thinking: String?,
    ): String {
        val cleanThinking = thinking?.trim().orEmpty()
        return if (cleanThinking.isBlank()) {
            content
        } else {
            "<think>\n$cleanThinking\n</think>\n$content"
        }
    }

    /**
     * 执行已注册的回复后处理器链（[ExtensionRegistry.replyPostProcessors]，按 loadingOrder 升序）。
     *
     * 链式语义：上一个处理器的输出是下一个的输入；单处理器抛异常只记日志并沿用上一个输出，
     * 协程取消原样上抛；无注册处理器时零开销、内容逐字节不变。
     */
    @Suppress("TooGenericExceptionCaught") // 处理器边界必须兜住任意扩展异常
    private suspend fun runReplyPostProcessors(
        content: String,
        context: ReplyHookContext,
    ): String {
        var result = content
        for (processor in ExtensionRegistry.replyPostProcessors) {
            try {
                result = processor.process(result, context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ChatRepository", "回复后处理器执行失败（已跳过）：${e.message}", e)
            }
        }
        return result
    }

    /**
     * 回复归属解析公共函数（成功/取消路径共用，避免复制粘贴）：
     * 1) F2.1 回复清洗——提取全部 <think>…</think> 块为思考内容，正文不含 think；
     * 2) 群聊归属解析——对清洗后的回复 parseGroupSpeaker：
     *    命中「名字:」前缀 → 归属说话 NPC（character_id 写为说话者 id）、内容剥前缀；
     *    未命中 → 保持主角色与清洗后原文。
     * 返回 Triple(存储正文, 思考内容, 存储归属角色 id)。
     * classic（speakerNames 为 null）时正文清洗照常、归属保持主角色。
     */
    private fun resolveReplyAttribution(
        fullReply: String,
        speakerNames: Map<String, String>?,
        fallbackCharacterId: String,
    ): Triple<String, String?, String> {
        val (replyContent, replyThinking) = splitThinking(fullReply)
        // 群聊归属 MVP：流式期间气泡按主角色显示原文，完成后才按「名字:」前缀解析真实说话者
        val speaker = speakerNames?.let { parseGroupSpeaker(replyContent, it) }
        return Triple(
            speaker?.strippedContent ?: replyContent,
            replyThinking,
            speaker?.speakerId ?: fallbackCharacterId,
        )
    }

    /**
     * 会话三元组（owner + 主角色 + 会话 id）：消息归属、会话计数回写与记忆提取的公共键。
     * 收拢为单一参数，避免仓库私有落库 API 的参数爆炸（detekt LongParameterList）。
     */
    private data class SessionScope(
        val ownerId: String,
        val characterId: String,
        val sessionId: String,
    )

    /**
     * 回复落库尾部模式：
     * - [Append]（sendMessage / continueGroupChat）：追加语义，携带记忆提取输入
     *   （群聊推动轮无用户消息，userMessageForMemory 传 ""），计数 +1；
     * - [Replace]（regenerateMessage，跨代理契约 4）：替换语义——事务内先删目标及其后的
     *   全部消息再落库，计数按真实行数自愈重算，不做记忆提取（无新用户消息参与）。
     */
    private sealed interface ReplyTailMode {
        data class Append(
            val userMessageForMemory: String,
            val userMessageId: String?,
        ) : ReplyTailMode

        data class Replace(
            val fromMessageId: String,
        ) : ReplyTailMode
    }

    /**
     * 取消路径（sendMessage / continueGroupChat / regenerateMessage）共用的部分回复落库：
     * - 群聊（speakerNames 非 null）：先做与成功路径 persistAssistantReply 一致的
     *   splitThinking + parseGroupSpeaker 归属解析再落库（跨代理契约 3）；
     * - classic（speakerNames 为 null）：保持改动前行为——原文落库、thinking 为空、归属主角色。
     * - 追加场景（replaceFromMessageId 为 null）：直接 upsert 并回写计数 +1；
     * - 替换场景（regenerateMessage）：先删目标及其后的全部消息再落库，计数按真实行数重算，
     *   同一事务内原子完成。
     *
     * 体量在锁改造前已超阈值；Replace/Append 两路径的事务边界是正确性关键，不做纯为缩行的拆分，豁免。
     */
    @Suppress("LongMethod")
    private suspend fun persistPartialReplyOnCancel(
        partialReply: String,
        scope: SessionScope,
        speakerNames: Map<String, String>?,
        replaceFromMessageId: String? = null,
    ) {
        // 调用方全部位于 catch(CancellationException) 内，协程已处于 cancelled 状态：
        // 不切 NonCancellable 的话，函数体内首个挂起点（会话锁 Mutex / Room DAO）会立即
        // 再抛 CancellationException，"部分回复落库"静默失效（2026-11-01 装机实测证实——
        // 慢流中停止生成，已流出的文字既不落库也不消失于 DB，仅 UI 消失）。
        withContext(NonCancellable) {
            persistPartialReplyOnCancelLocked(partialReply, scope, speakerNames, replaceFromMessageId)
        }
    }

    @Suppress("LongMethod")
    private suspend fun persistPartialReplyOnCancelLocked(
        partialReply: String,
        scope: SessionScope,
        speakerNames: Map<String, String>?,
        replaceFromMessageId: String? = null,
    ) {
        val content: String
        val thinking: String?
        val storedCharacterId: String
        if (speakerNames != null) {
            val attribution = resolveReplyAttribution(partialReply, speakerNames, scope.characterId)
            content = attribution.first
            thinking = attribution.second
            storedCharacterId = attribution.third
        } else {
            // 协议层的 reasoning 在收集阶段编码成 <think> 块；取消生成也要清洗并落入独立字段，
            // 避免半截思维链出现在正文气泡中。
            val cleaned = splitThinking(partialReply)
            content = cleaned.first
            thinking = cleaned.second
            storedCharacterId = scope.characterId
        }

        val partialMsg =
            Message(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                content = content,
                thinking = thinking,
                createdAt = java.time.Instant.now().toString(),
                memoryIds = null,
                swipes = null,
                swipeIndex = 0,
            )

        if (replaceFromMessageId != null) {
            // 替换场景：删除旧消息与落库部分回复在同一事务内原子完成，计数按真实行数自愈重算。
            // 事务放进会话锁：删除/替换源消息与抽取保存的版本复核 + 落库临界区互斥；
            // 锁内复查会话仍在——已删则放弃，不复活已删数据
            val persisted =
                SessionMutationLocks.withSessionLock(scope.sessionId) {
                    val sessionNow = db.sessionDao().getById(scope.sessionId)
                    if (sessionNow == null || sessionNow.ownerId != scope.ownerId) {
                        return@withSessionLock false
                    }
                    db.withTransaction {
                        db.messageDao().deleteAfter(scope.sessionId, replaceFromMessageId, scope.ownerId)
                        db.messageDao().deleteById(replaceFromMessageId)
                        db.messageDao().upsert(
                            MessageEntity.fromDomain(partialMsg, scope.sessionId, scope.ownerId, storedCharacterId),
                        )
                        db.sessionDao().get(scope.sessionId, scope.ownerId, scope.characterId)?.let { session ->
                            db.sessionDao().upsert(
                                session.copy(
                                    messageCount =
                                        db.messageDao().getBySession(scope.sessionId, scope.ownerId).first().size,
                                ),
                            )
                        }
                    }
                    true
                }
            if (!persisted) return
            deleteMessageVectors(replaceFromMessageId)
            val followUps =
                SessionMutationLocks.withSessionLock(scope.sessionId) {
                    invalidateOrphanedMemoriesLocked(scope.ownerId, scope.sessionId)
                }
            structuredMemoryRepo.runVectorFollowUps(followUps)
        } else {
            // 追加场景：锁内复查会话仍在才落库（慢生成期间会话可能已被删）
            val persisted =
                SessionMutationLocks.withSessionLock(scope.sessionId) {
                    val sessionNow = db.sessionDao().getById(scope.sessionId)
                    if (sessionNow == null || sessionNow.ownerId != scope.ownerId) {
                        return@withSessionLock false
                    }
                    db.messageDao().upsert(
                        MessageEntity.fromDomain(partialMsg, scope.sessionId, scope.ownerId, storedCharacterId),
                    )
                    true
                }
            if (!persisted) return
            db.sessionDao().get(scope.sessionId, scope.ownerId, scope.characterId)?.let { sessionAfterPartial ->
                db.sessionDao().upsert(
                    sessionAfterPartial.copy(
                        messageCount = sessionAfterPartial.messageCount + 1,
                        updatedAt = partialMsg.createdAt,
                    ),
                )
            }
        }
        storeAssistantMessageVector(
            content = content,
            ownerId = scope.ownerId,
            characterId = storedCharacterId,
            sessionId = scope.sessionId,
            messageId = partialMsg.id,
        )
    }

    /**
     * persistAssistantReply 的返回值：落库的 assistant 消息 + 是否**真的写进了库**。
     * 慢 LLM 期间会话可能已被删，此时返回的消息仅供调用方展示，persisted=false——
     * 「记忆可见」等一切以"消息已存在"为前提的下游动作都必须先看这个标志。
     */
    private data class PersistedReply(
        val message: Message,
        val persisted: Boolean,
    )

    // 体量在会话锁改造前已超阈值（基线吸收）；本轮只改返回值（补 persisted 标志供「记忆可见」
    // 事件判定），替换事务/追加语义与取消路径的控制流不动——拆分风险高于收益，豁免。

    /**
     * sendMessage / continueGroupChat / regenerateMessage 共用的回复落库公共尾部（避免复制粘贴）：
     * 1) 回复清洗（think 块提取）；2) 群聊归属解析（resolveReplyAttribution）；3) 助手消息落库；
     * 4) 向量化；5) 会话计数回写；6) 记忆提取（Append 入缓冲攒批，满批合并抽取；
     * Replace 剔除被覆盖轮次，群聊 MVP 仍归属主角色）。
     *
     * 群聊归属（speakerNames 非 null 时）：对清洗后的回复 parseGroupSpeaker——
     * 命中「名字:」前缀 → character_id 写为说话 NPC id、内容剥前缀；未命中 → 保持主角色与原文。
     * classic（speakerNames 为 null）时归属/内容与改动前完全一致。
     *
     * mode：Append 走完整尾部（计数 +1 + 记忆提取）；Replace（regenerateMessage）在同一事务内
     * 原子完成「删目标及其后的全部消息 → 落新回复 → 按真实行数回写计数」，随后仅向量化。
     */
    @Suppress("LongMethod")
    private suspend fun persistAssistantReply(
        fullReply: String,
        scope: SessionScope,
        speakerNames: Map<String, String>?,
        mode: ReplyTailMode,
    ): PersistedReply {
        // 回复清洗 + 群聊归属解析（与取消路径共用 resolveReplyAttribution）
        val (rawStoredContent, replyThinking, storedCharacterId) =
            resolveReplyAttribution(fullReply, speakerNames, scope.characterId)

        // 扩展钩子：回复后处理链（对标酒馆 regex 扩展的输出替换），落库前逐链处理；
        // 只处理正文、不动思考块。单处理器异常只记日志跳过——扩展故障绝不能弄丢回复
        val storedContent =
            runReplyPostProcessors(
                rawStoredContent,
                ReplyHookContext(scope.ownerId, scope.characterId, scope.sessionId),
            )

        val assistantMsg =
            Message(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                content = storedContent,
                thinking = replyThinking,
                createdAt = java.time.Instant.now().toString(),
                memoryIds = null,
                swipes = null,
                swipeIndex = 0,
            )

        // 会话已删除（慢 LLM 期间）→ 不落库、不向量化、不计数：返回消息仅供 UI 展示已流式内容
        var persisted = false

        when (mode) {
            is ReplyTailMode.Replace -> {
                val replacedIds =
                    db.messageDao().getBySession(scope.sessionId, scope.ownerId).first()
                        .dropWhile { it.id != mode.fromMessageId }
                        .map { it.id }
                // 替换场景：删除旧消息、落库新回复、按真实行数回写计数在同一事务内原子完成
                // （自愈式计数，不依赖增量加减）；失败回滚语义由调用方保证——删除只发生在新回复已到手之后。
                // 事务放进会话锁：删除/替换源消息与抽取保存的版本复核 + 落库临界区互斥；
                // 锁内复查会话仍在（ownerId 匹配）——会话已被删则整段放弃，不复活已删数据
                persisted =
                    SessionMutationLocks.withSessionLock(scope.sessionId) {
                        val sessionNow = db.sessionDao().getById(scope.sessionId)
                        if (sessionNow == null || sessionNow.ownerId != scope.ownerId) {
                            return@withSessionLock false
                        }
                        db.withTransaction {
                            db.messageDao().deleteAfter(scope.sessionId, mode.fromMessageId, scope.ownerId)
                            db.messageDao().deleteById(mode.fromMessageId)
                            db.messageDao().upsert(
                                MessageEntity.fromDomain(
                                    assistantMsg,
                                    scope.sessionId,
                                    scope.ownerId,
                                    storedCharacterId,
                                ),
                            )
                            db.sessionDao().get(scope.sessionId, scope.ownerId, scope.characterId)?.let { session ->
                                db.sessionDao().upsert(
                                    session.copy(
                                        messageCount =
                                            db.messageDao().getBySession(scope.sessionId, scope.ownerId).first().size,
                                    ),
                                )
                            }
                        }
                        true
                    }
                if (persisted) {
                    replacedIds.forEach { deleteMessageVectors(it) }
                    // 重生覆盖：凡引用被删消息的待发轮次整轮剔除（新回复与改动前一致，不进缓冲）
                    val remainingIds =
                        db.messageDao().getBySession(scope.sessionId, scope.ownerId).first()
                            .mapTo(HashSet()) { it.id }
                    prunePendingExtractionTurns(scope.sessionId, remainingIds)
                    val followUps =
                        SessionMutationLocks.withSessionLock(scope.sessionId) {
                            invalidateOrphanedMemoriesLocked(scope.ownerId, scope.sessionId)
                        }
                    structuredMemoryRepo.runVectorFollowUps(followUps)
                }
            }
            is ReplyTailMode.Append -> {
                // 追加场景：纯 INSERT，但慢 LLM 期间会话可能已被删——锁内复查会话仍在才落库
                persisted =
                    SessionMutationLocks.withSessionLock(scope.sessionId) {
                        val sessionNow = db.sessionDao().getById(scope.sessionId)
                        if (sessionNow == null || sessionNow.ownerId != scope.ownerId) {
                            return@withSessionLock false
                        }
                        db.messageDao().upsert(
                            MessageEntity.fromDomain(
                                assistantMsg,
                                scope.sessionId,
                                scope.ownerId,
                                storedCharacterId,
                            ),
                        )
                        true
                    }
            }
        }

        // 会话已删除（慢 LLM 期间）→ 不落库、不向量化、不计数：返回消息仅供 UI 展示已流式内容
        if (persisted) {
            finalizePersistedReply(scope, mode, assistantMsg, storedCharacterId)
            TavernEventBus.emit(
                TavernEvent.MessageReceived(scope.ownerId, scope.characterId, scope.sessionId, assistantMsg.id),
            )
        }

        return PersistedReply(assistantMsg, persisted)
    }

    /**
     * 回复成功落库后的收尾（从 persistAssistantReply 抽出以收敛其圈复杂度）：
     * 向量化 AI 回复 + 会话计数回写 + 记忆抽取攒批。
     * 正文/思考直接取 [assistantMsg]（构建时即 storedContent/replyThinking，逐字节一致）。
     */
    private suspend fun finalizePersistedReply(
        scope: SessionScope,
        mode: ReplyTailMode,
        assistantMsg: Message,
        storedCharacterId: String,
    ) {
        // 3.5. 向量化 AI 回复（异步，不阻塞主流程）——群聊归属实际说话角色
        storeAssistantMessageVector(
            content = assistantMsg.content,
            ownerId = scope.ownerId,
            characterId = storedCharacterId,
            sessionId = scope.sessionId,
            messageId = assistantMsg.id,
        )

        val updatedSession = db.sessionDao().get(scope.sessionId, scope.ownerId, scope.characterId)
        if (updatedSession == null) return
        when (mode) {
            is ReplyTailMode.Append -> {
                // 追加场景：计数 +1 并触发记忆提取
                val sessionAfterReply =
                    updatedSession.copy(
                        messageCount = updatedSession.messageCount + 1,
                        updatedAt = assistantMsg.createdAt,
                    )
                db.sessionDao().upsert(sessionAfterReply)

                // 记忆抽取攒批：本轮入缓冲，满 PendingExtractionStore.BATCH_TURNS 轮合并为一次调用
                // （开场白已经在创建会话时插入，不参与这里的逻辑）。
                // 群聊 MVP：记忆提取仍归属主角色 characterId（按说话者 witness 分账是后续增强）
                enqueueMemoryExtraction(
                    // 与 PromptBuilder 同一运行时闸门：全局回退暂停全部；存量 null 保持关
                    enabled = sessionMemoryRuntimeEnabled(sessionAfterReply),
                    providerId = sessionAfterReply.providerId,
                    userMessage = mode.userMessageForMemory,
                    assistantMessage = assistantMsg.content,
                    ownerId = scope.ownerId,
                    characterId = scope.characterId,
                    sessionId = scope.sessionId,
                    messageIds = listOfNotNull(mode.userMessageId, assistantMsg.id),
                    // 入队快照：各消息正文（content + thinking）的内容签名，
                    // 锁内保存前逐轮核对"未被编辑/重生成篡改"（见 turnContentMatches）
                    messageSignatures =
                        listOfNotNull(
                            mode.userMessageId?.let {
                                messageContentSignature(mode.userMessageForMemory, null)
                            },
                            messageContentSignature(assistantMsg.content, assistantMsg.thinking),
                        ),
                )
            }
            is ReplyTailMode.Replace -> {
                // 替换场景：计数已在替换事务内按真实行数回写，仅刷新 updatedAt
                db.sessionDao().upsert(updatedSession.copy(updatedAt = assistantMsg.createdAt))
            }
        }
    }

    // 群聊上下文兜底构建：VM 已传 groupContext 时直接使用；未传时按会话 mode + 参与者列表查角色名。
    // 非群聊会话（mode != group 或会话不存在）返回 null，classic 路径零影响。
    private suspend fun loadGroupContext(
        ownerId: String,
        characterId: String,
        sessionId: String,
    ): GroupChatContext? {
        val session = db.sessionDao().get(sessionId, ownerId, characterId) ?: return null
        if (session.mode != SESSION_MODE_GROUP) return null
        val speakerNames =
            session
                .participantCharacterIds()
                .mapNotNull { id -> db.characterDao().getById(id)?.let { id to it.name } }
                .toMap()
        return GroupChatContext(speakerNames = speakerNames)
    }

    // F2.1 回复清洗：提取全部 <think>…</think> 块，多段以空行合并为思考内容；
    // 正文为去除全部 think 块后 trim 的结果。无有效思考时 thinking 为 null。
    private fun splitThinking(reply: String): Pair<String, String?> {
        val thinking =
            Regex("(?s)<think>([\\s\\S]*?)</think>").findAll(reply)
                .map { it.groupValues[1].trim() }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
        val content = reply.replace(Regex("(?s)<think>[\\s\\S]*?</think>"), "").trim()
        return content to thinking.ifBlank { null }
    }

    // 统一走 SettingsRepository.getLlmConfig：此前此处另读一套旧键，导致 llm_* 覆盖、
    // 采样预设、超时与重试设置对聊天请求不生效（双源真相 bug）
    // sessionId 非空时应用会话级覆盖：会话在聊天设置里指定的 API 配置
    // （providerId → api_configs；modelId 压过配置默认模型）优先于全局默认配置
    //
    // 发送时的可用性回落（装机实测：绑定只在创建时解析一次，绑上的配置没填密钥时发送
    // 直接报「LLM 未配置」，不会改用库里已有的可用配置）。逐条规则：
    //   规则 1 绑定行存在且可用（有密钥，isExplicitUsableBinding）→ 用绑定（现状不变）；
    //   规则 2 绑定行存在但没密钥——内置默认（早期版本自动绑上的）视同没绑定，进规则 3；
    //          非默认的是用户显式选的，尊重选择原样返回（发送时照旧报「LLM 未配置」）；
    //   规则 3 没绑定（providerId 为空 / 行已删 / 规则 2；sessionId 为 null 的后台调用方
    //          同走此处）→ 默认配置可用用默认（现状不变）；默认不可用回落到第一个填了
    //          密钥的配置（模型仍按会话 modelId 优先）；一个可用的都没有 → 保持默认配置
    //          （发送时照旧报「LLM 未配置」）。
    // 「可用」的口径与创建时绑定共用一处定义（hasUsableApiKey，SessionProviderResolution.kt）。
    private suspend fun loadLlmConfig(sessionId: String? = null): LlmConfig {
        val base = settingsRepo.getLlmConfig()
        val session = sessionId?.let { db.sessionDao().getById(it) }
        val bound =
            session?.providerId
                ?.takeIf { it.isNotBlank() }
                ?.let { db.apiConfigDao().getById(it) }
        // 三段规则选出「最终生效的配置行」；null = 用全局默认 base
        val resolved: ApiConfigEntity? =
            when {
                // 规则 1：显式且可用的绑定（有密钥）直接生效
                isExplicitUsableBinding(bound) -> bound
                // 规则 2：绑定了但没密钥——非默认的是用户显式选的，尊重选择，不回落
                bound != null && !bound.isDefault -> bound
                // 规则 3：没绑定（providerId 空 / 行已删 / 绑的是没密钥的内置默认）——
                // 默认配置可用用默认；否则回落到第一个填了密钥的配置；一个可用的都没有 → null（保持 base）
                else ->
                    if (base.apiKey.isNotBlank()) {
                        null
                    } else {
                        firstUsableProviderId(db.apiConfigDao().getAll())?.let { db.apiConfigDao().getById(it) }
                    }
            }
        return resolved?.let { sessionLlmConfig(it, session) } ?: base
    }

    // 绑定行/回落行 → LlmConfig：模型按会话 modelId 优先（session 为空时用配置自己的模型）
    private suspend fun sessionLlmConfig(
        apiConfig: ApiConfigEntity,
        session: SessionEntity?,
    ): LlmConfig {
        val selected = settingsRepo.getLlmConfig(apiConfig)
        return selected.copy(model = session?.modelId.orEmpty().ifBlank { selected.model })
    }

    /**
     * 会话覆盖后的生效配置（internal：ChatViewModel 的"请求参数"诊断展示需与真实请求同源，
     * 不经此入口拿配置会显示全局默认值，与会话实际使用的模型不一致）
     */
    internal suspend fun effectiveLlmConfig(sessionId: String?): LlmConfig = loadLlmConfig(sessionId)

    /**
     * 消息内容签名：content + thinking 的 SHA-256（hex）。
     *
     * 抽取批次在入队时快照每轮的来源消息签名；LLM 抽取完成、进保存临界区前逐轮核对——
     * 消息被编辑/换 swipe/重生成覆盖（同 id 内容变）或删除（id 消失）都会使轮次失效。
     */
    private fun messageContentSignature(
        content: String,
        thinking: String?,
    ): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest((content + "\u0000" + (thinking ?: "")).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * 抽取批次的版本核对（锁内调用）：
     * - 轮内每条消息必须仍存在；
     * - 入队快照带签名时，每条消息的内容签名必须与快照一致（防"同 id 内容已变"）；
     * - 签名缺失/错位（旧格式持久化数据）退化为只查存在并记 warning。
     *
     * 回退/重生/编辑路径（regenerateMessage、换 swipe 等）删除或替换消息后，已启动抽取
     * 适用同一规则：失配的轮次整轮作废，不信任被污染上下文产出的候选。
     */
    private fun turnContentMatches(
        turn: PendingExtractionTurn,
        liveMessages: Map<String, MessageEntity>,
    ): Boolean {
        if (turn.messageIds.isEmpty()) return true
        val allPresent = turn.messageIds.all { it in liveMessages }
        val signaturesUsable =
            turn.messageSignatures.isNotEmpty() && turn.messageSignatures.size == turn.messageIds.size
        if (!signaturesUsable) {
            android.util.Log.w(
                "ChatRepository",
                "抽取轮签名缺失或错位（旧格式数据），仅校验消息存在性: turnIds=${turn.messageIds.size}",
            )
        }
        // 消息缺失 → 整轮失效；签名缺失/错位（旧格式数据）退化为只查存在；否则逐条比对签名
        val signaturesMatch =
            !signaturesUsable ||
                turn.messageIds.withIndex().all { (index, id) ->
                    val message = liveMessages.getValue(id)
                    messageContentSignature(message.content, message.thinking) ==
                        turn.messageSignatures[index]
                }
        return allPresent && signaturesMatch
    }

    /**
     * 一轮回复入抽取缓冲：攒满 PendingExtractionStore.BATCH_TURNS 轮后排空并合并发起一次后台抽取。
     * 不满一批的尾巴靠 flushPendingMemoryExtractions 兜底（切会话/退出聊天页时调用）。
     *
     * 参数即一轮抽取入队的全部维度（消息签名快照是本轮新增的版本复核维度），
     * 收对象只会把同一批字段在调用方再拼一遍，豁免 LongParameterList。
     */
    @Suppress("LongParameterList")
    private fun enqueueMemoryExtraction(
        enabled: Boolean,
        providerId: String,
        userMessage: String,
        assistantMessage: String,
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageIds: List<String>,
        messageSignatures: List<String>,
    ) {
        if (!enabled) {
            // 长期记忆被关掉：丢弃该会话的待发缓冲——已停用的功能不应在 flush 时又抽一批
            android.util.Log.d("ChatRepository", "Long-term memory disabled for this session")
            pendingExtractionStore.discard(sessionId)
            return
        }

        val batch =
            pendingExtractionStore.enqueue(
                ownerId = ownerId,
                characterId = characterId,
                sessionId = sessionId,
                providerId = providerId,
                turn = PendingExtractionTurn(userMessage, assistantMessage, messageIds, messageSignatures),
            )
        if (batch != null) {
            launchMemoryExtraction(batch)
        } else {
            android.util.Log.d("ChatRepository", "Memory extraction buffered: session=$sessionId")
        }
    }

    /**
     * 排空全部会话的抽取缓冲（不足一批的尾巴也立即抽取）。
     * fire-and-forget：抽取走独立 backgroundScope，可在 ViewModel.onCleared 等不可挂起的时机调用；
     * 缓冲已落盘，进程被强杀也只会丢"最后一次入队"的那一轮（原文仍在消息库）。
     */
    fun flushPendingMemoryExtractions() {
        pendingExtractionStore.drainAll().forEach { launchMemoryExtraction(it) }
    }

    /** 会话被删除/清空时丢弃其缓冲：源消息已不存在，抽出结果的 relatedMessageIds 只会指向悬空 id */
    fun discardPendingMemoryExtractions(sessionId: String) {
        pendingExtractionStore.discard(sessionId)
    }

    /**
     * 消息被撤销/回退/重生覆盖后修剪缓冲：凡引用了已不存在消息的待发轮次整轮剔除——
     * 缺了另一半的对话抽出来也是失真记忆（regenerate 与改动前一致，新回复不进缓冲）。
     */
    private fun prunePendingExtractionTurns(
        sessionId: String,
        remainingMessageIds: Set<String>,
    ) {
        pendingExtractionStore.prune(sessionId, remainingMessageIds)
    }

    /**
     * 启动一批记忆抽取。extract/save 两阶段 + 会话锁 + 版本复核：
     *
     * 1. 抽取（慢，锁外）：LLM 调用纯计算，持锁会卡住删除路径数十秒；
     * 2. 保存（快，锁内）：与 deleteSession/clearConversation 同一把会话锁互斥——
     *    锁内复查会话仍存在，并逐轮核对"消息存在且内容与入队签名一致"；
     *    会话已删 / 轮次全部失效 → **ack 丢弃**（不是 nack：nack 会让已删会话的批次无限重试）；
     *    部分轮次失效 → 整批候选作废，对仍有效轮次重新抽取（锁外），再走一遍本协议；
     * 3. 向量收尾（锁外）：重要性达标的记忆出锁后同步向量摘要（慢 embedding 不占锁，
     *    写前复查源记忆/会话仍在）。
     * 保存失败仍走 nack（网络/磁盘类错误可重试）。
     */
    private fun launchMemoryExtraction(batch: PendingExtractionBatch) {
        backgroundScope.launch {
            try {
                val precheck = precheckExtractionBatch(batch)
                if (precheck !is BatchPrecheck.Proceed) return@launch

                var turnsToExtract = precheck.turns
                var candidates =
                    extractBatchCandidates(batch, turnsToExtract, precheck.config)
                        ?: return@launch

                // 版本复核循环：锁内逐轮核对"消息存在且内容与入队快照一致"。任何一轮失效 →
                // 整批候选作废（不信任被污染上下文产出的记忆），对仍有效轮次重新抽取（锁外），
                // 再走一遍同一互斥协议。每轮循环至少剔除 1 个失效轮次，循环次数有界。
                while (true) {
                    val attempt = saveExtractionBatchUnderLock(batch, turnsToExtract, candidates)

                    // 出锁后：慢 embedding 不占用会话锁；runVectorFollowUps 写前会复查
                    // 源记忆/会话仍存在（复查失败放弃——向量是可重建投影，Room 才是权威）
                    structuredMemoryRepo.runVectorFollowUps(attempt.vectorFollowUps)

                    val nextTurns = attempt.reextractTurns ?: return@launch
                    turnsToExtract = nextTurns
                    candidates =
                        extractBatchCandidates(batch, turnsToExtract, precheck.config)
                            ?: return@launch
                }
            } catch (e: Exception) {
                android.util.Log.e("ChatRepository", "Memory extraction failed: ${e.message}", e)
                pendingExtractionStore.nack(batch.batchId)
            }
        }
    }

    /** 批次前置筛选结果：[Proceed] 继续抽取；[Acked]/[Nacked] 表示批次已被处置，调用方直接结束 */
    private sealed interface BatchPrecheck {
        class Proceed(
            val turns: List<PendingExtractionTurn>,
            val config: LlmConfig,
        ) : BatchPrecheck

        data object Acked : BatchPrecheck

        data object Nacked : BatchPrecheck
    }

    /**
     * 锁外的粗筛：会话已删 / 无有效轮次 → ack；配置暂缺 → nack（保留批次待重试）。
     * 删除/回滚可能发生在批次排队之后，只把仍存在的消息轮次交给 LLM，
     * 避免已删除会话在重启后重新生成长期记忆。
     */
    private suspend fun precheckExtractionBatch(batch: PendingExtractionBatch): BatchPrecheck {
        val session = db.sessionDao().getById(batch.sessionId)
        val remainingMessageIds =
            db.messageDao()
                .getBySession(batch.sessionId, batch.ownerId)
                .first()
                .mapTo(mutableSetOf()) { it.id }
        val validTurns =
            batch.turns.filter { turn ->
                turn.messageIds.isEmpty() || turn.messageIds.all { it in remainingMessageIds }
            }
        val config = resolveExtractionConfig(batch.providerId)
        return when {
            session == null -> {
                // 批次出队后源会话已被删除：消息已经不存在，抽出来的记忆只会指向悬空 messageId
                android.util.Log.d("ChatRepository", "会话 ${batch.sessionId} 已删除，跳过本批记忆抽取")
                pendingExtractionStore.ack(batch.batchId)
                BatchPrecheck.Acked
            }
            !sessionMemoryRuntimeEnabled(session) -> {
                // 关掉会话记忆或一键回退后，已攒下的批次不再发抽取请求（P2 遗留白花调用）
                android.util.Log.d("ChatRepository", "会话 ${batch.sessionId} 记忆已关闭，丢弃本批抽取")
                pendingExtractionStore.ack(batch.batchId)
                BatchPrecheck.Acked
            }
            validTurns.isEmpty() -> {
                pendingExtractionStore.ack(batch.batchId)
                BatchPrecheck.Acked
            }
            config == null -> {
                // 配置暂不可用时保留批次，稍后 flush/重启可以重试。
                pendingExtractionStore.nack(batch.batchId)
                BatchPrecheck.Nacked
            }
            else -> {
                android.util.Log.d(
                    "ChatRepository",
                    "Long-term memory enabled, extracting memories for ${batch.turns.size} turn(s)...",
                )
                BatchPrecheck.Proceed(validTurns, config)
            }
        }
    }

    /** 阶段 1（锁外，慢）：LLM 抽取；空候选 → ack 并返回 null（调用方结束本批） */
    private suspend fun extractBatchCandidates(
        batch: PendingExtractionBatch,
        turnsToExtract: List<PendingExtractionTurn>,
        config: LlmConfig,
    ): List<MemoryExtractionService.MemoryCandidate>? {
        val candidates =
            memoryExtractionService.extractValidatedCandidates(
                turns = turnsToExtract.toDialogueTurns(),
                ownerId = batch.ownerId,
                config = config,
                sessionId = batch.sessionId,
            )
        return if (candidates.isEmpty()) {
            pendingExtractionStore.ack(batch.batchId)
            null
        } else {
            candidates
        }
    }

    /** 阶段 2（锁内，快）的产出：需要重新抽取的轮次（null = 批次已终结）+ 锁外向量收尾 */
    private class SaveAttempt(
        val reextractTurns: List<PendingExtractionTurn>?,
        val vectorFollowUps: List<StructuredMemoryRepository.VectorFollowUp>,
    )

    /**
     * 阶段 2（快，锁内）：与删除/清空互斥——复查会话存在，逐轮核对消息存在且内容签名
     * 与入队快照一致；全部有效才落库（Room 写入在锁内，向量收尾带出锁执行）。
     * 会话已删 / 轮次全部失效 → ack 丢弃（不 nack：会话不存在是终态，nack 会无限重提）；
     * 部分失效 → 返回仍有效轮次，调用方整批候选作废后重新抽取。
     */
    private suspend fun saveExtractionBatchUnderLock(
        batch: PendingExtractionBatch,
        turnsToExtract: List<PendingExtractionTurn>,
        candidates: List<MemoryExtractionService.MemoryCandidate>,
    ): SaveAttempt =
        SessionMutationLocks.withSessionLock(batch.sessionId) {
            val session = db.sessionDao().getById(batch.sessionId)
            if (session == null || session.ownerId != batch.ownerId) {
                android.util.Log.d(
                    "ChatRepository",
                    "抽取完成后会话 ${batch.sessionId} 已删除，丢弃本批 ${candidates.size} 条候选",
                )
                pendingExtractionStore.ack(batch.batchId)
                return@withSessionLock SaveAttempt(null, emptyList())
            }
            if (!sessionMemoryRuntimeEnabled(session)) {
                android.util.Log.d(
                    "ChatRepository",
                    "抽取完成后会话 ${batch.sessionId} 记忆已关闭，丢弃本批 ${candidates.size} 条候选",
                )
                pendingExtractionStore.ack(batch.batchId)
                return@withSessionLock SaveAttempt(null, emptyList())
            }

            // 锁内版本复查：逐轮核对消息存在 + 内容签名与入队快照一致
            val liveMessages =
                db.messageDao()
                    .getBySession(batch.sessionId, batch.ownerId)
                    .first()
                    .associateBy { it.id }
            val freshTurns = turnsToExtract.filter { turnContentMatches(it, liveMessages) }
            when {
                freshTurns.isEmpty() && turnsToExtract.isNotEmpty() -> {
                    android.util.Log.d("ChatRepository", "本批全部轮次在抽取期间被删除/编辑，ack 丢弃")
                    pendingExtractionStore.ack(batch.batchId)
                    SaveAttempt(null, emptyList())
                }
                freshTurns.size < turnsToExtract.size -> {
                    android.util.Log.w(
                        "ChatRepository",
                        "${turnsToExtract.size - freshTurns.size} 轮在抽取期间被删除/编辑，" +
                            "整批 ${candidates.size} 条候选作废，对剩余 ${freshTurns.size} 轮重新抽取",
                    )
                    SaveAttempt(freshTurns, emptyList())
                }
                else -> {
                    val saveResult =
                        memoryExtractionService.saveCandidatesLocked(
                            candidates = candidates,
                            ownerId = batch.ownerId,
                            characterId = batch.characterId,
                            sessionId = batch.sessionId,
                            // 有 sourceTurn 的候选写入该轮消息；缺省仍回落为本批有效轮次
                            turns = freshTurns.toDialogueTurns(),
                        )
                    android.util.Log.d(
                        "ChatRepository",
                        "Memory extraction completed, saved ${saveResult.savedCount} memories",
                    )
                    pendingExtractionStore.ack(batch.batchId)
                    SaveAttempt(null, saveResult.vectorFollowUps)
                }
            }
        }

    /** 缓冲轮次 → 抽取服务的对话轮（纯映射） */
    private fun List<PendingExtractionTurn>.toDialogueTurns() =
        map {
            MemoryExtractionService.DialogueTurn(
                userMessage = it.userMessage,
                assistantMessage = it.assistantMessage,
                messageIds = it.messageIds,
            )
        }

    /** 运行时会话记忆是否开启：与 PromptBuilder 同一解析，防双源真相 */
    private suspend fun sessionMemoryRuntimeEnabled(session: SessionEntity?): Boolean =
        ChatSettingsResolver.longTermMemoryRuntimeEnabled(
            session,
            db.settingsDao().getValue(ChatSettingsResolver.KEY_SESSION_MEMORY_DEFAULT_ON),
        )

    // 解析记忆抽取用的 LLM 配置：单独指定的便宜配置 → 会话配置 → api_configs 默认 → 活跃 LLM 兜底
    private suspend fun resolveExtractionConfig(providerId: String): LlmConfig? {
        val dao = db.apiConfigDao()
        val settingsDao = db.settingsDao()
        val extractionProviderId =
            ChatSettingsResolver.memoryExtractionProviderId(
                settingsDao.getValue(ChatSettingsResolver.KEY_MEMORY_EXTRACTION_PROVIDER_ID),
            )
        val modelOverride =
            ChatSettingsResolver.memoryExtractionModel(
                settingsDao.getValue(ChatSettingsResolver.KEY_MEMORY_EXTRACTION_MODEL),
            )
        val lookupOrder =
            ChatSettingsResolver.extractionProviderLookupOrder(extractionProviderId, providerId)
        val matched = lookupOrder.firstNotNullOfOrNull { id -> dao.getById(id) }
        val fallback = matched ?: dao.getDefault()
        if (fallback != null) {
            android.util.Log.d("ChatRepository", "Memory extraction using config: ${fallback.name}")
            val config = settingsRepo.getLlmConfig(fallback)
            return config.copy(model = ChatSettingsResolver.applyExtractionModel(config.model, modelOverride))
        }

        val llmConfig = loadLlmConfig()
        return if (
            llmConfig.baseUrl.isNotBlank() &&
            llmConfig.apiKey.isNotBlank() &&
            llmConfig.model.isNotBlank()
        ) {
            android.util.Log.i("ChatRepository", "Using active LLM config for memory extraction")
            llmConfig.copy(model = ChatSettingsResolver.applyExtractionModel(llmConfig.model, modelOverride))
        } else {
            android.util.Log.w("ChatRepository", "No LLM configs available, memory extraction disabled")
            null
        }
    }

    // ---- 酒馆助手桥：消息直写 API（display/游戏层楼层操作，不经 LLM 与回滚链） ----

    /**
     * 桥更新消息正文（可选思维链）；id 不存在返回 false。
     * 不触碰 swipes/向量（孤儿向量由启动对账兜底收敛），不发事件（酒馆亦无编辑事件）。
     */
    suspend fun bridgeUpdateMessage(
        messageId: String,
        content: String,
        thinking: String?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val entity = db.messageDao().getAnyById(messageId) ?: return@withContext false
            db.messageDao().upsert(entity.copy(content = content, thinking = thinking ?: entity.thinking))
            true
        }

    /**
     * 桥在会话末尾追加一条消息；返回新消息 id，会话不存在返回 null。
     * 与正常落库路径同构：发 MessageSent/Received 事件 + 会话计数同步；
     * 向量/记忆抽取不接（桥消息多为 UI 产物，召回价值低，避免离线向量任务堆积）。
     *
     * 会话锁 + Room 事务：桥宿主方法经 runBlocking(IO) 进来、不持会话锁，取锁与
     * 删除/清空互斥；消息 upsert 与计数回写同一事务（与 sendMessage 同构，计数不丢）。
     * 事件在事务提交后发射（写库失败不发射，语义与原实现一致：只在追加成功时发）。
     */
    suspend fun bridgeAppendMessage(
        ownerId: String,
        characterId: String,
        sessionId: String,
        role: String,
        content: String,
    ): String? =
        withContext(Dispatchers.IO) {
            appendBridgeMessageWithSessionLock(db, ownerId, characterId, sessionId, role, content) { block ->
                db.withTransaction { block() }
            }
        }?.let { msgId ->
            if (role == "user") {
                TavernEventBus.emit(TavernEvent.MessageSent(ownerId, characterId, sessionId, msgId))
            } else {
                TavernEventBus.emit(TavernEvent.MessageReceived(ownerId, characterId, sessionId, msgId))
            }
            msgId
        }

    /** 桥按 id 批量删除消息；返回实际删除条数，会话计数同步扣减（不为负）。 */
    suspend fun bridgeDeleteMessages(
        ownerId: String,
        characterId: String,
        sessionId: String,
        messageIds: List<String>,
    ): Int =
        withContext(Dispatchers.IO) {
            val deleted =
                deleteBridgeMessagesWithSessionLock(db, ownerId, characterId, sessionId, messageIds) { block ->
                    db.withTransaction { block() }
                }
            if (deleted > 0) {
                val followUps =
                    SessionMutationLocks.withSessionLock(sessionId) {
                        invalidateOrphanedMemoriesLocked(ownerId, sessionId)
                    }
                structuredMemoryRepo.runVectorFollowUps(followUps)
            }
            deleted
        }
}

// ---- 会话写路径的事务体（internal 顶层函数，JVM 单测直接钉契约） ----
// 单测不能跑 Room 事务（替身 db 无 Room 连接），因此事务边界留在类成员、由生产调用方
// `db.withTransaction { block() }` 包裹；这些函数是事务体的唯一实现，测试验证其内部语义
// （写入顺序、计数按真实状态回写），事务原子性由 Room 保证（编译期即固定）。

/**
 * 用户消息落库 + 会话计数/标题/updatedAt 回写（sendMessage 的事务体）。
 * 先写消息再读会话——计数回写永远基于消息已写入后的库内状态（调用方负责事务）。
 */
@Suppress("LongParameterList") // 事务体签名与 DAO 键一一对应（owner/character/session + 消息字段）
internal suspend fun saveUserMessageAndSyncSessionCount(
    db: AppDatabase,
    ownerId: String,
    characterId: String,
    sessionId: String,
    userMessage: MessageEntity,
    titleSeed: String,
) {
    db.messageDao().upsert(userMessage)
    val session = db.sessionDao().get(sessionId, ownerId, characterId) ?: return
    db.sessionDao().upsert(
        session.copy(
            messageCount = session.messageCount + 1,
            updatedAt = userMessage.createdAt,
            title =
                if (session.title.isBlank() && session.messageCount == 0) {
                    titleSeed.take(TITLE_SEED_MAX_CHARS)
                } else {
                    session.title
                },
        ),
    )
}

/**
 * 桥追加消息的锁内写路径（bridgeAppendMessage 的事务体；调用方负责事务边界）：
 * 会话不存在返回 null；否则消息落库 + 计数 +1，返回新消息 id。
 *
 * @param transact 事务执行器：生产传 Room 事务（落库与计数原子），JVM 单测传默认直通
 *   （替身 db 无 Room 连接）；只包写库两步，事件发射留在调用方事务外。
 */
@Suppress("LongParameterList") // 事务体签名与 DAO 键一一对应（owner/character/session + 消息字段）
internal suspend fun appendBridgeMessageWithSessionLock(
    db: AppDatabase,
    ownerId: String,
    characterId: String,
    sessionId: String,
    role: String,
    content: String,
    transact: suspend (suspend () -> String?) -> String? = { it() },
): String? =
    SessionMutationLocks.withSessionLock(sessionId) {
        transact {
            val session = db.sessionDao().get(sessionId, ownerId, characterId) ?: return@transact null
            val msgId = UUID.randomUUID().toString()
            val now = java.time.Instant.now().toString()
            db.messageDao().upsert(
                MessageEntity(
                    id = msgId,
                    sessionId = sessionId,
                    ownerId = ownerId,
                    characterId = characterId,
                    role = role,
                    content = content,
                    thinking = null,
                    createdAt = now,
                    memoryIdsJson = "",
                    swipesJson = "",
                    swipeIndex = 0,
                    thinkingSwipesJson = "",
                ),
            )
            db.sessionDao().upsert(session.copy(messageCount = session.messageCount + 1, updatedAt = now))
            msgId
        }
    }

/**
 * 「会话绑定是否算显式且可用」的纯判定（便于 JVM 单测）：绑定行存在**且**填了密钥
 * （「可用」口径与创建时绑定共用一处定义：hasUsableApiKey，SessionProviderResolution.kt）。
 * 绑定了没密钥的配置不算可用，交由 loadLlmConfig 决定「内置默认视同没绑定回落 /
 * 非默认尊重用户选择」。
 */
internal fun isExplicitUsableBinding(bound: ApiConfigEntity?): Boolean = bound != null && hasUsableApiKey(bound)

/**
 * 桥批量删除的锁内写路径（bridgeDeleteMessages 的事务体；调用方负责事务边界）：
 * 整批删除与会话计数回写同一事务，计数按删除的真实行数扣减且不为负，返回真实删除条数。
 *
 * @param transact 事务执行器：生产传 Room 事务，JVM 单测传默认直通（理由见 appendBridgeMessageWithSessionLock）。
 */
@Suppress("LongParameterList") // 事务体签名与 DAO 键一一对应（owner/character/session + 目标 id 集）
internal suspend fun deleteBridgeMessagesWithSessionLock(
    db: AppDatabase,
    ownerId: String,
    characterId: String,
    sessionId: String,
    messageIds: List<String>,
    transact: suspend (suspend () -> Int) -> Int = { it() },
): Int =
    SessionMutationLocks.withSessionLock(sessionId) {
        transact {
            if (messageIds.isEmpty()) return@transact 0
            // 删除 DAO 返回真实受影响行数（不存在的 id 不计），计数按此自愈，不逐条查删
            val deleted = db.messageDao().deleteByIds(messageIds)
            if (deleted > 0) {
                db.sessionDao().get(sessionId, ownerId, characterId)?.let { session ->
                    db.sessionDao().upsert(
                        session.copy(messageCount = (session.messageCount - deleted).coerceAtLeast(0)),
                    )
                }
            }
            deleted
        }
    }

private const val TITLE_SEED_MAX_CHARS = 26
