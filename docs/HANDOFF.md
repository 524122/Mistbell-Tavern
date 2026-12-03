# 交接说明（2026-12-04）

给下一位接手的人。当前分支 `feature`，最新提交 `ea445eb`（`feat(memory): 改口对照并收紧旧说法注入`）。远程 `https://github.com/524122/Mistbell-Tavern.git`。

产品主张：长对话里，早期说过的事在上下文被截断之后，还能不能送进提示词。现在做的是会话长期记忆，不是 P5 状态内核。

## 现在停在哪

P4 事实生命周期、新会话默认开记忆、成本可见、「它记得」四栏面板，都已提交。版本号保持 `0.9.8-beta`，没有人要求就不要改。

P5（状态内核 / MVU）不要开工。路线图写明：P4 发版且评测健康之后先写 ADR。不要把 MVU 变量树和结构化记忆并成一套。「记得 N 件」只代表会话记忆。

评测还没到「正常使用」那一档。回归闸门是注入命中率 50%、抽取召回率 60%，现在过了。能当正常用的总命中大约是 75%–85%。这套注入预算的上限大约是 90%（抽取完全正确时现在是 89.1%），不是 100%。

## 以这次回放为准的数字

录制模型 `deepseek-v4.1-flash-1017`，600 批，文件 `app/src/sharedTest/resources/eval/memory/extraction-recording.json`。回放报告在本地 `app/build/reports/memory-eval/report-recorded.md`（2026-12-03 08:52 UTC），没有进 git。

| 指标 | 真实抽取 RECORDED | 完美抽取 ORACLE |
|---|---|---|
| 注入命中率 | 62/100，62.0% | 90/101，89.1% |
| 更新版本命中 | 25/48，52.1% | 44/48，91.7% |
| 过期注入·行级 | 100/1672，6.0% | 15/2222，0.7% |
| 过期注入·后段探针 | 32/48 | 0/48 |
| 重述恰好一条 | 87/148，58.8% | 147/148，99.3% |
| 噪声率 | 498/2170，22.9% | 见 `report.md` |
| 抽取召回率 | 480/480，100% | 480/480，100% |

没改过口的探针大约 15/19（78.9%）。总命中被改口拉低：新说法只有大约一半进提示词。后段仍有 32 个探针带着旧说法，多数是对照没有点上的旧条，不是「已改为」被尺子算错。

`docs/MEMORY_EVAL.md` 文首仍写「RECORDED 尚未产出」，第十二节是 2026-11-30 的 ORACLE（命中 96.9%）。那一节已经被后来的预算和选择改动超过，不要当成最新结果。

## 记忆现在怎么工作

- 库是 Room `tavern.db`，会话范围 `owner_id + session_id`。sqlite-vec 在 `vector_index.db`，是投影，不是权威。
- 新会话长期记忆默认开。全局 `"0"` 关掉。旧会话 `null` 保持关。
- 每 3 轮抽取一次。事实键是 `subject|relation`。`other` 没有键。
- 单值关系：同一主体、同一关系、取值变了，作废未锁定的旧条。
- 多值关系默认并存：`owns` `likes` `dislikes` `prefers` `has` `keeps` `plans` `witnessed` `collects` `told_user` `has_item` `promised` `confirmed`，外加 `located_at`。只有新正文、tags 或 aliases 点名旧取值，或短称呼互相包含，或「那块表」这类指示词且只有一条对得上，才作废那一条。
- 抽取之后还有一次短对照（`FactLink`）：模型只输出 `{"links":[{"new":0,"replaces":5}]}`。编号必须在已有事实里、新旧取值不同、没被用户锁住，才作废。格式不对或调用失败，不动旧记忆。
- 选择器：最多 3 条关键词命中，再按类型轮转，候选上限 24。正文含「已改为」或「不再」的条目在同类型里优先。token 预算是上下文的 25%，夹在 120 到 1200。
- 注入标题是「## 已知事实」。往事回响标题是「## 早先原句」。被作废事实的精确来源楼（1–2 条消息 id）不进召回；整批回落的 id 不排除。

主要文件：

