package com.mistbell.tavern.android.data.extensionpack

import com.mistbell.tavern.android.data.local.entity.ExtensionPackEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 宿主层触摸穿透选择器快照（P3 通用层去产品化）：聚合决策、启停即时生效、同键零 IO、
 * 落盘 manifest 读取与防御性过滤、字符集白名单。
 */
class HtmlHostSelectorsProviderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        HtmlHostSelectorsProvider.onPacksChanged(emptyList()) { null }
    }

    private fun pack(
        id: String,
        enabled: Boolean = true,
        hash: String = "h-$id",
    ): ExtensionPackEntity =
        ExtensionPackEntity(
            id = id,
            name = id,
            author = "",
            version = "1",
            enabled = enabled,
            permissionsConfirmed = true,
            contentHash = hash,
            installedAt = "t",
        )

    private fun selectors(
        regions: List<String>,
        fullscreen: List<String> = emptyList(),
    ) = HtmlHostSelectorsProvider.Selectors(regions, fullscreen)

    // ---- 聚合决策（纯函数）----

    @Test
    fun `聚合只认启用包 按包序合并去重`() {
        val reads =
            mutableMapOf(
                "a" to selectors(listOf("#shared", "#a")),
                "b" to selectors(listOf("#shared", "#b"), fullscreen = listOf(".modal-b")),
                "off" to selectors(listOf("#off")),
            )
        val cache =
            HtmlHostSelectorsProvider.buildCache(
                packs = listOf(pack("b", hash = "h2"), pack("a", hash = "h1"), pack("off", enabled = false)),
                previous = HtmlHostSelectorsProvider.CacheEntry(emptyList(), selectors(emptyList())),
                readSelectors = { reads[it.id] },
            )
        // loadingOrder 同序按 id 稳定排序：a 在前、b 在后；停用包不参与；跨包去重保首见
        assertEquals(listOf("#shared", "#a", "#b"), cache.selectors.regions)
        assertEquals(listOf(".modal-b"), cache.selectors.fullscreen)
        assertEquals(listOf("a" to "h1", "b" to "h2"), cache.key)
    }

    @Test
    fun `键未变复用旧条目同键零IO 键变化才重读`() {
        var reads = 0
        val source = selectors(listOf("#a"))
        val emptyEntry = HtmlHostSelectorsProvider.CacheEntry(emptyList(), selectors(emptyList()))

        fun cacheWith(packs: List<ExtensionPackEntity>): HtmlHostSelectorsProvider.CacheEntry =
            HtmlHostSelectorsProvider.buildCache(packs, emptyEntry) {
                reads++
                source
            }

        val first = cacheWith(listOf(pack("a")))
        assertEquals(1, reads)
        // 同键（同 id 同 hash）直接复用，不再读盘
        val reused =
            HtmlHostSelectorsProvider.buildCache(listOf(pack("a")), first) {
                reads++
                source
            }
        assertEquals(1, reads)
        assertEquals(first, reused)
        // 单包 hash 变化即整键失效重读
        HtmlHostSelectorsProvider.buildCache(listOf(pack("a", hash = "h-new")), first) {
            reads++
            source
        }
        assertEquals(2, reads)
    }

    // ---- 快照随包启停即时生效 ----

    @Test
    fun `快照随包启停即时生效 停用即清空`() {
        HtmlHostSelectorsProvider.onPacksChanged(listOf(pack("a"))) {
            selectors(listOf("#a-root"), fullscreen = listOf(".a-modal"))
        }
        assertEquals(listOf("#a-root"), HtmlHostSelectorsProvider.snapshot().regions)
        assertEquals(listOf(".a-modal"), HtmlHostSelectorsProvider.snapshot().fullscreen)

        HtmlHostSelectorsProvider.onPacksChanged(listOf(pack("a", enabled = false))) { selectors(listOf("#a-root")) }
        assertEquals(emptyList<String>(), HtmlHostSelectorsProvider.snapshot().regions)
        assertEquals(emptyList<String>(), HtmlHostSelectorsProvider.snapshot().fullscreen)
    }

    // ---- 落盘 manifest 读取 ----

    private fun writeManifest(
        dir: File,
        manifestJson: String,
    ) {
        dir.mkdirs()
        File(dir, "manifest.json").writeText(manifestJson)
    }

    private val manifestWithSelectors =
        """
        {"id":"demo","name":"x","type":"extension",
         "htmlHostSelectors":["#root-a", "#root-b"],
         "htmlHostFullscreenSelectors":[".modal-a", "  bad'sel  "]}
        """.trimIndent()

    @Test
    fun `从落盘 manifest 读取声明并防御性过滤非法条目`() {
        val filesRoot = tmp.newFolder("files")
        val packDir = ExtensionPackStore.packDir(filesRoot, "demo")
        writeManifest(packDir, manifestWithSelectors)
        val selectors = HtmlHostSelectorsProvider.readSelectorsFromDisk(filesRoot, pack("demo"))
        assertEquals(listOf("#root-a", "#root-b"), selectors!!.regions)
        // 非法条目（含单引号）被过滤，合法条目保留（trim 后入快照）
        assertEquals(listOf(".modal-a"), selectors.fullscreen)
    }

    @Test
    fun `未声明或目录缺失返回空快照`() {
        val filesRoot = tmp.newFolder("files2")
        val packDir = ExtensionPackStore.packDir(filesRoot, "bare")
        writeManifest(packDir, """{"id":"bare","name":"x"}""")
        val selectors = HtmlHostSelectorsProvider.readSelectorsFromDisk(filesRoot, pack("bare"))
        assertEquals(emptyList<String>(), selectors!!.regions)
        assertEquals(emptyList<String>(), selectors.fullscreen)

        // 包目录不存在（未落盘/被删）：跳过该包，不抛错
        assertNull(HtmlHostSelectorsProvider.readSelectorsFromDisk(filesRoot, pack("ghost")))
    }

    // ---- 字符集白名单 ----

    @Test
    fun `白名单放行常规 CSS 选择器`() {
        listOf(
            "#cx-floating-status-root",
            ".cx-char-modal",
            "#cx-floating-status-root.is-open #cx-floating-status-panel",
            "a:hover",
            "[data-open=true]",
            ".a, .b",
            "*.modal",
            "div span + p ~ i",
        ).forEach { sel ->
            assertTrue("应放行：$sel", HtmlHostSelectorPolicy.isValid(sel))
        }
    }

    @Test
    fun `白名单拒绝引号反引号尖括号换行反斜杠与超长`() {
        listOf(
            "a'b",
            "a\"b",
            "a`b",
            "<img>",
            "a>b",
            "a\nb",
            "a\\b",
            ".a{}",
            "a;drop",
            "",
            "   ",
        ).forEach { sel ->
            assertTrue("应拒绝：${escape(sel)}", !HtmlHostSelectorPolicy.isValid(sel))
        }
        assertTrue(!HtmlHostSelectorPolicy.isValid("a".repeat(HtmlHostSelectorPolicy.MAX_SELECTOR_CHARS + 1)))
        assertTrue(HtmlHostSelectorPolicy.isValid("a".repeat(HtmlHostSelectorPolicy.MAX_SELECTOR_CHARS)))
    }

    private fun escape(s: String): String = s.replace("\n", "\\n")
}
