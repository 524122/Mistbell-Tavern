package com.mistbell.tavern.android.data.memory

import com.mistbell.tavern.android.data.api.model.MemoryStatus
import com.mistbell.tavern.android.data.api.model.StructuredMemory

/**
 * 「它记得」四栏的分组（P4 第 4 项）。纯函数，不碰库。
 *
 * 本轮用到由注入清单给出；全部有效 / 失效从会话全表拆；来源跳转是「有楼可跳」的条目。
 */
internal object SessionMemoryPanel {
    data class Sections(
        val usedThisTurn: List<StructuredMemory>,
        val otherActive: List<StructuredMemory>,
        val inactive: List<StructuredMemory>,
        val sourceJumpIds: List<Long>,
    )

    fun partition(
        allInSession: List<StructuredMemory>,
        usedThisTurn: List<StructuredMemory>,
        sourceFloorMemoryIds: Set<Long>,
    ): Sections {
        val usedIds = usedThisTurn.map { it.id }.toSet()
        val otherActive =
            allInSession.filter {
                it.status == MemoryStatus.ACTIVE && it.id !in usedIds
            }
        val inactive =
            allInSession.filter {
                it.status == MemoryStatus.SUPERSEDED || it.status == MemoryStatus.INVALID
            }
        val sourceJumpIds =
            allInSession.map { it.id }.filter { it in sourceFloorMemoryIds }
        return Sections(
            usedThisTurn = usedThisTurn,
            otherActive = otherActive,
            inactive = inactive,
            sourceJumpIds = sourceJumpIds,
        )
    }

    fun statusLabel(status: String): String =
        when (status) {
            MemoryStatus.SUPERSEDED -> "已被取代"
            MemoryStatus.INVALID -> "已失效"
            else -> "有效"
        }
}
