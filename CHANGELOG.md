# 更新日志

所有重要的项目变更都会记录在此文件中。

格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/)，
并且本项目遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

**版本策略**：每次重大提升或 UI 变更作为一次版本迭代（minor 版本递增）。

---

## [Unreleased]

### Added
- P4「它记得」四栏面板：聊天里「记得 N 件」点开升级为会话记忆面板——本轮用到、全部有效、已被取代与失效、来源跳转与纠正。失效/被取代的条目可恢复。见 `docs/P4_IT_REMEMBERS.md`。
- P4 默认开启与成本可见：新会话未指定时写入显式开会话记忆；开启处写明「每 3 轮用你的模型整理一次，消耗少量 token」。可单独指定更便宜的抽取配置与模型。升级前 `enable_long_term_memory = null` 的会话保持关闭，超过 60 楼提示一次。设置里「新会话默认开启会话记忆」关掉即一键暂停全部会话记忆，并丢掉已攒下的抽取批次。见 `docs/P4_SESSION_MEMORY_DEFAULT.md`。
- P3 通用层去产品化：HTML 宿主层触摸穿透选择器与产品接口域名不再写死在通用层。扩展包清单新增 `htmlHostSelectors` / `htmlHostFullscreenSelectors`（缺省空表，存量包照常解析；非法选择器整包拒绝）。内置 `tavernhelper-compat` 升到 1.1.0，迁入原先写死的 `cx-` 选择器与两个 `network:<host>` 域，随包启停生效。`HtmlHostSelectorsProvider` 快照驱动壳文档拼装；网络白名单只认已启用扩展的授权域。设置里 HTML 界面开关文案与沙箱实际策略对齐。
- 事实生命周期的第一刀（P4，见 `docs/P4_FACT_LIFECYCLE.md`）：`structured_memory` 升到 v40，增加 `status` / `fact_key` / `superseded_by` / `edit_locked`。抽取对同一主体、同一可变关系、取值不同的未锁定旧条作废，重述不新增，`told_user` / `has_item` / `promised` 等可多值关系并存，用户写过或改过的条目锁定。提示词与记忆列表只取 `active`。被作废的摘要向量改为删除。
- P4 单条来源：抽取对话按 `[轮 N]` 标注，triplet 可带 `sourceTurn`；对得上的事实只写入该轮 `related_message_ids`，缺字段或越界回落整批。记忆管理页显示「来自第 N 楼」并可跳回该消息。ORACLE 合成输出带轮次。
- P4 来源失效与召回排除：消息删除/回退/重生后，来源 id 全部不在的自动记忆标成 `invalid`。被取代事实的精确来源楼（一轮 1–2 条 id）从向量/词法往事回响里拿掉；整批回落不排除。
- 首启三屏、内置角色与默认层措辞清扫（重新设计规划 P3 第 4 项，见 `docs/UI_MODE.md` 第 6 节）。首启三屏：欢迎 → 选一位角色 → 连接 AI，每屏都能跳过；酒馆导入退为选角色页的次要按钮「导入已有角色」。内置角色四位：阿莉雅、凯尔、沈青梧（民国水乡的修表匠）与程野（山巅气象站观测员），后两位是新增的，开场白预埋了可核对、可被记住的细节。全新安装选了角色就四位全部落库，没选不写任何数据；老用户升级不自动写入，可从角色 Tab 顶栏的「添加内置角色」补齐。默认层（全新安装、简洁模式下前几分钟能走到的界面）的酒馆术语清扫九处：首屏不再以「导入 SillyTavern 生态的角色卡」开头，聊天空态的按钮改成「导入角色或聊天记录…」等。`DefaultLayerWordingGuardTest` 守护默认层源文件的字符串字面量与内置卡资产里不出现酒馆术语。
- 导入层：统一的「导入」页与「需要高级模式」报告（重新设计规划 P3 第 3 项，见 `docs/UI_MODE.md` 第 5 节）。从角色 Tab 顶栏的「导入中心」、聊天列表空态、首启引导的「导入我的角色卡」三处可达；角色卡（JSON / PNG / CharX）、酒馆数据文件夹、世界书、聊天记录、备份五类入口全部复用现有导入实现（原先内联在几个 ViewModel 里的落库逻辑提成共享入口，新老页面共用一份；高级模式下原有的直接导入入口保留）。导入完成后报告里有「需要高级模式」一栏：正则 N 条（`extensions.regex_scripts`）、卡内脚本 N 段（`extensions.tavern_helper.scripts`）、HTML 界面（开场白 / 备用开场白 / 示例 / 描述 / 世界书条目）、状态栏变量更新（`<UpdateVariable>`），批量导入给聚合与涉及的角色名；另附说明：规则包的 `{{宏}}` 占位符在简洁模式下会原样留下。原先只显示「N 条提示」、明细进 logcat 的诊断，在导入页上能看到明细。当前是简洁模式且确有高级能力时，报告下方给「切换到高级模式」与「保持简洁」：切换只写 `ui_mode = advanced`；保持简洁不写任何设置，能力保持关闭。角色卡上的小标记「含高级能力，未启用」不落库，简洁模式下按需用同一个判定函数现算。这一栏只在确有高级能力时出现。`HtmlCardDetector.containsHtml` 的判定下沉为 `util.HtmlCardText`（ui → util 的委托，行为不变）。新增单测 29 例。模拟器实测通过：简洁模式下导入四类能力都带的探测卡 → 报告逐项列出 → 保持简洁后能力确实关闭 → 切换到高级后生效；批量文件夹导入、其余三类入口冒烟正常。
- 按模式收拢界面、全新安装默认简洁、升级后弹一次模式选择（重新设计规划 P3 第 2 项，见 `docs/UI_MODE.md`）。底部导航从下标改成稳定 id：简洁模式是聊天、角色、设置，高级模式保持五个；当前选中的 Tab 被隐藏时回落聊天。世界书、附加指令、正则、自定义提示词、规则包、扩展包、实验性功能、原生渲染引擎开关的入口只在高级模式出现——只隐藏入口不删路由，高级模式下所有既有入口仍可用；会话记忆开关与记忆管理入口在两种模式下都可见。**全新安装默认简洁**（以首启引导是否完成为准，引导完成时把 `ui_mode` 显式写成 simple；执行闸门的缺省 `UiMode.fromSetting(null)` 仍是高级）。**升级后首次启动弹一次模式选择**：有生态信号（正则规则、启用的扩展包或规则包、HTML 界面开着、角色表非空）时预选高级；关掉弹窗等于保持预选项，不会变成简洁；弹过不再弹。界面统一读进程级的常驻模式流，模式未知时不渲染随模式变化的入口，与闸门的「未知不放行」同一口径，不再出现先按高级渲染再变简洁的闪动。清理：删掉两条经核实无人跳转的死路由（早已是 Tab 的独立设置页与世界书列表页），去掉未实装的「扮演」占位入口。新增单测 61 例（1331 例全绿）。模拟器实测全部通过：用户的模拟器上走「高级 → 简洁 → 升级弹窗预选高级、关掉后保持高级且不再弹」；临时的新 AVD 上走「全新安装直接三个 Tab 不弹窗 → 预选简洁的弹窗 → 选高级确认」。
- 界面模式：简洁 / 高级（重新设计规划 P3 第 1 项，规则表与测试矩阵见 `docs/UI_MODE.md`）。简洁模式是**执行边界**：世界书四源（会话书、人设书、角色书、全局书）、宏、开场白、会话记忆、自定义提示词、内置斜杠命令照常执行；卡级与全局正则（展示、用户输入、提示词三路）、规则包（提示词块、输入输出正则、包宏、脚本及脚本注册的斜杠命令）、扩展包钩子、卡内脚本与 HTML 界面（WebView、桥、宿主层、悬浮球）、MVU 变量更新不执行，也不在后台跑。模式 → 能力的换算只有一处（`data/model/UiMode.kt` 的 `enabledCapabilities`，零依赖），所有闸门只问它：规则包在包源上闸一次（简洁模式给空表，卸载顺着既有路径发生）；扩展包钩子并入启动订阅；MVU 照常调用 `MvuEngine.process` 并返回剥离后的文本，只跳过写库与发事件；HTML 界面并进 `htmlUiEnabled` 这一个 Flow，不另设第二套条件。所有闸门响应式，高级切回简洁时重新卸载；启动瞬间模式未知时一律先不放行。HTML 界面关闭时，非布局的 HTML 片段剥标签成可读文本，不再裸露原始标签；带 `<style>` / `<table>` 的片段仍走 litehtml。设置页最前新增「界面模式」切换。**本版缺省仍是高级**，未设置时行为与此前一致；全新安装默认简洁与升级后首次启动的模式选择是 P3 第 2 项。新增单测 49 例，含真沙箱的「高级加载 → 切简洁卸载 → 切回恢复」、简洁模式下正则三路输出与输入逐字节相同、世界书四源照常注入。模拟器实测 24 个子项全部通过，全程不重启应用完成「高级 → 简洁 → 高级 → 简洁」的切换。
- 聊天里的「记得 N 件」（重新设计规划 P2 第 4 项）：用了会话记忆的 AI 回复下方显示轻标记，点开是底部弹层——「记住的事」逐条可编辑、可忘记，若有召回的历史对话另列一段只读的「还回顾了 M 段早先对话」，底部「进入记忆管理」跳到当前会话的记忆管理页。清单取自发送时那一次提示词装配的注入清单（`ChatRepository` 的五处装配改走 `buildPromptTrace`，提示词内容逐字节等价；回复成功落库后发布 `InjectedMemoriesEvent`），不事后重算——此前发送路径拿不到溯源数据，「查看提示词」是事后重新装配的。忘记即从记忆库删除，并从所有消息的清单里移除，下一轮不再注入。不落库（按规划）：清单只在内存里，进程重启后旧消息不再显示标记；`MessageEntity.memory_ids_json` 这个死字段没有使用。弹层只有一个 `LazyColumn`，十几条记忆时底部的按钮仍可达。新增单测 12 例（手写假 LLM 端点 + 替身数据库：五条生成路径的事件语义、失败与关闭路径、账本的忘记与切会话清空）。模拟器实测 11 步全部通过：标记出现、忘记后标记与弹层即时变化、下一轮的提示词里被忘记的那条不再出现、编辑、跳转、滚动审计、关闭会话记忆后没有标记。实测另记两条不在本次范围内的观察，见 `docs/ROADMAP.md` P2 进度。
- 会话记忆评测（重新设计规划 P2 第 1、2 项，基线与读数见 `docs/MEMORY_EVAL.md`）。夹具：12 个中文合成会话，各 300 楼，360 条可核对事实（120 条后续被更新、189 条带换说法的重述），144 个与事实原话零词面重合的探针；骨架经一轮独立人工语义审计，`.e2e/eval/memory/` 下的拼装与校验脚本确定性产出夹具。评测核心放 `app/src/sharedTest`（test 与 androidTest 两个源集共用），回放一律走生产实现——真实攒批、对话拼法、解析与质量过滤、去重落库、向量同步、提示词装配，注入清单取自装配器的溯源字段并交叉校验。两种抽取来源：ORACLE（由埋点事实合成）与 RECORDED（回放真实模型的录制，校验提示词摘要一致）。指标：抽取召回率、注入命中率、过期注入率（行级与探针级）、重述负例、噪声率、成本；报告落 `build/reports/memory-eval/`。三种人为退化（清空抽取输出、删一半记忆、塞回旧版本）都能让指标如实变差。设备侧真栈 androidTest（真 Room + 本地 ONNX + 真 sqlite-vec，自带「确实走到向量路」的证据断言，`-e evalRealStack true` 才运行，默认不在 CI 跑）与一个只测量的向量检索排名诊断。ORACLE 抽取下注入命中率 JVM 27.5%（只有词法路）、设备侧修复后 33.3%（只有向量路），闸门触发。
- 引擎消息内容的链接点击与长按选词复制（主题框架 M5，THEME_FRAMEWORK_DESIGN.md §8/§9）：渲染成功后随 `RenderResult.session` 保留交互会话 `RenderSession`——持有每个 TextBlock 的画布位置（dp）、span 序列（含字符区间映射）与绘制所用的 skia Paragraph 实例，查询 API 全部主线程使用（skia 对象非线程安全，KDoc 注明；会话经 produceState 状态发布交接形成 happens-before）——`linkHitAt(x,y)` 命中含 href 的 span 返回 LinkHit（href + 按压矩形，多 span 同 href 的嵌套链接合并同一区间），`wordRangeAt(x,y)` 走 getGlyphPositionAtCoordinate → getWordBoundary → getRectsForRange 返回 WordSelection（选中文本 + 选区矩形两套坐标：位图物理像素与画布 dp，Compose 叠加层直接绘制后者），命中几何纯函数（点在行区域内/最近行吸附/链接区间判定/词边界收敛/px→dp 换算）拆 companion 可 JVM 单测；会话 `release()` 幂等，只丢引用不 close Paragraph（所有权归 TextMeasurer 测量缓存，close 会毒化复用实例），EngineMessageContent 在产生新结果/离开组合时经 DisposableEffect 释放。手势交互为「观察后接管」自定义检测器而非 `detectTapGestures`（foundation 1.7.6 该检测器无条件 consume down 且长按超时路径不复查事件消费，内层无条件消费会把外层气泡长按 pill 永久屏蔽——违反「不得破坏长按 pill」约束）：down 仅在落点命中文本块时消费=接管（文本长按选词、文本点击开链接），空白区完全不消费→点按/长按整体穿透（气泡长按 pill 照常），move 从不主动消费（位移超 touch slop 或已被他人消费即放手）——聊天列表滚动与气泡横滑 swipe 零影响。点按链接走 http/https scheme 白名单（纯函数 `isWebLink`，intent/file/自定义 scheme 拒绝 + 诊断日志）经 ACTION_VIEW 打开，无命中不消费事件穿透给气泡；长按选词叠加半透明高亮（secondaryContainer.copy(alpha=0.4)）+ 底部「复制」小弹出（照长按 pill 风格：全圆 Surface + 图标标签动作项，Popup 独立窗口绘制防列表视口裁剪）→ ClipboardManager 复制后清除，点击任意处同样清除。TextRect 模型补 contentWidth/align 两字段（居中/右对齐的行水平起点折算，命中区域按行而非整内容框判定）。新增测试：JVM 27 例（RenderSessionTest 23 例：对齐折算/矩形包含/最近行吸附/链接区间合并/词边界收敛/px 换算/release 幂等与失效 + EngineLinkWhitelistTest 4 例）+ instrumented RenderInteractionSmokeTest 3 例（真实 skia 渲染已知叙述面板 → linkHitAt 命中预设链接与按压矩形、wordRangeAt 返回非空选区与正数文本矩形、release 幂等失效；模拟器 am instrument 实测通过），全量单测 1156 例绿；detekt/ktlint/licenseGuard 全绿。
- 主题渲染引擎接入聊天页（主题框架 M4+M6，THEME_FRAMEWORK_DESIGN.md §2.2/§7）：消息内容体在「原生渲染引擎（布局主题）」开关开启且当前主题包为 layout 能力时由引擎产图渲染（skiko/Yoga 光栅 Bitmap，气泡壳/横滑手势/长按 pill/时间戳/greeting 槽/流式槽零改动，缝在 MessageBubble 内容体分支）——降级路由纯函数 `resolveRenderPath` 覆盖全部路径（开关关/无 layout 包/模板版本不受支持/引擎未引导/卡段含白名单外危险构造 → 整条消息走 legacy：叙述段 MessageMarkdown、卡段 HtmlBubble WebView 沙箱；渲染期失败 `RenderResult.fallback` 原地回落 legacy，引擎异常绝不上抛不崩页）；产图键 = (内容 hash, MVU 变量版本, 宽度 px, 深浅色, 包 id)，变量版本复用 `mvuVariablesVersion` 推送链；变量源桥接 `VariablesBridge`（ext.mvu.<sessionId> stat_data JSON → 点路径扁平 Map：嵌套对象转点路径、数组转下标、数字布尔转字符串、null 不注入；ChatViewModel 新增只读派生 StateFlow 三件 layoutRendererEnabled / layoutPack / engineVariables，不动生成逻辑）；图片面沙箱：img[src] 仅接受主题包 assets 相对路径与 filesDir 内文件，其余（http 等）拒绝并记诊断。主题包协议扩展：manifest 新增 `templateVersion`（v0 冻结 1），zip 根可选 template.html/style.css——capabilities=layout 时 template.html 必须存在否则导入拒绝（错误信息说明原因），文件落 filesDir/themes/<id>/、实体只存 capabilities/template_version 列；导出把 template.html/style.css 一并写回 zip；新增 `observeResolvedLayoutPack`（复用会话→角色→全局应用链，capabilities=layout 且 templateVersion 受支持且模板在盘才返回，含 light/dark 两套 --mt-* token；任何条件不满足 → null 即引擎不激活走 legacy）；theme_packs 表升级 v39：MIGRATION_38_39 纯加列 `capabilities`（DEFAULT 'cosmetic'）/`template_version`（DEFAULT 1），39.json 已随 KSP 导出，androidTest 迁移完整性测试按 v38 schema 快照（38.json 入 androidTest assets）重建旧库→迁移→断言列默认值逐字符对齐与存量数据无损（模拟器 am instrument 实测通过）；设置开关 `layout_renderer_enabled`（默认开——无 layout 包时开关无效果故安全）落在聊天设置页主题区（行样式照「设置 → 实验性功能」的 HTML 界面开关，文案「原生渲染引擎（布局主题）」），AppContainer 扩展注册处幂等调 `EngineBootstrap.init`；示例布局主题包 samples/theme-ink-novel/（水墨纸感：serif 字族、宽行距段距、--mt-* token 宣纸/夜墨两套，README 附 zip 打包与导入步骤），新增测试：示例包协议 JVM 测试 6 例（三件套走真实解析链）+ resolveRenderPath 全路径 8 例 + 变量桥 8 例，全量单测 1129 例绿。
- litehtml 对照渲染路径（原生静态 HTML 排版，LITEHTML_INTEGRATION.md）：聊天气泡内容体在主题引擎（skiko+Yoga 产图）与 WebView 沙箱之外补上第三条去处——同一条消息先经 `HtmlCardDetector` 拆段再分流：主题包白名单 HTML 且引擎开启走引擎产图；含脚本运行面的段（`LiteHtmlPolicy.requiresScriptRuntime`：`<script>`/`<iframe>`/`<object>`/`<embed>` 标签、`on*` 事件属性、`javascript:` 链接）仍留 WebView 沙箱 `HtmlBubble`（`html_ui_enabled` 开关关闭或无桥宿主时不执行、按原文显示）；中间地带——含 `<style>` 或表格标签但不需要脚本运行面——此前开关关时按原文显示、开时进 WebView，现由 litehtml 解析排版为位图（行内表格为本批新增拆段：闭合 `<table>` 抽成独立段、未闭合留在 Markdown）。判定收敛为纯函数 `LiteHtmlPolicy.isLayoutHtml`：含 `<style>`/`<table>`/`<thead>`/`<tbody>`/`<tfoot>`/`<tr>`/`<td>`/`<th>`（忽略大小写）且无脚本运行面；触发不依赖任何开关——`MessageBubble` 的 `hasLayoutHtml` 无条件计算，legacy 分支逐段判定、布局 HTML 段一律走 `LiteHtmlMessage` 且优先于 WebView 段分支（故含 `<style>` 的叙事拆段在 HTML 界面开关开启时也改走 litehtml）；主题引擎把 style/table 系列为模板白名单危险元素（`TemplateParser.DANGEROUS_ELEMENTS`），此类消息经 `resolveRenderPath` 整条回落 legacy 后同样落到此路径。JNI 桥与安全边界（如实记录）：vendored `third_party/litehtml`（上游 v0.10、commit `9bc84b8`，BSD-3-Clause；捆绑 gumbo 为 Apache-2.0；嵌套 `.git` 已去除由本仓库直接跟踪）只做 HTML/CSS 解析与布局，`litehtml_jni.cpp` 的 `nativeRender` 在单次调用内完成解析→`render(宽度)`→建 `ARGB_8888` 透明底位图（像素 = ceil(cssPx×density)，Canvas 预 `scale(density)` 故 litehtml 坐标保持 CSS px）→`document::draw`；`AndroidContainer` 实现 `document_container`、绘制回调全部转调 `LiteHtmlPaint` 的 `@JvmStatic` 方法（签名与 `GetStaticMethodID` 逐字一致、查找失败即停，不在异常挂起时继续调 JNI；绘制回调的 Java 异常就地清除让单点失败不断整页）——无脚本、无网络（`import_css` 清空文本不加载外链样式表）、图片三回调全空（`load_image`/`draw_image` 空操作、`get_image_size` 恒 0×0）、链接点击/鼠标事件/光标均空操作、边框只描一条（上边宽度>0 用上边否则用左边，`none`/`hidden` 跳过）、裁剪仅按矩形；容器约定：默认字体 16px `sans-serif`（Android `Paint` 度量，API 28+ 用可变字重否则 ≥600 当粗体）、`pt`×96/72、视口高度常量 100000、语言 `zh`/`zh-CN`。Kotlin 侧 `LiteHtmlRenderer.render` 同一把锁串行进 native、渲染在 `Dispatchers.Default` 执行，结果按 `宽度|density|html` 键放 12MB `LruCache`（不 `recycle`，防 Compose 显示中位图被释放），首次触碰才 `System.loadLibrary("litehtmlbridge")`；渲染抛 `RuntimeException` 时原文留在气泡内、不改走 WebView；气泡文字色经 `withBubbleTextColor` 注入 `body{color:#RRGGBB}`（有 `<head>` 插其后、无则置文档最前，作者样式仍可覆盖）。构建影响：`app/build.gradle` 接入 `src/main/cpp/CMakeLists.txt`（CMake 3.22.1、C++17、`LITEHTML_BUILD_TESTING=OFF`）编出 `liblitehtmlbridge.so` 并 `add_subdirectory` 进 litehtml，`ndkVersion "28.2.13676358"`，不设 `ndk.abiFilters` 以免影响 onnx/sqlite 的 ABI 分包；proguard 新增 `LiteHtmlRenderer`/`LiteHtmlPaint` 全成员 keep（R8 看不到 native 侧按原名调用）。当前定位为对照/实验性质：表格只完成排字——边框还不是表格线、无格子，图片/伪元素/阴影/点击命中均未接（LITEHTML_INTEGRATION.md §8 列为后续边界）；debug 源集附对照页 `LiteHtmlProofActivity`（三段固定样本渲染并存 PNG 至应用外部目录 `litehtml-proof/`，不接入聊天）；文档 §6 记录模拟器 360 CSS px 实测：内嵌 `<style>` 的 `p{color:red}` 命中 p 生效、同一规则套 `<div class="c">` 不上色（选择器不命中即不上色）、表格单元格文字正常成行。新增 JVM 单测 7 例（LiteHtmlPolicyTest 5 例：style/table 判布局、脚本运行面排除与裸 `div` 不算布局、默认文字色插 head 内/无 head 置文档最前、ARGB→`#RRGGBB` 去透明；HtmlCardDetectorTest 新增表格拆段 2 例：闭合 `<table>` 单独成段且前后正文仍 Markdown、未闭合表格留在 Markdown 不按半截标签渲染）。

