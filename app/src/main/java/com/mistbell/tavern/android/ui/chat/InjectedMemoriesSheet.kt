package com.mistbell.tavern.android.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.MemoryType
import com.mistbell.tavern.android.data.api.model.StructuredMemory
import com.mistbell.tavern.android.data.memory.FactSource
import com.mistbell.tavern.android.data.memory.SessionMemoryPanel

/** 忘记确认框里预览记忆正文的截断长度（只示意，不是数据操作） */
private const val FORGET_PREVIEW_CHARS = 40

/** 还回顾了的早先对话行（只读展示，不是结构化记忆，不能编辑/忘记） */
data class RecalledMessageLine(
    val messageId: String,
    val content: String,
)

/**
 * 「它记得」面板数据（P2 标记升级为 P4 四栏）。
 *
 * 由 ChatViewModel 在打开时按 id 回库取正文，并带上本会话全部有效 / 失效条目。
 */
data class InjectedMemoriesDetail(
    val messageId: String,
    val memories: List<StructuredMemory>,
    val recallLines: List<RecalledMessageLine>,
    val otherActive: List<StructuredMemory> = emptyList(),
    val inactive: List<StructuredMemory> = emptyList(),
    val sourceFloors: Map<Long, Pair<String, Int>> = emptyMap(),
    val sourceJumpIds: List<Long> = emptyList(),
) {
    fun hasContent(): Boolean =
        memories.isNotEmpty() ||
            recallLines.isNotEmpty() ||
            otherActive.isNotEmpty() ||
            inactive.isNotEmpty()
}

data class InjectedMemoriesSheetCallbacks(
    val onDismiss: () -> Unit,
    /** 保存编辑（参数：记忆、新正文）；归属与落库由 ChatViewModel 走仓库层 */
    val onEditMemory: (StructuredMemory, String) -> Unit,
    /** 忘记（已经过确认）；下一轮不再注入，且从所有消息的清单里移除 */
    val onForgetMemory: (StructuredMemory) -> Unit,
    /** 进入记忆管理（Routes.memoryList(sessionId, characterId)，导航由宿主层接线） */
    val onOpenMemoryManagement: () -> Unit,
    val onJumpToSource: (messageId: String) -> Unit = {},
    val onRestoreMemory: (StructuredMemory) -> Unit = {},
)

