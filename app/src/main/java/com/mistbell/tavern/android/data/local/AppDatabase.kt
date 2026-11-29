package com.mistbell.tavern.android.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mistbell.tavern.android.data.local.dao.*
import com.mistbell.tavern.android.data.local.entity.*

@Database(
    entities = [
        CharacterEntity::class,
        SessionEntity::class,
        MessageEntity::class,
        MemoryEntity::class,
        WorldBookEntity::class,
        WorldBookEntryEntity::class,
        SettingsEntity::class,
        PendingSyncEntity::class,
        StructuredMemoryEntity::class,
        VectorMemoryEntity::class,
        ThemePackEntity::class,
        ApiConfigEntity::class,
        CustomPromptEntity::class,
        VectorSyncOutboxEntity::class,
        RulePackEntity::class,
        QuickReplyEntity::class,
        GlobalRegexRuleEntity::class,
        ExtensionPackEntity::class,
    ],
    version = 40,
    // schema 导出到 app/schemas/，Room 编译期校验 + 迁移测试基线（ROADMAP"防静默清库"）
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun characterDao(): CharacterDao

    abstract fun sessionDao(): SessionDao

    abstract fun messageDao(): MessageDao

    abstract fun worldBookDao(): WorldBookDao

    abstract fun settingsDao(): SettingsDao

    // M2 清创：MemoryDao 仅保留 deleteBySession/deleteAll（会话删除时的数据清理）
    abstract fun memoryDao(): MemoryDao

    abstract fun structuredMemoryDao(): StructuredMemoryDao

    abstract fun vectorMemoryDao(): VectorMemoryDao

    abstract fun vectorSyncOutboxDao(): VectorSyncOutboxDao

    abstract fun themePackDao(): ThemePackDao

    abstract fun apiConfigDao(): ApiConfigDao

    abstract fun customPromptDao(): CustomPromptDao

    abstract fun rulePackDao(): RulePackDao

    abstract fun quickReplyDao(): QuickReplyDao

    abstract fun globalRegexDao(): GlobalRegexDao

    abstract fun extensionPackDao(): ExtensionPackDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        // 修复5：各迁移实际执行的 SQL 提取为 internal 常量，迁移对象与 JVM 迁移对齐测试
        // （MigrationSchemaAlignmentTest）引用【同一份】常量——此前测试断言的是测试文件里
        // 手工拼接的 DDL 副本，迁移被改坏测试照样绿（自证恒真）。改迁移必须改这里，测试随之校验。

        internal val MIGRATION_3_4_SQL: List<String> =
            listOf(
                // DEFAULT 必须与 SessionEntity 的 @ColumnInfo(defaultValue = "0") 一致
                "ALTER TABLE sessions ADD COLUMN enable_long_term_memory INTEGER NOT NULL DEFAULT 0",
            )

        internal val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_3_4_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_4_5_SQL: List<String> =
            listOf(
                // 整表重建：session_id 不带 SQL 默认值（实体未声明 defaultValue），旧行以 '' 回填
                """
                CREATE TABLE IF NOT EXISTS memories_new (
                    id TEXT NOT NULL PRIMARY KEY,
                    owner_id TEXT NOT NULL,
                    character_id TEXT NOT NULL,
                    session_id TEXT NOT NULL,
                    layer TEXT NOT NULL,
                    type TEXT NOT NULL,
                    subject TEXT NOT NULL,
                    relation TEXT NOT NULL,
                    `object` TEXT NOT NULL,
                    content TEXT NOT NULL,
                    importance REAL NOT NULL,
                    stability REAL NOT NULL,
                    status TEXT NOT NULL,
                    access_count INTEGER NOT NULL,
                    tags TEXT NOT NULL,
                    aliases TEXT NOT NULL
                )
                """.trimIndent(),
                """
                INSERT INTO memories_new (
                    id, owner_id, character_id, session_id, layer, type, subject, relation,
                    `object`, content, importance, stability, status, access_count, tags, aliases
                )
                SELECT
                    id, owner_id, character_id, '', layer, type, subject, relation,
                    `object`, content, importance, stability, status, access_count, tags, aliases
                FROM memories
                """.trimIndent(),
                "DROP TABLE memories",
                "ALTER TABLE memories_new RENAME TO memories",
            )

        internal val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_4_5_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_5_6_SQL: List<String> =
            listOf(
                "ALTER TABLE sessions ADD COLUMN context_token_limit INTEGER NOT NULL DEFAULT 4096",
            )

        internal val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_5_6_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_6_7_SQL: List<String> =
            listOf(
                "ALTER TABLE sessions ADD COLUMN participant_character_ids_json TEXT NOT NULL DEFAULT ''",
            )

        internal val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_6_7_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_7_8_SQL: List<String> = emptyList()

        internal val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // 空迁移：仅版本号升级
                }
            }

        internal val MIGRATION_8_9_SQL: List<String> =
            listOf(
                // 性能索引（注意：短名——v14 修正为 Room 默认全列名）
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_updated ON sessions(owner_id, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_pinned ON sessions(owner_id, is_pinned, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_character ON sessions(owner_id, character_id, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_messages_session_created ON messages(session_id, created_at)",
                "CREATE INDEX IF NOT EXISTS index_messages_session_owner" +
                    " ON messages(session_id, owner_id, character_id)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_importance_created" +
                    " ON structured_memory(owner_id, importance, created_at)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_session" +
                    " ON structured_memory(owner_id, session_id, created_at)",
            )

        internal val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_8_9_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_9_10_SQL: List<String> =
            listOf(
                // T1 主题包：新建 theme_packs 表 + characters.theme_id
                """
                CREATE TABLE IF NOT EXISTS theme_packs (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    author TEXT NOT NULL,
                    version TEXT NOT NULL,
                    tokens_json TEXT NOT NULL,
                    background_file TEXT,
                    created_at TEXT NOT NULL
                )
                """.trimIndent(),
                "ALTER TABLE characters ADD COLUMN theme_id TEXT NOT NULL DEFAULT ''",
            )

        internal val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_9_10_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_10_11_SQL: List<String> =
            listOf(
                // 会话级主题
                "ALTER TABLE sessions ADD COLUMN theme_id TEXT NOT NULL DEFAULT ''",
            )

        internal val MIGRATION_10_11 =
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_10_11_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_11_12_SQL: List<String> =
            listOf(
                // 会话附加指令
                "ALTER TABLE sessions ADD COLUMN author_note TEXT NOT NULL DEFAULT ''",
            )

        internal val MIGRATION_11_12 =
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_11_12_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_12_13_SQL: List<String> =
            listOf(
                // F3-FTS 性能索引
                "CREATE INDEX IF NOT EXISTS index_messages_owner_character_created" +
                    " ON messages(owner_id, character_id, created_at)",
            )

        internal val MIGRATION_12_13 =
            object : Migration(12, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_12_13_SQL.forEach(db::execSQL)
                }
            }

        // v13→v14：修复索引名不匹配导致的升级崩溃（真机实证 2026-09）
        // MIGRATION_8_9 短名索引 ≠ 实体 @Index 默认全列名 → Room 校验要求索引全集合相等 → 崩溃
        internal val MIGRATION_13_14_SQL: List<String> =
            listOf(
                // messages
                "CREATE INDEX IF NOT EXISTS index_messages_session_id_created_at ON messages(session_id, created_at)",
                "CREATE INDEX IF NOT EXISTS index_messages_session_id_owner_id_character_id" +
                    " ON messages(session_id, owner_id, character_id)",
                "CREATE INDEX IF NOT EXISTS index_messages_owner_id_character_id_created_at" +
                    " ON messages(owner_id, character_id, created_at)",
                "DROP INDEX IF EXISTS index_messages_session_created",
                "DROP INDEX IF EXISTS index_messages_session_owner",
                "DROP INDEX IF EXISTS index_messages_owner_character_created",
                // sessions
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_updated_at ON sessions(owner_id, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_is_pinned_updated_at" +
                    " ON sessions(owner_id, is_pinned, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_character_id_updated_at" +
                    " ON sessions(owner_id, character_id, updated_at)",
                "DROP INDEX IF EXISTS index_sessions_owner_updated",
                "DROP INDEX IF EXISTS index_sessions_owner_pinned",
                "DROP INDEX IF EXISTS index_sessions_character",
                // structured_memory
                "CREATE INDEX IF NOT EXISTS index_structured_memory_owner_id_character_id" +
                    " ON structured_memory(owner_id, character_id)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_memory_type ON structured_memory(memory_type)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_importance ON structured_memory(importance)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_created_at ON structured_memory(created_at)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_owner_id_importance_created_at" +
                    " ON structured_memory(owner_id, importance, created_at)",
                "CREATE INDEX IF NOT EXISTS index_structured_memory_owner_id_session_id_created_at" +
                    " ON structured_memory(owner_id, session_id, created_at)",
                "DROP INDEX IF EXISTS index_structured_memory_importance_created",
                "DROP INDEX IF EXISTS index_structured_memory_session",
            )

        internal val MIGRATION_13_14 =
            object : Migration(13, 14) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_13_14_SQL.forEach(db::execSQL)
                }
            }

        // v14→v15：v13 创建的 owner_character_created 短名索引修正为实体默认名
        // （v14 修正了 v8_9 的短名索引但遗漏了 v13 新增的这个）
        internal val MIGRATION_14_15_SQL: List<String> =
            listOf(
                "CREATE INDEX IF NOT EXISTS index_messages_owner_id_character_id_created_at" +
                    " ON messages(owner_id, character_id, created_at)",
                "DROP INDEX IF EXISTS index_messages_owner_character_created",
            )

        internal val MIGRATION_14_15 =
            object : Migration(14, 15) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_14_15_SQL.forEach(db::execSQL)
                }
            }

        // v15→v16：消息窗口分页（getLatestBySession/getOlderBySession）的性能索引。
        // 索引名必须与 Room 默认命名（index_<表>_<列连缀>）完全一致，列名用反引号包裹——
        // 名字不一致会复现 v14 的 "Migration didn't properly handle" 升级崩溃
        internal val MIGRATION_15_16_SQL: List<String> =
            listOf(
                "CREATE INDEX IF NOT EXISTS index_messages_session_id_owner_id_character_id_created_at" +
                    " ON messages(`session_id`, `owner_id`, `character_id`, `created_at`)",
                "CREATE INDEX IF NOT EXISTS index_messages_owner_id_session_id_created_at" +
                    " ON messages(`owner_id`, `session_id`, `created_at`)",
            )

        internal val MIGRATION_15_16 =
            object : Migration(15, 16) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_15_16_SQL.forEach(db::execSQL)
                }
            }

        // v16→v17：会话模式骨架（MODES.md 决策：一次表达全部五档，未来加模式零迁移）。
        // 本批取值仅 classic|group（"narrator" 与④⑤档为骨架预留，界面不露出）；
        // DEFAULT 值必须与 SessionEntity 的 @ColumnInfo(defaultValue = "classic" / "") 逐字符一致
        internal val MIGRATION_16_17_SQL: List<String> =
            listOf(
                "ALTER TABLE sessions ADD COLUMN mode TEXT NOT NULL DEFAULT 'classic'",
                "ALTER TABLE sessions ADD COLUMN mode_config_json TEXT NOT NULL DEFAULT ''",
            )

        internal val MIGRATION_16_17 =
            object : Migration(16, 17) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_16_17_SQL.forEach(db::execSQL)
                }
            }

        // v17→v18：会话级「长期记忆开关 / 上下文长度」从"建会话时快照全局默认"改为
        // 三态覆盖位（null = 跟随全局，显式值压过全局——SETTINGS.md 分层原则的落地）。
        // SQLite 不支持改列可空性 → 整表重建；旧行的具体值一律保留（语义 = 用户已显式设置，
        // 与全局脱钩），只有新会话才以 null 享受"跟随全局"。
        // 列可空性/默认值必须与 SessionEntity 注解逐列一致（Room TableInfo 全量比对），
        // 索引在 DROP TABLE 后随之消失，必须按 Room 默认名重建（v14 事故教训）
        internal val MIGRATION_17_18_SQL: List<String> =
            listOf(
                """
                CREATE TABLE IF NOT EXISTS sessions_new (
                    id TEXT NOT NULL,
                    owner_id TEXT NOT NULL,
                    character_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    message_count INTEGER NOT NULL,
                    provider_id TEXT NOT NULL,
                    model_id TEXT NOT NULL,
                    world_book_id TEXT NOT NULL,
                    summary_json TEXT NOT NULL,
                    unread_count INTEGER NOT NULL DEFAULT 0,
                    is_pinned INTEGER NOT NULL DEFAULT 0,
                    pinned_at TEXT,
                    is_muted INTEGER NOT NULL DEFAULT 0,
                    enable_long_term_memory INTEGER,
                    context_token_limit INTEGER,
                    participant_character_ids_json TEXT NOT NULL DEFAULT '',
                    theme_id TEXT NOT NULL DEFAULT '',
                    author_note TEXT NOT NULL DEFAULT '',
                    mode TEXT NOT NULL DEFAULT 'classic',
                    mode_config_json TEXT NOT NULL DEFAULT '',
                    PRIMARY KEY(id, owner_id, character_id)
                )
                """.trimIndent(),
                """
                INSERT INTO sessions_new (
                    id, owner_id, character_id, title, created_at, updated_at, message_count,
                    provider_id, model_id, world_book_id, summary_json, unread_count, is_pinned,
                    pinned_at, is_muted, enable_long_term_memory, context_token_limit,
                    participant_character_ids_json, theme_id, author_note, mode, mode_config_json
                )
                SELECT
                    id, owner_id, character_id, title, created_at, updated_at, message_count,
                    provider_id, model_id, world_book_id, summary_json, unread_count, is_pinned,
                    pinned_at, is_muted, enable_long_term_memory, context_token_limit,
                    participant_character_ids_json, theme_id, author_note, mode, mode_config_json
                FROM sessions
                """.trimIndent(),
                "DROP TABLE sessions",
                "ALTER TABLE sessions_new RENAME TO sessions",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_updated_at ON sessions(owner_id, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_is_pinned_updated_at" +
                    " ON sessions(owner_id, is_pinned, updated_at)",
                "CREATE INDEX IF NOT EXISTS index_sessions_owner_id_character_id_updated_at" +
                    " ON sessions(owner_id, character_id, updated_at)",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_16_17 等既往迁移同型
        internal val MIGRATION_17_18 =
            object : Migration(17, 18) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_17_18_SQL.forEach(db::execSQL)
                }
            }

        // v18→v19：世界书条目新增 insert_position/depth 两列（插入位置功能此前只存在于 UI 表单，
        // 从未落库——v19 起 PromptBuilder 真正按位置/深度装配提示词）。
        // 纯加列迁移，列默认值须与 WorldBookEntryEntity 注解逐字符一致（Room TableInfo 比对）
        internal val MIGRATION_18_19_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN insert_position TEXT NOT NULL DEFAULT 'before_prompt'",
                "ALTER TABLE world_book_entries ADD COLUMN depth INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_16_17 等既往迁移同型
        internal val MIGRATION_18_19 =
            object : Migration(18, 19) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_18_19_SQL.forEach(db::execSQL)
                }
            }

        // v19→v20：世界书条目新增 probability 列（触发概率，对齐酒馆——此前导入时被当未映射字段丢弃）。
        // 纯加列迁移，列默认值须与 WorldBookEntryEntity 注解逐字符一致（Room TableInfo 比对）
        internal val MIGRATION_19_20_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN probability REAL NOT NULL DEFAULT 1",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_16_17 等既往迁移同型
        internal val MIGRATION_19_20 =
            object : Migration(19, 20) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_19_20_SQL.forEach(db::execSQL)
                }
            }

        // v20→v21：世界书条目新增 depth_role 列（@D 插入角色：system/user/assistant，对齐酒馆 role）。
        // 纯加列迁移，列默认值须与 WorldBookEntryEntity 注解逐字符一致（Room TableInfo 比对）
        internal val MIGRATION_20_21_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN depth_role TEXT NOT NULL DEFAULT 'system'",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_16_17 等既往迁移同型
        internal val MIGRATION_20_21 =
            object : Migration(20, 21) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_20_21_SQL.forEach(db::execSQL)
                }
            }

        // v21→v22：新增 API 配置表和自定义提示词表
        internal val MIGRATION_21_22_SQL: List<String> =
            listOf(
                // 创建 API 配置表
                """
                CREATE TABLE IF NOT EXISTS api_configs (
                    id TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    apiUrl TEXT NOT NULL,
                    apiKey TEXT NOT NULL,
                    model TEXT NOT NULL,
                    isDefault INTEGER NOT NULL,
                    lastTestStatus TEXT NOT NULL,
                    lastTestTime INTEGER NOT NULL,
                    sortOrder INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent(),
                // 创建自定义提示词表
                """
                CREATE TABLE IF NOT EXISTS custom_prompts (
                    id TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    content TEXT NOT NULL,
                    type TEXT NOT NULL,
                    position TEXT NOT NULL,
                    isEnabled INTEGER NOT NULL,
                    priority INTEGER NOT NULL,
                    tags TEXT NOT NULL,
                    description TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent(),
                // 为 API 配置表创建索引
                "CREATE INDEX IF NOT EXISTS index_api_configs_isDefault ON api_configs(isDefault)",
                "CREATE INDEX IF NOT EXISTS index_api_configs_sortOrder ON api_configs(sortOrder)",
                // 为自定义提示词表创建索引
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_type ON custom_prompts(type)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_position ON custom_prompts(position)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_isEnabled ON custom_prompts(isEnabled)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_priority ON custom_prompts(priority)",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_21_22 =
            object : Migration(21, 22) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_21_22_SQL.forEach(db::execSQL)
                }
            }

        // v22→v23：api_configs 增加接口类型（type）与 1M 上下文开关（context1m）两列
        internal val MIGRATION_22_23_SQL: List<String> =
            listOf(
                "ALTER TABLE api_configs ADD COLUMN type TEXT NOT NULL DEFAULT 'openai'",
                "ALTER TABLE api_configs ADD COLUMN context1m INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_22_23 =
            object : Migration(22, 23) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_22_23_SQL.forEach(db::execSQL)
                }
            }

        // v23→v24：流式传输开关从全局 settings 下沉到每张 API 配置卡。
        // 迁移时沿用旧全局开关，避免已有用户的流式偏好被静默改变。
        internal val MIGRATION_23_24_SQL: List<String> =
            listOf(
                "ALTER TABLE api_configs ADD COLUMN streamingEnabled INTEGER NOT NULL DEFAULT 1",
                "UPDATE api_configs SET streamingEnabled = CASE " +
                    "WHEN (SELECT value FROM settings WHERE `key` = 'streaming_enabled') = '0' " +
                    "THEN 0 ELSE 1 END",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_23_24 =
            object : Migration(23, 24) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_23_24_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_24_25_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN secondary_keys_json TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE world_book_entries ADD COLUMN sticky INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN cooldown INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN delay INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN group_name TEXT NOT NULL DEFAULT ''",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_24_25 =
            object : Migration(24, 25) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_24_25_SQL.forEach(db::execSQL)
                }
            }

        // v25→v26：完整 API 配置 JSON 文档。旧字段保留以便兼容历史代码，
        // 由 ApiConfigJson/SettingsRepository 在首次读取时生成并回填权威文档。
        internal val MIGRATION_25_26_SQL: List<String> =
            listOf(
                "ALTER TABLE api_configs ADD COLUMN config_json TEXT NOT NULL DEFAULT ''",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_25_26 =
            object : Migration(25, 26) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_25_26_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_26_27_SQL: List<String> =
            listOf(
                """
                CREATE TABLE IF NOT EXISTS api_configs_new (
                    id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    apiUrl TEXT NOT NULL,
                    apiKey TEXT NOT NULL,
                    model TEXT NOT NULL,
                    isDefault INTEGER NOT NULL,
                    lastTestStatus TEXT NOT NULL,
                    lastTestTime INTEGER NOT NULL,
                    sortOrder INTEGER NOT NULL,
                    type TEXT NOT NULL DEFAULT 'openai',
                    context1m INTEGER NOT NULL DEFAULT 0,
                    streamingEnabled INTEGER NOT NULL DEFAULT 1,
                    config_json TEXT NOT NULL DEFAULT '',
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(id)
                )
                """.trimIndent(),
                """
                INSERT INTO api_configs_new (
                    id, name, apiUrl, apiKey, model, isDefault, lastTestStatus, lastTestTime,
                    sortOrder, type, context1m, streamingEnabled, config_json, createdAt, updatedAt
                )
                SELECT id, name, apiUrl, apiKey, model, isDefault, lastTestStatus, lastTestTime,
                    sortOrder, type, context1m, streamingEnabled, config_json, createdAt, updatedAt
                FROM api_configs
                """.trimIndent(),
                "DROP TABLE api_configs",
                "ALTER TABLE api_configs_new RENAME TO api_configs",
                "CREATE INDEX IF NOT EXISTS index_api_configs_isDefault ON api_configs(isDefault)",
                "CREATE INDEX IF NOT EXISTS index_api_configs_sortOrder ON api_configs(sortOrder)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_type ON custom_prompts(type)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_position ON custom_prompts(position)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_isEnabled ON custom_prompts(isEnabled)",
                "CREATE INDEX IF NOT EXISTS index_custom_prompts_priority ON custom_prompts(priority)",
                "ALTER TABLE structured_memory ADD COLUMN vector_revision TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE messages ADD COLUMN vector_revision TEXT NOT NULL DEFAULT ''",
                "UPDATE structured_memory SET vector_revision = lower(hex(randomblob(16)))",
                "UPDATE messages SET vector_revision = lower(hex(randomblob(16)))",
                """
                CREATE TABLE IF NOT EXISTS vector_sync_outbox (
                    operation_id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    source_type TEXT NOT NULL,
                    owner_id TEXT NOT NULL,
                    session_id TEXT NOT NULL,
                    source_id TEXT NOT NULL,
                    vector_message_id TEXT NOT NULL,
                    operation TEXT NOT NULL,
                    source_revision TEXT NOT NULL,
                    content_type TEXT NOT NULL,
                    attempt_count INTEGER NOT NULL,
                    next_attempt_at INTEGER NOT NULL,
                    last_error TEXT,
                    created_at INTEGER NOT NULL
                )
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS " +
                    "index_vector_sync_outbox_source_type_owner_id_session_id_source_id_operation_id " +
                    "ON vector_sync_outbox(source_type, owner_id, session_id, source_id, operation_id)",
                "CREATE INDEX IF NOT EXISTS index_vector_sync_outbox_next_attempt_at_operation_id " +
                    "ON vector_sync_outbox(next_attempt_at, operation_id)",
                """
                INSERT INTO vector_sync_outbox (
                    source_type, owner_id, session_id, source_id, vector_message_id, operation,
                    source_revision, content_type, attempt_count, next_attempt_at, last_error, created_at
                )
                SELECT
                    'summary', owner_id, COALESCE(session_id, ''), CAST(id AS TEXT),
                    'structured_memory_' || id,
                    CASE WHEN importance >= 7 THEN 'UPSERT' ELSE 'DELETE' END,
                    vector_revision, 'summary', 0, 0, NULL, 0
                FROM structured_memory
                """.trimIndent(),
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_26_27 =
            object : Migration(26, 27) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    (MIGRATION_26_27_SQL + VECTOR_SYNC_TRIGGER_SQL).forEach(db::execSQL)
                }
            }

        // v27→v28：世界书触发语义对齐酒馆——selective/四态 selectiveLogic/caseSensitive/
        // matchWholeWords/scanDepth。nullable 列保留酒馆 null=跟随全局 语义；应用内 null 按关处理
        internal val MIGRATION_27_28_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN selective INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE world_book_entries ADD COLUMN selective_logic INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN case_sensitive INTEGER DEFAULT NULL",
                "ALTER TABLE world_book_entries ADD COLUMN match_whole_words INTEGER DEFAULT NULL",
                "ALTER TABLE world_book_entries ADD COLUMN scan_depth INTEGER DEFAULT NULL",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_27_28 =
            object : Migration(27, 28) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_27_28_SQL.forEach(db::execSQL)
                }
            }

        // v28→v29：世界书 ignoreBudget（预算豁免，对齐酒馆 ignore_budget）。
        // sticky 布尔→数值仅实体类型变化（SQLite 同为 INTEGER 亲和），无需 DDL
        internal val MIGRATION_28_29_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN ignore_budget INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_28_29 =
            object : Migration(28, 29) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_28_29_SQL.forEach(db::execSQL)
                }
            }

        // v29→v30：世界书分组竞争字段（对齐酒馆 groupWeight 默认 100 / groupOverride）
        internal val MIGRATION_29_30_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN group_weight INTEGER NOT NULL DEFAULT 100",
                "ALTER TABLE world_book_entries ADD COLUMN group_override INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_29_30 =
            object : Migration(29, 30) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_29_30_SQL.forEach(db::execSQL)
                }
            }

        // v30→v31：世界书递归控制（exclude/prevent/delayUntilRecursion）与扫描面扩展（matchXxx）
        internal val MIGRATION_30_31_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN exclude_recursion INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN prevent_recursion INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN delay_until_recursion INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN match_persona_description INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN match_character_description INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE world_book_entries ADD COLUMN match_scenario INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_30_31 =
            object : Migration(30, 31) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_30_31_SQL.forEach(db::execSQL)
                }
            }

        // v31→v32：世界书 timed effects 会话级持久化（对齐酒馆 chat_metadata.timedWorldInfo）+
        // 条目按角色过滤（characterFilter 名字/标签/排除）
        internal val MIGRATION_31_32_SQL: List<String> =
            listOf(
                "ALTER TABLE sessions ADD COLUMN wi_state_json TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE world_book_entries ADD COLUMN character_filter_names TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE world_book_entries ADD COLUMN character_filter_tags TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE world_book_entries ADD COLUMN character_filter_exclude INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_31_32 =
            object : Migration(31, 32) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_31_32_SQL.forEach(db::execSQL)
                }
            }

        // v32→v33：分组按匹配分选拔（useGroupScoring，三态 null=跟随全局）+
        // 作者注释深度化（author_note_depth/role，对齐酒馆 AN 的 IN_CHAT 深度插入）
        internal val MIGRATION_32_33_SQL: List<String> =
            listOf(
                "ALTER TABLE world_book_entries ADD COLUMN use_group_scoring INTEGER DEFAULT NULL",
                "ALTER TABLE sessions ADD COLUMN author_note_depth INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE sessions ADD COLUMN author_note_role INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_32_33 =
            object : Migration(32, 33) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_32_33_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_33_34_SQL: List<String> =
            listOf(
                "CREATE TABLE IF NOT EXISTS `rule_packs` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`author` TEXT NOT NULL, " +
                    "`version` TEXT NOT NULL, " +
                    "`loading_order` INTEGER NOT NULL DEFAULT 100, " +
                    "`enabled` INTEGER NOT NULL DEFAULT 1, " +
                    "`content_json` TEXT NOT NULL, " +
                    "`created_at` TEXT NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_16_17 等既往迁移同型
        internal val MIGRATION_33_34 =
            object : Migration(33, 34) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_33_34_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_34_35_SQL: List<String> =
            listOf(
                "CREATE TABLE IF NOT EXISTS `quick_replies` (" +
                    "`id` TEXT NOT NULL, " +
                    "`label` TEXT NOT NULL, " +
                    "`action` TEXT NOT NULL, " +
                    "`payload` TEXT NOT NULL, " +
                    "`order_index` INTEGER NOT NULL DEFAULT 0, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )

        internal val MIGRATION_34_35 =
            object : Migration(MIGRATION_33_34.endVersion, MIGRATION_33_34.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_34_35_SQL.forEach(db::execSQL)
                }
            }

        internal val MIGRATION_35_36_SQL: List<String> =
            listOf(
                "CREATE TABLE IF NOT EXISTS `global_regex_rules` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`find_regex` TEXT NOT NULL, " +
                    "`replace_string` TEXT NOT NULL, " +
                    "`disabled` INTEGER NOT NULL DEFAULT 0, " +
                    "`placement_json` TEXT NOT NULL DEFAULT '[2]', " +
                    "`trim_strings_json` TEXT NOT NULL DEFAULT '[]', " +
                    "`markdown_only` INTEGER NOT NULL DEFAULT 0, " +
                    "`prompt_only` INTEGER NOT NULL DEFAULT 0, " +
                    "`run_on_edit` INTEGER NOT NULL DEFAULT 0, " +
                    "`min_depth` INTEGER DEFAULT NULL, " +
                    "`max_depth` INTEGER DEFAULT NULL, " +
                    "`sort_order` INTEGER NOT NULL DEFAULT 0, " +
                    "`created_at` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`id`))",
            )

        internal val MIGRATION_35_36 =
            object : Migration(MIGRATION_34_35.endVersion, MIGRATION_34_35.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_35_36_SQL.forEach(db::execSQL)
                }
            }

        // v36→v37：扩展包管理平面（EXTENSION_PLATFORM_DESIGN.md P1）。新建 extension_packs 表
        // 存 manifest 元数据 + 权限确认/启停状态（内容文件落 filesDir，不入库）。
        // 列默认值与 GlobalRegexRuleEntity v36 同型：实体 Kotlin 默认值不写 @ColumnInfo(defaultValue)，
        // Room 校验容忍库侧默认值（rule_packs/global_regex_rules 先例），DDL 默认值仅为手工排查便利
        internal val MIGRATION_36_37_SQL: List<String> =
            listOf(
                "CREATE TABLE IF NOT EXISTS `extension_packs` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`author` TEXT NOT NULL, " +
                    "`version` TEXT NOT NULL, " +
                    "`loading_order` INTEGER NOT NULL DEFAULT 100, " +
                    "`permissions_json` TEXT NOT NULL DEFAULT '[]', " +
                    "`has_preload` INTEGER NOT NULL DEFAULT 0, " +
                    "`has_hooks` INTEGER NOT NULL DEFAULT 0, " +
                    "`enabled` INTEGER NOT NULL DEFAULT 0, " +
                    "`permissions_confirmed` INTEGER NOT NULL DEFAULT 0, " +
                    "`content_hash` TEXT NOT NULL DEFAULT '', " +
                    "`installed_at` TEXT NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )

        @Suppress("MagicNumber") // 起止版本号即迁移语义本体，与 MIGRATION_35_36 等既往迁移同型
        internal val MIGRATION_36_37 =
            object : Migration(MIGRATION_35_36.endVersion, MIGRATION_35_36.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_36_37_SQL.forEach(db::execSQL)
                }
            }

        // v37→v38：P2 门面预注入（EXTENSION_PLATFORM_DESIGN.md §5）。extension_packs 追加
        // provides_json（提供者互斥声明）与 is_builtin（官方内置包种子标记）两列。
        // 必须走迁移而非就地改 37：「未发布可就地改」只对从未在任何设备跑过的 schema 成立——
        // P1 构建已装机（旧 37 identityHash），同版本号改表 Room 校验
        // "Room cannot verify the data integrity" 直接崩（T1 实测）。纯加列迁移，
        // 列默认值对齐实体 Kotlin 默认值（实体未声明 @ColumnInfo(defaultValue)，Room 容忍库侧默认值）
        internal val MIGRATION_37_38_SQL: List<String> =
            listOf(
                "ALTER TABLE extension_packs ADD COLUMN provides_json TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE extension_packs ADD COLUMN is_builtin INTEGER NOT NULL DEFAULT 0",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_37_38 =
            object : Migration(MIGRATION_36_37.endVersion, MIGRATION_36_37.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_37_38_SQL.forEach(db::execSQL)
                }
            }

        // v38→v39：主题渲染引擎（M4/M6，THEME_FRAMEWORK_DESIGN.md §3.2）。theme_packs 追加
        // capabilities（cosmetic|layout 能力声明）与 template_version（目标模板版本，v0 冻结为 1）两列。
        // 必须走迁移而非就地改 38：schema 纪律「绝不原地改」（MIGRATION_37_38 同款教训）。
        // 纯加列迁移，DDL 默认值与 ThemePackEntity 的 @ColumnInfo(defaultValue) 逐字符一致，
        // 存量 cosmetic 包升级后默认值即正确语义、行为不变。
        internal val MIGRATION_38_39_SQL: List<String> =
            listOf(
                "ALTER TABLE theme_packs ADD COLUMN capabilities TEXT NOT NULL DEFAULT 'cosmetic'",
                "ALTER TABLE theme_packs ADD COLUMN template_version INTEGER NOT NULL DEFAULT 1",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_38_39 =
            object : Migration(MIGRATION_37_38.endVersion, MIGRATION_37_38.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_38_39_SQL.forEach(db::execSQL)
                }
            }

        // v39→v40：事实生命周期。structured_memory 追加 status / fact_key / superseded_by / edit_locked。
        // 存量行默认 active、无键、未锁定，行为与升级前一致，直到新的抽取按键作废旧条。
        // 摘要触发器的函数体要改（UPSERT 还看 status），CREATE IF NOT EXISTS 不会替换旧函数体，所以先 DROP。
        internal val MIGRATION_39_40_SQL: List<String> =
            listOf(
                "ALTER TABLE structured_memory ADD COLUMN status TEXT NOT NULL DEFAULT 'active'",
                "ALTER TABLE structured_memory ADD COLUMN fact_key TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE structured_memory ADD COLUMN superseded_by INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE structured_memory ADD COLUMN edit_locked INTEGER NOT NULL DEFAULT 0",
                "CREATE INDEX IF NOT EXISTS `index_structured_memory_owner_id_session_id_status` " +
                    "ON `structured_memory` (`owner_id`, `session_id`, `status`)",
            )

        @Suppress("MagicNumber")
        internal val MIGRATION_39_40 =
            object : Migration(MIGRATION_38_39.endVersion, MIGRATION_38_39.endVersion + 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_39_40_SQL.forEach(db::execSQL)
                    db.execSQL("DROP TRIGGER IF EXISTS structured_memory_vector_insert")
                    db.execSQL("DROP TRIGGER IF EXISTS structured_memory_vector_update")
                    VECTOR_SYNC_TRIGGER_SQL.forEach(db::execSQL)
                }
            }

        /**
         * 全部已登记的迁移，按版本升序——生产库（[getInstance]）与迁移测试共用的唯一清单。
         *
         * 只往末尾追加：不移除既有迁移（存量用户可能停在任意旧版本），测试也不要另抄一份。
         * 前车之鉴：MigrationDataIntegrityTest 曾手抄到 35→36 为止，之后四版没补，测试连续数周
         * 失败而无人发现（当时 CI 没跑 androidTest）。链的连续性与终点版本由 JVM 单测
         * MigrationChainContinuityTest 断言。
         */
        internal val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
                MIGRATION_21_22,
                MIGRATION_22_23,
                MIGRATION_23_24,
                MIGRATION_24_25,
                MIGRATION_25_26,
                MIGRATION_26_27,
                MIGRATION_27_28,
                MIGRATION_28_29,
                MIGRATION_29_30,
                MIGRATION_30_31,
                MIGRATION_31_32,
                MIGRATION_32_33,
                MIGRATION_33_34,
                MIGRATION_34_35,
                MIGRATION_35_36,
                MIGRATION_36_37,
                MIGRATION_37_38,
                MIGRATION_38_39,
                MIGRATION_39_40,
            )

        internal val vectorSyncCallback =
            object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    VECTOR_SYNC_TRIGGER_SQL.forEach(db::execSQL)
                }
            }

        @Suppress("SpreadOperator") // Room 的 addMigrations 是 vararg，清单只在库打开时展开一次
        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tavern.db",
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .addCallback(vectorSyncCallback)
                    // 不移除上面的任何迁移，也不加 fallbackToDestructiveMigration：
                    // 遇到未覆盖的版本 Room 会直接抛 IllegalStateException（明确失败），
                    // 而不是静默清空用户数据（ROADMAP"防静默清库"）。
                    .build()
                    .also { instance = it }
            }
        }
    }
}
