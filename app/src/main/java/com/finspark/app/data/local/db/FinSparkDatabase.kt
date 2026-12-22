package com.finspark.app.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        TagEntity::class,
        TransactionTagEntity::class,
        AiReportEntity::class,
        AiChatMessageEntity::class,
        PendingCaptureEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class FinSparkDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun transactionDao(): TransactionDao
    abstract fun backupDao(): BackupDao
    abstract fun aiChatDao(): AiChatDao
    abstract fun aiReportDao(): AiReportDao
    abstract fun pendingCaptureDao(): PendingCaptureDao

    companion object {
        const val DATABASE_NAME: String = "finspark.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_captures` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `externalId` TEXT NOT NULL,
                        `contentFingerprint` TEXT NOT NULL,
                        `sourceAppPackage` TEXT NOT NULL,
                        `sourceAppLabel` TEXT NOT NULL,
                        `captureSource` TEXT NOT NULL,
                        `amountCents` INTEGER NOT NULL,
                        `type` TEXT NOT NULL,
                        `suggestedCategoryId` INTEGER,
                        `note` TEXT NOT NULL,
                        `rawTitle` TEXT NOT NULL,
                        `rawContent` TEXT NOT NULL,
                        `occurredAt` INTEGER NOT NULL,
                        `capturedAt` INTEGER NOT NULL,
                        `parseEngine` TEXT NOT NULL,
                        `isSuspectedDuplicate` INTEGER NOT NULL,
                        `duplicateHint` TEXT,
                        `status` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_pending_captures_externalId` ON `pending_captures` (`externalId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_captures_contentFingerprint_capturedAt` ON `pending_captures` (`contentFingerprint`, `capturedAt`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_captures_status_capturedAt` ON `pending_captures` (`status`, `capturedAt`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_captures_type_amountCents_occurredAt` ON `pending_captures` (`type`, `amountCents`, `occurredAt`)",
                )
            }
        }

        fun create(context: Context): FinSparkDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                FinSparkDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .addCallback(PrepopulateCallback())
                .build()
    }
}