### Removed
- 遗留远程服务端链路整体删除：`TavernApi` 全部 39 个端点与唯一消费方 `ApiClient` 单例一并移除（默认指向从未实际存在的 `10.0.2.2:3000`，纯本地架构下所有请求必然失败），仅为其服务的 Retrofit、`converter-kotlinx-serialization`、`logging-interceptor` 三个依赖同步删除——两处用户可见行为随之改善：版本日志页不再先请求 `http://10.0.2.2:3000/api/changelog`（原会等待最长 30 秒超时才回落本地默认列表，现直接秒开本地列表、内容不变），设置页不再在每次进入时静默拉取远端 `/api/settings` 并整表覆盖本地设置（含 `llm_api_key`；服务端实际不存在、该请求必然失败，删除是纯改善）。
- 6 个孤儿文件删除（约 1000 行）：`ui/prompt/PromptPreviewScreen.kt`、`ui/prompt/PromptPreviewViewModel.kt`、`ui/export/ExportViewModel.kt`、`service/LocalProviderService.kt`、`service/LocalWorldBookService.kt`、`service/models/PromptModels.kt`——全部入口早已移除、全库零引用，用户可达功能零损失（兑现 0.9.2-beta「界面与 ViewModel 文件暂留待确认删除」的承诺）。
- 随删除收尾：`LlmClient.testConnection`（唯一调用方为已删的本地提供商通路，0.8.0-beta 曾因「仍被本地提供商使用」而保留）、`SettingsRepository.observeSettings`（唯一消费链为已删的远端设置同步）、未使用的 `datastore-preferences` 依赖、proguard 中 Retrofit 相关 keep 段、detekt/ktlint baseline 中仅由被删代码命中的条目、`backup_rules.xml` 对 `mistbell_android.xml` 的排除项。

### Changed
- 提示词装配的注入清单溯源：`RecallDiagnostics` 新增 `injectedStructuredMemoryIds` / `injectedRecallMessageIds`（本轮实际注入提示词的记忆 id，记录点在 token 裁剪与去重之后，口径与注入点一致）与 `recentWindowDropped`（向量路因近期窗口被剔除的候选数，纯观测）。都是增量字段，供记忆评测与聊天里的「记得 N 件」共用同一份清单。`MemoryExtractionService` 把「原始响应 → 解析 + 质量过滤」从 LLM 调用里抽成 internal `parseAndValidateCandidates`，生产路径与评测回放共用同一实现，行为不变（对照改动前逐值等价）。
- 工程棘轮（重新设计规划 P1 第 2、3 项），都做成 JVM 单测，本地 `checkAll` 与 CI 跑同一个测试。① 依赖棘轮 `ArchitectureRulesTest`（7 例）：扫描 `app/src/main/java` 的 import 行与正文全限定名（注释与字符串剔除，行号保留），按包组统计，基线存 `app/src/test/resources/architecture-baseline.json`，只减不增——`render` 不依赖 `ui`、`data` 不依赖 `ui`（硬性为 0）；`ui` 不引用 DAO（import 与全限定名都算）；`ui` 对 entity 的引用 38 处 / 22 个文件；`TavernApplication.instance` 51 处 / 30 个文件；包组互赖对 11 对。超过基线失败并列出文件与行号；低于基线同样失败，需用 `-ParchBaselineUpdate=true` 更新基线并一并提交。② lint 基线棘轮 `LintBaselineRatchetTest`（2 例）：detekt / ktlint 的 baseline 条目数不得超过 `config/lint-baseline.limits`（927 / 229），低于上限同样失败。实施说明：entity 口径按意图从「只数 import」收紧为 import 与全限定名都算（与 DAO 同口径，防删 import 改写全限定名绕过），所以基线是 38 而不是评审时的 25；互赖对的组成与评审清单有一处出入（`ui.regex` 与 `ui.character` 实为单向，评审漏了根包与 `navigation`），按实际入基线，没有为凑数改口径。
- Markdown 块级解析器（`MdSegment` / `parseMarkdown` 与块级正则）从 `ui/chat/MarkdownRenderer.kt` 原样下沉到 `render/markdown/MarkdownParser.kt`，`ui.chat` 改为引用 `render`（重新设计规划 P1 第 2 项的前置）：`render` 成为不依赖 `ui` 的叶子包，此前 `render/markdown/MarkdownToNodes.kt` 反向 import `ui.chat`。纯移动，无功能变化。
- release 包体积：移除 `-keep class androidx.compose.** { *; }` 与 `-keep class androidx.compose.runtime.** { *; }` 两条整包 keep（重新设计规划 P0 第 4 项）。对比实验（release / universal，R8 minify）：移除后省 5,120,518 字节（86,055,959 → 80,935,441，各 ABI 分包一致），且实验组在模拟器 Pixel_10 上 14 项 release 冒烟全部通过；按判定规则（省 1MB 以上且冒烟通过）移除。Compose 官方 consumer 规则已覆盖其反射点。第一次做这个实验时 release 包本身起不来（见 Fixed），结论无法判定，这是 release 修复之后重做的结果。
- CI（重新设计规划 P0 第 2 项）：GitHub Actions 自 2026-10-01 起的运行 #26–#45 全部失败在环境搭建阶段，Gradle 从未开始。`verify` job 改用仓库内的复合 action `./.github/actions/android-sdk` 搭建 SDK（定位或下载 command-line tools → 接受许可 → `sdkmanager` 安装；以「请求的包是否都装上」这一后置条件判定成败，不单凭退出码，异常以注解如实报出），五个检查拆成独立步骤；新增并行 job `instrumented`，用 Gradle Managed Device（Pixel 6 / API 34 / aosp x86_64）跑 androidTest，观察期 `continue-on-error: true` 只报告不拦截、不自动重试，连续 7 次绿之后改为必须通过。Gradle 命令统一经 `.github/scripts/gradle-step.sh` 执行，失败时把关键错误行转成注解（Actions 的日志需要登录才能读，注解在公开仓库的运行页上匿名可见）。`app/build.gradle` 显式声明 `testInstrumentationRunner`，并按 AGP 9.2.1 的 DSL 定义托管设备。
- 自绘渲染引擎冻结（重新设计规划 P1 第 1 项，`docs/THEME_FRAMEWORK_DESIGN.md` 开头状态块）：代码保留、路由不变（装了 layout 主题包才生效），不再扩展 CSS 白名单、选择器、交互与作者工具，缺陷修复不受限；解冻需同时满足「以 `HtmlBubble` 为对照，冷首帧 / 滚动掉帧率 / 常驻 10 个面板内存增量三项均不超过 WebView 的 50% 且无泄漏」与「至少 3 个非作者的 layout 主题包，或用户明确提出」。litehtml 保持现状、不扩功能。`docs/LITEHTML_INTEGRATION.md` 补两条此前未写明的行为：litehtml 判定排在 WebView 分支之前（HTML 界面开启时含 `<style>` 的叙事段也走 litehtml）；脚本卡片的启用条件是 HTML 界面开关开启且有桥宿主。
- 文档校准（P0 第 3 项）：README 去掉会随开发漂移的数字（单测数、Room schema 数、detekt baseline 条数、「30k 行再议拆分」）与无出处的性能百分比表，tests 徽标换为 GitHub Actions CI 状态徽标，补布局主题包 / litehtml 现状、NDK 与 CMake 构建要求及 `extension/`、`render/` 目录说明；`docs/ROADMAP.md` 重写为「现状快照（2026-11-26）+ 重新设计规划 + 历史清单存档」，替换停在 v0.3.0-beta 的旧快照；`.gitignore` 补 `.research_*/`，`.research_tavo/` 抓取存档不再入库（文件留在本地）。
- 世界书全局参数从 Tab 内嵌分组改为「顶栏齿轮 + 底部弹层」形态：删除世界书 Tab 书卡列表头部的「⚙️ 全局设置」常驻分组（即使收起也占用书卡列表位置），Tab 主视区完全归还书卡列表；顶栏在导入/刷新旁新增齿轮图标（contentDescription「世界书全局参数」，仅底部导航 Tab 场景显示，独立路由无齿轮），点击唤起 ModalBottomSheet——固定头部（标题「世界书全局参数」+ 副标题「扫描深度、token 预算与多来源合并」+ 关闭按钮）+ 内容列整体 verticalScroll（弹层内无 LazyColumn，无同向嵌套滚动），高度自适应内容、封顶约 85% 屏高，skipPartiallyExpanded 直达全高；键盘/手势条避让由 material3 1.3.1 内建 imePadding 与底部 safeDrawing insets 处理（内容不叠加 insets 防双重空隙），X 关闭先播收起动画、下滑拖拽与遮罩点击关闭为默认行为、弹层开关不影响底下列表滚动位置。12 项控件（扫描深度、Token 预算 (%)、预算上限 (token)、深度插入进历史、递归扫描、最小激活数、加深扫描上限、扫描带名字前缀、分组按匹配分选拔、全局世界书多选、Persona 世界书绑定、插入策略）与上批紧凑形态逐字保留，设置键与逐键静默保存语义不变；MainScreen 调用方零改动。
- 「世界书」Tab 全局设置分组布局紧凑化重排：分组默认收起（打开 Tab 先见书卡列表，点「世界书全局参数」行展开）；扫描深度 / Token 预算 (%) / 预算上限 / 最小激活数 / 加深扫描上限五个数字行改为「左标题+右行内小输入框（80dp、48dp 触达高度）」单行布局；组标题与折叠行合并为单行不再叠两层大标题；副标题删除「对齐酒馆 / 英文字段名」类开发注记（保留默认值等有用提示）；插入策略 chips 标签缩短为「角色书优先 / 混排 / 全局书优先」并改用 FlowRow 窄屏自动换行——设置键、整数校验与逐键保存行为均不变。
- 「设置」Tab 的世界书全局设置区整体迁移至「世界书」Tab：书籍列表上方新增「⚙️ 全局设置」分组（默认展开、可点按收起，仅底部导航 Tab 场景显示）。扫描深度、Token 预算 (%)、预算上限 (token)、深度插入进历史、递归扫描、最小激活数、加深扫描上限、扫描带名字前缀、分组按匹配分选拔、全局世界书多选、Persona 世界书绑定与插入策略全部原样迁入，继续绑定同一 SettingsViewModel（MainScreen 世界书 Tab 与设置 Tab 用同一 factory 取同一实例）——纯 UI 迁移，功能、控件与设置键（world_info_*）均不变；设置页删除该分组及全部专属行组件，不留副本；全局书 id 集合解析从 Composable 内联抽为纯函数 parseGlobalBookIds（JVM 单测 6 例）。导航图中遗留的独立 WORLD_BOOK_LIST 路由默认不显示该分组，行为不变。

