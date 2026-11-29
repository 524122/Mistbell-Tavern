# P4 实施细化：默认开启与成本可见（本刀）

状态：默认开启、成本文案、便宜抽取模型、60 楼一次性提示、全局一键回退已落地。四栏面板见 [P4_IT_REMEMBERS.md](P4_IT_REMEMBERS.md)。

日期：2026-11-30

## 本刀做

1. 新会话默认开会话记忆。创建路径（`ChatRepository.createSession`、聊天设置页、角色直达自动建会话）在未指定时写入显式 `true`，不再留 `null`。
2. 开启处写明「每 3 轮用你的模型整理一次，消耗少量 token」。
3. 可单独指定更便宜的抽取配置与模型（settings：`memory_extraction_provider_id` / `memory_extraction_model`）。空白跟随这场对话的配置。
4. 升级前已有的会话 `enable_long_term_memory = null` 保持关闭。超过 60 楼提示一次，用户选「开启」才写入 true。
5. 全局开关 `session_memory_default_on`：缺省开；写 `"0"` 一键暂停全部会话记忆，并丢掉待发抽取批次。

## 本刀不做

- 「它记得」四栏面板（已另刀，见 P4_IT_REMEMBERS.md）。
- 选择器改按当前这句话的相关性取。
- 摘要向量覆盖重要度 < 7 的记忆。
- 不跑 DeviceMemoryEval，不改评测数字。

## 判定

| 场景 | 结果 |
|---|---|
| 新会话、未指定、全局开 | 写入 `true`，抽取与注入开启 |
| 新会话、未指定、全局 `"0"` | 写入 `false` |
| 存量 `null`、全局开 | 关闭；满 60 楼弹一次 |
| 存量 `null`、全局 `"0"` | 关闭，不弹 |
| 会话显式 `true`、全局 `"0"` | 行仍是 true，运行时关闭 |
| 关掉会话或全局回退 | 已攒批次 ack 丢弃，不再发抽取请求 |

解析全部走 `ChatSettingsResolver`：`sessionMemoryDefaultOn` / `newSessionLongTermMemory` / `longTermMemoryRuntimeEnabled` / `shouldPromptFloorMemory`。
