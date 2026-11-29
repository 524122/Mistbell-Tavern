package com.mistbell.tavern.android.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mistbell.tavern.android.ui.chat.ChatScreen
import com.mistbell.tavern.android.ui.chat.ChatViewModel
import com.mistbell.tavern.android.ui.settings.SettingsViewModel
import com.mistbell.tavern.android.ui.themepack.ThemeManagerScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

object Routes {
    const val FOCUS_MESSAGE_ID = "focusMessageId"
    const val MAIN = "main"
    const val ONBOARDING = "onboarding"
    const val IMPORT = "import"
    const val CHAT = "chat/{sessionId}/{characterId}"
    const val CHAT_SETUP = "chat_setup?characterId={characterId}"
    const val CHAT_SETTINGS = "chat_settings/{sessionId}"
    const val CHARACTER_EDITOR = "character_editor/{characterId}"
    const val CHARACTER_REGEX = "character_regex/{characterId}"
    const val GLOBAL_REGEX = "global_regex"
    const val WORLD_BOOK_DETAIL = "world_book_detail/{bookId}"
    const val MEMORY_LIST = "memory_list?sessionId={sessionId}&characterId={characterId}"
    const val VERSION_CHANGELOG = "version_changelog"
    const val THEME_MANAGER = "theme_manager"
    const val ABOUT = "about"
    const val PROMPT_MANAGEMENT = "prompt_management"
    const val RULE_PACKS = "rule_packs"
    const val EXTENSION_PACKS = "extension_packs"
    const val QUICK_REPLIES = "quick_replies"
    const val MODEL_PARAMS = "model_params"

    fun chat(
        sessionId: String,
        characterId: String,
    ) = "chat/$sessionId/$characterId"

    fun chatSettings(sessionId: String) = "chat_settings/$sessionId"

    fun chatSetup(characterId: String? = null) = if (characterId != null) "chat_setup?characterId=$characterId" else "chat_setup"

    fun characterEditor(characterId: String? = null) = if (characterId != null) "character_editor/$characterId" else "character_editor/new"

    fun characterRegex(characterId: String) = "character_regex/$characterId"

    fun worldBookDetail(bookId: String) = "world_book_detail/$bookId"

    fun themeManager() = "theme_manager"

    fun promptManagement() = "prompt_management"

    fun memoryList(
        sessionId: String? = null,
        characterId: String? = null,
    ): String {
        val params =
            buildList {
                if (!sessionId.isNullOrBlank()) add("sessionId=$sessionId")
                if (!characterId.isNullOrBlank()) add("characterId=$characterId")
            }
        return if (params.isEmpty()) "memory_list" else "memory_list?${params.joinToString("&")}"
    }
}

// 默认动画配置
private const val ANIMATION_DURATION = 450

