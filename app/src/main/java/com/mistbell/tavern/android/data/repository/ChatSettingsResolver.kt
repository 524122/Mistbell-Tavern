package com.mistbell.tavern.android.data.repository

import com.mistbell.tavern.android.data.local.entity.SessionEntity

/**
 * 会话级设置的唯一解析入口（SETTINGS.md 分层原则落地）：
 * 全局层是唯一真相源，会话层只存"差异"——**会话显式值 > 全局当前值 > 内置兜底**，
 * 差异在读取时合并，而不是在建会话时拷贝（旧快照语义导致全局默认改动对存量会话永久失效，
 * 且"用户显式设置"与"当时默认值的拷贝"在数据上无法区分）。
 *
 * 全局默认值的原始字符串解析也收敛于此（[globalDefaultContextTokens]），
 * SettingsRepository 与 PromptBuilder 等读取路径共用同一份实现，杜绝键解析的双源真相。
 */
@Suppress("TooManyFunctions") // 解析入口按域分组（上下文/记忆默认开启/世界书/提示词模板），都是同一套 KV 解析
object ChatSettingsResolver {
    const val CONTEXT_TOKEN_LIMIT_MIN = 1024
    const val CONTEXT_TOKEN_LIMIT_MAX = 1_000_000

    // 全局与会话级均未设置时的内置兜底（全局默认本身缺省/非法时经 [globalDefaultContextTokens] 落到这里）
    private const val FALLBACK_CONTEXT_TOKENS = 4096

    // settings KV 原始值 → 全局默认上下文长度：非法/缺省回退内置兜底，越界钳制到合法区间
    fun globalDefaultContextTokens(raw: String?): Int =
        raw
            ?.toIntOrNull()
            ?.coerceIn(CONTEXT_TOKEN_LIMIT_MIN, CONTEXT_TOKEN_LIMIT_MAX)
            ?: FALLBACK_CONTEXT_TOKENS

    // 生效上下文长度：会话显式值（钳制）优先，null（跟随全局）回落到全局默认
    fun contextTokenLimit(
        session: SessionEntity?,
        globalDefaultTokens: Int,
    ): Int =
        session?.contextTokenLimit?.coerceIn(CONTEXT_TOKEN_LIMIT_MIN, CONTEXT_TOKEN_LIMIT_MAX)
            ?: globalDefaultTokens.coerceIn(CONTEXT_TOKEN_LIMIT_MIN, CONTEXT_TOKEN_LIMIT_MAX)

    // 生效长期记忆开关：会话显式值优先，null（未设置）回落到全局默认
    fun longTermMemoryEnabled(
        session: SessionEntity?,
        globalDefaultEnabled: Boolean,
    ): Boolean = session?.enableLongTermMemory ?: globalDefaultEnabled

    // ---- P4 默认开启与成本可见（docs/P4_SESSION_MEMORY_DEFAULT.md）----
    //
    // 键名一律引用本组常量。缺省视为开（raw != "0"）；显式写 "0" 是一键回退。
    // 存量会话 enable_long_term_memory = null 仍视为关，避免把升级前的旧会话突然打开。

    const val KEY_SESSION_MEMORY_DEFAULT_ON = "session_memory_default_on"
    const val KEY_MEMORY_EXTRACTION_PROVIDER_ID = "memory_extraction_provider_id"
    const val KEY_MEMORY_EXTRACTION_MODEL = "memory_extraction_model"

    /** 开启处的成本说明（ROADMAP P4 第 3 项原文） */
    const val SESSION_MEMORY_COST_COPY = "每 3 轮用你的模型整理一次，消耗少量 token"

    /** 存量未开启的会话超过该楼数提示一次 */
    const val FLOOR_MEMORY_PROMPT_THRESHOLD = 60

    /** settings KV 原始值 → 新会话默认开记忆 / 运行时总闸：缺省开，仅 "0" 为关 */
    fun sessionMemoryDefaultOn(raw: String?): Boolean = raw != "0"

    /**
     * 新会话写入的显式开关：调用方已选定则尊重；未选定则跟随 [sessionMemoryDefaultOn]。
     * 新会话不再写 null，以免日后改全局默认时把「当时未选」的会话一起翻过来。
     */
    fun newSessionLongTermMemory(
        explicit: Boolean?,
        defaultOnRaw: String?,
    ): Boolean = explicit ?: sessionMemoryDefaultOn(defaultOnRaw)