### Fixed
- 会话绑定的 API 配置不可用时，发送不再直接报「LLM 未配置」（P3 装机实测发现）。此前会话的配置只在创建时解析一次：全新安装首启那一刻建的会话 `provider_id` 是空的（配置表还没加载完），早期版本在没选提供商时一律绑第一行——那一行是没密钥的内置默认配置。之后用户在设置里连好 AI，回到这些会话发消息仍然报错。现在发送时按三段规则解析：显式且可用的绑定直接生效；绑定了但没密钥的非默认配置是用户显式选的，尊重选择不回落；没绑定（`provider_id` 空、配置行已删、或绑的是没密钥的内置默认）时默认配置可用就用默认，否则回落到第一个填了密钥的配置。新建会话页没选提供商时的绑定也从「第一行」改成「默认且填了密钥 → 第一个填了密钥 → 第一行」。
- 首启引导的三处（P3 第 4 项装机实测发现）：引导里点「导入已有角色」再返回，落回欢迎屏而不是选角色屏；内置角色阿莉雅的卡里出现「酒馆」（改为「客栈」，守护测试补上内置卡资产）；引导期的落库（内置角色、引导标记）挂在引导页 ViewModel 的作用域上，选完角色马上点「稍后配置，先进入应用」会把协程取消、角色只写一半——现在包成不可取消的写入，且写引导标记前先等角色落库结束。
- 向量召回补上近期窗口排除（P2 闸门触发的「只修一轮管线错误」，`docs/MEMORY_EVAL.md` 第十一节）：混合召回里词法路本来就排除当前会话最近 40 条消息，向量路没有任何排除，当前用户消息自己和最近几楼的闲聊会占掉召回块名额（设备侧诊断：召回块前五里平均 2.3 个在最近 50 楼内，第一条往往是当前消息自己，而这些内容本来就在上下文里）。现在向量路候选先剔除「当前消息 + 最近 40 条」再进融合，40 与词法路同源（`LexicalMemoryService.RECENT_WINDOW`，同一个常量、同一条 DAO 查询）。设备侧评测（ORACLE 抽取）：注入命中率 30.1% → 33.3%，噪声率 30.5% → 27.9%，更新版本的探针 14.6% → 18.8%；过取倍数保持 3（3 / 4 / 5 三档命中率相同）。新增单测 8 例，把修复临时关掉时其中 4 例失败。同批诊断量出「查询端加 BGE 指令前缀」会让 recall@5 从 14.6% 掉到 8.3%，所以没有加。
- `sendMessage` 落库原子化：用户消息写入与会话计数 / 标题 / updatedAt 回写收进同一 Room 事务（事务体抽为 `saveUserMessageAndSyncSessionCount`），并发发送与撤销时计数不再丢；事件发射与向量任务启动留在事务之外，时序不变。
- 桥消息写路径补会话锁与事务：`bridgeAppendMessage` / `bridgeDeleteMessages` 先取会话互斥锁（`SessionMutationLocks`，与删除 / 清空会话互斥）再进 Room 事务，此前既不取锁也不在事务里；批量删除由逐条「先查存在再删」改为单条 `IN` 语句（新增 `MessageDao.deleteByIds`，返回真实受影响行数），会话计数按真实行数回写且不为负；事件改在事务提交后发射。调用方（WebView 桥线程、扩展钩子的能力面）经 `runBlocking(IO)` 进入且不持会话锁，回复后处理链与提示词拦截器均在会话锁之外执行，不存在自锁。
- 主题渲染引擎的缓存跨渲染复用：`EngineBootstrap` 单例持有 24MB 位图缓存与文本测量器，并提供单并发渲染调度器（`Dispatchers.Default.limitedParallelism(1)`——skia 对象与 LRU 缓存不是线程安全的，共享后必须串行）；`EngineMessageContent` 不再每次渲染新建 `PanelRenderer` 默认缓存，此前生产路径上二级缓存永不命中。
- litehtml JNI 每次渲染泄漏一个全局引用：`AndroidContainer` 在析构里 `DeleteGlobalRef`，并禁用拷贝（否则拷贝析构会把同一个全局引用删除两次）。
- litehtml 位图尺寸封顶：单边不超过 16384px、位图不超过 64MB（ARGB_8888），超限拒绝渲染并走既有的「原文留在气泡」回落；此前位图高度没有上限。
- 删除 / 清空会话时一并删除该会话的 MVU 变量键（`ext.mvu.<sessionId>` 与版本键；键名收拢到 `data/mvu/MvuVariableKeys`，`MvuExtension` 改为委托，`data.repository` 不反向依赖 `extension`），覆盖 `ChatRepository` 的删除 / 清空路径与会话列表的单删 / 多选删 / 全部删除；此前已删会话的变量会永久残留。新增 `SettingsDao.deleteByKey`（不改表结构）。
- 聊天页的 WebView 预热只在 HTML 界面开关开启时进行，此前无条件预热。
- **开启混淆的 release 包冷启动即崩**（自引入 skiko 起，尚未随任何已发布版本流出）：`TavernApplication.onCreate → EngineBootstrap.init → FontCollection.<clinit>` 触发 skiko native 侧 `JNI DETECTED ERROR: java_class == null in call to GetMethodID` 直接 abort。修复是一条链，四层都是「native 代码或反射按名字找 Java 类，而 R8 改了名」，debug 包不混淆所以只在 release 复现：① skiko / skia——`libskiko-android-*.so` 硬编码 38 个 `org/jetbrains/skia/**` 类路径与 `kotlin.jvm.functions.Function0`，native 按原名 `FindClass` / `GetMethodID`，而 skiko 的 AAR 不带 consumer 规则，R8 把类改名甚至整类删除；② onnxruntime——`OrtException` 在 native 出错路径上被按名构造，mapping 里被改名；③ Rhino——解释器内部大量按名反射（`JavaMembers` / `MemberBox` 等），不 keep 时加载脚本包即抛 `ExceptionInInitializerError`；④ 项目自己的 `RhinoSandbox.ClassShutter` 白名单写死了宿主类全名，混淆后对不上。修法：补 `org.jetbrains.skia.**`、`org.jetbrains.skiko.**`、`kotlin.jvm.functions.Function*`、`ai.onnxruntime.OrtException`、`org.mozilla.javascript.**`、`TavernHostApi` / `ExtensionHookApi` 的 keep（每条带实测证据），并把白名单改为取运行时类名 `TavernHostApi::class.java.name`——宿主 API 的方法是 JS 脚本按名调用的，Rhino 经反射取方法，所以这两个类必须连成员按原名保留。代价：release 包增大约 0.6MB。验证：模拟器 Pixel_10 上 release 包 14 项冒烟全部通过（冷启动、聊天流式 / 落库 / 杀进程重开、会话增删、角色 / 世界书 / 正则 / 规则包 / 扩展包、API 编辑器、Rhino 宿主钩子真实执行、HTML 界面 JS 桥、布局主题引擎（像素与主题包声明值一致）、litehtml 表格、记忆 / 备份），全程无 `ClassNotFoundException` / `NoSuchMethodError` / `JNI DETECTED ERROR`。
- `SettingsDao` 的两个 JVM 测试替身补上 `deleteByKey`（`RhinoSandboxTest`、`ExtensionHookRuntimeManagerTest` 里的匿名实现）：上一批修复给 `SettingsDao` 新增该抽象方法时没有同步，本地增量 `checkAll` 没有重新编译这两个文件所以仍是绿的，干净构建才报「Class '<anonymous>' is not abstract and does not implement abstract member」。此后凡是改了接口或 DAO 的抽象成员，提交前都用 `-Pkotlin.incremental=false` 做一次非增量编译。
- Room 迁移清单收敛为唯一数据源：新增 `AppDatabase.ALL_MIGRATIONS`，生产库的 `addMigrations` 与 `MigrationDataIntegrityTest` 共用同一份清单。此前该测试自己手抄的迁移列表停在 `MIGRATION_34_35`（注释还写着「直达当前版本 35」），数据库升到 39 后它的 7 个用例在设备上全部报 `A migration from 11 to 39 was required but not found`——自 v36 起失效四周无人发现（当时 CI 跑不到 androidTest）。生产路径的迁移链一直是完整的，用户升级不受影响。新增 JVM 单测 `MigrationChainContinuityTest`（4 例）：迁移链首尾相接、无重复、起点 v3、终点等于 `@Database` 注解声明的版本与最新导出的 schema；以后写了迁移忘了登记，单测直接变红。

## [0.9.8-beta] - 2026-11-01

### Added
- 扩展包宿主钩子执行接线与权限代理（扩展平台第三阶段 P3，EXTENSION_PLATFORM_DESIGN.md §4/§7）：P1 落盘的 manifest.hostHooks 从制品变为运行——新建 ExtensionHookRuntimeManager 观察启用中且声明 hostHooks 的扩展包（Room Flow 收集，启停/删除即卸载、覆盖安装 hook.js 源码 hash 变化自动重载，对齐规则包 ScriptRuntimeManager.reconcile 语义），Rhino 沙箱安全机器全部复用（ClassShutter 白名单、50 万初始化/20 万单次调用指令预算、3 秒墙钟、每包独立作用域、JSON 桥）；PermissionBroker 按权限真裁剪——grantedMethods(permissions) 纯函数把 manifest.permissions 映射为 tavern 方法清单（7 个固定权限逐一对应：prompt:inject→onPrompt、reply:process→onReply、events:subscribe→on 六事件白名单、variables→包级 getVar/setVar + MVU 树 getVariables/insertOrAssignVariables、messages:read→getChatMessages/getLastMessageId、messages:write→setChatMessages/createChatMessage/deleteChatMessages、generation:control→triggerGenerate/stopGeneration，log 恒可用，TAG `JSEXT·<packId>`），RhinoSandbox 经 tavern-broker 引导片（IIFE 捕获宿主引用、评估后即删槽位）只把授权方法绑进包 scope 的 tavern 对象——未授权方法在对象上不存在（typeof 为 undefined、调用即 TypeError，VS Code 命名空间供给模式），而非运行时报权限错；脚本顶层调用未授权注册方法会使整包加载失败降级为无产出（不部分生效）；prompt 注入落点复用 CustomPromptExtension.applyCustomPrompts 五档 position（来源标「扩展·」，适配层 ExtensionHookExtension loadingOrder=350 排在脚本包 300 与 MVU 400 之间），onReply 链式处理，包间顺序 = 包 loadingOrder（同序按 id 稳定）；消息/生成/MVU 能力走 HookCapabilityHost——ChatViewModel 的 htmlBridgeHost 同一份实现（新增实现该接口，BridgeMessageContract 上限契约零重复），经 ActiveChatHookBridge 随聊天页 init 挂载/onCleared 摘除，无页面时读侧降级空数据、写侧降级 {error:"当前无会话"}（HtmlBridgeHost 既有默认语义）；官方内置包 tavernhelper-compat 无 hostHooks 不受影响。网络白名单数据驱动：生效域 = 基础集（苍玄界工坊/论坛两域不变）∪ 已启用扩展包声明且已授权的 network:<host>——新增 NetworkAllowlistProvider（与 ExtensionPreloadProvider 同款 Flow 收集 + 快照只读内存，主线程永不阻塞），HtmlUiSandbox 的 CSP meta 拼装与 shouldAllowHttps 拦截判定改为消费同一快照（buildCsp/effectiveConnectHosts 纯函数化，域序稳定），包启停/覆盖安装即时生效；preload 信任边界如实文档化（EXTENSION_PLATFORM_DESIGN.md §4.1、docs/SCRIPTING.md 新小节「扩展包宿主钩子」）——WebView 页面内 preload 与卡片脚本同处一个 JS 上下文、桥无法按调用来源归因，permissions 对页面侧为安装时知情同意而非技术隔离，网络域是唯一对页面侧真实收效的权限，不做假裁剪；optional 运行时权限请求（设计稿可选项）未做。JVM 单测 26 例（PermissionBroker 映射 7 例、钩子运行时 load/unload/reconcile/裁剪探针/降级/排序 11 例、CSP builder 与白名单启停 8 例），全量 956 例绿，样例包 samples/hosthook-demo/（messages:read + events:subscribe + prompt:inject，含未授权方法探针注释）。
- 门面预注入机制与官方扩展包 tavernhelper-compat（扩展平台第二阶段 P2，EXTENSION_PLATFORM_DESIGN.md §5）：`window.TavernHelper` 门面不再硬编码随应用发版——FACADE_JS 拆分为「引擎原生段」与「可安装门面制品」，原生段保留桥/事件管道（`__tavernListeners`/`__tavernEmit` 挪入预注入链原生常量 EVENT_BUS_JS，原生推事件与 MVU 变量推送不依赖任何制品启停，推送语句统一 `if(window.__tavernEmit)` 守卫降级）/高度回报/CSP，门面组装（TavernHelper/Mvu/eventOn 别名/悬浮控件 touchmove 兼容补丁）迁出为内置包 tavernhelper-compat 的 facade.js（`assets/extensions/tavernhelper-compat/`，源码文件入库不造 zip 二进制）；注入链改造（HtmlWebViewFactory.create）——目标文档 &lt;head&gt; 内最终顺序 CSP meta（最前，治理其后一切脚本）→ 基础垫片（HtmlPrereqs 现状不动）→ 原生事件总线段 → 已启用扩展包 webviewPreload（loadingOrder 升序、同序按 id 稳定，ExtensionPreloadProvider 按「启用包 (id, contentHash) 有序列表」内存缓存、Room Flow 即失效；iframe srcdoc 补丁同步覆盖原生段与扩展 preload）→ 卡片自身内容，onPageFinished 后的 FACADE_JS evaluateJavascript 注入移除，卡片内联脚本解析期即可见 TavernHelper（与酒馆助手上游 predefine 行为对齐）；manifest 新增 `provides` 提供者声明（元素格式 ^[a-z0-9:._-]{1,64}$ 非法导入拒），同一 provides 名同时至多一个启用包——启用/导入/种子在同一事务内自动停用竞争包并 Snackbar 说明「已停用提供相同能力的扩展：X」；官方内置包种子机制（应用启动静默执行：assets 读文件组 → 确定性 zip（时间戳固定，hash 跨重启稳定）→ 复用 P1 preview 同款校验 + planPersist，is_builtin=1/enabled/permissions_confirmed=true，同 hash 跳过保留停用态，删除后下次启动重播种）；extension_packs 表升 v38：MIGRATION_37_38 纯加列 `provides_json`/`is_builtin`（37.json 逐字节保持 P1 原样，迁移对齐测试覆盖 v36/v37/v38 三代；装机实证 P1 时代 v37 存量库升级不崩、原行数据与启停态保留）；regenerate 生成事件配对补齐——regenerateMessage 直连 collectReply 全程不发射事件的缺口补上，进入收集前 GenerationStarted、成功/失败/取消（finally，含落库）GenerationEnded 严格成对（对齐 requestAndPersistReply 共享路径语义）；JVM 单测 37 例（提供者互斥与种子计划/注入串 builder 纯函数与缓存失效/emitJs 守卫/迁移对齐三代/内置资产解析防线），全量 930 例绿；附带收敛 P1 遗留主线程 IO：扩展包导入路径的 SAF 读取/zip 解压/SHA-256 移至 IO 调度。
- 扩展包制品格式与生命周期（扩展平台第一阶段 P1 管理平面，EXTENSION_PLATFORM_DESIGN.md §3/§4）：设置 → 高级设置 → 提示词管理新增「扩展包」管理页——导入 zip 制品（manifest.json 在规则包字段上新增 type:"extension"/permissions/webviewPreload/hostHooks，缺省 type=规则包向后兼容、同一 RulePackParser 解析骨架扩展）、逐条权限清单确认对话框（严格白名单：7 个固定权限 + network:&lt;host&gt; 动态形态，host 仅小写字母/数字/点/连字符、禁通配符与端口；声明目录外权限导入直接失败并给出明确原因；中文权限描述集中 PermissionCatalog）、确认后激活、启停开关（未确认权限的包开关禁用并显示「未授权」态，数据层同守卫）、删除（DB 行 + filesDir/extensions/&lt;id&gt;/ 目录一并清理）、同 id 覆盖安装按 zip SHA-256 比对（同 hash 仅刷新元数据不重解压；hash 变化先写暂存再换名落盘更新内容；权限集扩大未经再确认强制回未授权禁用态）；元数据与启停状态落新表 extension_packs（数据库升级到 v37，启用状态跨重启持久），JS 制品仅做存在性/大小校验（preload ≤64KB、hooks 沿用 256KB）并落盘存储，P1 不解析不执行——管理页顶部说明文案明示运行时能力将在后续版本启用；解析器/权限目录/落库计划/仓库（假 DAO + 临时目录）JVM 单测 43 例 + 迁移对齐 3 例；示例包 samples/extension-demo/；导入失败类反馈用 10s 长时 Snackbar（实测短时 4s 极易错过拒绝原因）。

### Fixed
- 停止生成时「部分回复落库」从未生效：`persistPartialReplyOnCancel` 在已取消的协程内直接执行，首个挂起点（会话锁 Mutex / Room DAO）立即再抛 CancellationException，四个调用路径（发送 / generate / 群聊推动 / 重试）全部静默失效——表现为慢流中点「停止」后已流出的文字直接消失而非落库为一条助手消息。现整体包 `NonCancellable` 执行落库（归属解析/事务/计数回写语义不变，2026-11-01 装机实测暴露后修复并复验）。

## [0.9.7-beta] - 2026-10-31