private fun defaultEnterTransition(): EnterTransition {
    return slideInHorizontally(
        initialOffsetX = { it },
        animationSpec =
            tween(
                durationMillis = ANIMATION_DURATION,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
    ) +
        fadeIn(
            animationSpec =
                tween(
                    durationMillis = ANIMATION_DURATION,
                    easing = androidx.compose.animation.core.LinearEasing,
                ),
        )
}

private fun defaultExitTransition(): ExitTransition {
    return fadeOut(
        animationSpec =
            tween(
                durationMillis = ANIMATION_DURATION,
                easing = androidx.compose.animation.core.LinearEasing,
            ),
    )
}

private fun defaultPopEnterTransition(): EnterTransition {
    return fadeIn(
        animationSpec =
            tween(
                durationMillis = ANIMATION_DURATION,
                easing = androidx.compose.animation.core.LinearEasing,
            ),
    )
}

private fun defaultPopExitTransition(): ExitTransition {
    return slideOutHorizontally(
        targetOffsetX = { it },
        animationSpec =
            tween(
                durationMillis = ANIMATION_DURATION,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
    ) +
        fadeOut(
            animationSpec =
                tween(
                    durationMillis = ANIMATION_DURATION,
                    easing = androidx.compose.animation.core.LinearEasing,
                ),
        )
}

@Composable
fun AppNavigation(chatViewModel: ChatViewModel? = null) {
    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as android.app.Application
    val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(app)

    // 首启引导门控（v0.8）：读完标记前不挂载 NavHost（避免 startDestination 闪烁），
    // 未完成的设备以引导页为起点，完成后标记落库、导航栈弹出引导页
    var onboardingDone by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        onboardingDone =
            withContext(Dispatchers.IO) {
                com.mistbell.tavern.android.TavernApplication.instance.container.database.settingsDao()
                    .getValue("onboarding_done") == "1"
            }
    }

    // Observe navigation events from ChatViewModel (for drawer -> navigation)
    if (chatViewModel != null) {
        val navEvent by chatViewModel.navigationEvent.collectAsState()
        LaunchedEffect(navEvent) {
            navEvent?.let { route ->
                navController.navigate(route)
                chatViewModel.clearNavigationEvent()
            }
        }
    }

    val startDestination = onboardingDone
    if (startDestination == null) {
        // 标记读取中：空白背景，避免主题/导航双重闪烁
        return
    }

    androidx.compose.material3.Surface(
        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
        color = androidx.compose.material3.MaterialTheme.colorScheme.background,
    ) {
        NavHost(
            navController = navController,
            startDestination =
                if (startDestination) {
                    Routes.MAIN
                } else {
                    Routes.ONBOARDING
                },
        ) {
            composable(
                route = Routes.ONBOARDING,
                enterTransition = { defaultPopEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.onboarding.OnboardingScreen(
                    onFinished = {
                        navController.navigate(Routes.MAIN) {
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                        }
                    },
                    // 首启引导的「导入角色卡」按钮改为进入「导入」页（P3 第 3 项）；引导其余内容不动
                    onOpenImport = {
                        navController.navigate(Routes.IMPORT)
                    },
                )
            }
            composable(
                route = Routes.MAIN,
                enterTransition = { defaultPopEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.main.MainScreen(
                    onChatClick = { sessionId, characterId ->
                        navController.navigate(Routes.chat(sessionId, characterId))
                    },
                    onNewChatClick = {
                        navController.navigate(Routes.chatSetup())
                    },
                    onEditCharacter = { characterId ->
                        navController.navigate(Routes.characterEditor(characterId))
                    },
                    onNewCharacter = {
                        navController.navigate(Routes.characterEditor())
                    },
                    onOpenImport = {
                        navController.navigate(Routes.IMPORT)
                    },
                    onNavigateToPromptManagement = {
                        navController.navigate(Routes.promptManagement())
                    },
                    onNavigateToRulePacks = {
                        navController.navigate(Routes.RULE_PACKS)
                    },
                    onNavigateToExtensionPacks = {
                        navController.navigate(Routes.EXTENSION_PACKS)
                    },
                    onNavigateToQuickReplies = {
                        navController.navigate(Routes.QUICK_REPLIES)
                    },
                    onNavigateToModelParams = {
                        navController.navigate(Routes.MODEL_PARAMS)
                    },
                    onNavigateToWorldBookDetail = { bookId ->
                        navController.navigate(Routes.worldBookDetail(bookId))
                    },
                    onNavigateToChatSetup = { characterId ->
                        navController.navigate(Routes.chatSetup(characterId))
                    },
                    onNavigateToVersionChangelog = {
                        android.util.Log.d("AppNavigation", "MainScreen -> 导航到版本更新日志")
                        navController.navigate(Routes.VERSION_CHANGELOG)
                    },
                    onNavigateToAbout = {
                        navController.navigate(Routes.ABOUT)
                    },
                    onNavigateToThemeManager = {
                        navController.navigate(Routes.themeManager())
                    },
                    onOpenGlobalRegex = {
                        navController.navigate(Routes.GLOBAL_REGEX)
                    },
                    onOpenCharacterRegex = { characterId ->
                        navController.navigate(Routes.characterRegex(characterId))
                    },
                )
            }

            composable(
                route = Routes.CHAT,
                arguments =
                    listOf(
                        navArgument("sessionId") { type = NavType.StringType },
                        navArgument("characterId") { type = NavType.StringType },
                    ),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val chatVm = chatViewModel ?: viewModel(factory = factory)
                val sessionId = backStackEntry.arguments?.getString("sessionId")
                val characterId = backStackEntry.arguments?.getString("characterId")

                // 初始化 ViewModel 加载会话数据
                LaunchedEffect(sessionId, characterId) {
                    if (sessionId == "auto" && characterId != null) {
                        // 自动查找或创建会话
                        val db = com.mistbell.tavern.android.TavernApplication.instance.container.database
                        val existingSessionsList =
                            db.sessionDao().getByCharacter("local-user", characterId)
                                .first()

                        val actualSessionId =
                            if (existingSessionsList.isNotEmpty()) {
                                existingSessionsList[0].id
                            } else {
                                // 创建新会话 - 使用默认 API 配置（api_configs 表）
                                val defaultApiConfig = db.apiConfigDao().getDefault()

                                val newSessionId = java.util.UUID.randomUUID().toString()
                                val now = java.time.Instant.now().toString()

                                val session =
                                    com.mistbell.tavern.android.data.local.entity.SessionEntity(
                                        id = newSessionId,
                                        ownerId = "local-user",
                                        characterId = characterId,
                                        title = "新对话",
                                        createdAt = now,
                                        updatedAt = now,
                                        messageCount = 0,
                                        providerId = defaultApiConfig?.id ?: "",
                                        modelId = defaultApiConfig?.model ?: "",
                                        worldBookId = "",
                                        summaryJson = "",
                                        unreadCount = 0,
                                        isPinned = false,
                                        pinnedAt = null,
                                        isMuted = false,
                                        enableLongTermMemory =
                                            com.mistbell.tavern.android.data.repository.ChatSettingsResolver
                                                .newSessionLongTermMemory(
                                                    null,
                                                    db.settingsDao().getValue(
                                                        com.mistbell.tavern.android.data.repository.ChatSettingsResolver
                                                            .KEY_SESSION_MEMORY_DEFAULT_ON,
                                                    ),
                                                ),
                                    )
                                db.sessionDao().upsert(session)

                                // 插入开场白（F2.1：先用宏引擎渲染 {{char}}/{{user}} 等）
                                val characterEntity = db.characterDao().getById(characterId)
                                if (characterEntity != null && characterEntity.firstMes.isNotBlank()) {
                                    // 宏上下文：用户名与人设取全局设置（键常量收敛在 ChatSettingsResolver）
                                    val mctx =
                                        com.mistbell.tavern.android.util.MacroContext(
                                            char = characterEntity.name,
                                            user =
                                                com.mistbell.tavern.android.data.repository.ChatSettingsResolver
                                                    .userName(db.settingsDao().getValue("user_name")),
                                            description = characterEntity.description,
                                            personality = characterEntity.personality,
                                            scenario = characterEntity.scenario,
                                            persona =
                                                com.mistbell.tavern.android.data.repository.ChatSettingsResolver
                                                    .userPersona(db.settingsDao().getValue("user_persona")),
                                        )
                                    val firstMessage =
                                        com.mistbell.tavern.android.data.local.entity.MessageEntity(
                                            id = java.util.UUID.randomUUID().toString(),
                                            sessionId = newSessionId,
                                            ownerId = "local-user",
                                            characterId = characterId,
                                            role = "assistant",
                                            content = com.mistbell.tavern.android.util.MacroEngine.render(characterEntity.firstMes, mctx),
                                            thinking = null,
                                            createdAt = now,
                                            memoryIdsJson = "[]",
                                            swipesJson = "[]",
                                            swipeIndex = 0,
                                            thinkingSwipesJson = "[]",
                                            isRead = true,
                                        )
                                    db.messageDao().upsert(firstMessage)
                                    db.sessionDao().upsert(session.copy(messageCount = 1, updatedAt = now))
                                }

                                newSessionId
                            }

                        chatVm.loadSession(actualSessionId, characterId)
                    } else if (sessionId != null && characterId != null && sessionId != "new") {
                        chatVm.loadSession(sessionId, characterId)
                    }
                }

                LaunchedEffect(chatVm, backStackEntry) {
                    backStackEntry.savedStateHandle
                        .getStateFlow(Routes.FOCUS_MESSAGE_ID, "")
                        .collect { id ->
                            if (id.isNotBlank()) {
                                chatVm.requestFocusMessage(id)
                                backStackEntry.savedStateHandle[Routes.FOCUS_MESSAGE_ID] = ""
                            }
                        }
                }

                ChatScreen(
                    viewModel = chatVm,
                    onMenuClick = { navController.popBackStack() },
                    onSettingsClick = {
                        val targetSessionId = chatVm.activeSessionId.value
                        if (targetSessionId.isNotBlank()) {
                            navController.navigate(Routes.chatSettings(targetSessionId))
                        }
                    },
                    // 「记忆可见 v0」：注入明细弹层 → 记忆管理页（按当前会话/主角色过滤）
                    onNavigateToMemoryManagement = {
                        navController.navigate(
                            Routes.memoryList(
                                sessionId = chatVm.activeSessionId.value,
                                characterId = chatVm.activeCharacterId.value,
                            ),
                        )
                    },
                )
            }

            // 「导入」页（P3 第 3 项）：角色卡 / 酒馆数据文件夹 / 世界书 / 聊天记录 / 备份
            composable(
                route = Routes.IMPORT,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.import.ImportScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.CHAT_SETUP,
                arguments =
                    listOf(
                        navArgument("characterId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val characterId = backStackEntry.arguments?.getString("characterId")
                com.mistbell.tavern.android.ui.chat.ChatSetupScreen(
                    initialCharacterId = characterId,
                    onBack = { navController.popBackStack() },
                    onStartChat = { sessionId, characterIds ->
                        // 使用第一个角色 ID 作为主角色
                        val mainCharacterId = characterIds.firstOrNull() ?: "default"
                        android.util.Log.d("Navigation", "Starting chat: sessionId=$sessionId, characterId=$mainCharacterId")
                        navController.navigate(Routes.chat(sessionId, mainCharacterId)) {
                            popUpTo(Routes.MAIN) { inclusive = false }
                        }
                    },
                )
            }

            composable(
                route = Routes.CHAT_SETTINGS,
                arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val sessionId = backStackEntry.arguments?.getString("sessionId")
                com.mistbell.tavern.android.ui.chat.ChatSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onNavigateToMemoryManagement = {
                        navController.navigate(Routes.memoryList(sessionId = sessionId))
                    },
                    sessionId = sessionId,
                )
            }

            composable(
                route = Routes.CHARACTER_EDITOR,
                arguments = listOf(navArgument("characterId") { type = NavType.StringType }),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val characterId = backStackEntry.arguments?.getString("characterId")
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mistbell.tavern.android.ui.character.LocalCharacterRegexNavigation provides
                        { id -> navController.navigate(Routes.characterRegex(id)) },
                ) {
                    com.mistbell.tavern.android.ui.character.CharacterEditorScreen(
                        characterId = characterId,
                        onBack = { navController.popBackStack() },
                    )
                }
            }

            composable(
                route = Routes.CHARACTER_REGEX,
                arguments = listOf(navArgument("characterId") { type = NavType.StringType }),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                com.mistbell.tavern.android.ui.character.CharacterRegexManagerScreen(
                    characterId = backStackEntry.arguments?.getString("characterId").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.GLOBAL_REGEX,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.regex.GlobalRegexManagerScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.WORLD_BOOK_DETAIL,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType }),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val bookId = backStackEntry.arguments?.getString("bookId")
                com.mistbell.tavern.android.ui.worldbook.WorldBookDetailScreen(
                    bookId = bookId ?: "",
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.MEMORY_LIST,
                arguments =
                    listOf(
                        navArgument("sessionId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("characterId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) { backStackEntry ->
                val sessionId = backStackEntry.arguments?.getString("sessionId")
                val characterId = backStackEntry.arguments?.getString("characterId")
                com.mistbell.tavern.android.ui.memory.StructuredMemoryScreen(
                    ownerId = "local-user",
                    characterId = characterId,
                    sessionId = sessionId,
                    onBack = { navController.popBackStack() },
                    onJumpToSource = { messageId ->
                        if (!sessionId.isNullOrBlank() && !characterId.isNullOrBlank()) {
                            val chatRoute = Routes.chat(sessionId, characterId)
                            val landedOnChat = navController.popBackStack(chatRoute, inclusive = false)
                            if (!landedOnChat) {
                                navController.navigate(chatRoute)
                            }
                            navController.currentBackStackEntry
                                ?.savedStateHandle
                                ?.set(Routes.FOCUS_MESSAGE_ID, messageId)
                        }
                    },
                )
            }

            composable(
                route = Routes.VERSION_CHANGELOG,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                val settingsViewModel: SettingsViewModel = viewModel(factory = factory)
                com.mistbell.tavern.android.ui.settings.VersionChangelogScreen(
                    onBack = { navController.popBackStack() },
                    viewModel = settingsViewModel,
                )
            }

            composable(
                route = Routes.THEME_MANAGER,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                ThemeManagerScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            // 规则包管理
            composable(
                route = Routes.RULE_PACKS,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.rulepack.RulePackManagerScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            // 扩展包管理（P1 管理平面）
            composable(
                route = Routes.EXTENSION_PACKS,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.extensionpack.ExtensionPackManagerScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            // 快捷回复管理
            composable(
                route = Routes.QUICK_REPLIES,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.quickreply.QuickReplyManagerScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            // 提示词管理
            composable(
                route = Routes.PROMPT_MANAGEMENT,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                val viewModel: com.mistbell.tavern.android.ui.settings.CustomPromptViewModel = viewModel()
                val prompts by viewModel.allPrompts.collectAsState()
                val message by viewModel.message.collectAsState()

                LaunchedEffect(message) {
                    message?.let {
                        // 待实现：显示 Snackbar
                        viewModel.clearMessage()
                    }
                }

                com.mistbell.tavern.android.ui.settings.PromptManagementScreen(
                    prompts = prompts,
                    onAddPrompt = { prompt -> viewModel.addPrompt(prompt) },
                    onEditPrompt = { prompt -> viewModel.updatePrompt(prompt) },
                    onDeletePrompt = { id -> viewModel.deletePrompt(id) },
                    onTogglePrompt = { id, enabled -> viewModel.togglePrompt(id, enabled) },
                    onReorderPrompts = { /* 待实现：实现重排序 */ },
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.MODEL_PARAMS,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.settings.ModelParamsScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.ABOUT,
                enterTransition = { defaultEnterTransition() },
                exitTransition = { defaultExitTransition() },
                popEnterTransition = { defaultPopEnterTransition() },
                popExitTransition = { defaultPopExitTransition() },
            ) {
                com.mistbell.tavern.android.ui.settings.AboutScreen(
                    onBack = { navController.popBackStack() },
                    onNavigateToVersionChangelog = {
                        navController.navigate(Routes.VERSION_CHANGELOG)
                    },
                )
            }
        }
    }
}