    /**
     * 运行时是否真正抽取/注入：全局 "0" 一键暂停全部会话；否则只有会话显式 true 才开。
     * null 存量会话保持关闭。
     */
    fun longTermMemoryRuntimeEnabled(
        session: SessionEntity?,
        defaultOnRaw: String?,
    ): Boolean = longTermMemoryRuntimeEnabled(session?.enableLongTermMemory, sessionMemoryDefaultOn(defaultOnRaw))

    fun longTermMemoryRuntimeEnabled(
        sessionLtm: Boolean?,
        defaultOn: Boolean,
    ): Boolean = defaultOn && sessionLtm == true

    /** 超过 60 楼的一次性提示键（每会话一条） */
    fun floorMemoryPromptKey(sessionId: String): String = "ltm_floor_prompted:$sessionId"

    /**
     * 存量会话（从未选定开关，值为 null）超过阈值、全局未回退、且尚未提示过 → 弹一次。
     * 用户已经开或关过的会话不再打扰。
     */
    fun shouldPromptFloorMemory(
        messageCount: Int,
        sessionLtm: Boolean?,
        defaultOn: Boolean,
        alreadyPrompted: Boolean,
    ): Boolean =
        defaultOn &&
            !alreadyPrompted &&
            sessionLtm == null &&
            messageCount >= FLOOR_MEMORY_PROMPT_THRESHOLD

    /** 抽取用 API 配置 id：空白 = 跟随会话所用配置 */
    fun memoryExtractionProviderId(raw: String?): String = raw?.trim().orEmpty()

    /** 抽取模型覆盖：空白 = 用该配置自己的模型 */
    fun memoryExtractionModel(raw: String?): String = raw?.trim().orEmpty()

    /**
     * 抽取配置查找顺序：单独指定的便宜配置 → 会话配置。去空白、去重、去掉空串。
     * 调用方按序 getById，都没有再回落 api_configs 默认行。
     */
    fun extractionProviderLookupOrder(
        extractionProviderId: String,
        sessionProviderId: String,
    ): List<String> =
        listOf(extractionProviderId, sessionProviderId)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** 有覆盖模型就用覆盖，否则用配置自带模型 */
    fun applyExtractionModel(
        baseModel: String,
        overrideModel: String,
    ): String = overrideModel.trim().ifEmpty { baseModel }

    // ---- S2 向量记忆召回设置（纯全局行为项，无会话覆盖） ----

    const val RECALL_TOP_K_MIN = 1
    const val RECALL_TOP_K_MAX = 20
    const val DEFAULT_RECALL_TOP_K = 5

    const val SIMILARITY_THRESHOLD_MIN = 0.05f
    const val SIMILARITY_THRESHOLD_MAX = 0.95f
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.35f

    // settings KV 原始值 → 召回条数：非法/缺省回退 5，钳制 1..20
    fun memoryRecallTopK(raw: String?): Int {
        return raw?.toIntOrNull()?.coerceIn(RECALL_TOP_K_MIN, RECALL_TOP_K_MAX) ?: DEFAULT_RECALL_TOP_K
    }

    // settings KV 原始值 → 相似度阈值：非法/缺省回退 0.35，钳制 0.05..0.95
    fun memorySimilarityThreshold(raw: String?): Float =
        raw?.toFloatOrNull()?.coerceIn(SIMILARITY_THRESHOLD_MIN, SIMILARITY_THRESHOLD_MAX)
            ?: DEFAULT_SIMILARITY_THRESHOLD

    // settings KV 原始值 → 召回范围：会话内长期记忆（见 MemoryScope 的产品决策），
    // 召回范围已永久固定为当前会话，该设置项不再产生任何作用；保留本函数签名仅为兼容既有调用方
    fun memoryScope(raw: String?): MemoryScope = MemoryScope.fromRaw(raw)

    // ---- 世界书全局设置（纯全局行为项，对齐酒馆 World Info 全局默认值） ----

    const val KEY_WORLD_INFO_SCAN_DEPTH = "world_info_scan_depth"
    const val KEY_WORLD_INFO_BUDGET_PERCENT = "world_info_budget_percent"
    const val KEY_WORLD_INFO_BUDGET_CAP = "world_info_budget_cap"
    const val KEY_WORLD_INFO_IN_HISTORY = "world_info_in_history"
    const val KEY_WORLD_INFO_RECURSIVE = "world_info_recursive"
    const val KEY_WORLD_INFO_MIN_ACTIVATIONS = "world_info_min_activations"
    const val KEY_WORLD_INFO_MIN_ACTIVATIONS_DEPTH_MAX = "world_info_min_activations_depth_max"
    const val KEY_WORLD_INFO_INCLUDE_NAMES = "world_info_include_names"
    const val KEY_WORLD_INFO_USE_GROUP_SCORING = "world_info_use_group_scoring"

