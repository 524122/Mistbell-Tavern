package com.mistbell.tavern.android.data.extensionpack

import android.util.Log
import com.mistbell.tavern.android.data.local.dao.ExtensionPackDao
import com.mistbell.tavern.android.data.local.entity.ExtensionPackEntity
import com.mistbell.tavern.android.data.rulepack.RulePackManifest
import com.mistbell.tavern.android.data.rulepack.RulePackParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 宿主层交互选择器的字符集校验（P3 通用层去产品化，EXTENSION_PLATFORM_DESIGN.md §3）。
 *
 * 为什么是白名单：这两组选择器会被拼进宿主层壳 HTML 的 `<script>` 里（loadDataWithBaseURL
 * 的字符串装配），是潜在的脚本/标记注入点——虽然装配侧还会逐条过滤，解析侧仍从源头拒绝
 * 一切安全字符集之外的声明（与 provides/permissions 同一「从严」惯例，非法导入拒）。
 * 允许集覆盖类/ID/标签、后代与兄弟组合符、伪类与未加引号的属性选择器；引号、反引号、
 * 尖括号、换行、反斜杠等一律不在集内（子代组合符 `>` 同样不收——用后代空格表达）。
 */
object HtmlHostSelectorPolicy {
    /** 单条选择器长度上限（壳 HTML 体积防御；正常声明是 `#id.class` 量级） */
    const val MAX_SELECTOR_CHARS = 256

    /** 单个字段条数上限（跨包聚合另有快照侧上限，见 HtmlHostSelectorsProvider） */
    const val MAX_SELECTORS_PER_FIELD = 64

    /** CSS 选择器安全字符集：字母/数字与 `-_#. ,:()[]=*~+`（空格即后代组合符） */
    val SAFE_SELECTOR = Regex("^[A-Za-z0-9_#.,:()\\[\\]=*~+\\- ]{1,$MAX_SELECTOR_CHARS}$")

    /** 单条声明是否合法（解析器整包拒绝用；提供者/壳装配侧用它做防御性过滤） */
    fun isValid(raw: String): Boolean = raw.trim().isNotEmpty() && SAFE_SELECTOR.matches(raw.trim())
}

/**
 * 宿主层触摸穿透选择器快照（P3 通用层去产品化）：生效选择器 = 已启用扩展包声明的
 * `htmlHostSelectors`（区域矩形）∪ `htmlHostFullscreenSelectors`（全屏模态）。
 *
 * 通用层的宿主层壳文档（HtmlHostLayer）不再写死任何具体卡片的选择器——苍玄界卡片那组
 * `cx-` 选择器随本机制迁入内置兼容包 tavernhelper-compat 的 manifest.json，用户无感。
 *
 * 与 ExtensionPreloadProvider 同款「Room Flow 收集 + 快照只读内存」模式：包启停/覆盖安装
 * 即失效重算（缓存键 = 启用包 (id, contentHash) 有序列表），HtmlHostLayer 在主线程装配时
 * 只读 [snapshot]——manifest 解析只发生在 [start] 的 IO 协程收集侧，主线程永不阻塞
 * （选择器没有 DB 列可走——Room schema 不动——落盘的 manifest.json 是唯一真相，读盘同键缓存）。
 */
object HtmlHostSelectorsProvider {
    /** 一份宿主层交互声明：区域矩形选择器 + 全屏模态选择器 */
    data class Selectors(
        val regions: List<String>,
        val fullscreen: List<String>,
    )

    /** 缓存条目：键 = 启用包的有序 (id, contentHash) 列表；值 = 聚合去重后的选择器 */
    data class CacheEntry(
        val key: List<Pair<String, String>>,
        val selectors: Selectors,
    )

    @Volatile
    private var cache: CacheEntry = CacheEntry(key = emptyList(), selectors = Selectors(emptyList(), emptyList()))

    private val started = AtomicBoolean(false)

    private val json =
        Json {
            ignoreUnknownKeys = true
        }

    /** 当前生效选择器快照（只读内存；宿主层壳文档装配时同步取，宁缺一帧不可阻塞装配） */
    fun snapshot(): Selectors = cache.selectors

