package com.ninedroid.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ninedroid.app.data.local.dao.AgentProfileDao
import com.ninedroid.app.data.local.dao.ApiKeyDao
import com.ninedroid.app.data.local.dao.ChatDao
import com.ninedroid.app.data.local.dao.CustomToolDao
import com.ninedroid.app.data.local.dao.McpServerDao
import com.ninedroid.app.data.local.dao.NoteDao
import com.ninedroid.app.data.local.dao.ProviderDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.dao.RoutingLogDao
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.local.entity.NoteEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.local.entity.RoutingLogEntity

@Database(
    entities = [
        ProviderEntity::class,
        ApiKeyEntity::class,
        RouterGroupEntity::class,
        RouterGroupMemberEntity::class,
        AgentProfileEntity::class,
        ChatSessionEntity::class,
        MessageEntity::class,
        RoutingLogEntity::class,
        NoteEntity::class,
        CustomToolEntity::class,
        McpServerEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class NineDroidDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun apiKeyDao(): ApiKeyDao
    abstract fun routerGroupDao(): RouterGroupDao
    abstract fun agentProfileDao(): AgentProfileDao
    abstract fun chatDao(): ChatDao
    abstract fun routingLogDao(): RoutingLogDao
    abstract fun noteDao(): NoteDao
    abstract fun customToolDao(): CustomToolDao
    abstract fun mcpServerDao(): McpServerDao

    companion object {
        /** v1 → v2: biaya/budget/latensi, flag agent, pin & ringkasan sesi, lampiran, custom tool, MCP. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `providers` ADD COLUMN `inputPricePerM` REAL")
                db.execSQL("ALTER TABLE `providers` ADD COLUMN `outputPricePerM` REAL")

                db.execSQL("ALTER TABLE `api_keys` ADD COLUMN `avgLatencyMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `api_keys` ADD COLUMN `monthCostMicros` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `api_keys` ADD COLUMN `costMonth` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `api_keys` ADD COLUMN `budgetMicros` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `agent_profiles` ADD COLUMN `lightRouterGroupId` TEXT")
                db.execSQL("ALTER TABLE `agent_profiles` ADD COLUMN `confirmRiskyTools` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `agent_profiles` ADD COLUMN `allowedDomains` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `agent_profiles` ADD COLUMN `autoSummarize` INTEGER NOT NULL DEFAULT 1")

                db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `summary` TEXT")
                db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `summarizedCount` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachmentsJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `costMicros` INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `custom_tools` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, `method` TEXT NOT NULL, `urlTemplate` TEXT NOT NULL, " +
                        "`headersTemplate` TEXT NOT NULL, `bodyTemplate` TEXT NOT NULL, `paramsJson` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_tools_name` ON `custom_tools` (`name`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `mcp_servers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`url` TEXT NOT NULL, `headers` TEXT NOT NULL, `enabled` INTEGER NOT NULL, " +
                        "`toolsJson` TEXT NOT NULL, `lastSyncAt` INTEGER NOT NULL, `lastError` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        /**
         * Indeks teks penuh (FTS4) untuk pencarian isi pesan — jauh lebih cepat dari LIKE '%…%' pada ribuan pesan.
         * Sengaja dibuat di luar skema Room (tabel tambahan + trigger), jadi tidak perlu migrasi versi database
         * dan tidak bisa membuat aplikasi gagal dibuka bila perangkat tidak mendukung FTS (pencarian kembali ke LIKE).
         */
        object MessageSearchIndex : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                runCatching {
                    val exists = db.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name='messages_fts'").use { it.moveToFirst() }
                    if (exists) return
                    db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts` USING FTS4(`content` TEXT NOT NULL, content=`messages`)")
                    db.execSQL("CREATE TRIGGER IF NOT EXISTS fts_msg_bu BEFORE UPDATE ON `messages` BEGIN DELETE FROM `messages_fts` WHERE `docid`=OLD.`rowid`; END")
                    db.execSQL("CREATE TRIGGER IF NOT EXISTS fts_msg_bd BEFORE DELETE ON `messages` BEGIN DELETE FROM `messages_fts` WHERE `docid`=OLD.`rowid`; END")
                    db.execSQL("CREATE TRIGGER IF NOT EXISTS fts_msg_au AFTER UPDATE ON `messages` BEGIN INSERT INTO `messages_fts`(`docid`, `content`) VALUES (NEW.`rowid`, NEW.`content`); END")
                    db.execSQL("CREATE TRIGGER IF NOT EXISTS fts_msg_ai AFTER INSERT ON `messages` BEGIN INSERT INTO `messages_fts`(`docid`, `content`) VALUES (NEW.`rowid`, NEW.`content`); END")
                    db.execSQL("INSERT INTO `messages_fts`(`messages_fts`) VALUES('rebuild')")
                }
            }
        }

        fun build(context: Context): NineDroidDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NineDroidDatabase::class.java,
                "ninedroid.db"
            )
                .addMigrations(MIGRATION_1_2)
                .addCallback(MessageSearchIndex)
                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
    }
}