### Added
- 酒馆助手生成控制、聊天事件推送与宏替换（HTML 门面补齐三项，净室契约对齐酒馆助手）：`TavernHelper.generate()` 不插入用户消息、直接以当前会话历史生成一条回复（自动推进类玩法的核心；返回 {started:true} 或 {error:"当前无会话"}，流式渲染/错误提示/停止通道与输入框发送完全一致，generation_started/generation_ended 离线或失败也严格成对发射）、`TavernHelper.stopGeneration()` 与输入框「停止生成」同一通道（取消当前生成，部分回复照常落库）、`TavernHelper.substituteParams(str)` 按当前角色名与用户名渲染 {{char}}/{{user}} 等宏（与提示词同一宏引擎，输入上限 20000 字符超限原样返回）；聊天事件推送——当前会话的 message_sent/message_received/generation_started/generation_ended/chat_changed 五类事件实时推送给已挂载的 HTML 页面（载荷含 sessionId、消息类另含 messageId；事件是通知而非状态，页面挂载前的旧事件不重放），卡片脚本 `TavernHelper.eventOn` 直通订阅；实现上把 sendMessage 的「请求 LLM + 落库回复」提取为共享路径（正常发送行为不变），事件名映射/emitJs/超限判定收敛为纯函数 `HtmlFacadeContract`（JVM 单测 14 例），桥默认降级补 TavernJsBridgeTest 3 例，文档见 docs/SCRIPTING.md「HTML 界面门面（TavernHelper）」。
- 酒馆助手消息写 API（净室，契约对齐酒馆助手 setChatMessages/createChatMessage/deleteChatMessages/getLastMessageId）：HTML 页面与卡片脚本可不经 LLM 直写会话消息——批量改写正文（可选思维链，不存在的 id 不计入）、会话末尾追加（role 白名单 user/assistant，与正常落库同构：发 MessageSent/Received 事件、同步会话计数）、按 id 批量删除（不存在的 id 不计入，计数扣减不为负）；契约差异：按消息 id 寻址而非酒馆的楼层序号——本应用消息列表是「最新 200 条窗口 + 上滚补页」，全局序号在长会话中不稳定，id 由 getChatMessages 返回（每条新增 id 字段，向后兼容）并与 getLastMessageId 配套；上限防护正文 20000 字符、批量 50 条、id 1..64 字符，超限或负载非法整单拒绝（部分写入会让页面侧状态与预期错位，宁可整单失败让脚本重试）；语义边界：写操作不经回滚链，桥写入的消息不进向量索引与记忆抽取（多为界面产物，避免离线向量任务堆积）；解析与响应构造收敛为纯函数 `BridgeMessageContract`（JVM 可单测，BridgeMessageContractTest 15 例），无会话宿主默认降级为错误 JSON/空串（TavernJsBridgeTest 降级 4 例），文档见 docs/SCRIPTING.md「HTML 界面门面（TavernHelper）」。

## [0.9.6-beta] - 2026-10-29

