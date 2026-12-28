package dev.j3pf.rp.data.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection

@ConstructedBy(RpDatabaseConstructor::class)
@Database(
    entities = [
        MachineEntity::class,
        AgentEntity::class,
        PromptEntity::class,
        ChatRecordEntity::class,
        OutboxEntity::class,
        DedupEntity::class,
        AgentDraftEntity::class,
        HeldDraftEntity::class,
        AgentSeenEntity::class,
        AgentQueuedMessageEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class RpDatabase : RoomDatabase() {
    abstract fun machines(): MachineDao

    abstract fun agents(): AgentDao

    abstract fun prompts(): PromptDao

    abstract fun chat(): ChatDao

    abstract fun outbox(): OutboxDao

    abstract fun dedup(): DedupDao

    abstract fun agentDrafts(): AgentDraftDao

    abstract fun heldDrafts(): HeldDraftDao

    abstract fun agentSeen(): AgentSeenDao

    abstract fun agentQueuedMessages(): AgentQueuedMessageDao

    companion object {
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.prepare("ALTER TABLE machines ADD COLUMN quotasJson TEXT DEFAULT NULL").use { it.step() }
                }
            }

        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(connection: SQLiteConnection) {
                    connection.prepare("ALTER TABLE agents ADD COLUMN theme TEXT DEFAULT NULL").use { it.step() }
                    connection.prepare("ALTER TABLE agents ADD COLUMN todoCompleted INTEGER NOT NULL DEFAULT 0").use { it.step() }
                    connection.prepare("ALTER TABLE agents ADD COLUMN todoTotal INTEGER NOT NULL DEFAULT 0").use { it.step() }
                    connection.prepare("ALTER TABLE agents ADD COLUMN activeTask TEXT DEFAULT NULL").use { it.step() }
                }
            }

        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(connection: SQLiteConnection) {
                    connection
                        .prepare(
                            "CREATE INDEX IF NOT EXISTS `index_chat_records_relayId_agentId_id` " +
                                "ON `chat_records` (`relayId`, `agentId`, `id`)",
                        ).use { it.step() }
                }
            }

        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(connection: SQLiteConnection) {
                    connection
                        .prepare(
                            "CREATE TABLE IF NOT EXISTS `agent_drafts` (" +
                                "`relayId` TEXT NOT NULL, " +
                                "`agentId` TEXT NOT NULL, " +
                                "`text` TEXT NOT NULL, " +
                                "`updatedAt` INTEGER NOT NULL, " +
                                "PRIMARY KEY(`relayId`, `agentId`))",
                        ).use { it.step() }
                    connection
                        .prepare(
                            "CREATE TABLE IF NOT EXISTS `held_drafts` (" +
                                "`clientMsgId` TEXT NOT NULL, " +
                                "`relayId` TEXT NOT NULL, " +
                                "`agentId` TEXT NOT NULL, " +
                                "`text` TEXT NOT NULL, " +
                                "`baselineUserMsgCount` INTEGER NOT NULL, " +
                                "`createdAt` INTEGER NOT NULL, " +
                                "`lost` INTEGER NOT NULL, " +
                                "PRIMARY KEY(`clientMsgId`))",
                        ).use { it.step() }
                    connection
                        .prepare(
                            "CREATE INDEX IF NOT EXISTS `index_held_drafts_relayId_agentId_createdAt` " +
                                "ON `held_drafts` (`relayId`, `agentId`, `createdAt`)",
                        ).use { it.step() }
                    connection
                        .prepare(
                            "CREATE TABLE IF NOT EXISTS `agent_seen_state` (" +
                                "`relayId` TEXT NOT NULL, " +
                                "`agentId` TEXT NOT NULL, " +
                                "`lastSeenSeq` INTEGER NOT NULL, " +
                                "`lastSeenDoneSeq` INTEGER NOT NULL, " +
                                "`lastSeenAt` INTEGER NOT NULL, " +
                                "PRIMARY KEY(`relayId`, `agentId`))",
                        ).use { it.step() }
                    connection
                        .prepare(
                            "CREATE TABLE IF NOT EXISTS `agent_queued_messages` (" +
                                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "`relayId` TEXT NOT NULL, " +
                                "`agentId` TEXT NOT NULL, " +
                                "`position` INTEGER NOT NULL, " +
                                "`text` TEXT NOT NULL, " +
                                "`createdAt` INTEGER NOT NULL)",
                        ).use { it.step() }
                    connection
                        .prepare(
                            "CREATE INDEX IF NOT EXISTS `index_agent_queued_messages_relayId_agentId_position` " +
                                "ON `agent_queued_messages` (`relayId`, `agentId`, `position`)",
                        ).use { it.step() }
                }
            }
    }
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object RpDatabaseConstructor : RoomDatabaseConstructor<RpDatabase> {
    // Room KMP 2.8.5 declares `abstract fun initialize(): T`; in Kotlin Multiplatform an
    // expect object must declare the abstract member so each actual supplies it.
    override fun initialize(): RpDatabase
}
