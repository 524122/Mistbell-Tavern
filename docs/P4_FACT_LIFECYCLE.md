# P4 实施细化：事实生命周期（本刀）

状态：事实生命周期已落地。单条来源、来源全删失效、精确来源楼排除召回已接。默认开启见 [P4_SESSION_MEMORY_DEFAULT.md](P4_SESSION_MEMORY_DEFAULT.md)。

日期：2026-11-29

## 本刀做

1. `structured_memory` 升到 schema v40，加四列：
   - `status`：`active` / `superseded` / `invalid`，存量默认 `active`
   - `fact_key`：`normalize(subject)|normalize(relation)`，存量默认空串
   - `superseded_by`：取代它的新记忆 id，存量默认 0
   - `edit_locked`：用户写过或改过则为 1，抽取不能自动作废
2. 抽取落库按下面的规则决定跳过、新增、或作废旧条。作废与插入在同一事务。
3. 提示词的结构化候选、记忆管理列表只取 `status = active`。
4. 被作废的条目不再同步摘要向量。重要性 ≥ 7 且 `status = active` 才 UPSERT，否则 DELETE。升级时丢掉旧的摘要触发器再按这个条件重建（`CREATE IF NOT EXISTS` 不会改函数体）。

## 本刀不做

- 新会话默认开记忆、便宜抽取模型、超过 60 楼的提示、全局回退开关（已另刀，见 P4_SESSION_MEMORY_DEFAULT.md）。
- 选择器改按当前这句话的相关性取。
- 摘要向量覆盖重要度 < 7 的记忆。
- 「它记得」四栏面板（已另刀，见 P4_IT_REMEMBERS.md）。

## 验收口径（本刀）

「旧版本零注入」只约束**结构化记忆块**。精确来源楼会从往事回响排除；整批回落的原文仍可能被召回。

重述负例（必须跳过，不准作废）：

| 旧 | 新 | 原因 |
|---|---|---|
| user / name / 墨轩 | user / name / 墨轩，措辞不同 | 同一键同一取值 |
| user / name / 墨轩 | user / name / 墨轩大人 | 较短取值被较长取值包含，且长度比 ≥ 0.5 |
| 无三元组，正文近重复（Jaccard > 0.85，或新正文不少于 8 字且互相包含） | 同左 | 没有键，只跳过，不作废 |

更新（作废未锁定的旧条）：

| 旧 | 新 |
|---|---|
| user / name / 墨轩 | user / name / 林晚 |
| 凌月璃 / member_of / 玉臀宗 | 凌月璃 / member_of / 青云门 |

并存（写入，不作废）：

| 关系 | 例子 |
|---|---|
| `told_user` | 欠一次人情，以及明天动身 |
| `has_item` | 剑，以及盾 |
| `promised` | 两条不同的承诺 |
| `confirmed`、`other` | `other` 不生成键 |
| 任意关系，旧条 `edit_locked = 1` | 新条写在旁边，旧条保持有效 |

过期注入率的绝对上限仍按路线图建议的 5%，但本刀的尺子只量结构化块。注入命中率不作为本刀的发版主张。

## 可变关系

规范化（去空白、去标点、去下划线、转小写）之后：

`name` `likes` `dislikes` `prefers` `wants` `boundary` `afraidof` `locatedat` `memberof` `roleis` `titleis`

不在这张表里的关系一律并存。文本相似度只在没有三元组时使用，而且只用来跳过近重复。

## 锁定

- 记忆页手写（`source_type = manual`）的条目，创建时即锁定。
- `updateMemory` 是用户编辑入口，写入时把 `edit_locked` 置 1。
- 锁定的条目可以一直被注入。新抽取若取值不同，另写一条，不改锁定条。

## 单条来源

- 抽取对话按 `[轮 N]` 标注；默认提示词要求 triplet 带 `sourceTurn`。
- 落库：轮次对得上 → `related_message_ids` 只写该轮；否则写整批（自定义模板、模型省略字段、越界都走这条）。
- 记忆管理页显示「来自第 N 楼」（会话消息时间序，开场白为 1 楼），点击回到聊天并滚到该消息。
- ORACLE 合成输出带上对应轮次，评测落库与生产同一套解析。

## 删除失效与召回排除

- 消息删除/回退/重生/桥批量删除之后：来源 id 全部不在的自动、未锁定记忆标成 `invalid`，摘要向量 DeleteCopy。
- 被取代事实的精确来源楼（1–2 个 id）从向量/词法往事回响里排除。整批回落（通常 6 个 id）不排除。
- swipe 换候选不改消息 id，不会走失效。失效条目可恢复留给面板。

## 已知缺口

整批回落的来源仍可能把旧说法原文召回来。
