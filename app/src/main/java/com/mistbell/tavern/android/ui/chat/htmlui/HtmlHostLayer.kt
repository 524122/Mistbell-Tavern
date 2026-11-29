package com.mistbell.tavern.android.ui.chat.htmlui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.mistbell.tavern.android.data.extensionpack.HtmlHostSelectorPolicy
import com.mistbell.tavern.android.data.extensionpack.HtmlHostSelectorsProvider
import kotlinx.coroutines.delay

/** CSS 像素矩形（与 WebView 视口同一坐标系）。 */
data class CssRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(
        x: Float,
        y: Float,
    ): Boolean = x >= left && x <= right && y >= top && y <= bottom
}

data class RegionReport(
    val viewportWidthCssPx: Float,
    val fullscreen: Boolean,
    val rects: List<CssRect>,
)

/** 解析 __tavernCollectRegions 的返回（evaluateJavascript 回调为带引号的 JSON 字符串）。 */
@Suppress("ReturnCount", "MagicNumber") // 早退即非法输入；捕获组序号即协议
internal fun parseRegionReport(raw: String?): RegionReport? {
    if (raw.isNullOrBlank() || raw == "null") return null
    val text =
        if (raw.startsWith("\"") && raw.endsWith("\"")) {
            raw
                .removeSurrounding("\"")
                .replace("\\\"", "\"")
                .replace("\\/", "/")
                .replace("\\\\", "\\")
        } else {
            raw
        }
    val vw = Regex("\"vw\":([0-9.]+)").find(text)?.groupValues?.get(1)?.toFloatOrNull() ?: return null
    val fullscreen = Regex("\"fullscreen\":(true|false)").find(text)?.groupValues?.get(1) == "true"
    val rects =
        Regex("\\[\\s*(-?[0-9.]+)\\s*,\\s*(-?[0-9.]+)\\s*,\\s*(-?[0-9.]+)\\s*,\\s*(-?[0-9.]+)\\s*\\]")
            .findAll(text)
            .map { m ->
                val g = m.groupValues
                CssRect(g[1].toFloat(), g[2].toFloat(), g[3].toFloat(), g[4].toFloat())
            }.toList()
    return RegionReport(vw, fullscreen, rects)
}

/** 区域感知的覆盖层 WebView：可交互区域外的按下直接交回父布局（聊天区）。 */
class HostLayerWebView(context: Context) : WebView(context) {
    var regionReport: RegionReport? = null

    @Suppress("ReturnCount") // 按下即判穿透，分支即语义
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val report = regionReport
            if (report == null || report.viewportWidthCssPx <= 0f) return false
            if (!report.fullscreen) {
                val scale = width / report.viewportWidthCssPx
                if (scale <= 0f) return false
                val cssX = event.x / scale
                val cssY = event.y / scale
                if (report.rects.none { it.contains(cssX, cssY) }) return false
            }
        }
        if (
            (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) &&
            regionReport?.fullscreen == true
        ) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onTouchEvent(event)
    }
}

/**
 * 全局宿主层：覆盖聊天区的透明 WebView，承载卡片 tavern_helper.scripts。
 *
 * 酒馆助手环境下卡片脚本把 window.parent 当宿主窗口，在其文档里创建悬浮球/弹窗；
 * 此前这些脚本只能注入消息面板，球被钉在面板内。现在改由本层执行——
 * 面板仅保留消息内联 HTML，助手脚本在此层运行，悬浮控件可覆盖整个聊天区。
 *
 * 触摸穿透：JS 周期性上报可交互区域（悬浮球/弹层 rect），
 * 区域外的 ACTION_DOWN 返回 false，事件交回聊天区，消息滚动/输入不受影响。
 */
