package com.mistbell.tavern.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mistbell.tavern.android.data.repository.ChatSettingsResolver
import com.mistbell.tavern.android.ui.common.ModernDivider
import com.mistbell.tavern.android.ui.common.ModernSettingsGroup
import com.mistbell.tavern.android.ui.common.ModernSettingsItem
import com.mistbell.tavern.android.ui.common.ModernTopBar
import com.mistbell.tavern.android.ui.components.ContextTokenLimitSelector
import com.mistbell.tavern.android.ui.components.formatTokenLimit
import kotlinx.coroutines.launch

/**
 * 主设置界面（现代化风格，唯一设置入口）。
 *
 * 原 SettingsScreen 的功能已全部并入本页（双轨 UI 收敛）：
 * 模型参数（编辑默认 API 配置的采样与超时/重试）、上下文长度、深色模式、
 * 提示词模板、全量备份/恢复、反馈日志。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming", "LongMethod", "LongParameterList") // Compose 屏幕级组件的既有形态
@Composable
fun ModernSettingsScreen(
    onBack: (() -> Unit)? = null,
    onNavigateToThemeManager: () -> Unit,
    onNavigateToPromptManagement: () -> Unit,
    onNavigateToRulePacks: () -> Unit = {},
    onNavigateToExtensionPacks: () -> Unit = {},
    onNavigateToQuickReplies: () -> Unit = {},
    onNavigateToModelParams: () -> Unit = {},
    onNavigateToVersionChangelog: () -> Unit = {},
    onNavigateToAbout: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val message by viewModel.message.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    var advancedExpanded by remember { mutableStateOf(false) }
    // 界面可见性（P3 第 2 项「按模式收拢界面」）：简洁模式收起世界书/提示词/规则包/扩展包/
    // 实验功能/渲染引擎等入口（见 UserModeConfig KDoc），恒可见项不受影响。
    // 模式为 null（常驻流尚未读回，未知）期间不渲染任何随模式变化的入口，与闸门「未知不放行」同一口径
    val uiMode by viewModel.uiMode.collectAsState()
    val userModeConfig = uiMode?.toConfig()

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    // API 配置卡片区（左右滑动切换，长按预览所有配置）
    val apiConfigViewModel: ApiConfigViewModel = viewModel()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            ModernTopBar(
                title = "设置",
                subtitle = "偏好与配置",
                onBack = onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // ============ 基础设置（直接展示）============

            UiModeSettingsSection(viewModel)

            ApiSettingsSection(
                apiConfigViewModel = apiConfigViewModel,
            )

            ConversationSettingsSection(viewModel)

            AppearanceSettingsSection(viewModel, onNavigateToThemeManager)

            DataManagementSection(viewModel, isLoading)

            // ============ 恒可见（简洁模式也显示：模型参数属「照常执行」，快捷回复不在执行闸门链上）============
            // 模型参数入口（原在「高级设置」折叠组内；收拢后两种模式都保留，移出折叠）
            ModelParamsEntrySection(onNavigateToModelParams)

            // 快捷回复（原在「提示词管理」组内；执行边界之外，恒可见——单独成组）
            QuickReplyEntrySection(onNavigateToQuickReplies)

            // ============ 仅高级模式（世界书/正则/提示词/规则包/扩展包/实验功能的入口收进高级）============

            AdvancedFeature(userModeConfig) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModernSettingsGroup(title = "⚙️ 高级设置") {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "高级功能",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "提示词、规则包、扩展包与实验功能",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            TextButton(onClick = { advancedExpanded = !advancedExpanded }) {
                                Text(if (advancedExpanded) "收起" else "展开")
                                Icon(
                                    imageVector =
                                        if (advancedExpanded) {
                                            Icons.Default.ExpandLess
                                        } else {
                                            Icons.Default.ExpandMore
                                        },
                                    contentDescription = null,
                                )
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = advancedExpanded,
                        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // 自定义提示词 / 规则包 / 扩展包 + 全局提示词模板卡（快捷回复已移出恒可见区）
                            PromptSettingsSection(
                                onNavigateToPromptManagement,
                                onNavigateToRulePacks,
                                onNavigateToExtensionPacks,
                            )

                            ExperimentalFeaturesSection()
                        }
                    }
                }
            }

            AboutSection(
                onNavigateToVersionChangelog = onNavigateToVersionChangelog,
                onNavigateToAbout = onNavigateToAbout,
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * API 设置区域（卡片堆叠式管理为主入口）
 */