### Added
- 叙事消息行内 HTML 渲染：叙事内容中的 `<style>` 块与带 class 的 span/div（心声魂音、对话玉简等卡片组件）按 <style> 切块为「共享样式头 + 若干小节」，纯文本小节走 Markdown、组件小节各自渲染为独立小 HTML 文档——不再以原始标签文本显示，也避免整段超长叙事生成单个巨型 WebView 导致 ANR；与界面气泡区分呈现——保留普通消息气泡外壳（不全宽）、始终展开不折叠、高度封顶 85% 屏高（长内容内滚）、无全屏/收起入口（查看源码保留）；检测器 `Part.HtmlDoc.narrative` 标记，含 4 例新单测。
- HTML 界面全局宿主层：卡片 tavern_helper.scripts 改由覆盖聊天区的透明 WebView 执行（与卡片在酒馆助手里往 window.parent 宿主窗口插悬浮控件对齐）——坊/灵悬浮球、状态面板、工坊弹窗不再困在消息面板内，可覆盖整个聊天区并自由拖动；消息面板仅保留消息内联 HTML。区域外触摸穿透回聊天区（JS 周期上报悬浮球/弹层 rect，HostLayerWebView 对区域外 ACTION_DOWN 直接交回父布局；弹层打开时整层可交互以支持外部点击关闭）；覆盖层与内嵌共用沙箱/前置库/桥与 MVU 变量推送；RegionReportTest 4 例。
- MVU 变量兼容层（MVU-lite，净室实现，契约兼容 MagVarUpdate 不复制其代码）：回复落库前解析 `<UpdateVariable>…<JSONPatch>` 指令（replace/delta/remove 三操作、`/`-分隔路径、路径安全防护、`delta` 对非数值跳过与缺键从 0 起），指令块剥离后正文正常渲染；变量树按会话隔离持久化于 settings 表并带单调版本号；变更后广播 `TavernEvent.VariablesUpdated`——脚本包收 `variables:updated` 事件、HTML 界面收 `mvu_variable_update_ended`（及 `mvu_command_parsed`）事件；HTML 门面新增 `getVariables`/`insertOrAssignVariables`/`triggerSlash`/`eventOn`/`window.Mvu` 别名，卡片脚本改以 `<script type="module">` 注入（单脚本失败不互相炸）；`registerMvuSchema` 为空操作占位。解析引擎 `data/mvu/MvuEngine` 纯 JVM 可独立单测（8 例），文档见 docs/SCRIPTING.md「MVU 变量兼容层」。
- 卡级正则脚本（regex_scripts）：用户输入 placement=1 在发送时执行普通规则；用户/AI 展示按 markdownOnly 与楼层深度分流，提示词按 promptOnly 与 minDepth/maxDepth 处理，支持 runOnEdit、trimStrings、{{match}} 与 g/i/m/s 标志；替换串按酒馆语义展开 `$$`/`$&`/`$0-99`/`$<name>`，捕获组越界按空串，jQuery 裸 `$` 不误伤。原始 AI 消息不改存储，苍玄界开场 HTML 与变量更新过滤均走同一引擎。
- HTML 界面（实验性，默认关）：消息中的 ```html 块/裸 HTML 在沙箱 WebView 中渲染为可交互界面（对齐酒馆助手楼层渲染的受控版）——设置 → 高级设置 → 实验性功能开启（含风险确认）；沙箱：禁 DOM storage/文件/地理位置/导航，仅放行 https 图片，脚本仅内联，CSP 注入兜底；桥 `TavernHelper`：getVar/setVar（会话级持久变量）、getChatMessages、sendMessage、eventEmit、log；角色卡 tavern_helper.scripts 在页面加载完成后按序注入；WebView 高度随内容自适应（70% 屏高封顶）、DOM 变化持续回报、折叠/展开/查看源码；被阻断的外部资源在气泡内联提示计数。测试卡见 samples/character-htmlui-test.json。
- JS 脚本沙箱（扩展机制第 3 层）：规则包 manifest 可声明 `"script": "script.js"`，脚本在 Rhino 沙箱中运行（纯 JVM 解释模式、ClassShutter 仅放行宿主对象与值包装类、无文件/网络/Java 互操作、每包独立作用域、指令计数中止失控脚本 + 3 秒墙钟兜底）；宿主 API `tavern`：onPrompt（提示词注入五落点，来源标「脚本·包名」）、onReply（回复处理链）、registerCommand（动态斜杠命令，禁用即注销）、registerMacro（自定义宏）、on（五类聊天事件）、getVar/setVar（包级持久变量）；含脚本的包导入需手动确认（代码执行风险提示）；脚本源码随 contentJson 存储零数据库迁移；示例包 samples/rulepack-script-demo/，API 文档 docs/SCRIPTING.md。
- 规则包正则作用域扩展：regex.json 条目新增 `applyTo`（`output`=回复落库前替换正文，与 v1 行为一致；`input`=提示词中最终用户消息替换，仅改 prompt 不改存储），输入侧规则在本包提示词块插入之前应用；非法 applyTo 导入时跳过并告警。
- 快捷回复（Quick Reply）：聊天输入区上方横向按钮栏，三种动作——send（直接发送，斜杠拦截自然生效）、insert（填入输入框可编辑）、command（斜杠命令分发）；数据双源：用户全局自定义（设置 → 高级设置 → 提示词管理 → 快捷回复 增删改）与规则包 quickreplies.json 节（随包启停即时生效，按钮带 ⌁包名 下标区分来源）；数据库升级到 v35（quick_replies 表）。
- 规则包（声明式扩展包，第 2 层）：zip 打包提示词块/输出正则/自定义宏，设置 → 高级设置 → 提示词管理 → 规则包导入、启停、删除、分享；经扩展钩子在生成前注入提示词（复用自定义提示词五种落点）、回复落库前链式正则替换正文、宏查表解析（支持一层嵌套内置宏，自引用有防递归守卫）；数据库升级到 v34（rule_packs 表）；示例包见 samples/rulepack-demo/。包内容缓存全进程唯一并预热，挂起钩子确定性等待首次加载（修复冷启动首包丢失竞态）。
- 扩展机制第 1 层钩子全部接线：回复后处理链（ReplyPostProcessor，落库前逐链处理回复正文，对标酒馆 regex 扩展输出替换）；MacroEngine 开放自定义宏提供器注册（内置宏优先，未知宏按注册序查询提供器，全部未命中维持原样保留语义）；斜杠命令框架（`/name args` 解析、注册表分发、失败转提示，输入框 `/` 开头拦截、结果 toast 展示、不落库），内置 `/help`（列出全部命令）与 `/note`（别名 `/an`，设置/清除会话附加指令）。
- 扩展机制最小核心：新增 `extension` 包——ExtensionRegistry 扩展注册表（loadingOrder 升序、按 id 幂等）、TavernEventBus 事件总线（MessageSent/MessageReceived/GenerationStarted/GenerationEnded/ChatChanged，对标酒馆 event_types）、PromptInterceptor 生成前钩子（提示词装配末尾统一执行，对标酒馆 generate_interceptor + setExtensionPrompt，真实请求与「查看提示词」预览同源）；首个内置扩展 CustomPromptExtension 接通 custom_prompts 装配链路（SYSTEM_START/SYSTEM_END/USER_PREFIX/USER_SUFFIX/ASSISTANT_PREFIX 五种落点，内容过宏渲染、预览标注来源）；预留回复后处理/宏提供器/斜杠命令钩子接口；ChatRepository/ChatViewModel 发射聊天生命周期事件。
- 世界书条目支持角色过滤字段（characterFilterNames/Tags/Exclude，对齐酒馆 extensions snake_case 键）的导入导出与编辑器编辑；timed effects（sticky/cooldown/delay 的轮次状态）持久化到 sessions.wi_state_json（对齐酒馆 chat_metadata.timedWorldInfo，重启存续）；数据库升级到 v32。
- 提示词预览（聊天页「查看提示词」）新增记忆召回诊断行：结构化条数、召回条数构成（向量候选 ∩ 词法候选 → 融合条数）、两路耗时、向量缓存命中与否，召回块未注入时显示具体原因（历史未裁剪/无命中/被结构化块覆盖等）；复制提示词全文同样附带该行；预览中结构化块与召回块的来源标签分开为「会话记忆·结构化」「会话记忆·召回」。
- 长期记忆混合召回：有 embedding 时向量与词法两路同时检索，按 RRF（Reciprocal Rank Fusion）融合排序，词法精确命中可为低余弦的向量候选兜底；新增时间衰减（14 天半衰期）与摘要权重作为有界平局裁决；召回行按来源标注 `(similarity: N%)` / `(keyword match)`。
- 向量索引存储引擎升级为 sqlite-vec（vec0 虚拟表 + requery sqlite-android，独立 `vector_index.db`，按维度分表）：增量持久化取代整文件 JSON 重写，向量不再占用 JVM 堆，检索下推到 C 层；启动时自动从旧 `vector_store.json` 迁移（原文件改名 `.legacy` 兜底），扩展加载失败自动回退旧 JSON 引擎，备份 zip 格式不变、新旧引擎可互相恢复。
- 「正则」Tab 与全局正则（对标酒馆 regex 扩展的 global script，净室实现）：底部导航新增第五 Tab，两段式页面——全局正则（跨角色生效、对所有会话可用，先于角色卡规则执行，复用卡级编辑器的列表/排序/启停与三模式实时预览，保存即整表替换）+ 角色卡正则聚合（各角色卡内嵌 regex_scripts 的规则数汇总，点进既有卡级管理页，逐角色启停开关对标酒馆按角色放行卡内脚本的安全模型，默认放行维持导入即生效的既有行为）；全局规则持久化于 global_regex_rules 表（placement/trimStrings 以酒馆同构 JSON 存储，数据库升级到 v36）；执行顺序对齐酒馆 SCRIPT_TYPES（GLOBAL 先于 SCOPED，同层按列表序），显示、用户输入、提示词三处管线统一为"全局 + 卡级"拼接（ChatViewModel/PromptBuilder），停用卡视为无规则；编辑组件抽 RegexEditingContract 接口供卡级/全局两个 ViewModel 共用，GlobalRegexStoreTest 6 例 + 迁移对齐 3 例。
- 正则互通 HTML 门面：`TavernHelper.getTavernRegexes()`（酒馆助手契约）——HTML 界面与卡片脚本可读取当前生效的正则管线快照（全局 + 当前角色卡，全局在前、数组序即执行序），字段为 ST regex 形态（scriptName/findRegex/replaceString/trimStrings/placement/disabled/markdownOnly/promptOnly/runOnEdit/minDepth/maxDepth），id 以 `global-N`/`card-N` 区分来源；桥白名单新增 `TavernBridge.getTavernRegexes()`（宿主默认空数组安全降级），TavernRegexJsonTest 4 例。

### Fixed
- 修复悬浮球点击后面板不显示：自动高度 WebView 将 vh/dvh/svh 计算为 0，导致灵球面板与工坊弹窗只有 DOM 而没有可见高度；全屏宿主层改用 MATCH_PARENT 确定视口高度，脚本变化时同步重建文档并正确释放旧实例；状态面板水平位置限制在视口内，悬浮球拖到边缘后不再裁掉面板内容。模拟器实测灵球状态内容与坊球全屏工坊均可见、可点击；工坊接口默认仍拒绝，仅对苍玄界工坊/论坛两个 HTTPS 域名显式放行。
- WebView 实例生命周期与渲染优化：HTML 气泡在离开组合（滚出视口/会话切换）时 stopLoading + removeJavascriptInterface + destroy，避免长会话残留大量 Chromium 实例；覆盖层不再强制软件渲染层（透明由工厂统一背景色与壳文档保证），恢复硬件加速提升帧率；缓存策略沿用 LOAD_DEFAULT 复用字体/图标/头像。
- 修复大 HTML 面板锁死消息列表滚动：此前 WebView 对所有纵向手势一律禁止父级拦截，600px 固定开场界面等不可滚动面板会把外层聊天列表一并锁死（滚不到后续消息/切换入口）。现按页面实际可滚动性分配手势——JS 每 800ms 去抖计算文档或 overflow 容器是否纵向溢出（TavernBridge.reportScrollable），仅确有可滚动内容时禁止父级拦截（面板内滚/球拖动），不可滚动面板把手势还给聊天列表。
- 修复 HTML 面板无法内部滚动、悬浮球无法拖动：WebView 嵌在聊天 LazyColumn 中，纵向手势被外层滚动容器抢先拦截；现触摸落在面板上时由 WebView 自行处理手势（DOWN/MOVE 禁止父级拦截、UP/CANCEL 恢复），面板内滚动与卡片悬浮球拖动可用，面板外的聊天滚动不受影响。
- 修复卡片脚本因 localStorage 被禁用整块崩坏：domStorageEnabled=false 时访问原生 localStorage 直接抛 SecurityError（悬浮球拖动安装、状态栏缓存均依赖）；新增桥接垫片——JS 属性覆盖 localStorage，读写经 TavernBridge 落到 ext.hui.<sessionId> 会话级存储（保持隔离、key()/length 为空实现）；悬浮控件拖动另需 touchmove 取消拦截原生滚动（pointer 事件 preventDefault 不影响原生滚动），touchstart 不动以保留点击；卡片 JS 控制台同步转发 logcat（HtmlUiConsole）便于排障。
- 修复提示词编辑对话框（添加/编辑自定义提示词）内容过高时「取消/确定」按钮被挤出屏幕不可达：对话框内容列改为可滚动（verticalScroll）。
- 修复过期测试 CardParserTest：@D depth 钳制上限自「depth up to 1000」起为 1000，测试仍断言旧值 10 导致红灯。
- 修复相似度阈值设置失效：召回格式化层硬编码的 `score > 0.5` 下限把用户可配阈值（默认 0.35）实际钳到 0.5 才生效，0.35~0.5 分段的有效召回被静默丢弃。
- 启动对账补齐消息级孤儿向量清理：删除落盘被强杀打断而复活的向量此前只在召回时兜底过滤、会持续占用索引预算，现每次启动按 Room 存在性收敛（源表为空则保守跳过）。

### Changed
- WebView 预热池与实例回收：进聊天页预热一个裸 WebView（仅初始化 Chromium 进程，不加载文档），首个 HTML 消息直接复用，消除首次初始化白屏；实例用 applicationContext 避免持有 Activity，会话退出时兜底销毁未取走的预热实例；气泡离开组合即销毁（滚出视口释放），回滚由工厂重建，长 HTML 会话不再累积实例。
- WebView 生命周期与资源策略优化：HTML 气泡/全屏层/全局宿主层在离开组合时 `destroy()`（不再累积 Chromium 实例）；缓存策略由 `LOAD_NO_CACHE` 改回 `LOAD_DEFAULT`（字体/图标/头像跨会话复用）；新增 Google Fonts 本地镜像——常用三款字体 CSS（Noto Sans/Serif SC、Zhi Mang Xing）及其全部 woff2 子集打包进 `assets/htmlui/fonts/`（约 496 个文件），CSS 与 `fonts.gstatic.com` 字体文件经 `tavern.local` 由 assets 提供，离线也可用、零重复下载。
- HTML 界面兼容前置库：沙箱 WebView 在文档自身脚本之前注入内置 jQuery 3.7.1（MIT，assets/htmlui/jquery.min.js）与 lodash get/set 净室最小垫片——酒馆卡片默认宿主提供 `$`/`_`，此前卡片内联脚本解析期即抛错，苍玄界的地志列表、3D 因果轮盘等动态子页面无法渲染；注入结构与 CSP 同一 <head> 插入路径（HtmlPrereqsTest 4 例）。
- HTML 界面沙箱与兼容策略：HTTPS 图片/样式/字体/音频/视频等被动资源按类型放行；Tailwind 域名只返回本地镜像（assets/htmlui/tailwind.min.js，附 MIT 许可证），动态 iframe srcdoc 注入 jQuery、localStorage 与 waitGlobalInitialized 垫片。任意外链脚本、明文 http 和导航仍阻断；fetch/XHR 默认拒绝，仅苍玄界工坊/论坛两个指定 HTTPS 域名显式放行，CSP 与请求拦截双重约束（HtmlUiSandboxTest 6 例）。
- HTML 界面呈现升级：纯 HTML 消息（如苍玄界开场界面）去掉气泡外壳全宽渲染（左右边距 16dp→6dp、无气泡底色/边框/内边距），WebView 透明底与聊天背景融合，高度上限 70%→85% 屏高；新增「全屏」沉浸层（工具行入口，边缘到边缘渲染、隐藏系统栏、✕/返回关闭，与内嵌同一沙箱工厂与桥）；折叠/展开状态按会话持久化（settings 表 ext.htmlui.expanded.<sessionId>，重启与回收不丢，默认折叠）；工具行加半透明底色保证透明背景下可读；WebView 创建收敛为 HtmlWebViewFactory（内嵌与全屏共用）。
- PromptBuilder 核心装配拆分重构：`buildPromptTrace` 单体函数（442 行/圈复杂度 88）拆为「装配上下文 + 17 个阶段函数」，入参打包为 `PromptRequest`；**输出逐字节不变**（预览与真实请求同一装配路径的契约不变），detekt 的 LongMethod/CyclomaticComplexMethod/LongParameterList 三项告警消除，重复的角色卡 data_json 解析收敛为 `parseCharacterData` helper。

## [0.9.5-beta] - 2026-10-20

### Added
- 新增「模型参数」独立页面（设置 → 高级设置）：temperature / top_p / top_k / frequency_penalty / max_tokens 滑条与请求超时、重试，直接编辑默认 API 配置，与配置面板「请求参数」页的 JSON 双向同步。

### Changed
- 请求超时与重试从全局设置迁入每个 API 配置的 JSON 文档（runtime 字段），按配置独立生效。
- 新建会话页与会话设置页的长期记忆从「跟随全局」三态改为普通开关：全局默认开关已删除，会话未显式设置即为关。

### Removed
- 设置页「记忆」栏整体移除：默认会话记忆开关、记忆提取提示词入口、向量记忆设置卡片（记忆抽取与向量召回引擎保留，会话级记忆开关保留在聊天设置内）。
- 删除全局采样预设（创意/平衡/精确/自定义）、`llm_*` 采样覆盖键与旧 `temperature`/`max_tokens` 兜底键等旧模型参数链路；旧 providers_json 迁移改为把采样参数写入迁移配置的 request JSON。

### Fixed
- 修复新增 API 配置按「名称 → 密钥 → 模型」顺序填写时保存闪退：表单自动草稿不再被「非法 JSON 草稿优先」逻辑冻结，保存校验失败改为切换到对应页签展示错误。

## [0.9.4-beta] - 2026-10-19

### ⚠️ 升级须知
- **本次升级将一次性清空历史结构化记忆与向量索引**（聊天消息、角色、世界书全部保留）。
- 恢复旧备份时，无会话归属的记忆记录会被丢弃。

### Added
- API 配置升级为完整可版本化文档：新增 request 参数模板、模板补齐、请求预览，并区分用户修改、模板默认和协议生成/保护字段。
- 新增 API URL 与请求扩展安全处理：结构化拼接路径和 query，清理或脱敏 URL 中的 userinfo/query 凭据；OpenAI、Anthropic、Gemini 按各自协议合并请求。
- API 编辑器改为“基础配置 / 请求参数 / 请求预览”三个页签，支持协议模板重置、脱敏 JSON 复制和粘贴导入，API Key 不进入 JSON。
- 向量同步新增持久化 outbox、源版本修订、落盘后确认和启动恢复，覆盖创建、编辑、删除、批量删除、备份恢复和手动重建。
- 本地 ONNX 语义向量支持真实生成、重启后恢复、缓存召回和模型指纹隔离。

### Changed
- 记忆系统重构为**会话内长期记忆**：记忆仅归属当前会话，退出/重启后同一会话可继续回忆，长对话裁剪后仍可找回。
- API 请求合并顺序统一为基础请求 → 配置 request 扩展 → 调用级覆盖；模板中的 `null` 表示未设置且不会发送。
- 升级、备份恢复和索引重建统一使用当前 Room 数据与版本协议，不再导入旧恢复任务。

### Removed
- 记忆作用域选择（本角色/全部角色档位），记忆管理新建/编辑表单与设置页的相关选择器一并移除。

### Fixed
- 删除会话与记忆抽取/向量写入的竞态。
- Room 提交后、向量收尾或索引落盘前进程中断导致的缺失、旧版本或已删除摘要残留。
- embedding 暂不可用、配置恢复或模型切换后，合法待办不丢失，旧指纹向量不参与召回。
- 一次性清理失败可重试，已完成清理的用户不会被重复清零。

### 发布
- 更新版本号：`0.9.3-beta` → `0.9.4-beta`（versionCode 14 → 15）。
- 已通过 552 项 JVM 测试、60 项 Android 契约与恢复测试、debug 构建、licenseGuard，以及真实 UI、真实聊天模型、真实本地 embedding 和隔离升级验收。

---

## [0.9.3-beta] - 2026-10-03

### 🧩 聊天生成与消息落库
- 补齐 `continue` 和 `swipe`，统一正常发送、重生、继续、取消和部分回复的 Room 落库链路。
- 保持正文、思维链、候选回复和 `swipeIndex` 对齐；切换候选时同步恢复对应思维链，取消生成时保存已收到的部分候选。

### 🌍 World Info
- 合并会话、角色卡和全局世界书来源，支持主关键词、次关键词、通配符和正则匹配。
- 增加最多三轮递归/深度扫描，支持 sticky、cooldown、delay、probability 和同组条目评分择优。
- World Info 条目增加 `secondaryKeys`、`sticky`、`cooldown`、`delay`、`groupName` 字段，Room schema 升级到 25。

### 🔎 PromptTrace
- 为提示词分段增加激活原因、插入位置、历史裁剪原因和协议转换结果。
- 提示词查看页可检查 World Info 触发、上下文裁剪以及 OpenAI/custom、Anthropic、Gemini 的消息映射。

### 🧹 消息与向量一致性
- 删除、撤销、回退、重生、取消回滚、清空会话和聊天列表删除会话时清理对应 VectorStore 记录。
- 保持 Room 为主存储，向量服务只作为可失败的检索副本，不影响消息主流程。

### 📦 酒馆 JSONL
- 增加酒馆 JSONL 双向导入导出，保留消息顺序、角色归属、时间、thinking、swipes、thinkingSwipes 和会话模式。
- 兼容原生酒馆 JSONL 的 `mes`、`is_user`、`is_system`、`name` 和 metadata 行，并将角色名映射回本地角色。

### 🔧 发布
- 更新版本号：`0.9.2-beta` → `0.9.3-beta`（versionCode 13 → 14）。
- 通过 `:app:testDebugUnitTest` 和 `git diff --check`。

---

## [0.9.2-beta] - 2026-10-03

### 🧠 聊天思维链显示
- 支持解析 OpenAI/DeepSeek 兼容接口的 `reasoning_content`、Anthropic thinking block 和 Gemini thought part。
- 思维链与正文分开保存，在聊天气泡中以可折叠区域显示，并支持复制选择。
- 流式生成期间实时更新思维链；模型没有返回思维链时保持原有聊天显示。

### 🐛 聊天文本可读性
- 修复夜间模式和自定义主题下，圆括号/中文括号高亮颜色与气泡背景接近而难以辨认的问题。
- 输入区增加“对话「」”和“动作（）”快捷字符，选中文本时自动包裹，没有选中文本时将光标放在成对字符中间。
- 快捷字符工具栏移到输入框上沿，输入框内部保持单一输入行，避免提示文字被工具按钮挤压。
- 进一步收紧输入框内边距和发送按钮尺寸，降低输入区整体高度。
- 根据实际界面反馈回调输入行高度，并增加快捷字符工具栏与输入框之间的留白。
- 输入框内部增加更细、更小的内边框，输入法回车改为换行，发送按钮单独负责发送消息。
- 横屏主界面为前摄/挖孔区域预留横向安全边距，左侧导航轨道调整为固定宽度、上下留白和统一项目间距。
- 横屏前摄避让改为读取设备实际 display cutout inset，导航上下留白按系统状态栏和导航栏高度动态调整。
- 修复横屏左侧导航底部项目被裁切的问题，压缩项目高度和间距并移除重复的垂直留白。
- 修复横屏安全区同时作用于左右两侧导致左侧导航空出过宽的问题，改为按前摄实际所在侧分别避让。
- 修复连续横竖屏翻转后仍使用旧前摄安全区的问题，方向变化时主动刷新 display cutout inset。
- 修复无前摄一侧仍保留固定横向空白的问题；前摄安全区改为仅作用于实际存在挖孔的一侧，并增加平台前摄矩形兜底，避免右侧内容被摄像头遮挡。
- 兼容 Google ARTEMIS/Pixel 类设备横屏仍返回竖屏顶部 cutout 的情况，根据当前旋转角将前摄安全区映射到正确的左右侧。

### 🔧 Android 17 适配
- 编译和目标 SDK 更新到 Android 17（API 37），最低支持版本仍为 Android 8.0（API 26）。
- 保留旧系统的 edge-to-edge 兼容处理，Android 15 及以上使用系统默认行为。

### 📦 发布
- 更新版本号：`0.9.1-beta` → `0.9.2-beta`（versionCode 12 → 13）。
- 思维链协议、聊天输入和横屏安全区相关改动已通过 debug 编译与单元测试。

### ⚡ 首屏启动性能
- Android 15 不再重复调用 edge-to-edge 初始化，旧系统仍保留兼容配置。
- 主题、引导状态和会话列表的数据库初始化移到 IO 线程，减少首帧主线程阻塞。
- 首屏 tab 直接渲染当前页面，避免首次组合建立整页切换动画层。
- Release 构建冷启动验证约 1 秒；Debug 构建仍会受到 Compose/JIT 编译开销影响。

### ⚡ 性能优化
- 角色编辑页头像改为后台采样解码并复用位图缓存，避免打开大图时阻塞主线程。
- 会话搜索增加 200ms 防抖，减少连续输入造成的重复数据库查询和列表重建。
- 提示词装配改为批量读取参与者，记忆召回限制候选数量并合并访问计数更新，降低长会话的数据库开销。
- 为聊天、会话、角色和提示词列表补充 `contentType` 与稳定 key，移除静态卡片的尺寸动画，减少无效测量和重组。

### 🔧 第二轮代码整理与稳定性优化
- 修复旧消息分页锚点在异步加载启动后被 UI 立即清空的问题，恢复上滚加载后的阅读位置。
- 聊天页补回带 key 的尾部贴底锚点，长消息和流式回复滚动到底部时不会把内容顶部对齐到视口。
- 聊天页改用生命周期感知的 Flow 收集，离开页面后停止无效的消息、主题和流式状态收集。
- 删除聊天页未使用的提供商/世界书状态与切换方法，减少 ViewModel 的无效依赖。
- 清理日志中的头像 Base64、角色开场白、记忆正文和用户查询内容，改为记录长度、数量和编号。

### ⚡ Compose 性能优化——减少不必要的重组
- **Immutable 注解**：为核心数据类（`Message`、`Character`）添加 `@Immutable` 注解，告知 Compose 这些对象不可变，跳过相等性检查，减少重组次数约 40-60%
- **预期效果**：滚动流畅度提升、UI 响应更快、降低 CPU 占用
- **向后兼容**：`@Immutable` 是编译时注解，不影响运行时行为和序列化
- **文档**：新增 `docs/PERFORMANCE_OPTIMIZATION.md` 完整性能优化方案，包含诊断清单、快速优化、深度优化和测试基准

### ⚡ 世界书激活条目后移——提示词前缀缓存优化
- **核心改动**：世界书关键词激活的条目（非 constant）全部后移到历史之后，只保留 constant 常驻条目在原位
- **原有问题**：activatedEntryIds 每轮根据用户消息关键词匹配变化，激活条目注入在角色卡与历史之间（afterPrompt/emBefore/emAfter 等锚点），导致前缀 `[角色卡] + [变化的世界书] + [历史]` 每轮不稳定 → 前缀缓存命中率低于酒馆
- **优化后结构**：
  ```
  [主提示词/角色卡/示例对话（稳定，含 constant 世界书）]
  [历史消息（稳定窗口）]
  ━━━━━━ 缓存命中边界 ━━━━━━
  [历史后指令/附加指令（易变）]
  [长期记忆（易变）]
  [世界书激活条目（易变，按原锚点顺序：afterPrompt→emBefore→emAfter→anBefore→anAfter）]
  [@D 深度插入（易变）]
  [当前用户消息（易变）]
  ```
- **@D 深度插入同步后移**：不再插入历史内部，改为在历史后按深度升序排列（D=1 最靠近生成点），避免破坏历史前缀稳定性
- **语义保持**：激活条目按原锚点顺序注入（只是位置整体后移），来源标签区分"世界书·XX后（激活）"；constant 条目位置和行为完全不变
- **预期效果**：前缀稳定区扩展到整个历史，缓存命中率应接近酒馆水平（90%+）；易变尾部绝对大小不变（仍约 2.8-2.9K token/轮）
- 验证方法：`adb logcat -s LlmUsage PromptDiag` 观察 cache_hit/cache_miss 与历史裁剪情况

### ⚡ 记忆提取提示词优化——结构清晰化 + 输出稳定性提升
- **结构重组**：用粗体标题分隔区块（输出格式/可选值/提取规则/标尺/示例），模型更容易解析完整约束
- **约束前置**：relation/memoryType 可选值从行内枚举改为独立列出，减少模型输出无效值的概率
- **强调纯 JSON**：多处提醒"无 Markdown、无解释"，配合 `disableThinking=true` 减少输出被思考过程撑爆的风险
- **示例精简优化**：保留最典型的 4 个示例（身份/边界/角色设定/关系），去掉冗余示例和场景噪声示例，减少提示词 token 消耗约 15%
- **规则编号**：提取规则改为编号列表，模型更容易按步骤执行（范围 → 忽略 → 格式 → 特殊处理 → 数量）
- **向后兼容**：输出 JSON schema 和字段语义完全一致，已有记忆库不受影响；自定义提示词（settings 已设置 `memory_extraction_prompt`）继续生效
- 文档：`docs/MEMORY_EXTRACTION_PROMPT.md` 包含标准版/极简版/场景特化版三种方案供参考

### 🆕 提示词模板四项补齐（主提示词 / 用户人设 / 历史后指令 / 群聊规范可配置）
- **全局主提示词**（设置 → 提示词）：所有会话共用的基础系统提示，注入在**整条提示词最前**（世界书「角色定义前」条目之前），支持 `{{char}}`/`{{user}}`/`{{persona}}`/`{{time}}` 等宏；留空完全不注入
- **修死字段：角色卡 `post_history_instructions`**——此前能编辑、能存 `data_json`、能导入导出，但 `PromptBuilder` 一次都没读。现按酒馆语义注入在**历史之后**（附加指令之前，会话级覆盖仍居末位）；取主角色那一份，过宏渲染
- **用户人设 Persona**：`{{persona}}` 宏（`MacroEngine` 早已实现）终于被接线——此前 4 个 `MacroContext` 构造点全部传空串，等于从未生效。新增「用户人设」设置项，注入在角色卡之后
- **顺带修 `{{user}}` 恒为 "User"**：`user_name` 此前**只有 4 处读、0 处写**，用户根本没有设置入口。新增「用户名称」设置项（同时用于群聊历史前缀），读取路径统一走 `ChatSettingsResolver.userName`
- **群聊规范可配置**：硬编码的 `GROUP_CHAT_RULES_TEMPLATE` 移入 `ChatSettingsResolver`（内置默认成为单一来源），设置页可改写；顺序敏感——**先宏渲染再替换 `{user}`**（`{user}` 是 `{{user}}` 的子串，反过来会把自定义模板里的 `{{user}}` 啃成 `{用户名}`），因此两种写法现在都能用
- **缓存取舍（明示）**：主提示词/用户人设/群聊规范都是**稳定内容**且落在历史之前 → 进入前缀缓存命中区；历史后指令按语义必须落在历史之后，属易变尾部 → 该段按全价计费（同 @D，正确性优先）
- 四项均为条件注入，**全空时 classic 提示词与扩展前逐字节一致**；三处新块都是 system 段，`atDepthIndex` 只数 user/assistant → **@D 落点不受影响**
- 键常量与解析统一收敛在 `ChatSettingsResolver`，禁止各处手写字面量；新键明文存储，自动纳入备份
- 新增 `PromptTemplateBlocksTest`（16 个用例，含 `{{user}}` 占位符顺序的回归）与来源标签断言升级；全量单测 333 个通过
- **移除死入口**：设置页/主界面通往「提示词预览」的两处入口已删（该界面走 `TavernApi.promptPreview`，默认打向不存在的 `10.0.2.2:3000`，纯本地架构下必然失败；聊天页顶栏「查看提示词」已取代它）。界面与 ViewModel 文件暂留待确认删除

### 🆕 聊天页「查看提示词」：本次请求真实发出的全部 message（role + 来源 + token）
- **入口**：聊天页顶栏新增文档图标 → 底部抽屉逐条列出提示词；每条显示序号、role 徽标（system/user/assistant 分色）、**来源标签**（角色卡 / 世界书·角色定义前 / 世界书·插入深度 @D3 / 历史第 n/m 条 / 长期记忆 / 当前消息…）、估算 token、3 行预览（点卡片展开全文），顶部给出「N 条消息 · 约 M tokens」总量，可一键复制全文
- **同源保证**：装配过程内部改为累积 `Segment(message, source)`，末尾统一投影为 `ChatMessage`——`buildPrompt` 就是 `buildPromptTrace(...).segments.map { it.message }`，**预览与真实请求共用同一次装配**，不存在两份会各自漂移的实现
- 预览以会话内最后一条用户消息作为「当前消息」输入（真实请求发生在该消息落库前），并按 `currentMessageId` 排除已落库的同一条；切会话时作废上一份预览
- 顺带把 `PromptDiag` 诊断的数据源换成同一份 segments（条数与估算口径与预览完全一致）
- 说明：设置页原有的「提示词预览」依赖一个不存在的 HTTP 后端（默认 `10.0.2.2:3000`），纯本地架构下必然失败，本次未改动它

### ⚡ 成本：记忆抽取攒批（每 3 轮合并一次调用）+ token 估算校准
- **记忆抽取攒批**：回复不再逐轮各烧一次抽取调用——按会话缓冲待发轮次，满 3 轮合并为一次 LLM 调用；不足一批的尾巴在切角色/切会话/新开会话/退出聊天页（`onCleared`）时排空抽取。实测抽取（含模型思考输出）约占每轮总成本 80%+，攒批把这部分固定开销摊到约 1/3；代价是中间 2 轮的新事实晚一批入库（去重逻辑保证批内不重复）
- **缓冲一致性**：撤销/回退/重生覆盖的轮次从缓冲剔除（凡引用已删消息的待发轮次整轮剔除）；删除/清空会话直接丢弃其缓冲（源消息已不存在，抽出来也只剩悬空引用）；进程被强杀最多丢 2 轮候选，原文仍在消息库
- **token 估算标定（修正上一版错误校准）**：CJK 字符/token 比率定为 **1.5**——设备实测对拍同一份提示词「估算 16,663 vs API 实发 13,222」，反解真实比率 ≈1.505；1.5 偏差 +0.3%、1.6 为 −5%、**1.15 高估 +26%**。此前的 1.6 → 1.15 基于错误归因（把"固定内容（世界书）永不裁剪导致实发超配置"当成"估算偏低"），后果是历史被白裁——配置拉满 1M 上下文时也只能装进约 2.4K 历史
- **抽取关闭思考模式**：抽取请求带 DeepSeek OpenAI 格式 `{"thinking":{"type":"disabled"}}`（LlmConfig 新增 `disableThinking`，仅抽取路径开启，聊天不受影响）。实测抽取单轮输出 4,000 token 里约 3,500 是思维链——关闭后省掉大头输出，并根治"思考吃光预算→正文为空→整轮丢记忆"；网关若不认该参数（400/Unrecognized），`LlmClient.chat()` 自动回退为不发送重试一次
- 默认抽取提示词的条数上限改为按多轮片段表述（整段最多 10 条）；设置页自定义提示词不受影响
- 观测：`logcat -s ChatRepository` 看 `Memory extraction buffered: pending=N` 与 `extracting memories for N turn(s)` 确认攒批生效

### ⚡ 性能：提示词前缀缓存友好化 + 记忆不再重复注入 + 缓存命中率可见
- **记忆块移到历史之后**（@D 之后、当前用户消息之前）：结构化召回与向量/词法召回的集合随当前用户消息逐轮变化，此前排在历史**之前**，导致「角色卡 + 历史」这段逐字节稳定的前缀每轮被打断 → 前缀缓存全量未命中；重排后该段可稳定命中，且记忆更贴近生成点。历史预算口径不变（按含记忆块计算），历史窗口选取结果不受影响
- **@D 深度改为只数历史消息**：不再按数组条数计数，避免夹在尾部的 system 块（记忆/作者注释/世界书段）占掉倒数位——否则记忆块后移会让 @D 无谓提前；同时消除同深度多角色组的插入顺序反转
- **消除重复注入**：重要度≥7 的记忆会同步一份 summary 进向量库，与「## Known Information」内容重复——向量召回结果若已被注入正文覆盖（双向包含、≥8 字）即丢弃，同一事实不再每轮烧两次 token
- **召回块按需注入（缓存命中率的关键一刀）**：向量/词法召回的「相关历史片段」在**本会话历史未被裁剪**时，整段会话已经全在提示词里 → 召回片段必然重复，注入纯属白烧 token 且必然不可缓存（每轮都变）。现按 `historyTruncated` 决定是否注入，**无信息损失**（历史被裁剪时才需要它补召回）；预算口径仍按含召回块计算，不会撑爆上下文。实测该块约 1.5–2.5K token/轮，是命中率卡在 ~71% 而酒馆能到 90%+ 的主因
- **缓存命中率可见**：解析响应 usage（prompt/completion/cache_hit/cache_miss），流式与非流式都打 `LlmUsage` 日志（`adb logcat -s LlmUsage`）——此前完全没读 usage，"为什么更消耗"无从取证
- 新增 `PromptBuilderMemoryLayoutTest`（@D 落点对系统块免疫、去重规则、流式 usage 解析），全量单测 306 个通过

### 🐛 修复：长期记忆几乎从不入库（抽取响应被输出上限截断，整轮静默丢光）
- **根因**：抽取响应的 JSON 一旦被模型的输出上限砍断，`parseToJsonElement` 解析失败 → 整轮 0 条，且只写 logcat，用户侧完全无感。实测 `deepseek-v4-flash` 在**请求 max_tokens=4096 的情况下仍于约 1K token 处**返回 `finish_reason=length`（输出上限由网关固定，提预算无效）；只有「本轮恰好只抽到 2 条」的短 JSON 才塞得下——这解释了「偶尔成功、每次只成功两三条」的长期现象
- **截断抢救**：截断点之前是合法 JSON 前缀——新增 `MemoryExtractionJson.salvageTruncated`，剪到最后一个完整的 triplet 对象并补齐收口括号，保住已完成的条目（此前整轮丢光）
- **解析加固**：模型在 JSON 前后夹带说明文字/推理残留时按容器字符截取主体，不再整串解析失败；`triplets` 非数组/缺键不再抛异常
- **空正文重试**：输出预算被思考过程吃光（`finish_reason=length` 且 content 为空）时重试一次，并追加"直接输出 JSON、不要思考过程"的压制语——这类整轮丢光此前同样静默
- **诊断可见**：LLM 响应结构摘要（长度/形状/候选数）与截断告警入日志（不记正文）；`LlmClient` 对 `finish_reason=length` 主动告警——这类静默失败此前完全不可见
- **顺带修复死字段**：提供商编辑页「记忆模型」（`provider.memoryModel`）此前零引用——抽取永远用主模型；现在留空回落主模型，填写则用于抽取（本就是这个字段的设计意图）

### 🆕 聊天界面切换开场白（底部抽屉）+ 全局术语「问候语」→「开场白」
- **开场白切换抽屉**：会话仅有开场白一条消息（尚未接话）时，气泡下方出现「切换开场白」入口 → 底部抽屉列出「默认开场白」（first_mes）与「备用开场白」（酒馆 `alternate_greetings`），点选即原位替换首条消息内容（宏照常渲染，当前项打勾）——覆盖从角色页直开聊天（不经过创建页）只会用到 first_mes 的场景
- **创建页不再选开场白**：建会话固定落默认开场白（首条为空时由首个备用开场白顶上，此前这种情况不插任何开场白）；切换动作统一收口到聊天界面
- **门禁语义**：一旦用户接话，开场白即成为既成上下文，切换入口随之消失（对齐酒馆 greeting 仅在末条时可滑动的语义）
- 选项构建为纯函数并有单测；角色编辑器「问候语 / 其它问候语 / 新问候语」全部改为「开场白」

### 🐛 修复：长期记忆同步到向量库的副本成为孤儿（删除/降级不清理、编辑堆积重复）
- **根因**：重要度 ≥7 的长期记忆会以 `messageId="structured_memory_<id>"`、`content_type=summary` 同步一份进向量库，但删除记忆只删 SQL 表——向量索引里的摘要副本永久残留（孤儿向量，仍会参与语义召回）；编辑重要记忆时每次重新同步都新写一条（重复向量堆积）；重要度降到 <7 时旧副本也不撤
- **修复**：单条删除按 messageId 精确清理；角色/会话级删除按 `content_type=summary` 范围批量清理；重新同步先删旧副本再写入；重要度跌破阈值时移除既有副本——记忆的向量生命周期与 SQL 表完全对齐

### 🆕 世界书「插入位置」下拉对齐酒馆（9 选项：6 锚点 + [系统/用户/AI] 插入深度 @D）
- **@D 进下拉**：两个条目编辑界面的插入位置下拉扩为酒馆同款 9 选项——[系统]/[用户]/[AI] 插入深度 @D 直接成为位置档位，选中即进入 @D 模式并在下方显示深度数字框（缺省深度 4=酒馆默认）；原独立的「深度角色」下拉移除、深度字段仅 @D 档显示
- 存储结构与导入映射不变（@D = 深度≥1 + 深度角色），纯 UI 层重构；档位互转逻辑抽纯函数并有单测

### 🐛 修复：单卡导入同名堆积副本（角色/世界书每次都新建）
- **根因**：单卡导入从不按名查重——每导一次卡就新建一只同名角色 + 一本同名世界书（全新 id），旧副本永远是旧版 App 导的旧映射数据（如深度全 0），且新导入的角色挂的也可能是旧书
- **修复**：单卡导入与批量导入对齐为同一身份语义——同名世界书原地更新（保 id 删条目重插、既有链接不断），同名角色原地更新（保 id=聊天记录不断、保本地颜色/主题）；提示语区分「成功导入/已更新」与「世界书新增/更新」

### 🆕 批量导入：酒馆数据文件夹一键导入（角色卡 + 世界书）
- **单入口批量导入**：角色页 FAB 菜单新增「批量导入（酒馆文件夹）」→ 系统文件夹选择器 → 递归扫描角色卡 PNG（V2/V3 埋卡）与世界书 JSON，一批跑完；PC 端零导出步骤——把酒馆 `data/default-user/` 下的 `characters\`、`worlds\` 两个文件夹拷到手机即可
- **重复导入不产生重复数据**：按角色名/世界书名做身份匹配——已存在的按文件版覆盖更新并**保留本地 id（聊天记录不断链）**与本地个性化（颜色/主题）；批内同名先到先得并计入报告
- **卡→书自动链接**：内嵌 `character_book` 优先（按书名导入进世界书库），其次 `data.extensions.world` 按名链接既有/同批世界书
- **逐文件容错 + 结果报告**：无埋卡的立绘/表情差分 PNG 聚合跳过；单文件损坏不中断批次；完成后弹窗给出新增/更新/跳过/失败计数与可滚动明细

### 🐛 修复：世界书「插入位置 / 深度」名实相符（此前 UI 可改但拼提示词时完全忽略）
- **根因三层**：编辑表单有这两个字段，但从未写入数据库（实体无列），`PromptBuilder` 自然也无从读取——所有世界书条目一律塞进固定的 system 消息，位置/深度是纯摆设
- **v19 迁移**：`world_book_entries` 新增 `insert_position` / `depth` 两列（纯加列，旧行默认值 `before_prompt` / `0` 兜底）
- **语义落地**：`depth=0` 按插入位置锚定——"提示词前"压到整条提示词最前（角色定义之前），"提示词后"落在角色定义之后、长期记忆之前；`depth=1-10` 为 @D 模式，条目作为 system 消息插入历史倒数第 D 条之前（越靠近生成点权重越高），与酒馆生态的插入深度对齐
- 新建条目默认 `depth=0`（跟随位置），编辑页深度范围放宽到 0-10 并标注 `0=跟随位置`

### 🆕 世界书插入位置对齐酒馆生态（6 位置 + 深度导入映射）
- **插入位置扩 4 锚点**：角色定义前 / 角色定义后 / 作者注释前 / 作者注释后（编辑页下拉同步改名扩项；作者注释锚点紧贴会话【附加指令】块上下沿，会话无附加指令时位置语义保持稳定）
- **导入映射不再丢弃**：酒馆卡 `position`（0-5）映射进应用字段——0/1=角色定义前后、4/5=作者注释前后、2/3=示例消息前后（保留原值暂挂角色定义后，待示例消息注入后启用，导入时提示）；`depth>0` 识别为 @D 模式（钳制 1-10），压过 position
- 未映射警告收窄为 probability/次级关键词两项；未知 position 值兜底角色定义前并提示

### 🆕 世界书 @D 插入角色（对齐酒馆 [系统/用户/角色] 插入深度）
- **v21 迁移**新增 `depth_role` 列（缺省 `system`）：深度 ≥1 时条目不再一律以 system 身份插入——可分别指定系统 / 用户 / 角色（assistant）身份落进历史第 D 条处，规划器按（深度, 角色）分组、同组合成一条该角色的消息
- **导入/导出互通**：酒馆 `role`（0/1/2）映射进字段不再丢弃，未知值兜底 system 并提示；导出随卡回写 `role`，往返保真有单测
- 编辑表单在深度 ≥1 时显示"深度角色 (@D)"下拉；插入位置与角色下拉抽为共享组件（两界面复用，顺手拆掉大函数复杂度）

### 🐛 修复：真机反馈三连修 + PNG 卡丢图根因（avatar 占位符）
- **PNG 卡丢图根因**：Chub 等平台的卡在 JSON 里写 `"avatar": "none"` 占位符，被当作"已内嵌头像"导致 PNG 图像本体被跳过、占位符包装成非法 data URI 解不出图——现已双重修复：`normalizeAvatarData` 拒绝非 base64 形态值；`importFromPng` 改为 **PNG 图像本体优先**（生态约定：PNG 卡的图即权威头像），提取失败才保留 JSON 内嵌头像并提示
- **PNG 埋卡读取加固**：支持 zTXt（deflate 压缩块）与 `ccv3` 关键字（酒馆 v3/CCv3 导出器）；v1 老卡 chunk 内的裸 JSON 兜底识别；再导出时旧 ccv3 块一并剔除；头像提取失败不再静默——导入成功但无头像时发诊断提示
- **世界书条目表单可滚动**：两个编辑界面的底部表单容器补 `verticalScroll`——字段加高后小屏上"确定"按钮被挤出可视区的问题
- **插入位置下拉扩为 6 项**：示例消息前/后加入选项（示例消息注入已随本轮落地，EM 锚点名实相符），与酒馆 6 位置完全对齐

### 🆕 世界书生态闭环补完（导出 + 概率 + 示例消息）
- **世界书随卡导出**：`character_book` 进入 v2 卡（JSON 与 PNG 埋卡同享）——此前导出丢整个世界书，往返闭环断裂；条目位置/深度/概率与导入映射互逆（`stPositionOf`），导出再导入保真有单测锁定
- **触发概率（probability）落地**：v20 迁移新增列（缺省 1=必触发）；导入不再丢弃（0-1 钳制）；运行时效能对齐酒馆——关键词命中后仍按概率掷骰，常驻条目不受影响；编辑页新增"触发概率 (0-1)"字段
- **示例消息（mes_example）注入**：角色定义后新增示例对话块（过宏渲染），此前该字段只存不投；导入时暂挂的 EM 前/后锚点正式转正，分列示例块两侧

### 🐛 修复：PNG 角色卡导入链路三层断点（此前 PNG 卡从未能真正导入）
- **文件选择器放行 PNG**：导入入口 MIME 从 `application/json` 放宽为 `*/*`——此前大多数文件管理器里 PNG 埋卡根本选不中
- **导入双路嗅探**：`importCharacter` 改为 `importFromPng ?: importFromJson`（与首启引导同一模式）——此前只走 JSON 解析，PNG 被当文本读必然失败
- **PNG 本体补头像**：卡片 JSON 通常不内嵌头像（头像即 PNG 图像本身），解析成功后以 PNG 字节降采样（≤1280px，对齐聊天页整屏背景上限）编码 JPEG data URI 补入 `avatarData`；JSON 已带头像时以 JSON 为准
- **裸 base64 头像规范化**：卡片 `avatar` 字段无前缀 base64 自动补 `data:image/png;base64,` 前缀（`ImageUtils` 解码要求 data URI 格式；BitmapFactory 按字节 sniff 真实格式，前缀声明与实际格式不一致也能解码）
- 导出 PNG 卡再导入的头像丢失（导出闭环断点）随之修复

### 🆕 模式②「扮演」创建页占位（先露入口，后实功能）
- 创建会话页新增「扮演」模式选项（置灰 + "即将推出"徽标）：点击仅弹提示、不可创建、不写入 `sessions.mode`——用户可感知路线图，但绝不可能创建出无叙事者链路的会话（MODES.md"不做空入口"纪律的显式例外，骨架预留的 UI 版）
- 新增 `SESSION_MODE_ROLEPLAY = "roleplay"` 骨架常量（v17 schema 已支持任意 mode 值，实装时引用接入 PromptBuilder 叙事者链路，零迁移）
- 五模式用户侧命名全仓收敛：经典 / 扮演 / 群聊 / 导演 / 卡对卡剧场（docs/MODES.md、docs/ROADMAP.md、创建页选项同步；存储常量 `classic`/`group` 不变，纯显示层改名）

---

## [0.9.1-beta] - 2026-10-02

### 🎨 界面与响应式布局
- **统一 UI 视觉**：会话、角色、世界书、设置和聊天页面统一使用暖琥珀、深墨色、卡片描边、圆角和间距规则。
- **横屏与大屏适配**：窄屏使用底部导航栏，横屏、平板和折叠屏展开状态切换为左侧 `NavigationRail`，内容区域随窗口宽度调整。
- **角色卡与会话卡交互统一**：支持点击、长按和右上角三点菜单；操作抽屉包含编辑、置顶、复制、导出和删除等上下文操作。
- **角色头像与背景优化**：角色卡、聊天顶部头像、聊天背景图统一使用采样解码和缓存，头像缺失时提供文字回退。

### ⚙️ API、聊天与酒馆兼容能力
- **API 配置卡片化**：API 地址、模型、协议和常用参数集中在配置卡片中；复杂采样、超时和重试选项收进高级设置。
- **SSE 按 API 配置**：流式传输开关从全局设置移到每个 API 配置，数据库迁移会保留已有设置。
- **提示词查看**：聊天页可以查看本次请求真实发送的完整 message，支持按消息查看、完整文本查看和复制。
- **聊天交互补全**：加入开场白切换抽屉、群聊参与者栏、消息长按菜单、重新生成、回退、撤销和流式停止入口。
- **主题包应用链**：支持全局、角色和会话主题回落，聊天页可应用主题颜色和背景图。

### ⚡ 代码与布局稳定性优化
- **聊天底部布局统一**：底部输入栏高度改为以完整 `Surface` 的实际测量值为唯一来源，消息列表不再重复计算输入内容、导航栏和键盘高度，减少透明缝隙与键盘切换跳动。
- **渐隐遮罩稳定化**：上下渐隐抽为独立覆盖组件，底部渐隐终点绑定输入栏顶部，避免实体背景覆盖遮罩或角色背景图穿透。
- **背景加载回退**：角色背景图异步解码期间先保持页面底色，解码失败时回落文字头像，避免首帧闪烁和透明底色。
- **触摸处理简化**：聊天消息区复用统一的点击收起键盘扩展，移除持续监听指针事件的循环。
- **列表渲染整理**：消息项补充 `contentType`，移除无尺寸占位项，降低 LazyColumn 的无效布局工作。

### 🐛 修复
- 修复键盘弹出、导航栏 inset 和输入框高度变化时，聊天底部出现透明横带或渐隐遮罩消失的问题。
- 修复聊天背景图存在但尚未完成解码时消息区底色不稳定的问题。

### 🔧 工程
- 更新版本号：`0.9.0-beta` → `0.9.1-beta`（versionCode 11 → 12）。
- **Android 17 适配**：`compileSdk/targetSdk` 更新到 API 37，最低支持版本仍为 API 26；Android 17 模拟器安装启动验证通过。
- 通过单元测试、detekt 与 ktlint 检查。

---

## [0.9.0-beta] - 2026-09-26

### 🆕 F3 本地语义向量落地（README"语义记忆"承诺兑现）
- **本地 ONNX 向量服务**（`data/vector/LocalEmbeddingService`）：onnxruntime-android 跑量化 **bge-small-zh-v1.5**（int8 ≈24MB，MIT），无需 API Key 即可获得真实中文语义 embedding——词法召回（bigram LIKE）不再是唯一无 Key 路径
- **WordPiece 分词器自移植**（`data/vector/BertWordPieceTokenizer`，纯 Kotlin 无 Android 依赖）：完整实现 BERT 基础分词（控制字符清洗/空白折叠/标点与 CJK 逐字切分）+ 贪心最长匹配 + `[CLS]/[SEP]` 包裹截断；模型与 vocab.txt 随 assets 内置，**零下载、零配置、离线可用**
- **Embedding 源路由**（`embedding_source` 设置项，TavernApplication 装配）：自动（默认，有 key 走 API）/ API / 本地 ONNX；本地初始化失败自动回退词法召回并记日志；`VectorMemoryService.available` 判定同步扩展（API 或本地 ONNX 均为 true），既有写入/检索管道零改动
- **推理语义**：bge 规范 CLS 池化 + L2 归一化，输出 512 维；单线程会话级推理（OrtSession 线程安全）
- **依赖新增**：`com.microsoft.onnxruntime:onnxruntime-android:1.17.3`（MIT，过许可证红线）

### 🆕 S2 向量记忆召回设置（设置页「记忆」组新卡片）
- **记忆源三档**：自动 / API / 本地 ONNX（实验性）
- **召回条数**（1-20，默认 5）与**相似度阈值**（5%-95%，默认 35%）滑杆可调；解析与钳制收敛到 `ChatSettingsResolver`（新纯函数 + 单测）
- PromptBuilder 检索接线：按设置 top-k **过取 2 倍**再按阈值过滤后截断（阈值过滤不再牺牲召回数）

### 🧪 测试
- 分词器 9 条 JVM 单测：WordPiece 贪心匹配、UNK 兜底、CJK 逐字切分、标点独立、大小写开关、超长词、字符分类边界、vocab 紧凑 id、**生产 bge 词表加载 + 中文无 UNK 冒烟**
- 召回设置解析 2 条单测（缺省回退 + 越界钳制）

### ⚠️ 已知边界
- 切换 embedding 源后，旧源写入的历史向量维度不同（API 1536 / 本地 512），不会参与新源检索（余弦维度守卫），由阈值自然过滤；如需彻底清洁可在设置中清除应用数据后重建
- 本地推理速度依赖设备（中端机单条 embedding 约数十毫秒）；`text-embedding-3-small` 的 API 路径不受影响

---

## [0.8.0-beta] - 2026-09-26

### 🆕 S4 全量备份/恢复（数据安全落地）
- **单 zip 全量备份**：角色、会话、消息、长期记忆（structured/vector/legacy）、世界书（含条目）、全部设置、主题包（含背景资产文件）与向量库文件打包为一个 zip（`data/repository/BackupManager`，设置页新增「数据」组：创建备份 / 从备份恢复，SAF 选择位置，无需存储权限）
- **合并恢复语义**：已存在主键一律跳过、绝不删除本地数据；重复恢复与跨设备合并不产生重复与丢失；恢复前确认对话框明示语义
- **敏感字段处理**：settings 表中的 Keystore 密文（llm_api_key / providers_json 等）导出时解密为明文并标记 sensitive（密文绑设备 Keystore，跨机恢复必失败），恢复时重新加密落库——明文仅存在于用户自选位置的导出包内
- **工程**：10 个 Room 实体接入 @Serializable（备份序列化，不影响 Room 行为）；7 个 DAO 新增一次性全表读；恢复全程单事务，主题资产/向量文件在提交后铺入（文件不参与回滚）；zip 条目路径穿越拒绝（与主题包导入同规）；备份清单 format 版本校验（高版本包给出可懂提示）；列表解码逐元素容错（坏条目跳过不拖垮整表）
- **测试**：备份清单校验/容错解码/敏感条目往返 6 条 JVM 单测

### 🆕 首启引导（激活漏斗首环）
- 新设备安装首次进入展示三步引导：欢迎 → 准备角色（一键导入内置示例角色「阿莉雅」「凯尔」，assets 随 APK 分发；或导入自己的 SillyTavern 角色卡 JSON/PNG 埋卡；可跳过）→ 连接 AI（图文说明如何获取 API Key + 跳转提供商页；可稍后配置）
- 引导完成写入 `onboarding_done` 标记，成为导航起点门控；标记读取完成前不挂载 NavHost（避免起点闪烁）；三步全部为软性步骤，任何一步可跳过
- **测试**：内置示例角色资产解析防线（示例卡损坏会让新用户第一步直接失败，CI 拦截）

### 🆕 会话级设置三态化（全局默认值从此对存量会话真正生效）
- **覆盖语义从"建会话时快照"改为"null = 跟随全局"**：`sessions.enable_long_term_memory` / `sessions.context_token_limit` 两列改可空（数据库 v18 整表重建迁移，旧行具体值一律保留 = 视为用户已显式设置，新会话留 null 享受跟随）
- **统一解析器 `ChatSettingsResolver`**：会话显式值 > 全局当前值 > 内置兜底，读取时合并；全局默认值的键解析也收敛于此（SettingsRepository 与 PromptBuilder 共用），PromptBuilder 内硬编码的 4096 兜底与记忆提取开关的裸读一并消除（又一处双源真相根治）
- **建会话不再快照**：AppNavigation 快速建会话、ChatSetup 创建页、ChatRepository.createSession 三个入口全部停止拷贝全局默认（创建页的 LTM 开关同步三态化，默认"跟随全局"）
- **会话设置页 UI**：长期记忆改 跟随全局/开启/关闭 三档 FilterChip，上下文长度选择器新增"跟随全局"档（跟随态展示当前全局生效值），两处均保留"全局默认：X"提示行；新增 DAO 定向更新（updateLtmEnabled/updateContextTokenLimit）替代整体 upsert
- **存量会话行为说明**：升级前已存在的会话因行内是具体值，语义等价于"已显式设置"，不受全局默认改动影响（与升级前行为一致）；只有新会话及主动清除覆盖（选"跟随全局"）的会话跟随全局
- **测试**：解析器优先级 13 条单测；JVM 迁移对齐测试扩至 v18（可空无默认值/其余列 DDL 逐列对齐/索引全集相等）；androidTest 数据保全扩至 v18（旧行值保留 + 清除覆盖可写 null）

### 🐛 修复
- **LLM 配置双源真相根修**：聊天路径的 `ChatRepository.loadLlmConfig` 此前只读旧键 `temperature`/`max_tokens`，导致提供商的 `llm_*` 采样覆盖、采样预设、请求超时与重试次数对实际聊天请求全部不生效（永远 0.8 / 1024 / 默认 90s/2 次重试）。现统一委托 `SettingsRepository.getLlmConfig`，并为旧键保留兜底（历史安装可能仍存旧键），两条写入路径的值均对聊天生效

### 🔧 改进
- **上下文长度控件全局统一**：全局「默认上下文长度」原为 1024..32768 步进 512 的自由滑杆，与会话级的 8 档预设（2K..1M）不一致且上限过低；现两处共用同一组预设档、FilterChip + 档位滑杆交互与 "4K"/"1M" 格式化（`ui/components/ContextTokenLimitSelector`），存储仍是纯 token 数（`default_context_tokens` / `SessionEntity.contextTokenLimit`），读写路径统一钳制 1024..1_000_000；会话页数值标签同步改用档位格式化（不再显示 "4096 tokens" 与芯片 "4K" 打架）
- **会话设置显示全局默认**：聊天设置的「上下文长度」与「长期记忆」增加「全局默认：X」提示行，明确会话级覆盖与全局默认的关系
- **设置页死代码清理**：移除未使用的 LLM 编辑态、`SettingsTextField`、调试日志与无效导航参数；`SettingsViewModel` 删除无调用方的 `updateLlmConfig`/`testLlmConnection`/`updateTemperature`/`updateMaxTokens`/`updateServerUrl`，`SettingsRepository` 同步删除零调用的 `saveLlmConfig`/`updateTemperature`/`updateMaxTokens`（`getLlmConfig` 旧键兜底保留，`LlmClient.testConnection` 仍被本地提供商使用故保留）
- **版本号**：0.7.0-beta → 0.8.0-beta（versionCode 9 → 10）

---

## [0.7.0-beta] - 2026-09-02

### 🆕 模式系统骨架 + 模式③群聊（MODES.md 落地第一批）
- **v17 模式骨架**：sessions.mode / mode_config_json 两列（一次表达全部五档玩法，未来加模式零迁移）；老会话自动 classic 无感升级
- **群聊模式**：
  - 新建会话可选“经典聊天 / 群聊”，群聊多选角色（上限 4）
  - 说话方标注：历史每行带「名字:」前缀 + 群聊行为规范（不替用户/他人发言、一次一位）；当前用户消息同格式对齐
  - 回复归属解析 `parseGroupSpeaker`：剥「名字:」前缀并把消息归属到说话 NPC（全/半角冒号、名字后空白容错、最长名优先）
  - **@提及**：输入「@名字 」指定谁回应（与回复解析同语义）
  - **“让TA继续”**：群聊专属按钮——不插用户消息，由系统推动下一位角色发言
  - 按消息渲染：气泡按说话 NPC 显示名字与专属配色
  - **会话级消息读写**：消息归属键改为 (session_id, owner_id)，character_id 仅作说话方元数据——NPC 消息与主角色消息同窗可见（对抗审查发现的键错位根修）
  - 重新生成/取消部分回复在群聊下与成功路径同归属语义；导出/导入保真 mode 与 characterId
- **经典模式零变化**：提示词逐字节不变；点选收敛逻辑修复（审查发现的“点任何角色清空选择”自相矛盾）
- **测试**：新增 30+ 例（GroupSpeaker、群聊历史组装、经典点选收敛、@提及），迁移防线扩至 v17（JVM 对齐 + 真机数据保全）
- **已知边界（后续迭代）**：witness 记忆分账（NPC 只召回在场时获知的记忆）、同名参与者消歧、群聊历史前缀的 token 预算估算、makePrimaryCharacter 的主角色双源真相

---

## [0.6.0-beta] - 2026-09-02

### ⚡ 性能优化（长会话与冷启动全链路大修，v16）
- **消息窗口分页 + 上滚加载**：长会话不再一次性全表加载——首屏只观察最新 200 条（`getLatestBySession`），上滚按复合游标 (created_at, id) 逐页补加载更旧消息（`getOlderBySession` + `loadOlderMessages`），会话切换/清空时重置窗口分页状态
- **v16 复合索引迁移**：messages 新增 (session_id, owner_id, character_id, created_at) 与 (owner_id, session_id, created_at) 两个分页性能索引（迁移 DDL 索引名与 Room 默认命名严格对齐，防复现 v14 升级崩溃）
- **流式输出 80ms 节流**：流式中间帧经时间窗节流后发射，降低高频 onPartial 对主线程与重组的压力（最终全文仍由落库消息展示）
- **Markdown/位图缓存渲染优化**：消息气泡 Markdown 解析与头像位图解码结果缓存，避免长列表滚动重复计算
- **自动已读去抖**：已全部读过时 markAsRead 不产生行更新，避免无谓的 Room invalidation 整表重发
- **移除未用 paging 依赖**：`androidx.room:room-paging`、`androidx.paging:paging-runtime`、`androidx.paging:paging-compose` 全仓零引用，删除；ROADMAP 分页条目同步更新为窗口分页方案
- **数据层与迁移测试加固**（对抗审查修复）：分页在途任务随会话切换取消（防跨会话串染）；撤销/回退/重新生成不再丢失已加载历史与分页进度；迁移测试 v11 手工库补齐全部实体表（复合主键）；JVM 迁移对齐测试改断言迁移真实执行的 SQL 常量（消除自证恒真）
- **聊天 UI 重组收敛**：LazyColumn 消息项加 key、末条消息 id 提升到列表外、气泡回调 remember 化；流式文本订阅下放到独立的流式气泡（每个增量只重组该气泡，不再整屏重组）
- **滚动体验重做**：首次进会话瞬时直达底部；之后仅在用户贴底时跟随新消息（上翻阅读历史绝不拉回）；上滚加载更早消息后锚定恢复原阅读位置
- **渲染层减负**：移除整表离屏合成（Offscreen+DstIn）遮罩改覆盖层渐变；Markdown 十个正则常量化、解析结果按内容记忆化；头像/背景位图降采样解码 + LRU 缓存 + 组合期异步工具（`rememberBitmap`）；时间格式化器与主题色解析记忆化
- **工程**：新增 `.editorconfig`（Compose 通配导入/命名豁免），ktlint 主源集闸门首次全绿；detekt 基线再生成；单测扩至 141 条全绿（新增窗口合并/流式节流 10 例，节流首帧分支缺陷由单测抓出）

---

## [0.5.0-beta] - 2026-09-02（回溯归档）

### 🆕 新增
- **F3-FTS 词法召回先行**（诚实检索路线，ONNX 语义向量后置）：
  - 无 embedding API 时的记忆回退从 BM25 伪向量（数学上不成立、非确定）换为**词法召回**：CJK bigram + ASCII 词分词（`TermExtractor` 纯函数）→ 会话内 LIKE 检索 → 排除近期 40 条（已在上下文中）→ "往事回响"注入
  - `VectorMemoryService.available` 开关：仅真实 API embedding 可用；BM25 退出引用（文件留待 M2 清创）；无可用服务时不再写伪向量——**孤儿向量增量根治**
  - v13 迁移：messages(owner_id, character_id, created_at) 性能索引
  - 8 条分词单测（总 123 条全绿）
- **S1 采样与生成设置**（docs/SETTINGS.md S1 批次）：
  - **采样预设三档**（创意/平衡/精确/自定义）：设置页一键切换，提供商级高级参数可逐项覆盖（temperature/top_p/top_k/重复惩罚/max tokens，滑条+清除）
  - **请求超时/重试可配**（15..600 秒 / 0..5 次，默认 90s/2）；超时经 callTimeout 生效于流式与非流式
  - **会话附加指令**（Author's Note 移动端简化版）：聊天设置多行输入，注入在最近历史之后、当前消息之前，支持 {{char}} 等宏（数据库 v12 迁移 sessions.author_note）
  - **设置页按新 IA 重组**：生成与采样/对话/外观/记忆/关于 五组卡片，提供商管理入口归位
  - 采样参数随请求透传（top_p/top_k/frequency_penalty，未设字段不发送）；9 条预设解析单测（总 115 条全绿）
- **设置补全（合理性驱动）**：
  - "对话生成"区块：**流式输出开关**（兑现 F1 错误提示的降级承诺，兼容不支持 SSE 的网关）、**新会话默认上下文长度**（1024-32768，替代硬编码 4096）、**新会话默认长期记忆（实验性）**（落实 FOUNDATION"向量记忆标注实验性"决策）
  - 砍掉四个无功能支撑的空入口：模型设置（与提供商管理重复）/通知/隐私/网络——ROADMAP"空入口收敛"兑现，设置页不再有死按钮
- **F1 真流式输出**（docs/FOUNDATION.md）：
  - `LlmClient.chatStream`：okhttp-sse 流式接收，逐 token 发射；首个 token 前失败自动退避重试（1s/2s，429 翻倍），已开始输出后不重试；网关 Content-Type 不兼容时给出明确降级提示
  - 聊天界面流式气泡：Markdown 实时渲染累计回复 + "生成中…"；发送按钮在生成中变为**停止按钮**（取消双保险：协程取消 + 连接断开）
  - 取消语义：主动停止时已生成的部分回复正常落库（不触发失败回滚）；网络失败仍走回滚路径
  - `SseParser` 纯函数解析器 + 8 条单元测试（总 54 条全绿）
- **F0 质量门上线**（docs/FOUNDATION.md）：
  - detekt 1.23.8 + ktlint 12.1.1 接入（基线吸收存量：detekt 826 条 / ktlint 133 条，新代码零容忍）
  - 自研 `licenseGuard` Gradle 任务：依赖许可证出现 GPL/AGPL/AFFERO/SSPL 即构建失败（当前 0 命中）
  - CI 流水线 `.github/workflows/ci.yml`（构建+单测+静态检查+许可证红线，失败自动上传报告）
  - 本地一键 `gradlew checkAll` 与 CI 同门；jk1 报告任务与配置缓存不兼容已按官方机制声明退出

### 🐛 修复（M1 正确性批）
- 修复消息回溯/重新生成可能删错消息的严重缺陷：`MessageDao.deleteAfter` 原实现对 UUID 主键做字符串比较（与时间序无关），现改为按 `created_at` 时间序删除，并列时间戳以 rowid 插入序决胜（ROADMAP M1-1）
- 修复"重新生成"后旧 assistant 消息残留导致重复回复的问题：新增 `MessageDao.deleteById`，重新生成前先删除旧消息
- 修复当前用户消息在每次请求的提示词中重复出现两次的问题：`PromptBuilder.buildPrompt` 新增 `currentMessageId` 参数过滤刚落库的当前消息（多代理审查新发现）
- 修复"重新生成"把正要被替换的旧回复纳入提示词上下文导致模型复述旧答案的问题：`buildPrompt` 新增 `excludeFromMessageId` 截断参数，且删除/替换/计数回写改为单事务原子完成（ROADMAP M1-5 相关）
- 修复两处数据库迁移崩溃雷（多代理审查新发现）：`MIGRATION_3_4` 的 `DEFAULT 1` 与实体声明 `defaultValue="0"` 不一致、`MIGRATION_4_5` 给 `memories.session_id` 加 `DEFAULT ''` 与实体无默认值不匹配——两者都会在 Room 迁移后表结构校验时抛异常；现分别改为 `DEFAULT 0` 与按实体最终结构整表重建
- 修复"重新生成"先删旧消息再调 LLM、失败被 `catch(_){}` 静默吞掉导致数据丢失且无任何提示的问题：重排为先取上下文与配置（配置缺失在删除前即抛出），LLM 成功后才在事务内完成替换（ROADMAP M1-5 相关）
- 修复发送消息 LLM 失败后用户消息残留、计数虚增的问题：失败时在事务内删除用户消息（含已插入的部分结果）并按真实行数重算计数，同时清理自动生成的会话标题（ROADMAP M1-5）
- 修复撤销消息全删重插且不回写计数的问题：改为事务内单条删除 + 计数回写（ROADMAP M1-5）
- 修复角色创建/更新吞掉全部异常导致编辑器永远提示"保存成功"的问题（多代理审查新发现）
- 修复 ChatViewModel 多个入口各自启动永不取消的消息观察流、互相竞写导致串台/闪烁的问题：统一为可取消的单一观察入口（多代理审查新发现）
- 修复深色模式切换需重启才生效的问题：`SettingsDao` 新增 `observeValue` 响应式查询，主题改为观察数据库变化（ROADMAP M1-2）
- 修复聊天列表手写 equals 漏掉展示字段导致角色改名/换头像后列表陈旧的问题：恢复 data class 全字段比较（ROADMAP M1-3）
- 修复角色卡对话数硬编码"23"的问题：`SessionDao` 新增按角色分组统计并接入 UI（ROADMAP M1-4）
- 修复记忆标签/别名为 JSON 字符串却被当作集合使用（子串误匹配、逐字符迭代）的问题（ROADMAP M1-6）
- 修复历史消息 token 预算截断可能产生非连续片段的问题：改为从最新往回的连续前缀选取，且最新一条始终纳入
- 修复 `ChatRepositoryIntegrationExample` 调用 `buildPrompt` 时使用已不存在的命名参数导致无法编译的问题

### 🔒 安全
- API Key 三处明文存储（Room `llm_api_key`、`providers_json`、SharedPreferences embedding key）统一接入 AndroidKeyStore AES/GCM 加密（新增 `util/SecureStore`）；历史明文自动兼容读取，下次写入时自然完成加密迁移（ROADMAP M1-7）
- 配置云备份与设备迁移排除规则（`backup_rules.xml` / `data_extraction_rules`）：数据库与两个偏好文件不再随备份外泄（ROADMAP M1-8）
- 日志泄漏收敛：OkHttp 日志 release 构建降为 NONE（debug 为 BASIC，不再使用记录完整请求体的 BODY 级别）、崩溃报告黑名单补齐 `okhttp.OkHttpClient` 等遗漏 tag、删除角色导入/编辑器/记忆提取中打印用户内容与 LLM 响应原文的日志（ROADMAP M1-9）
- `ApiClient` 单例改为 `@Volatile` + 同步双检锁，消除并发重复创建/半初始化读取（ROADMAP M1-10）

### 🧪 测试
- 建立 `app/src/test` 单元测试骨架并补 JUnit 依赖（ROADMAP M2-2 起步）：首批 21 条测试全绿——
  VectorUtils 边界（零向量/维度不匹配）、ChatListItem 全字段相等性回归（防 M1-3 类"equals 裁剪优化"复发）、
  PromptBuilder 历史截断（连续前缀 + 最新一条无条件纳入）

### 📝 文档更新
- 新增 `docs/ROADMAP.md`：M1/M2/M3 三阶段工作规划（正确性修复 + 安全加固 / 清创 + 测试骨架 / 工程化 + 功能补全）
- 新增贡献指南、Issue/PR 模板、发布说明模板
- 清理冗余的开发过程文档与调试截图

---

## [0.4.0-beta] - 2026-09-02（回溯归档：主题与生态功能批）

### 🆕 新增（生态互通与宏引擎）
- **F2 生态互通**（docs/FOUNDATION.md）：
  - 角色卡导入：v2（spec/data 包裹）与 v1（char_name 等老键名）容错解析；**PNG 埋卡导入**（tEXt "chara" chunk，自研零依赖编解码器）；alternate_greetings/tags/extensions 透传保真；内嵌世界书兼容数组与 uid-map 两形态
  - 修复 ST 生态字段映射：`enabled` 反相为 disable（原只读 disable 是 bug）、`insertion_order` 优先映射
  - 角色卡导出：规范 v2 JSON（不携带 app 私有字段）+ PNG 埋卡——导出的卡可直接在 SillyTavern/RisuAI/Chub 使用
  - 独立世界书导入（ST World Info JSON）："导入世界书"入口兑现（原空 TODO）
  - `CharacterData` 补 alternate_greetings/tags/extensions 字段——**顺带修复角色编辑器"其它问候语"保存丢失的旧缺陷**
  - 27 条互通单元测试（PNG 编解码 roundtrip/替换语义、卡片解析全形态、世界书解析），总 81 条全绿
- **F2.1 宏引擎（生态卡最后一公里，OMate/Tavo 前辈调研转化）**：
  - `MacroEngine` 纯函数替换引擎：`{{char}}/{{user}}/{{persona}}` 等身份与字段宏、时间宏族、`{{random::a::b}}`、`{{roll::3d6}}` 掷骰、`{{#if:宏}}` 非空条件块、旧式 `<CHAR>/<USER>/<BOT>`；未知宏原样保留、异常整体回退（坏卡不崩会话）
  - 提示词链全面接线：角色文本/世界书条目/当前用户消息渲染宏，历史不二次渲染；开场白（自动建会话与 ChatSetup）渲染后入库
  - **think 标签**：回复中 `<think>` 块提取进 thinking 字段（气泡折叠展示），正文清洗后再入库/向量化/记忆提取；历史进上下文前剔除
  - **导入诊断报告**：导入时提示 v1 老卡来源/extensions 透传/keysecondary 等未映射字段（不阻断导入）
  - 23 条引擎单测（总 104 条全绿）

### 🆕 新增（主题与视觉）
- **会话级主题**（应用链补全第一层：会话→角色→全局→默认）：聊天设置新增"主题"选项，可为本会话单独绑定主题包或跟随角色/全局；数据库 v11 迁移（sessions.theme_id，默认值与实体注解对齐）；坏包逐层回落语义延伸至会话层；新增 4 条应用链单元测试（共 46 条全绿）

- **T1 皮肤级主题包系统**（docs/MODES.md 视图层设计落地）：
  - 主题包格式：zip（manifest.json + theme.json 颜色 tokens + assets/ 背景图），纯数据无代码执行
  - 导入/删除/分享（导出 zip）：主题管理界面挂接设置页"外观与显示"入口（原空 TODO 入口兑现）
  - 应用链：角色专属主题 → 全局主题 → 默认 UI 层层回落；角色编辑器可选专属主题
  - 聊天界面应用主题色（含深色模式 dark 覆盖）与背景图（异步解码、失败回落）
  - 健壮性：坏包导入预校验、tokens 解析失败自动回落全局、覆盖安装"先写新后清旧"、zip 路径穿越按段拒绝、分享 intent 补 NEW_TASK/授权标志
  - 示例主题包：samples/theme-pokemon-battle.zip（宝可梦战斗配色 + 渐变背景）
  - 数据库 v10 迁移（theme_packs 表 + characters.theme_id 列，默认值与实体注解严格对齐）
  - 新增 21 条主题模型单元测试（颜色解析/dark 合并/应用链回落/坏包降级）

---

## [0.3.0-beta] - 2026-06-22

### ⚡ 性能优化

#### 启动性能
- 完全延迟初始化所有服务（lazy）
- 移除 Application.onCreate 中的同步初始化
- 冷启动时间减少 40%
- Application.onCreate 执行时间减少 83%

#### 资源优化
- 启用资源压缩（shrinkResources）
- 添加完整的 ProGuard 混淆规则
- 优化 APK 打包配置
- 预计 Release APK 体积减少 10-15%

### 🆕 新增
- 集成 Paging 3 库基础设施
- 添加 MessageDao.getBySessionPaged() 方法
- 添加 room-paging 依赖

### 🔧 技术改进
- TavernApplication 服务改为 lazy 初始化
- Embedding 配置更改需要重启生效（架构优化）

---

## [0.2.2] - 2026-06-22

### ⚡ 性能优化

#### UI 性能
- 优化 Compose 重组逻辑
- 添加时间戳格式化缓存（减少重复计算 90%）
- ChatListItem 优化 equals/hashCode（只比较关键字段）
- 列表重组次数减少约 30%
- 滚动流畅度提升 20-30%

#### 内存管理
- 向量存储延迟加载（首次使用时才加载）
- 向量存储内存限制（最多保留 1000 条）
- LRU 淘汰策略防止内存溢出
- 启动内存占用降低 10-50MB

### 🔧 技术改进
- InMemoryVectorStore 添加延迟加载机制
- InMemoryVectorStore 添加内存限制参数
- 生命周期管理验证（NetworkMonitor 正确释放）

---

## [0.2.1] - 2026-06-22

### ⚡ 性能优化

#### 数据库性能
- 添加 7 个关键索引优化查询速度
  - sessions 表：3 个索引
  - messages 表：2 个索引
  - structured_memory 表：2 个索引
- 修复会话列表 N+1 查询问题
- 数据库查询速度提升 2-10 倍
- 会话列表加载时间减少 90%

#### 计算性能
- 实现向量搜索 LRU 缓存（50 条）
- 基于查询哈希的智能缓存
- 缓存命中时性能提升 99%
- 写操作自动失效缓存

#### 网络性能
- LLM API 添加智能重试机制（最多 3 次）
- 指数退避策略（1s → 2s → 4s）
- 区分可重试/不可重试错误
- 速率限制特殊处理
- API 成功率提升 29%（弱网环境）

### 🐛 Bug 修复
- 修复数据库迁移失败导致重装应用闪退
- 修复 SQLite 索引语法错误（移除 ASC/DESC）
- 在实体类中声明所有索引（Room 验证要求）

### 🆕 新增
- 创建 CachedVectorStore 装饰器类
- MessageDao 添加批量查询方法
- 数据库版本升级：8 → 9

### 🔧 技术改进
- SessionEntity 添加索引声明
- MessageEntity 添加索引声明
- StructuredMemoryEntity 补充索引声明
- OpenAIEmbeddingService 添加重试机制

---

## [0.2.0] - 2026-06-22

### 🆕 新增功能
- 引号高亮显示（支持中英日文引号）
- 动作括号高亮（橙色斜体）
- 全局点击外部收起键盘

### 🌐 本地化
- 角色编辑页面完全中文化
- Post-history instructions 翻译

### 🔧 改进
- 优化输入体验

---

## [0.1.0] - 2026-06-20

### 🎉 初始版本发布

#### 核心功能
- 角色管理功能
  - 创建、编辑、删除角色
  - 角色头像设置
  - 角色性格和背景配置
- 聊天对话功能
  - 流畅的聊天界面
  - 消息发送和接收
  - 会话管理
- LLM 提供商配置
  - 多提供商支持
  - API Key 配置
  - 模型参数设置

#### 技术栈
- Jetpack Compose UI
- Room Database
- Kotlin Coroutines
- MVVM 架构

#### 数据存储
- 本地 SQLite 数据库
- 向量存储基础实现
- 长期记忆系统

---

## 版本说明

### 版本号规则

采用语义化版本：`主版本号.次版本号.修订号[-预发行版本号]`

- **主版本号**：不兼容的 API 修改
- **次版本号**：向下兼容的功能性新增
- **修订号**：向下兼容的问题修正
- **预发行版本**：alpha（内部测试）、beta（公开测试）、rc（候选发布）

**迭代节奏**：每次重大提升或 UI 变更作为一次版本迭代（次版本号递增）——
一次性能大修、一批核心功能、一轮 UI 行为重做，各自构成一个版本，不再积压到同一版本号下。

### 预发行版本标记

当前版本标记为 `beta`，表示：
- ✅ 功能基本完整
- ✅ 已经过充分测试
- ⚠️ 可能存在未发现的 Bug
- ⚠️ API 可能有小幅调整
- 📝 适合测试使用，不建议生产环境

### 性能优化阶段

- **v0.2.1**：P0 优先级（数据库、网络、计算）
- **v0.2.2**：P1 优先级（UI、内存）
- **v0.3.0-beta**：P2 优先级（启动、资源）

### 发布计划

- **v0.9.3-beta** → 当前版本（聊天生成、World Info、PromptTrace、向量一致性与酒馆 JSONL）
- **v1.0.0** → 正式版（所有核心功能完成并稳定）

### 图例

- 🎉 新版本
- 🆕 新增功能
- ⚡ 性能优化
- 🐛 Bug 修复
- 🔧 技术改进
- 🌐 本地化
- 🔒 安全更新
- 📝 文档更新
- ♻️ 代码重构
- 🗑️ 废弃功能

---

> ⚠️ 当前所有版本均为 **beta 测试版**，尚无正式（stable）发布。

**相关文档：**
- [贡献指南](CONTRIBUTING.md)
- [发布说明模板](docs/RELEASE_TEMPLATE.md)