@Suppress("FunctionNaming", "LongMethod")
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlHostLayer(
    scripts: List<HtmlScript>,
    host: HtmlBridgeHost,
    variablesVersion: Long,
    modifier: Modifier = Modifier,
    /** 当前会话聊天事件的有界队列：按 version 游标补推 __tavernEmit（酒馆助手事件名） */
    chatEvents: List<HtmlFacadeContract.HtmlChatEvent> = emptyList(),
) {
    val webViewRef = remember { mutableStateOf<HostLayerWebView?>(null) }

    androidx.compose.runtime.DisposableEffect(scripts) {
        onDispose {
            webViewRef.value?.destroy()
            webViewRef.value = null
        }
    }

    // 脚本内容变化时必须重建文档；AndroidView.factory 不会仅靠参数捕获变化自动重跑。
    androidx.compose.runtime.key(scripts) {
        AndroidView(
            factory = { context ->
                val layer = HostLayerWebView(context)
                webViewRef.value = layer
                layer.setBackgroundResource(0)
                // 触摸穿透选择器从扩展包声明快照取（主线程 volatile 只读；通用层不写死任何
                // 具体卡片的选择器——包启停/覆盖安装后新装配的宿主层自然补上新声明）
                val selectors = HtmlHostSelectorsProvider.snapshot()
                HtmlWebViewFactory.create(
                    context = context,
                    html =
                        hostShellHtml(
                            regionSelectors = selectors.regions,
                            fullscreenSelectors = selectors.fullscreen,
                        ),
                    scripts = scripts,
                    host = host,
                    onHeightReport = {},
                    onExternalBlocked = {},
                    webViewFactory = { layer },
                ).also { webView ->
                    // 全屏宿主使用确定的父容器高度，避免 wrap_content 下 vh 系列单位坍缩为 0。
                    webView.layoutParams.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                }
            },
            modifier = modifier.fillMaxSize(),
        )
    }

    // 轮询可交互区域（悬浮球位置会随拖动变化，模态会开合，故用周期轮询而非一次性订阅）
    LaunchedEffect(Unit) {
        while (true) {
            webViewRef.value?.let { layer ->
                runCatching {
                    layer.evaluateJavascript(COLLECT_REGIONS_JS) { raw ->
                        parseRegionReport(raw)?.let { layer.regionReport = it }
                    }
                }
            }
            delay(REGION_POLL_MS)
        }
    }

    // MVU 变量推送（与内嵌气泡同一契约，if 守卫：门面包禁用时静默跳过）
    LaunchedEffect(variablesVersion, webViewRef.value) {
        if (variablesVersion > 0) {
            val varsJson =
                com.mistbell.tavern.android.extension.scripting.ScriptRuntimeManager
                    .jsonString(host.getMvuVariablesJson())
            webViewRef.value?.evaluateJavascript(
                "if(window.__tavernEmit)window.__tavernEmit('mvu_variable_update_ended', $varsJson)",
                null,
            )
        }
    }

    // 聊天事件推送（与上方 MVU 推送旁挂同一机制）：chatEvents 是宿主常驻收集的有界队列
    // （不随订阅启停，生成事件的成对快速发射不会在订阅窗口内丢失）。游标挂载时对齐队列
    // 末尾（旧事件不重放），队列增长/WebView 重建时按序补推、序号守卫不重不漏。
    val chatEventLastPushedSeq =
        remember { androidx.compose.runtime.mutableLongStateOf(chatEvents.lastOrNull()?.version ?: Long.MIN_VALUE) }
    LaunchedEffect(chatEvents, webViewRef.value) {
        drainChatEvents(chatEvents, webViewRef.value, chatEventLastPushedSeq)
    }
}

private const val REGION_POLL_MS = 500L
private const val COLLECT_REGIONS_JS = "window.__tavernCollectRegions ? window.__tavernCollectRegions() : null"

/**
 * 宿主壳文档模板：透明、禁滚动、预置区域采集函数。
 * 模态（弹窗/状态面板打开）时整层可交互，卡片的外部点击关闭逻辑才能收到事件。
 * 通用层不写死任何具体卡片的选择器——两个注入位由已启用扩展包的 manifest 声明填充
 * （[HOST_SHELL_TEMPLATE] 的占位符见 [REGION_PLACEHOLDER] / [FULLSCREEN_PLACEHOLDER]）。
 */