@Suppress("FunctionNaming", "LongMethod") // Compose 屏幕级 section 的既有形态
@Composable
private fun ApiSettingsSection(
    apiConfigViewModel: ApiConfigViewModel,
) {
    ModernSettingsGroup(title = "🔧 AI 连接") {
        // 内联 API 卡片管理：左右滑动切换配置，长按预览所有配置
        InlineApiCardsSection(viewModel = apiConfigViewModel)
    }
}

/**
 * 界面模式（P3 第 1 项，docs/UI_MODE.md）：设置列表最前面的一项。只提供切换入口；
 * 执行闸门读同一 settings 值，改写后响应式生效，无需重启。第 2 项起它同时驱动本页
 * 其余入口的可见性（见 UserModeConfig）。模式未知（null）期间显示「读取中…」占位、
 * 不开弹窗，不落「高级」的缺省观感。
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun UiModeSettingsSection(viewModel: SettingsViewModel) {
    val uiMode by viewModel.uiMode.collectAsState()
    var showModeDialog by remember { mutableStateOf(false) }

    ModernSettingsGroup(title = "🧭 界面模式") {
        ModernSettingsItem(
            title = "界面模式",
            subtitle = "简洁模式下正则、规则包、脚本、扩展钩子、HTML 界面与 MVU 不运行；全局书、人设书和自定义提示词仍会进提示词",
            icon = Icons.Default.School,
            onClick = { if (uiMode != null) showModeDialog = true },
            trailing = {
                Text(
                    text = uiMode?.displayName ?: "读取中…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
    }

    if (showModeDialog && uiMode != null) {
        UserModeSelectionDialog(
            currentMode = uiMode!!,
            onModeSelected = { mode ->
                showModeDialog = false
                if (mode != uiMode) viewModel.setUiMode(mode)
            },
            onDismiss = { showModeDialog = false },
        )
    }
}

/**
 * 模型参数入口：下钻到独立页面（编辑默认 API 配置的采样与超时/重试）
 */
@Suppress("FunctionNaming")
@Composable
private fun ModelParamsEntrySection(onNavigateToModelParams: () -> Unit) {
    ModernSettingsGroup(title = "🎛️ 模型参数") {
        ModernSettingsItem(
            title = "模型参数",
            subtitle = "采样、输出预算、超时与重试（作用于默认 API 配置）",
            icon = Icons.Default.Tune,
            onClick = onNavigateToModelParams,
        )
    }
}

