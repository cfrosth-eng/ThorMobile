package com.example.thormobile

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [OutboxAudio::class, RavenMessageEntity::class, ObdOfflineQueueEntity::class],
    version = 4,
    exportSchema = false
)
abstract class ThorDatabase : RoomDatabase() {

    abstract fun outboxDao(): OutboxDao
    abstract fun ravenMessageDao(): RavenMessageDao
    abstract fun obdOfflineQueueDao(): ObdOfflineQueueDao

    companion object {
        @Volatile
        private var INSTANCE: ThorDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `raven_messages` (
                        `msgId` TEXT NOT NULL,
                        `folder` TEXT NOT NULL,
                        `sender` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `linksJson` TEXT NOT NULL,
                        `attachmentUri` TEXT NOT NULL,
                        `attachmentName` TEXT NOT NULL,
                        `attachmentMime` TEXT NOT NULL,
                        `stagedMediaId` TEXT NOT NULL,
                        `stagedExpiresUnix` INTEGER NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `timestampEt` TEXT NOT NULL,
                        `isRead` INTEGER NOT NULL,
                        `syncStatus` TEXT NOT NULL,
                        PRIMARY KEY(`msgId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `raven_messages` ADD COLUMN `attachmentsJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE `raven_messages` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `obd_offline_queue` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `vin` TEXT NOT NULL,
                        `faultTrigger` TEXT NOT NULL,
                        `freezeFrame` TEXT NOT NULL,
                        `moduleReportJson` TEXT NOT NULL,
                        `saveToDb` INTEGER NOT NULL,
                        `status` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): ThorDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ThorDatabase::class.java,
                    "thor_local_memory.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
