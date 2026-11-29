package com.mistbell.tavern.android.di

import android.content.Context
import android.util.Log
import com.mistbell.tavern.android.data.extensionpack.BuiltinPackSeeder
import com.mistbell.tavern.android.data.extensionpack.ExtensionPreloadProvider
import com.mistbell.tavern.android.data.extensionpack.HtmlHostSelectorsProvider
import com.mistbell.tavern.android.data.extensionpack.NetworkAllowlistProvider
import com.mistbell.tavern.android.data.local.AppDatabase
import com.mistbell.tavern.android.data.model.UiMode
import com.mistbell.tavern.android.data.repository.EnabledRulePacksCache
import com.mistbell.tavern.android.data.repository.ExtensionPackRepository
import com.mistbell.tavern.android.data.repository.MemoryResetPendingException
import com.mistbell.tavern.android.data.repository.PendingExtractionStore
import com.mistbell.tavern.android.data.repository.SessionMemoryReset
import com.mistbell.tavern.android.data.repository.SettingsRepository
import com.mistbell.tavern.android.data.repository.UiModeGatedRulePackSource
import com.mistbell.tavern.android.data.repository.VectorIndexRecoveryReconciler
import com.mistbell.tavern.android.data.repository.VectorRecallValidator
import com.mistbell.tavern.android.data.repository.VectorSyncRecovery
import com.mistbell.tavern.android.data.vector.CachedVectorStore
import com.mistbell.tavern.android.data.vector.EmbeddingService
import com.mistbell.tavern.android.data.vector.InMemoryVectorStore
import com.mistbell.tavern.android.data.vector.LocalEmbeddingService
import com.mistbell.tavern.android.data.vector.MockEmbeddingService
import com.mistbell.tavern.android.data.vector.OpenAIEmbeddingService
import com.mistbell.tavern.android.data.vector.SqliteVecStore
import com.mistbell.tavern.android.data.vector.VectorMemoryService
import com.mistbell.tavern.android.data.vector.VectorStore
import com.mistbell.tavern.android.data.vector.isValidVectorIndex
import com.mistbell.tavern.android.extension.ExtensionRegistry
import com.mistbell.tavern.android.extension.builtin.CustomPromptExtension
import com.mistbell.tavern.android.extension.builtin.HelpCommand
import com.mistbell.tavern.android.extension.builtin.MvuExtension
import com.mistbell.tavern.android.extension.builtin.NoteCommand
import com.mistbell.tavern.android.extension.builtin.RulePackExtension
import com.mistbell.tavern.android.extension.scripting.ExtensionHookExtension
import com.mistbell.tavern.android.extension.scripting.ExtensionHookRuntimeManager
import com.mistbell.tavern.android.extension.scripting.ScriptRuntimeManager
import com.mistbell.tavern.android.extension.scripting.ScriptedPackExtension
import com.mistbell.tavern.android.util.SecureStore
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import java.io.File

/**
 * 应用级 DI 容器：集中装配 database / vectorStore / embeddingService / vectorMemoryService。
 *
 * 各服务均延迟初始化；装配失败按原语义回退（向量服务回退内存实现，embedding 回退 Mock），
 * 绝不因装配崩溃阻塞应用启动。
 */
@Suppress("TooGenericExceptionCaught")
class AppContainer(private val appContext: Context) {
    val database: AppDatabase by lazy {
        AppDatabase.getInstance(appContext)
    }