/**
 * 对话设置区域
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming", "LongMethod") // Compose 组件按官方约定 PascalCase 命名；本区含默认记忆与抽取模型
@Composable
private fun ConversationSettingsSection(viewModel: SettingsViewModel) {
    val defaultContextTokens by viewModel.defaultContextTokens.collectAsState()
    val sessionMemoryDefaultOn by viewModel.sessionMemoryDefaultOn.collectAsState()
    val memoryExtractionProviderId by viewModel.memoryExtractionProviderId.collectAsState()
    val memoryExtractionModel by viewModel.memoryExtractionModel.collectAsState()
    val extractionConfigOptions by viewModel.memoryExtractionConfigOptions.collectAsState()
    var extractionProviderExpanded by remember { mutableStateOf(false) }
    val selectedExtractionName =
        extractionConfigOptions.find { it.id == memoryExtractionProviderId }?.name ?: "跟随对话所用配置"

    ModernSettingsGroup(title = "💬 对话设置") {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "新会话默认开启会话记忆",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text =
                        ChatSettingsResolver.SESSION_MEMORY_COST_COPY +
                            "。关闭即暂停全部会话记忆，可随时恢复。升级前已有的会话保持关闭，超过 60 楼会提示一次。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = sessionMemoryDefaultOn,
                onCheckedChange = { viewModel.setSessionMemoryDefaultOn(it) },
            )
        }

        ModernDivider()

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "记忆抽取模型",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "可单独指定更便宜的配置与模型；留空则用这场对话的模型",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ExposedDropdownMenuBox(
                expanded = extractionProviderExpanded,
                onExpandedChange = { extractionProviderExpanded = it },
            ) {
                OutlinedTextField(
                    value = selectedExtractionName,
                    onValueChange = {},
                    readOnly = true,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .menuAnchor(),
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = extractionProviderExpanded)
                    },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                )
                ExposedDropdownMenu(
                    expanded = extractionProviderExpanded,
                    onDismissRequest = { extractionProviderExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("跟随对话所用配置") },
                        onClick = {
                            viewModel.setMemoryExtractionProviderId("")
                            extractionProviderExpanded = false
                        },
                    )
                    extractionConfigOptions.forEach { config ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(config.name, fontWeight = FontWeight.Medium)
                                    if (config.model.isNotBlank()) {
                                        Text(
                                            "模型: ${config.model}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                viewModel.setMemoryExtractionProviderId(config.id)
                                extractionProviderExpanded = false
                            },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = memoryExtractionModel,
                onValueChange = { viewModel.setMemoryExtractionModel(it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("抽取模型（可留空）") },
                placeholder = { Text("用该配置自己的模型") },
                singleLine = true,
            )
        }

        ModernDivider()

        // 上下文长度：新会话的默认上下文 token 预算（与会话级设置共用同一组预设档位）
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "默认上下文长度",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "新会话的默认上下文 token 预算",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = formatTokenLimit(defaultContextTokens),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            ContextTokenLimitSelector(
                value = defaultContextTokens,
                // 全局页自身即真相源：组件不提供"跟随全局"档，回调值恒非空
                onValueChange = { value -> value?.let { viewModel.setDefaultContextTokens(it) } },
            )
        }
    }
}

/**
 * 快捷回复入口（恒可见：快捷回复聚合不在执行闸门链上，docs/UI_MODE.md §1）
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun QuickReplyEntrySection(onNavigateToQuickReplies: () -> Unit) {
    ModernSettingsGroup(title = "⚡ 快捷回复") {
        ModernSettingsItem(
            title = "快捷回复",
            subtitle = "输入区上方的可点击按钮：发送、填入、执行命令",
            icon = Icons.Default.Edit,
            onClick = onNavigateToQuickReplies,
        )
    }
}

/**
 * 提示词设置区域（仅高级模式）：自定义提示词 / 规则包 / 扩展包入口
 * + 全局提示词模板（主提示词/用户名/人设/群聊规范——仍会进提示词，只是不能在简洁模式里改）
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun PromptSettingsSection(
    onNavigateToPromptManagement: () -> Unit,
    onNavigateToRulePacks: () -> Unit = {},
    onNavigateToExtensionPacks: () -> Unit = {},
) {
    val promptViewModel: CustomPromptViewModel = viewModel()
    val enabledPromptsCount by promptViewModel.enabledPromptsCount.collectAsState()

    ModernSettingsGroup(title = "📝 提示词管理") {
        ModernSettingsItem(
            title = "自定义提示词",
            subtitle = "管理破甲、文风等提示词 • 当前启用: $enabledPromptsCount 个",
            icon = Icons.Default.Edit,
            onClick = onNavigateToPromptManagement,
        )
        ModernSettingsItem(
            title = "规则包",
            subtitle = "导入/分享规则包：提示词块、输出正则、自定义宏",
            icon = Icons.Default.Edit,
            onClick = onNavigateToRulePacks,
        )
        ModernSettingsItem(
            title = "扩展包",
            subtitle = "导入/管理扩展包：权限清单确认、启停、覆盖安装",
            icon = Icons.Default.Extension,
            onClick = onNavigateToExtensionPacks,
        )
    }

    // 全局提示词模板卡片（键常量与解析见 ChatSettingsResolver）
    PromptTemplateCard(viewModel())
}

/**
 * 外观设置区域
 */
