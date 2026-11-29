package com.mistbell.tavern.android.data.rulepack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** RulePackParser 的 JVM 单测：zip 结构校验、内容解析、致命/非致命错误分级。 */
class RulePackParserTest {
    private fun zipOf(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val validManifest = """{"id":"demo","name":"演示包","author":"测试"}"""

    @Test
    fun `完整包解析成功`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "prompts.json" to """[{"name":"p1","content":"内容","position":"SYSTEM_END"}]""",
                    "regex.json" to """[{"name":"r1","pattern":"笨蛋","replacement":"**笨蛋**"}]""",
                    "macros.json" to """[{"name":"m1","value":"值"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals("demo", bundle.manifest.id)
        assertEquals(1, bundle.content.prompts.size)
        assertEquals(1, bundle.content.regex.size)
        assertEquals(1, bundle.content.macros.size)
        assertTrue(bundle.warnings.isEmpty())
    }

    @Test
    fun `仅 manifest 的最小包合法`() {
        val bundle = RulePackParser.parseZip(zipOf(mapOf("manifest.json" to validManifest)))
        assertEquals("demo", bundle.manifest.id)
        assertTrue(bundle.content.prompts.isEmpty())
        assertTrue(bundle.content.regex.isEmpty())
        assertTrue(bundle.content.macros.isEmpty())
    }

    @Test
    fun `缺少 manifest 拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(zipOf(mapOf("prompts.json" to "[]")))
        }
    }

    @Test
    fun `id 不合法拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(zipOf(mapOf("manifest.json" to """{"id":"../evil","name":"x"}""")))
        }
    }

    @Test
    fun `路径穿越条目拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(zipOf(mapOf("manifest.json" to validManifest, "../evil.txt" to "x")))
        }
    }

    @Test
    fun `坏正则不拒整包只告警跳过`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "regex.json" to """[{"name":"bad","pattern":"[未闭合"},{"name":"good","pattern":"ok"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals(1, bundle.content.regex.size)
        assertEquals("good", bundle.content.regex.first().name)
        assertTrue(bundle.warnings.any { it.contains("bad") })
    }

    @Test
    fun `内容文件解析失败按空表处理并告警`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "prompts.json" to "这不是 JSON",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertTrue(bundle.content.prompts.isEmpty())
        assertTrue(bundle.warnings.any { it.contains("prompts.json") })
    }

    @Test
    fun `空名宏条目跳过并告警`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "macros.json" to """[{"name":"","value":"x"},{"name":"ok","value":"y"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals(1, bundle.content.macros.size)
        assertTrue(bundle.warnings.isNotEmpty())
    }

    @Test
    fun `quickreplies 节解析成功`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "quickreplies.json" to
                        """[{"label":"问候","action":"send","payload":"你好"},""" +
                        """{"label":"填入","action":"insert","payload":"（礼貌地）"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals(2, bundle.content.quickReplies.size)
        assertEquals("send", bundle.content.quickReplies.first().action)
    }

    @Test
    fun `快捷回复非法 action 跳过并告警`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "quickreplies.json" to
                        """[{"label":"好","action":"send","payload":"x"},""" +
                        """{"label":"坏","action":"explode","payload":"x"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals(1, bundle.content.quickReplies.size)
        assertEquals("好", bundle.content.quickReplies.first().label)
        assertTrue(bundle.warnings.any { it.contains("坏") })
    }

    @Test
    fun `快捷回复空标签跳过并告警`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "quickreplies.json" to """[{"label":"","action":"send","payload":"x"}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertTrue(bundle.content.quickReplies.isEmpty())
        assertTrue(bundle.warnings.isNotEmpty())
    }

    @Test
    fun `正则 applyTo 非法值跳过并告警`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to validManifest,
                    "regex.json" to
                        """[{"name":"好","pattern":"a","applyTo":["input","output"]},""" +
                        """{"name":"坏","pattern":"b","applyTo":["explode"]},""" +
                        """{"name":"空","pattern":"c","applyTo":[]}]""",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals(listOf("好"), bundle.content.regex.map { it.name })
        assertEquals(2, bundle.warnings.size)
    }

    @Test
    fun `script 节读取成功`() {
        val bytes =
            zipOf(
                mapOf(
                    "manifest.json" to """{"id":"demo","name":"演示包","script":"script.js"}""",
                    "script.js" to "tavern.log('hi');",
                ),
            )
        val bundle = RulePackParser.parseZip(bytes)
        assertEquals("tavern.log('hi');", bundle.content.scriptSource)
    }

    @Test
    fun `manifest 声明 script 但 zip 缺失该文件则拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(
                zipOf(mapOf("manifest.json" to """{"id":"demo","name":"x","script":"script.js"}""")),
            )
        }
    }

    @Test
    fun `manifest script 含路径则拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(
                zipOf(
                    mapOf(
                        "manifest.json" to """{"id":"demo","name":"x","script":"../evil.js"}""",
                        "script.js" to "x",
                    ),
                ),
            )
        }
    }

    // ---- 宿主层交互声明（P3 通用层去产品化，可选字段）----

    @Test
    fun `无宿主层选择器字段的存量包照常解析（向后兼容）`() {
        val bundle = RulePackParser.parseZip(zipOf(mapOf("manifest.json" to validManifest)))
        assertEquals(emptyList<String>(), bundle.manifest.htmlHostSelectors)
        assertEquals(emptyList<String>(), bundle.manifest.htmlHostFullscreenSelectors)
    }

    @Test
    fun `宿主层选择器声明合法时解析成功`() {
        val bundle =
            RulePackParser.parseZip(
                zipOf(
                    mapOf(
                        "manifest.json" to
                            """{"id":"demo","name":"x","type":"extension",""" +
                            """"htmlHostSelectors":["#root-a","#root-b"],""" +
                            """"htmlHostFullscreenSelectors":[".modal-a","#panel.is-open .panel"]}""",
                    ),
                ),
            )
        assertEquals(listOf("#root-a", "#root-b"), bundle.manifest.htmlHostSelectors)
        assertEquals(listOf(".modal-a", "#panel.is-open .panel"), bundle.manifest.htmlHostFullscreenSelectors)
    }

    @Test
    fun `宿主层选择器含引号反引号尖括号换行则拒绝`() {
        listOf(
            "a'b",
            "a`b",
            "<img src=x>",
            "a\nb",
        ).forEach { bad ->
            val manifest =
                """{"id":"demo","name":"x","htmlHostSelectors":["#ok","${escapeJson(bad)}"]}"""
            val thrown =
                assertThrows(IllegalArgumentException::class.java) {
                    RulePackParser.parseZip(zipOf(mapOf("manifest.json" to manifest)))
                }
            assertTrue("拒绝原因应指明字段：${escapeJson(bad)}", thrown.message!!.contains("htmlHostSelectors"))
        }
    }

    @Test
    fun `宿主层选择器超限拒绝`() {
        val tooMany = (1..65).joinToString(",", prefix = "[", postfix = "]") { "\".m$it\"" }
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(
                zipOf(
                    mapOf(
                        "manifest.json" to """{"id":"demo","name":"x","htmlHostFullscreenSelectors":$tooMany}""",
                    ),
                ),
            )
        }
        val tooLong = "a".repeat(257)
        assertThrows(IllegalArgumentException::class.java) {
            RulePackParser.parseZip(
                zipOf(
                    mapOf(
                        "manifest.json" to """{"id":"demo","name":"x","htmlHostSelectors":["$tooLong"]}""",
                    ),
                ),
            )
        }
    }

    /** 测试清单里的选择器要进 JSON 字符串：换行转义、其余原样 */
    private fun escapeJson(raw: String): String = raw.replace("\n", "\\n")
}
