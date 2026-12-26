package io.github.xiaoyuto233.quotadeck.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class,
        QuotaItemEntity::class,
        CustomScriptEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class QuotaDeckDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun quotaItemDao(): QuotaItemDao
    abstract fun customScriptDao(): CustomScriptDao
}