- `service/MemoryExtractionService.kt`：抽取提示词、落库、对照调用
- `data/memory/FactLifecycle.kt`：作废规则
- `data/memory/FactLink.kt`：抽取后的短对照
- `data/prompt/PromptBuilder.kt`：选择与注入
- `eval/memory/MemoryExtractionRecorderTest.kt`：真实模型录制
- `eval/memory/MemoryEvalRecordedReplayTest.kt`：录制回放
- `eval/memory/MemoryEvalReplayTest.kt`：ORACLE 回放

## 已经试过、不要再做的事

- 再把抽取提示词说严一档。曾经把命中从约 44% 打到 34%，专名也被缩写。
- 用大段二元组或「主体名也算共同标签」去凑旧说法。稳定事实会被误删，ORACLE 命中曾经掉到 4.5%。
- 用 `memoryShadows` 或「一次性 other」过滤去压噪声。命中跟着掉。
- 换模型来解决改口。DeepSeek、`hy4`、`minimax-m3.1-flash` 的命中都在 50%–62%。差的是抽取没有把旧取值点出来，不是某一家模型特别适配。
- 为了刷后段旧说法去改抽取提示词却不重录。回放会因 `promptDigest` 不一致直接失败。

## 若继续改记忆

值得做的是让改口后的新说法更常进提示词，目标是更新版本命中过七成、总命中进到 75% 左右。后段 32/48 里，对照返回空列表的那些旧条还在库里。只含「已改为」的排序已经加上，只能多保住写出了这两个词的句子。

改了抽取提示词或对照提示词，必须重录再回放，否则数字作废。只改选择器、生命周期或评测判定，可以用现有 `extraction-recording.json` 回放。

先改 s01 看方向，不要一上来录 12 个会话。DeepSeek 全量大约 30 分钟。MiniMax M3.1 Flash 大约 25 秒一批，12 个会话要数小时，用户已经要求过只录一部分。

## 怎么跑

Windows PowerShell 5.1。不要用 `&&`，用 `;`。Gradle：

```
$env:GRADLE_OPTS = '-Xmx1536m'
.\gradlew.bat :app:testDebugUnitTest --tests "com.mistbell.tavern.android.eval.memory.MemoryEvalRecordedReplayTest" --no-daemon --max-workers=2 --no-configuration-cache
```

ORACLE 默认预算：`--tests "com.mistbell.tavern.android.eval.memory.MemoryEvalReplayTest.ORACLE回放_全部夹具会话_管线还在"`。`ORACLE*` 会连 1024 和 flat 一起跑，`report.md` 以最后写入的那份为准；默认预算的标题是「ORACLE·默认预算(夹具值)」。

录制环境变量：

- `MISTBELL_EVAL_API_KEY`：只放环境变量。不要写进仓库，不要在回复里打印。
- `MISTBELL_EVAL_BASE_URL`：`https://tokenhub.tencentmaas.com/v1`
- `MISTBELL_EVAL_MODEL`：已提交录制用的是 `deepseek-v4.1-flash-1017`。`hy4` 的 id 是 `hy4`。MiniMax 的 id 是 `minimax-m3.1-flash`。
- `MISTBELL_EVAL_CONCURRENCY`：保持 `1`。TokenHub 大约 60 RPM，并发 2 会 429（`429002`）。
- `MISTBELL_EVAL_SESSIONS`：例如 `s01`。不设则 12 个会话各 50 批。
- `MISTBELL_EVAL_DISABLE_THINKING`：默认会发 `thinking.disabled`。`minimax-m3.1-flash` 会 400，录它时设成 `0`。

录制按会话、按批次顺序写。每批落盘。已有批次的提示词摘要还对得上就只重放落库，不再请求。摘要变了会重请求。402 / `401008` 是额度用完，停下来告诉用户，不要继续打。密钥出现在日志里时打成 `sk-***`。

模拟器是 Pixel_10，不要 `-wipe-data`。锁目录是空目录，PowerShell `Remove-Item` 删不掉，用 `cmd /c rmdir /s /q`。adb 在 `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`。模拟器跑着时 Gradle 堆用 `-Xmx1536m`。调试包 ABI 是 `app-x86_64-debug.apk`。不要 `pm clear`。界面转储和旧录制在 `.e2e/`，不要提交。

## 本地没提交的东西

`.e2e/` 里有界面 xml、hy4 / MiniMax / 旧提示词的录制备份和旧报告。那是本机工作痕迹，不是当前基线。当前基线是仓库里的 `extraction-recording.json`。