    /** 参与聚合的包（纯函数）：只认启用包，loadingOrder 升序、同序按 id 稳定排序 */
    internal fun selectorPacks(packs: List<ExtensionPackEntity>): List<ExtensionPackEntity> =
        packs
            .filter { it.enabled }
            .sortedWith(compareBy({ it.loadingOrder }, { it.id }))

    /** 聚合决策（纯函数，JVM 单测锁定）：键未变复用旧条目（零 IO），键变化按序重读并去重合并 */
    internal fun buildCache(
        packs: List<ExtensionPackEntity>,
        previous: CacheEntry,
        readSelectors: (ExtensionPackEntity) -> Selectors?,
    ): CacheEntry {
        val ordered = selectorPacks(packs)
        val key = ordered.map { it.id to it.contentHash }
        if (key == previous.key) return previous
        val regions = LinkedHashSet<String>()
        val fullscreen = LinkedHashSet<String>()
        ordered.mapNotNull(readSelectors).forEach { s ->
            s.regions.forEach(regions::add)
            s.fullscreen.forEach(fullscreen::add)
        }
        return CacheEntry(
            key = key,
            selectors =
                Selectors(
                    regions = regions.toList().take(MAX_SELECTORS),
                    fullscreen = fullscreen.toList().take(MAX_SELECTORS),
                ),
        )
    }

    /**
     * 从 filesDir 读单包落盘 manifest 的交互声明（注入 readSelectors 的生产实现）：
     * 逐条过 [HtmlHostSelectorPolicy] 防御性过滤（非法条目跳过并告警，绝不让坏声明拖垮装配）；
     * 缺文件/解析失败/未声明一律返回 null（该包不参与聚合）。
     */
    internal fun readSelectorsFromDisk(
        filesRoot: File,
        pack: ExtensionPackEntity,
    ): Selectors? =
        runCatching {
            val dir = ExtensionPackStore.packDir(filesRoot, pack.id)
            val manifest =
                json.decodeFromString<RulePackManifest>(
                    File(dir, RulePackParser.MANIFEST_FILE).readText(),
                )
            Selectors(
                regions = sanitize(manifest.htmlHostSelectors, "htmlHostSelectors", pack.id),
                fullscreen = sanitize(manifest.htmlHostFullscreenSelectors, "htmlHostFullscreenSelectors", pack.id),
            )
        }.onFailure {
            Log.w(TAG, "扩展包「${pack.id}」宿主层选择器读取失败，本包跳过：${it.message}")
        }.getOrNull()

    /** 防御性过滤：空白过滤 + 字符集校验（解析器已整包拒绝非法声明，这里兜底运行期旧数据） */
    private fun sanitize(
        raws: List<String>,
        field: String,
        packId: String,
    ): List<String> =
        raws
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { raw ->
                HtmlHostSelectorPolicy.isValid(raw).also { ok ->
                    if (!ok) Log.w(TAG, "扩展包「$packId」$field 含非法选择器，已跳过：$raw")
                }
            }

    /**
     * 启动常驻收集（幂等）：应用容器在 registerBuiltinExtensions 时调用（与
     * ExtensionPreloadProvider / NetworkAllowlistProvider.start 并排）。
     */
    fun start(
        filesRoot: File,
        daoProvider: () -> ExtensionPackDao,
    ) {
        if (!started.compareAndSet(false, true)) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            daoProvider().observeEnabled().collect { packs ->
                onPacksChanged(packs) { pack -> readSelectorsFromDisk(filesRoot, pack) }
            }
        }
    }

    /** Flow 发射入口（可测）：键变化才重算，同键零 IO（@Synchronized 理由同 ExtensionPreloadProvider） */
    @Synchronized
    internal fun onPacksChanged(
        packs: List<ExtensionPackEntity>,
        readSelectors: (ExtensionPackEntity) -> Selectors?,
    ) {
        cache = buildCache(packs, cache, readSelectors)
    }

    private const val TAG = "HtmlHostSelectors"

    /** 快照侧跨包聚合上限（壳 HTML 体积防御；单字段声明上限见 HtmlHostSelectorPolicy） */
    private const val MAX_SELECTORS = 64
}