    const val WORLD_INFO_SCAN_DEPTH_MIN = 1
    const val WORLD_INFO_SCAN_DEPTH_MAX = 50

    // 对齐酒馆 world_info_depth = 2（v0.9.6 起；此前固定扫最近 6 条）
    const val DEFAULT_WORLD_INFO_SCAN_DEPTH = 2

    const val WORLD_INFO_BUDGET_PERCENT_MIN = 0
    const val WORLD_INFO_BUDGET_PERCENT_MAX = 50

    // 对齐酒馆 world_info_budget = 25（占上下文 %）；0 = 关闭预算（不裁剪）
    const val DEFAULT_WORLD_INFO_BUDGET_PERCENT = 25

    // settings KV 原始值 → 世界书扫描深度：非法/缺省回退 2，钳制 1..50
    fun worldInfoScanDepth(raw: String?): Int =
        raw?.toIntOrNull()?.coerceIn(WORLD_INFO_SCAN_DEPTH_MIN, WORLD_INFO_SCAN_DEPTH_MAX)
            ?: DEFAULT_WORLD_INFO_SCAN_DEPTH

    // settings KV 原始值 → 世界书 token 预算百分比：非法/缺省回退 25，钳制 0..50（0=关闭）
    fun worldInfoBudgetPercent(raw: String?): Int =
        raw?.toIntOrNull()?.coerceIn(WORLD_INFO_BUDGET_PERCENT_MIN, WORLD_INFO_BUDGET_PERCENT_MAX)
            ?: DEFAULT_WORLD_INFO_BUDGET_PERCENT

    // settings KV 原始值 → @D 是否插进历史内部：缺省 true（酒馆一致）；
    // "0"=false 时后移到历史之后（省 token：前缀缓存命中更长）
    fun worldInfoInHistory(raw: String?): Boolean = raw != "0"

    // settings KV 原始值 → 递归扫描：缺省 false（对齐酒馆 world_info_recursive 默认关）；
    // 开启后本轮已激活条目内容参与后续轮匹配（最多 3 轮）
    fun worldInfoRecursive(raw: String?): Boolean = raw == "1"

    const val WORLD_INFO_BUDGET_CAP_MAX = 1_000_000

    // settings KV 原始值 → WI 预算绝对上限 token 数（酒馆 world_info_budget_cap）：
    // 0=不封顶（缺省）；>0 时在百分比预算之上取 min
    fun worldInfoBudgetCap(raw: String?): Int = raw?.toIntOrNull()?.coerceIn(0, WORLD_INFO_BUDGET_CAP_MAX) ?: 0

    // settings KV 原始值 → 最小激活条目数（酒馆 world_info_min_activations）：
    // 0=关闭（缺省）；>0 且未凑够时逐轮加深扫描（skew）
    fun worldInfoMinActivations(raw: String?): Int = raw?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    // settings KV 原始值 → 加深扫描的深度上限（酒馆 min_activations_depth_max）：0=不限（到聊天长度）
    fun worldInfoMinActivationsDepthMax(raw: String?): Int = raw?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    // settings KV 原始值 → 扫描文本是否带「名字: 」前缀（酒馆 world_info_include_names 默认开）：
    // 缺省 true；"0"=关（只扫裸消息文本）
    fun worldInfoIncludeNames(raw: String?): Boolean = raw != "0"

    // settings KV 原始值 → 分组按匹配分选拔（酒馆 world_info_use_group_scoring，默认关）：
    // 开=同组保留匹配分最高者（平分都留），关=加权随机
    fun worldInfoUseGroupScoring(raw: String?): Boolean = raw == "1"

    // ---- 提示词模板（全局行为项，无会话覆盖） ----
    //
    // 键名一律引用本组常量，禁止在别处手写字符串字面量（照会话模式常量那条纪律：
    // 两侧代理必须引用同一份常量，防双源真相）。