@Suppress("FunctionNaming", "LongMethod") // Compose 屏幕级 section 的既有形态
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSettingsSection(
    viewModel: SettingsViewModel,
    onNavigateToThemeManager: () -> Unit,
) {
    val darkMode by viewModel.darkMode.collectAsState()
    var darkModeExpanded by remember { mutableStateOf(false) }

    ModernSettingsGroup(title = "🎨 外观") {
        ModernSettingsItem(
            title = "主题管理",
            subtitle = "主题色、字体大小、消息样式",
            icon = Icons.Default.Palette,
            onClick = onNavigateToThemeManager,
        )

        ModernDivider()

        // 深色模式：跟随系统 / 浅色 / 深色
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "深色模式",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "跟随系统 / 手动切换",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ExposedDropdownMenuBox(
                expanded = darkModeExpanded,
                onExpandedChange = { darkModeExpanded = it },
            ) {
                Surface(
                    onClick = { darkModeExpanded = true },
                    modifier =
                        Modifier
                            .menuAnchor()
                            .width(108.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = ButtonDefaults.outlinedButtonBorder,
                ) {
                    Text(
                        text =
                            when (darkMode) {
                                "light" -> "浅色"
                                "dark" -> "深色"
                                else -> "跟随系统"
                            },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                ExposedDropdownMenu(
                    expanded = darkModeExpanded,
                    onDismissRequest = { darkModeExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("跟随系统") },
                        onClick = {
                            viewModel.setDarkMode("system")
                            darkModeExpanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("浅色") },
                        onClick = {
                            viewModel.setDarkMode("light")
                            darkModeExpanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("深色") },
                        onClick = {
                            viewModel.setDarkMode("dark")
                            darkModeExpanded = false
                        },
                    )
                }
            }
        }
    }
}

/**
 * 数据管理区域（全量备份/恢复）
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun DataManagementSection(
    viewModel: SettingsViewModel,
    isLoading: Boolean,
) {
    DataBackupCard(viewModel = viewModel, isLoading = isLoading)
}

/**
 * 实验性功能区域（功能就绪前仅展示说明，不提供死开关）
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun ExperimentalFeaturesSection() {
    ModernSettingsGroup(title = "🔬 实验性功能") {
        HtmlUiToggleItem()
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = "函数调用、多模态等实验能力正在开发中，就绪前不开放",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

/**
 * HTML 界面开关：默认关；开启前弹风险确认。文案与 [com.mistbell.tavern.android.ui.chat.htmlui.HtmlUiSandbox]
 * 的实际策略逐条对齐（内联脚本运行、https 被动资源与扩展包授权域放行、DOM 存储/文件/
 * 地理位置/下载禁用、页面桥对卡片脚本开放本会话消息与变量），不夸大也不弱化。
 */
@Suppress("FunctionNaming", "LongMethod") // Compose 组件按官方约定 PascalCase 命名；单开关项含确认对话框
@Composable
private fun HtmlUiToggleItem() {
    val db = com.mistbell.tavern.android.TavernApplication.instance.container.database
    val scope = rememberCoroutineScope()
    val enabled by
        db.settingsDao().observeValue("html_ui_enabled")
            .collectAsStateWithLifecycle(initialValue = null)
    var showConfirm by remember { mutableStateOf(false) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("HTML 界面", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                "楼层 HTML 在沙箱 WebView 中渲染：内联脚本可运行；网络只放行 https 被动资源与扩展包授权域；" +
                    "卡片脚本可读写本会话消息与变量（开启前有详细说明）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled == "1",
            onCheckedChange = { wantOn ->
                if (wantOn) {
                    showConfirm = true
                } else {
                    scope.launch {
                        db.settingsDao().upsert(
                            com.mistbell.tavern.android.data.local.entity.SettingsEntity("html_ui_enabled", "0"),
                        )
                    }
                }
            },
        )
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("启用 HTML 界面？") },
            text = {
                Text(
                    "部分角色卡（如含酒馆助手脚本的卡）会在消息中携带可交互 HTML 界面。\n\n" +
                        "开启后，这些界面中的内联脚本会在沙箱 WebView 中运行：\n" +
                        "· 网络：只放行 https 的图片/样式/字体/音视频等被动资源，以及已启用扩展包" +
                        "声明且经你确认的接口域名；外链脚本、其余接口与页面跳转一律拦截。\n" +
                        "· 能力禁用：DOM 存储、文件访问、地理位置、下载与多窗口。\n" +
                        "· 会话数据：卡片脚本可以读写当前会话的消息（含批量增删改）与变量、" +
                        "触发生成、订阅聊天事件——页面桥对所有卡片脚本开放，不按扩展包权限裁剪。\n\n" +
                        "以上按当前实现如实描述：沙箱拦住的是页面对外部的请求与跳转，" +
                        "拦不住脚本使用上述会话能力——仍请只对信任的卡片开启。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    scope.launch {
                        db.settingsDao().upsert(
                            com.mistbell.tavern.android.data.local.entity.SettingsEntity("html_ui_enabled", "1"),
                        )
                    }
                }) {
                    Text("启用")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 关于区域
 */
@Suppress("FunctionNaming") // Compose 组件按官方约定 PascalCase 命名
@Composable
private fun AboutSection(
    onNavigateToVersionChangelog: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    var showCrashLogDialog by remember { mutableStateOf(false) }

    ModernSettingsGroup(title = "ℹ️ 关于") {
        ModernSettingsItem(
            title = "版本日志",
            subtitle = "查看版本更新记录",
            icon = Icons.Default.Description,
            onClick = onNavigateToVersionChangelog,
        )

        ModernDivider()

        ModernSettingsItem(
            title = "反馈日志",
            subtitle = "查看崩溃日志、导出反馈给开发者",
            icon = Icons.Default.Refresh,
            onClick = { showCrashLogDialog = true },
        )

        ModernDivider()

        ModernSettingsItem(
            title = "关于",
            subtitle = "应用信息、帮助文档",
            icon = Icons.Default.Info,
            onClick = onNavigateToAbout,
        )
    }

    if (showCrashLogDialog) {
        CrashLogDialog(onDismiss = { showCrashLogDialog = false })
    }
}