private val HOST_SHELL_TEMPLATE =
    """
    <!DOCTYPE html>
    <html>
    <head>
    <style>
      html, body { margin: 0; padding: 0; height: 100%; overflow: hidden; background: transparent; }
    </style>
    </head>
    <body>
    <script>
    window.__tavernCollectRegions = function () {
      const out = { vw: window.innerWidth, regions: [], fullscreen: false };
      const visible = (el) => {
        const st = getComputedStyle(el);
        return el.getClientRects().length > 0 && st.display !== 'none' && st.visibility !== 'hidden' &&
          Number(st.opacity) > 0.05 && st.pointerEvents !== 'none';
      };
      const queryAll = (sel) => { try { return Array.from(document.querySelectorAll(sel)); } catch (e) { return []; } };
      const queryOne = (sel) => { try { return document.querySelector(sel); } catch (e) { return null; } };
      const regionSels = @REGION_SELECTORS@;
      const fullscreenSels = @FULLSCREEN_SELECTORS@;
      if (fullscreenSels.length > 0 && fullscreenSels.some(sel => queryAll(sel).some(visible))) {
        regionSels.forEach(rootSel => {
          const root = queryOne(rootSel);
          if (!root) return;
          fullscreenSels.forEach(sel => queryAll(sel).forEach(el => {
            if (!root.contains(el)) return;
            const rect = el.getBoundingClientRect();
            const margin = 8;
            const maxLeft = Math.max(margin, window.innerWidth - rect.width - margin);
            const left = Math.min(Math.max(rect.left, margin), maxLeft);
            el.style.left = (left - root.getBoundingClientRect().left) + 'px';
            el.style.right = 'auto';
          }));
        });
        out.fullscreen = true;
        return JSON.stringify(out);
      }
      regionSels.forEach(sel => {
        const el = queryOne(sel);
        if (!el) return;
        const r = el.getBoundingClientRect();
        if (r.width > 0 && r.height > 0) out.regions.push([r.left, r.top, r.right, r.bottom]);
      });
      return JSON.stringify(out);
    };
    </script>
    </body>
    </html>
    """.trimIndent()

private const val REGION_PLACEHOLDER = "@REGION_SELECTORS@"
private const val FULLSCREEN_PLACEHOLDER = "@FULLSCREEN_SELECTORS@"

/**
 * 宿主壳文档拼装（纯函数，JVM 单测锁定）：把已启用扩展包声明的两组选择器注入 [HOST_SHELL_TEMPLATE]。
 * - [regionSelectors]：可交互区域，命中元素的矩形上报（区域外 ACTION_DOWN 穿透回聊天区）；
 * - [fullscreenSelectors]：全屏模态，任一命中元素可见即整层可交互（模态打开时触摸不穿透），
 *   并把嵌在区域根内的命中元素（如根容器里打开的状态面板）左右钳回视口（8px 边距）。
 *
 * 注入安全：选择器虽已过解析期白名单（HtmlHostSelectorPolicy）与提供者快照过滤，
 * 这里仍逐条再过滤一遍（防御性纵深），且 JS 侧逐选择器 try/catch——语法非法的条目
 * 只被跳过，绝不拖垮采集函数。两组均为空时 JS 仍然成立：fullscreen 守卫短路、
 * 区域循环空转，采集结果为「无区域、非全屏」＝整层穿透，与无声明语义一致。
 */
internal fun hostShellHtml(
    regionSelectors: List<String>,
    fullscreenSelectors: List<String>,
): String {
    val regions = regionSelectors.filter(HtmlHostSelectorPolicy::isValid).map { it.trim() }
    val fullscreen = fullscreenSelectors.filter(HtmlHostSelectorPolicy::isValid).map { it.trim() }
    return HOST_SHELL_TEMPLATE
        .replace(REGION_PLACEHOLDER, jsArrayLiteral(regions))
        .replace(FULLSCREEN_PLACEHOLDER, jsArrayLiteral(fullscreen))
}

/** 选择器列表 → JS 数组字面量（元素已过白名单：不含引号/反斜杠/换行，可直接内插） */
private fun jsArrayLiteral(selectors: List<String>): String = "[" + selectors.joinToString(", ") { "\"$it\"" } + "]"
