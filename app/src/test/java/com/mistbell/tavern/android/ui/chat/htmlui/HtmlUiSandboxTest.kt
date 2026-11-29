package com.mistbell.tavern.android.ui.chat.htmlui

import com.mistbell.tavern.android.data.extensionpack.BuiltinPackSeeder
import com.mistbell.tavern.android.data.extensionpack.ExtensionPackStore
import com.mistbell.tavern.android.data.extensionpack.NetworkAllowlistProvider
import com.mistbell.tavern.android.data.local.entity.ExtensionPackEntity
import com.mistbell.tavern.android.data.rulepack.RulePackParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HtmlUiSandboxTest {
    @After
    fun tearDown() {
        NetworkAllowlistProvider.onPacksChanged(emptyList())
    }

    @Test
    fun `passive extensions are allowed`() {
        listOf(
            "https://cdn.example.com/a.png",
            "https://cdn.example.com/font.woff2?v=6.4",
            "https://cdn.example.com/all.min.css",
            "https://cdn.example.com/bgm.wav#t=3",
            "https://cdn.example.com/bgm.MP3",
            "https://cdn.example.com/clip.webm",
        ).forEach { url ->
            assertTrue("$url should be allowed", HtmlUiSandbox.shouldAllowHttps(url, null))
        }
    }

    @Test
    fun `extensionless stylesheet allowed via Accept header`() {
        val url = "https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@600&display=swap"
        assertTrue(HtmlUiSandbox.shouldAllowHttps(url, "text/css,*/*;q=0.1"))
    }

    @Test
    fun `extensionless url without css accept is blocked`() {
        val url = "https://fonts.googleapis.com/css2?family=Noto+Serif+SC"
        assertFalse(HtmlUiSandbox.shouldAllowHttps(url, "*/*"))
        assertFalse(HtmlUiSandbox.shouldAllowHttps(url, null))
    }

    @Test
    fun `scripts and api endpoints are blocked`() {
        listOf(
            "https://cdn.example.com/bundle.js",
            "https://cdn.example.com/worker.js?v=1",
            "https://api.example.com/graphql",
            "https://cdn.example.com/data.json",
            "https://cdn.example.com/page.html",
        ).forEach { url ->
            assertFalse("$url should be blocked", HtmlUiSandbox.shouldAllowHttps(url, "*/*"))
        }
    }

    @Test
    fun `query and fragment do not confuse extension parsing`() {
        assertTrue(HtmlUiSandbox.shouldAllowHttps("https://a.b/c.PNg?x=.js", null))
        assertFalse(HtmlUiSandbox.shouldAllowHttps("https://a.b/c.js?x=.png", null))
    }

    @Test
    fun `产品接口域只经内置兼容包声明授权 拦截行为与改造前一致`() {
        // 通用层去产品化（P3）：这两个域不再写死在 BASE_CONNECT_HOSTS，
        // 而是内置兼容包 manifest 的 network:<host> 声明——快照未授权时一律拦截
        val workshop = "https://cangxuan-workshop.cangxuanjie.workers.dev/api/cultivation-world/modules?page_size=100"
        val forum = "https://cangxuan-forum.cangxuanjie.workers.dev/auth/exchange"
        assertFalse("无启用授权包时拦截", HtmlUiSandbox.shouldAllowHttps(workshop, "application/json"))

        NetworkAllowlistProvider.onPacksChanged(listOf(builtinCompatPackEntity()))
        assertTrue(HtmlUiSandbox.shouldAllowHttps(workshop, "application/json"))
        assertTrue(HtmlUiSandbox.shouldAllowHttps(forum, "application/json"))
        assertFalse(
            "后缀拼接域不放行",
            HtmlUiSandbox.shouldAllowHttps(
                "https://cangxuan-workshop.cangxuanjie.workers.dev.evil.example/api/cultivation-world/modules",
                "application/json",
            ),
        )
        assertFalse(
            "明文请求不放行",
            HtmlUiSandbox.shouldAllowHttps(
                "http://cangxuan-workshop.cangxuanjie.workers.dev/api/cultivation-world/modules",
                "application/json",
            ),
        )

        NetworkAllowlistProvider.onPacksChanged(emptyList())
        assertFalse("内置包停用后回拦", HtmlUiSandbox.shouldAllowHttps(workshop, "application/json"))
    }

    /** 用真实解析管线把 assets 里的内置兼容包装成启用包实体（声明域/选择器等价性测试共用） */
    internal fun builtinCompatPackEntity(): ExtensionPackEntity {
        val dir = File("src/main/assets/extensions/tavernhelper-compat")
        assertTrue("内置扩展包资产目录不存在: ${dir.absolutePath}", dir.isDirectory)
        val files = dir.listFiles { f -> f.isFile }.orEmpty().associate { it.name to it.readText(Charsets.UTF_8) }
        val bundle = RulePackParser.parseZip(BuiltinPackSeeder.zipOf(files))
        return ExtensionPackEntity(
            id = bundle.manifest.id,
            name = bundle.manifest.name,
            author = bundle.manifest.author,
            version = bundle.manifest.version,
            permissionsJson = ExtensionPackStore.encodePermissions(bundle.manifest.permissions),
            enabled = true,
            permissionsConfirmed = true,
            contentHash = "builtin-assets",
            installedAt = "t",
        )
    }
}

@Suppress("MaxLineLength") // Google Fonts 完整查询串本就超长
class FontMirrorTest {
    @Test
    fun `google font css urls map to local assets`() {
        val noto =
            "https://fonts.googleapis.com/css2?family=Noto+Sans+SC:wght@400;500;700;900" +
                "&family=Noto+Serif+SC:wght@600;800;900&display=swap"
        val zhi =
            "https://fonts.googleapis.com/css2?family=Zhi+Mang+Xing" +
                "&family=Noto+Serif+SC:wght@400;700;900&display=swap"
        assertEquals("htmlui/fonts/noto-sans-serif-sc.css", HtmlUiSandbox.localFontCssAssetFor(noto))
        assertEquals("htmlui/fonts/zhi-mang-xing.css", HtmlUiSandbox.localFontCssAssetFor(zhi))
    }

    @Test
    fun `trailing backslash tolerated and unknown urls return null`() {
        val url = "https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@600;800;900&display=swap"
        assertEquals("htmlui/fonts/noto-serif-sc.css", HtmlUiSandbox.localFontCssAssetFor(url + "\\"))
        assertEquals(null, HtmlUiSandbox.localFontCssAssetFor("https://fonts.googleapis.com/css2?family=Roboto"))
    }
}