    const val KEY_USER_NAME = "user_name"
    const val KEY_USER_PERSONA = "user_persona"
    const val KEY_MAIN_PROMPT = "main_prompt"
    const val KEY_GROUP_CHAT_RULES = "group_chat_rules_prompt"

    /** `{{user}}` 宏的缺省取值（用户未设置「用户名称」时） */
    const val DEFAULT_USER_NAME = "User"

    /** 群聊规范模板里的用户名占位符（单花括号，**不是**宏引擎的 `{{user}}`） */
    const val GROUP_CHAT_USER_PLACEHOLDER = "{user}"

    /** 群聊规范内置默认模板：用户未自定义（或填空）时使用 */
    const val DEFAULT_GROUP_CHAT_RULES =
        "【群聊规范】本场对话有多位角色在场。你每次只以其中一位角色的身份发言：" +
            "回复必须以『角色名:』开头（半角冒号），随后是该角色的发言。" +
            "历史记录中每行已带『名字:』前缀标注发言者。" +
            "不要替用户（{user}）或其他角色说话，不要旁白多人。一次只发言一位。"

    /** settings KV 原始值 → 用户名：空白回落 [DEFAULT_USER_NAME]（trim 后返回） */
    fun userName(raw: String?): String = raw?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_USER_NAME

    /** settings KV 原始值 → 用户人设（`{{persona}}` 宏内容）；未设置为空串（不注入该段） */
    fun userPersona(raw: String?): String = raw.orEmpty()

    /** settings KV 原始值 → 全局主提示词；未设置为空串（不注入该段） */
    fun mainPrompt(raw: String?): String = raw.orEmpty()

    /** settings KV 原始值 → 群聊规范模板：空白回落内置默认（单一默认值来源） */
    fun groupChatRules(raw: String?): String = raw?.takeIf { it.isNotBlank() } ?: DEFAULT_GROUP_CHAT_RULES

    /**
     * 规范模板中的 `{user}` 占位符 → 用户名。
     *
     * **必须在宏渲染之后调用**：`{user}` 是 `{{user}}` 的子串，若先替换，自定义模板里写的
     * `{{user}}` 会被啃成 `{用户名}`（宏被破坏）。调用顺序：宏渲染 → 本函数
     * （这样两种写法都能得到用户名：`{user}` 走占位符，`{{user}}` 走宏引擎）。
     */
    fun applyUserNamePlaceholder(
        template: String,
        userName: String,
    ): String = template.replace(GROUP_CHAT_USER_PLACEHOLDER, userName)

    // ---- 世界书多来源合并（对齐酒馆 global/character/chat/persona 四源 + 插入策略） ----

    const val KEY_WORLD_INFO_GLOBAL_BOOK_IDS = "world_info_global_book_ids"
    const val KEY_WORLD_INFO_PERSONA_BOOK_ID = "world_info_persona_book_id"
    const val KEY_WORLD_INFO_CHARACTER_STRATEGY = "world_info_character_strategy"

    /** 酒馆 world_info_insertion_strategy：evenly=0 character_first=1 global_first=2（缺省 1） */
    const val STRATEGY_EVENLY = 0
    const val STRATEGY_CHARACTER_FIRST = 1
    const val STRATEGY_GLOBAL_FIRST = 2

    /** 未配置全局书时的内置兜底（兼容旧行为） */
    const val FALLBACK_GLOBAL_BOOK_ID = "main"

    // settings KV 原始值（JSON 数组）→ 全局世界书 id 列表：非法/空数组回退内置 "main"
    fun worldInfoGlobalBookIds(raw: String?): List<String> {
        val parsed =
            raw?.takeIf { it.isNotBlank() }?.let {
                try {
                    kotlinx.serialization.json.Json.decodeFromString<List<String>>(it)
                } catch (_: Exception) {
                    null
                }
            }
        return parsed?.map { it.trim() }?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
            ?: listOf(FALLBACK_GLOBAL_BOOK_ID)
    }

    // settings KV 原始值 → persona 绑定书 id：空白=不绑定
    fun worldInfoPersonaBookId(raw: String?): String = raw.orEmpty().trim()

    // settings KV 原始值 → 插入策略枚举：非法/缺省回退 character_first（酒馆默认）
    fun worldInfoCharacterStrategy(raw: String?): Int =
        raw?.toIntOrNull()?.coerceIn(STRATEGY_EVENLY, STRATEGY_GLOBAL_FIRST) ?: STRATEGY_CHARACTER_FIRST
}