    /**
     * 记忆链闸门（fail-closed）：每次调用先确认一次性升级清零完成；
     * 未完成（失败/未跑过）即抛 [MemoryResetPendingException]，绝不放行旧数据。
     *
     * 调用方语义分级：
     * - 文件 Store / 写入 / 备份路径：异常原样上抛 = 拒绝加载/写入/导出；
     * - 召回路径（PromptBuilder）：捕获后返回空结果——不召回优于召错，绝不扩大召回范围。
     *
     * 直接调 [SessionMemoryReset.runIfNeeded] 而不是 await 缓存的 Deferred：
     * Deferred 会把 false 永久缓存成"已拒绝"，清零将永远无法重试；
     * runIfNeeded 内部只在成功时记完成态，失败后的下一次闸门调用会真正重试清零。
     */
    val sessionMemoryResetGate: suspend () -> Unit
        get() = {
            if (!SessionMemoryReset.runIfNeeded(appContext, database)) {
                throw MemoryResetPendingException()
            }
        }

    val vectorStore: VectorStore by lazy {
        // runBlocking 限定在装配边界：lazy 首触发出自协程（与 embeddingService 同一先例）。
        // 探测/迁移是一次性启动工作，放在装配里而不是塞进首个读写请求
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            CachedVectorStore(assembleVectorStore(), cacheSize = 50)
        }
    }

    /**
     * 向量存储装配：首选 sqlite-vec 引擎（增量持久化、离堆存储、C 层 KNN）；
     * 探测失败（扩展加载不了/库打不开）→ 回退 JSON 内存索引（旧行为），召回链路不感知。
     *
     * 索引容量治理不变：按字节预算淘汰（见 VectorEviction），超预算按价值淘汰并在
     * 设置页显示占用——淘汰是可观测的，不再是静默遗忘。
     */
    private suspend fun assembleVectorStore(): VectorStore {
        val sqliteStore = SqliteVecStore(appContext, loadGate = sessionMemoryResetGate)
        return try {
            if (sqliteStore.probe()) {
                migrateLegacyJsonIndexIfNeeded(sqliteStore)
                Log.d(TAG, "Vector store: sqlite-vec")
                sqliteStore
            } else {
                fallbackJsonStore()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "sqlite-vec 初始化失败，回退 JSON 索引：${e.message}", e)
            fallbackJsonStore()
        }
    }

    private fun fallbackJsonStore(): VectorStore {
        Log.w(TAG, "Vector store: JSON 内存索引（回退）")
        return InMemoryVectorStore(appContext, maxVectorsInMemory = 0, loadGate = sessionMemoryResetGate)
    }

    /**
     * 一次性迁移：旧 JSON 索引（vector_store.json）存在且 sqlite 库为空 → 按同一线格式导入，
     * 成功后旧文件改名 `.legacy` 留作兜底（不删——导入有问题时用户还能手动恢复）。
     * sqlite 库已有数据时旧文件直接忽略（迁移此前已成功）。
     */
    private suspend fun migrateLegacyJsonIndexIfNeeded(store: SqliteVecStore) {
        val legacyFile = File(appContext.filesDir, InMemoryVectorStore.FILE_NAME)
        if (!legacyFile.exists() || store.count() > 0) return
        val content = legacyFile.readText()
        if (!isValidVectorIndex(content)) {
            Log.w(TAG, "旧 JSON 索引无法解析，跳过迁移（文件保留）")
            return
        }
        if (store.importIndex(content)) {
            val legacyBackup = File(appContext.filesDir, "${InMemoryVectorStore.FILE_NAME}.legacy")
            if (legacyFile.renameTo(legacyBackup)) {
                Log.i(TAG, "旧 JSON 索引已迁移到 sqlite-vec，原文件改名为 ${legacyBackup.name}")
            }
        }
    }

    /**
     * Embedding 服务（延迟初始化，源路由：settings `embedding_source`）
     *
     * - auto（默认）：有 embedding API key → OpenAI；无 key → Mock（词法回退）——兼容历史行为；
     * - api：强制 API（无 key 则 Mock）；
     * - local：本地 ONNX（bge-small-zh）；初始化失败回退 Mock 并记日志。
     */
    @Suppress("TooGenericExceptionCaught")
    val embeddingService: EmbeddingService by lazy {
        // runBlocking 限定在装配边界：lazy 首触发出自协程（PromptBuilder 等在 IO 线程），
        // 且整个装配只在应用生命周期内执行一次
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            assembleEmbeddingService()
        }
    }

    private suspend fun assembleEmbeddingService(): EmbeddingService {
        val source =
            runCatching { database.settingsDao().getValue("embedding_source") }.getOrNull()
        return try {
            when (source) {
                "local" -> {
                    Log.d(TAG, "Embedding source=local: loading bge-small-zh (ONNX, lazy)")
                    runCatching { LocalEmbeddingService.create(appContext) }
                        .onFailure { Log.e(TAG, "Local embedding init failed, fallback to mock", it) }
                        .getOrElse { MockEmbeddingService() }
                }
                "api" -> openAiEmbeddingOrMock()
                else ->
                    if (getEmbeddingApiKey().isNotBlank()) {
                        openAiEmbeddingOrMock()
                    } else {
                        MockEmbeddingService()
                    }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize embedding service: ${e.message}", e)
            MockEmbeddingService()
        }
    }

    private fun openAiEmbeddingOrMock(): EmbeddingService {
        val apiKey = getEmbeddingApiKey()
        val baseUrl = getEmbeddingBaseUrl()
        return if (apiKey.isNotBlank()) {
            Log.d(TAG, "Using OpenAI Embedding Service (lazy)")
            OpenAIEmbeddingService(
                apiKey = apiKey,
                baseUrl = baseUrl,
                model = "text-embedding-3-small",
            )
        } else {
            // 无 key：不用伪向量，注入 Mock 占位（available=false，调用方走词法回退）
            Log.d(TAG, "No embedding API key, vector memory unavailable (lexical fallback)")
            MockEmbeddingService()
        }
    }

    /**
     * 待抽取记忆缓冲（落盘）。
     *
     * 必须全进程唯一：ChatRepository 每个聊天页一个实例，缓冲若各自持有会各攒一半、谁也攒不满。
     */
    val pendingExtractionStore: PendingExtractionStore by lazy {
        PendingExtractionStore(
            File(appContext.filesDir, PendingExtractionStore.FILE_NAME),
            loadGate = sessionMemoryResetGate,
        )
    }

    val vectorMemoryService: VectorMemoryService by lazy {
        try {
            VectorMemoryService(
                vectorStore = vectorStore,
                embeddingService = embeddingService,
                recallValidator = VectorRecallValidator(database)::filterValid,
            ).also {
                Log.d(TAG, "Vector memory service initialized (lazy)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize vector memory service: ${e.message}", e)
            VectorMemoryService(
                vectorStore,
                embeddingService,
                VectorRecallValidator(database)::filterValid,
            )
        }
    }

    val vectorSyncRecovery: VectorSyncRecovery by lazy {
        VectorSyncRecovery(database, vectorMemoryService)
    }

    val vectorIndexRecoveryReconciler: VectorIndexRecoveryReconciler by lazy {
        VectorIndexRecoveryReconciler(database, vectorMemoryService)
    }

    /**
     * 启用规则包缓存（全进程唯一）：钩子链路（含同步的 MacroProvider.resolve）读内存不查库。
     * scope 随容器常驻——缓存语义就是"进程生命周期内持续收集"，不随调用方取消。
     */
    val rulePackCache: EnabledRulePacksCache by lazy {
        EnabledRulePacksCache(
            database,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
        )
    }

    /**
     * 界面模式（进程级单一真相的读取口，P3 执行边界 docs/UI_MODE.md）：settings ui_mode
     * 的常驻收集。**初值 null = 模式未知**：数据库读回来之前各闸门一律先不放行（简洁
     * 模式用户启用了带脚本的规则包时，绝不能在模式读回前的几毫秒里把脚本加载执行）。
     * 界面（P3 第 2 项）也统一读它：模式未知时不渲染任何随模式变化的入口，与闸门
     * 「未知不放行」同一口径——SettingsViewModel / 聊天设置 VM 直通暴露本流（StateFlow<UiMode?>），
     * 界面层不做自己的 stateIn（初值 + WhileSubscribed 会反复闪错）。
     */
    val uiMode: kotlinx.coroutines.flow.StateFlow<UiMode?> by lazy {
        val residentScope =
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
            )
        SettingsRepository()
            .observeUiMode()
            .stateIn(residentScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
    }

    /**
     * 规则包源的模式闸（P3 执行边界）：简洁模式给空表。挂在脚本运行时与规则包扩展上，
     * 脚本卸载 / 提示词块 / 输入输出正则 / 包宏 / 动态斜杠命令全部顺此生效。
     * 原始 [rulePackCache] 保留给规则包管理页（读 DAO，不经此）与快捷回复聚合。
     */
    val uiModeGatedRulePackSource: com.mistbell.tavern.android.data.repository.RulePackSource by lazy {
        UiModeGatedRulePackSource(
            delegate = rulePackCache,
            mode = uiMode,
            scope =
                kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
                ),
        )
    }

    /** 脚本包运行时管理器（JS 沙箱生命周期；start() 幂等，注册扩展时启动） */
    val scriptRuntimeManager: ScriptRuntimeManager by lazy {
        ScriptRuntimeManager(
            source = uiModeGatedRulePackSource,
            settingsDaoProvider = { database.settingsDao() },
            scope =
                kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
                ),
        )
    }

    /**
     * 扩展包宿主钩子运行时（P3）：观察启用中且声明 hostHooks 的扩展包，按
     * PermissionBroker 授权清单裁剪 tavern 宿主对象；会话能力（消息/生成/MVU）经
     * ActiveChatHookBridge 取当前聊天页的桥宿主（ChatViewModel 挂载，无页面时降级）。
     */
    val extensionHookRuntimeManager: ExtensionHookRuntimeManager by lazy {
        ExtensionHookRuntimeManager(
            daoProvider = { database.extensionPackDao() },
            filesRoot = appContext.filesDir,
            settingsDaoProvider = { database.settingsDao() },
            capabilityHostProvider = { com.mistbell.tavern.android.extension.scripting.ActiveChatHookBridge.host },
            scope =
                kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
                ),
            // P3 执行边界：简洁模式给 onPacksChanged 空表，已加载钩子走现有 unload 卸载
            modeProvider = { uiMode },
        )
    }

    /**
     * 注册内置扩展（幂等，ExtensionRegistry 按 id 去重）。
     *
     * 放 AppContainer 而非 TavernApplication：与"所有服务的唯一装配入口"职责一致；
     * 注册表本身是 object 单例，注册动作只需触发一次。
     */
    fun registerBuiltinExtensions() {
        // 主题渲染引擎引导（M4，THEME_FRAMEWORK_DESIGN.md §2.1）：SoLoader + skiko FontCollection，
        // 幂等、只在此进程入口调一次；未引导时 PanelRenderer 按 fallback 返回（绝不崩聊天页）
        com.mistbell.tavern.android.render.engine.EngineBootstrap.init(appContext)
        ExtensionRegistry.register(CustomPromptExtension())
        ExtensionRegistry.register(HelpCommand())
        ExtensionRegistry.register(NoteCommand())
        // 触碰 rulePackCache 即预热缓存（注册期开始收集 Room Flow），与 awaitPacks 共同消除冷启动竞态。
        // P3 执行边界：规则包扩展与脚本运行时都挂模式闸源（uiModeGatedRulePackSource），
        // 简洁模式给空表；管理页与快捷回复仍读原始 rulePackCache / DAO，不受闸影响。
        ExtensionRegistry.register(RulePackExtension(uiModeGatedRulePackSource))
        ExtensionRegistry.register(ScriptedPackExtension(scriptRuntimeManager))
        ExtensionRegistry.register(ExtensionHookExtension(extensionHookRuntimeManager))
        // P3 执行边界：MVU 简洁模式只剥块返回 cleanedText，不写 ext.mvu.*、不发 VariablesUpdated；
        // filterNotNull 保证模式未知（启动头几毫秒）时 process 挂起等待，绝不按高级放行
        ExtensionRegistry.register(MvuExtension(modeProvider = { uiMode.filterNotNull() }))
        scriptRuntimeManager.start()
        // P3 扩展包宿主钩子：观察启用中且声明 hostHooks 的扩展包（启停/覆盖安装即装卸）
        extensionHookRuntimeManager.start()
        // 宏桥：MacroEngine（util 层）不反向依赖 extension 包，注册表查询经此 lambda 注入
        com.mistbell.tavern.android.util.MacroEngine.registerMacroProvider { name, ctx ->
            ExtensionRegistry.macroProviders.firstNotNullOfOrNull { it.resolve(name, ctx) }
        }
        // P2 门面预注入：预热扩展包 preload 快照（观察启用扩展包 Room Flow，包启停/覆盖安装
        // 即失效重算）。WebView 装配（HtmlWebViewFactory.create）同步取快照——必须尽早启动。
        ExtensionPreloadProvider.start(
            filesRoot = appContext.filesDir,
            daoProvider = { database.extensionPackDao() },
        )
        // P3 网络白名单数据驱动：预热扩展包授权网络域快照（WebView 装配的 CSP 拼装与
        // shouldAllowHttps 拦截判定同步读快照，主线程只读内存）。
        NetworkAllowlistProvider.start(daoProvider = { database.extensionPackDao() })
        // P3 通用层去产品化：宿主层触摸穿透选择器快照（内置兼容包 manifest 声明，随包
        // 启停/覆盖安装即时失效重算；HtmlHostLayer 装配壳文档时同步读快照，主线程只读内存）。
        HtmlHostSelectorsProvider.start(
            filesRoot = appContext.filesDir,
            daoProvider = { database.extensionPackDao() },
        )
    }

    /**
     * 官方内置扩展包种子（启动期后台静默执行）：无行/hash 变化才落库落盘
     * （is_builtin=1、enabled=true、permissions_confirmed=true），同 hash 跳过保留启停态，
     * 删除后下次启动重播种。assets 读取 + 确定性 zip + P1 解析管线全程复用；
     * 失败仅记日志（种子是增强路径，绝不阻塞启动）。
     */
    suspend fun seedBuiltinExtensionPacks() {
        val repo = ExtensionPackRepository.forApplication(appContext.filesDir)
        for (source in BuiltinPackSeeder.SOURCES) {
            runCatching {
                val files = BuiltinPackSeeder.readAssets(appContext, source.assetDir)
                if (files.isEmpty()) error("assets 目录为空：${source.assetDir}")
                val zip = BuiltinPackSeeder.zipOf(files)
                repo.seedBuiltinPack(zip)
            }.onSuccess { result ->
                if (result != null) {
                    Log.i(TAG, "内置扩展包「${source.id}」已种子（${result.mode}）")
                }
            }.onFailure {
                Log.w(TAG, "内置扩展包「${source.id}」种子失败：${it.message}")
            }
        }
    }

    private fun getEmbeddingApiKey(): String {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SecureStore.unwrap(prefs.getString(KEY_EMBEDDING_API_KEY, "") ?: "")
    }

    private fun getEmbeddingBaseUrl(): String {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_EMBEDDING_BASE_URL, "https://api.openai.com/v1")
            ?: "https://api.openai.com/v1"
    }

    companion object {
        private const val TAG = "AppContainer"
        private const val PREFS_NAME = "tavern_settings"
        private const val KEY_EMBEDDING_API_KEY = "embedding_api_key"
        private const val KEY_EMBEDDING_BASE_URL = "embedding_base_url"
    }
}
