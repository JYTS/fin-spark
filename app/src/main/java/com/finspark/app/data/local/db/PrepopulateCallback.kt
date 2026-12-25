package com.finspark.app.data.local.db

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.finspark.app.domain.model.PresetCategories

/**
 * Synchronously seeds built-in expense and income categories on first database creation.
 * Synchronous SQL avoids cold-start and unit-test coroutine race conditions.
 */
class PrepopulateCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        seedDefaultCategories(db)
    }

    companion object {
        fun seedDefaultCategories(db: SupportSQLiteDatabase) {
            for (spec in PresetCategories.ALL) {
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO categories (name, type, iconKey, colorArgb, sortOrder, isArchived, isPeriodicFixedDefault)
                    VALUES (?, ?, ?, ?, ?, 0, ?)
                    """.trimIndent(),
                    arrayOf<Any>(
                        spec.name,
                        spec.type.dbValue,
                        spec.iconKey,
                        spec.colorArgb,
                        spec.sortOrder,
                        if (spec.isPeriodicFixedDefault) 1 else 0,
                    ),
                )
            }
        }
    }
}
