package com.mistbell.tavern.android.ui.chat.htmlui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 宿主层壳文档拼装（P3 通用层去产品化）：给定扩展包声明的选择器集合，生成的 JS 片段
 * 与改造前写死在壳 HTML 里的实现等价（同序同元素）；清单为空时 JS 仍然成立；
 * 通用层源码不再包含任何具体卡片的选择器。
 */
class HtmlHostShellTest {
    /** 改造前壳 HTML 的 modalSel 数组（全屏模态，原序） */
    private val legacyModalSelectors =
        listOf(
            "#cx-floating-status-root.is-open #cx-floating-status-panel",
            ".cx-char-modal",
            ".cx-modal",
            ".cx-detail-page",
            ".cx-workshop-cf-modal",
            "#cx-workshop-cf-modal",
            ".cx-workshop-cf-overlay",
            "#cx-workshop-cf-overlay",
        )

    /** 改造前壳 HTML 的区域根数组（原序） */
    private val legacyRegionSelectors = listOf("#cx-floating-status-root", "#cx-workshop-cf-root")

    /** 从生成的壳文档里抠出注入的 JS 数组字面量 */
    private fun regionLiteralOf(html: String) = html.substringAfter("const regionSels = ").substringBefore(";")

    private fun fullscreenLiteralOf(html: String) = html.substringAfter("const fullscreenSels = ").substringBefore(";")

    @Test
    fun `给定改造前的选择器集合生成等价的 JS 片段`() {
        val html = hostShellHtml(legacyRegionSelectors, legacyModalSelectors)
        // 两个数组字面量与改造前逐元素等价（同元素同序，仅引号风格统一为双引号）
        assertEquals(
            "[\"#cx-floating-status-root\", \"#cx-workshop-cf-root\"]",
            regionLiteralOf(html),
        )
        assertEquals(
            "[\"#cx-floating-status-root.is-open #cx-floating-status-panel\", " +
                "\".cx-char-modal\", \".cx-modal\", \".cx-detail-page\", " +
                "\".cx-workshop-cf-modal\", \"#cx-workshop-cf-modal\", " +
                "\".cx-workshop-cf-overlay\", \"#cx-workshop-cf-overlay\"]",
            fullscreenLiteralOf(html),
        )
        // 行为等价的关键片段：同一可见性判定、同一 8px 钳制、嵌在区域根内的全屏命中元素被钳回视口
        assertTrue(html.contains("Number(st.opacity) > 0.05 && st.pointerEvents !== 'none'"))
        assertTrue(html.contains("const margin = 8;"))
        assertTrue(html.contains("if (!root.contains(el)) return;"))
    }

    @Test
    fun `清单为空时壳 JS 仍然成立`() {
        val html = hostShellHtml(emptyList(), emptyList())
        assertEquals("[]", regionLiteralOf(html))
        assertEquals("[]", fullscreenLiteralOf(html))
        // fullscreen 分支守卫短路（空数组不查询），区域循环空转——不存在 querySelectorAll('') 路径
        assertTrue(html.contains("fullscreenSels.length > 0 &&"))
        assertFalse(html.contains("cx-"))
    }

    @Test
    fun `装配侧防御性过滤非法选择器`() {
        val html =
            hostShellHtml(
                regionSelectors = listOf("#ok-root", "a'b", "a`b", "<img src=x>", "a\nb", "a>b", "  ", ""),
                fullscreenSelectors = listOf(".ok-modal", "</script>"),
            )
        // 合法条目保留
        assertTrue(regionLiteralOf(html).contains("\"#ok-root\""))
        assertTrue(fullscreenLiteralOf(html).contains("\".ok-modal\""))
        // 注入字符（引号/反引号/尖括号/换行/子代组合符）与空白条目一律不入选择器数组
        listOf(regionLiteralOf(html), fullscreenLiteralOf(html)).forEach { literal ->
            listOf("'", "`", "<", ">", "\n").forEach { ch ->
                assertFalse("选择器数组字面量不得包含注入字符（${escape(ch)}）", literal.contains(ch))
            }
        }
        assertEquals(
            "[\"#ok-root\"]",
            regionLiteralOf(html),
        )
    }

    private fun escape(ch: String): String =
        when (ch) {
            "\n" -> "\\n"
            else -> ch
        }

    @Test
    fun `通用层源码不再包含任何具体卡片的选择器或域名`() {
        // 去产品化棘轮：域名与 cx- 选择器只能出现在内置兼容包 assets 与其门面里
        listOf(
            "src/main/java/com/mistbell/tavern/android/ui/chat/htmlui/HtmlHostLayer.kt",
            "src/main/java/com/mistbell/tavern/android/ui/chat/htmlui/HtmlUiSandbox.kt",
        ).forEach { path ->
            val source = File(path).readText(Charsets.UTF_8)
            assertFalse("$path 不得再写死 cx- 选择器", source.contains("cx-"))
            assertFalse("$path 不得再写死产品域名", source.contains("cangxuan"))
        }
    }
}
