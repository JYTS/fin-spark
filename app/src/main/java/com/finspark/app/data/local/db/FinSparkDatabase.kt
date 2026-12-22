package com.finspark.app.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        TagEntity::class,
        TransactionTagEntity::class,
        AiReportEntity::class,
        AiChatMessageEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class FinSparkDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun transactionDao(): TransactionDao
    abstract fun backupDao(): BackupDao
    abstract fun aiChatDao(): AiChatDao
    abstract fun aiReportDao(): AiReportDao

    companion object {
        const val DATABASE_NAME: String = "finspark.db"

        fun create(context: Context): FinSparkDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                FinSparkDatabase::class.java,
                DATABASE_NAME,
            )
                .addCallback(PrepopulateCallback())
                .build()
    }
}