/**
 * 「记忆可见 v0」注入明细底部弹层。
 *
 * 结构硬性要求：**整个弹层只有这一个 [LazyColumn]**——标题、分组、条目、按钮全部是列表项，
 * 条目多时下面的「进入记忆管理」始终可达（不套 Column+verticalScroll，不写不可滚动的 Column）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InjectedMemoriesSheet(
    detail: InjectedMemoriesDetail?,
    callbacks: InjectedMemoriesSheetCallbacks,
) {
    var editingMemory by remember { mutableStateOf<StructuredMemory?>(null) }
    var forgettingMemory by remember { mutableStateOf<StructuredMemory?>(null) }
    ModalBottomSheet(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        InjectedMemoriesSheetContent(
            detail = detail,
            onEditClick = { editingMemory = it },
            onForgetClick = { forgettingMemory = it },
            onOpenMemoryManagement = callbacks.onOpenMemoryManagement,
            onJumpToSource = callbacks.onJumpToSource,
            onRestoreMemory = callbacks.onRestoreMemory,
        )
    }
    editingMemory?.let { memory ->
        EditInjectedMemoryDialog(
            memory = memory,
            onDismiss = { editingMemory = null },
            onSave = { newContent ->
                callbacks.onEditMemory(memory, newContent)
                editingMemory = null
            },
        )
    }
    forgettingMemory?.let { memory ->
        ForgetInjectedMemoryDialog(
            memory = memory,
            onDismiss = { forgettingMemory = null },
            onConfirm = {
                callbacks.onForgetMemory(memory)
                forgettingMemory = null
            },
        )
    }
}

@Composable
private fun InjectedMemoriesSheetContent(
    detail: InjectedMemoriesDetail?,
    onEditClick: (StructuredMemory) -> Unit,
    onForgetClick: (StructuredMemory) -> Unit,
    onOpenMemoryManagement: () -> Unit,
    onJumpToSource: (String) -> Unit,
    onRestoreMemory: (StructuredMemory) -> Unit,
) {
    val memories = detail?.memories.orEmpty()
    val recallLines = detail?.recallLines.orEmpty()
    val otherActive = detail?.otherActive.orEmpty()
    val inactive = detail?.inactive.orEmpty()
    val sourceFloors = detail?.sourceFloors.orEmpty()
    val sourceJumpIds = detail?.sourceJumpIds.orEmpty()
    val byId =
        (memories + otherActive + inactive).associateBy { it.id }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            SheetHeader()
        }
        if (detail == null || !detail.hasContent()) {
            item(key = "empty") {
                Text(
                    text = "没有可显示的记忆",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        panelSection(
            headerKey = "used-header",
            title = "本轮用到",
            memories = memories,
            sourceFloors = sourceFloors,
            rowPrefix = "used",
            showForget = true,
            onEditClick = onEditClick,
            onForgetClick = onForgetClick,
            onJumpToSource = onJumpToSource,
            onRestoreMemory = onRestoreMemory,
        )
        recalledLinesSection(recallLines)
        panelSection(
            headerKey = "active-header",
            title = "全部有效",
            memories = otherActive,
            sourceFloors = sourceFloors,
            rowPrefix = "active",
            showForget = true,
            onEditClick = onEditClick,
            onForgetClick = onForgetClick,
            onJumpToSource = onJumpToSource,
            onRestoreMemory = onRestoreMemory,
        )
        panelSection(
            headerKey = "inactive-header",
            title = "已被取代与失效",
            memories = inactive,
            sourceFloors = sourceFloors,
            rowPrefix = "inactive",
            showForget = false,
            onEditClick = onEditClick,
            onForgetClick = onForgetClick,
            onJumpToSource = onJumpToSource,
            onRestoreMemory = onRestoreMemory,
        )
        sourceJumpSection(
            ids = sourceJumpIds,
            byId = byId,
            sourceFloors = sourceFloors,
            onJumpToSource = onJumpToSource,
            onEditClick = onEditClick,
        )
        item(key = "manage") {
            Button(
                onClick = onOpenMemoryManagement,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
            ) {
                Text("进入记忆管理")
            }
        }
        item(key = "bottom-inset") {
            Spacer(modifier = Modifier.navigationBarsPadding().height(12.dp))
        }
    }
}

@Suppress("LongParameterList")
private fun LazyListScope.panelSection(
    headerKey: String,
    title: String,
    memories: List<StructuredMemory>,
    sourceFloors: Map<Long, Pair<String, Int>>,
    rowPrefix: String,
    showForget: Boolean,
    onEditClick: (StructuredMemory) -> Unit,
    onForgetClick: (StructuredMemory) -> Unit,
    onJumpToSource: (String) -> Unit,
    onRestoreMemory: (StructuredMemory) -> Unit,
) {
    if (memories.isEmpty()) return
    item(key = headerKey) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    items(
        items = memories,
        key = { "$rowPrefix-${it.id}" },
        contentType = { "memory-row" },
    ) { memory ->
        val source = sourceFloors[memory.id]
        InjectedMemoryRow(
            memory = memory,
            floorLabel = FactSource.floorLabel(source?.second),
            onJump = source?.let { { onJumpToSource(it.first) } },
            onEdit = { onEditClick(memory) },
            onForget = if (showForget) ({ onForgetClick(memory) }) else null,
            onRestore =
                if (memory.status == MemoryStatus.SUPERSEDED || memory.status == MemoryStatus.INVALID) {
                    { onRestoreMemory(memory) }
                } else {
                    null
                },
        )
    }
}

private fun LazyListScope.sourceJumpSection(
    ids: List<Long>,
    byId: Map<Long, StructuredMemory>,
    sourceFloors: Map<Long, Pair<String, Int>>,
    onJumpToSource: (String) -> Unit,
    onEditClick: (StructuredMemory) -> Unit,
) {
    val rows = ids.mapNotNull { id -> byId[id]?.let { memory -> memory to sourceFloors[id] } }
    if (rows.isEmpty()) return
    item(key = "source-header") {
        Text(
            text = "来源跳转与纠正",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    items(
        items = rows,
        key = { "source-${it.first.id}" },
        contentType = { "source-row" },
    ) { (memory, source) ->
        SourceJumpRow(
            memory = memory,
            floorLabel = FactSource.floorLabel(source?.second) ?: "来源已不在",
            onJump = source?.let { { onJumpToSource(it.first) } },
            onCorrect = { onEditClick(memory) },
        )
    }
}

/** 「还回顾了早先对话」分组（只读，仅有召回行时出现） */
private fun LazyListScope.recalledLinesSection(recallLines: List<RecalledMessageLine>) {
    if (recallLines.isEmpty()) return
    item(key = "recall-header") {
        Text(
            text = "还回顾了 ${recallLines.size} 段早先对话",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    items(
        items = recallLines,
        key = { "recall-${it.messageId}" },
        contentType = { "recall-row" },
    ) { line ->
        RecalledLineRow(line)
    }
}

@Composable
private fun SheetHeader() {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "它记得",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "本轮用到的、仍有效的、已经过时的都可以在这里改、恢复或跳回原楼",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun InjectedMemoryRow(
    memory: StructuredMemory,
    floorLabel: String?,
    onJump: (() -> Unit)?,
    onEdit: () -> Unit,
    onForget: (() -> Unit)?,
    onRestore: (() -> Unit)?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeLabel(memory.memoryType)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = SessionMemoryPanel.statusLabel(memory.status),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onEdit) {
                    Text("纠正", style = MaterialTheme.typography.labelMedium)
                }
                if (onForget != null) {
                    TextButton(onClick = onForget) {
                        Text(
                            "忘记",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (onRestore != null) {
                    TextButton(onClick = onRestore) {
                        Text("恢复", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (floorLabel != null) {
                TextButton(
                    onClick = { onJump?.invoke() },
                    enabled = onJump != null,
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(floorLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                text = memory.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SourceJumpRow(
    memory: StructuredMemory,
    floorLabel: String,
    onJump: (() -> Unit)?,
    onCorrect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
            ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(floorLabel, style = MaterialTheme.typography.labelSmall)
                Text(
                    text = memory.content,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onJump != null) {
                TextButton(onClick = onJump) {
                    Text("跳转", style = MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick = onCorrect) {
                Text("纠正", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun TypeLabel(memoryType: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = MemoryType.getDescription(memoryType),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** 「还回顾了早先对话」单条：只读历史消息正文 */
@Composable
private fun RecalledLineRow(line: RecalledMessageLine) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f),
            ),
    ) {
        Text(
            text = line.content,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/** 编辑对话框：只改正文（类型/重要度等归属与分类不动，与记忆管理页的编辑语义一致） */
@Composable
private fun EditInjectedMemoryDialog(
    memory: StructuredMemory,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var content by remember(memory.id) { mutableStateOf(memory.content) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑记忆") },
        text = {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
            )
        },
        confirmButton = {
            TextButton(
                enabled = content.isNotBlank() && content != memory.content,
                onClick = { onSave(content.trim()) },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 忘记确认对话框：忘记即删除，下一轮不再注入 */
@Composable
private fun ForgetInjectedMemoryDialog(
    memory: StructuredMemory,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("忘记这条记忆？") },
        text = {
            Text(
                text = "「${memory.content.take(FORGET_PREVIEW_CHARS)}」将从记忆库删除，下一轮对话不再注入。此操作不可撤销。",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("忘记", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
