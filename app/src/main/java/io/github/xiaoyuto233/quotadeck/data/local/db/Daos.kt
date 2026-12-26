package io.github.xiaoyuto233.quotadeck.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Transaction
    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, createdAtEpochMs ASC")
    fun observeAccountsWithQuotas(): Flow<List<AccountWithQuotaEntities>>

    @Query("SELECT * FROM accounts WHERE id = :accountId LIMIT 1")
    suspend fun getById(accountId: String): AccountEntity?

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, createdAtEpochMs ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM accounts")
    suspend fun getMaxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :accountId")
    suspend fun deleteById(accountId: String)

    @Query("UPDATE accounts SET sortOrder = :sortOrder WHERE id = :accountId")
    suspend fun updateSortOrder(accountId: String, sortOrder: Int)

    @Query(
        """
        UPDATE accounts
        SET lastFetchStatus = :status,
            lastErrorCode = :errorCode,
            lastErrorMessage = :errorMessage,
            lastUpdatedAtEpochMs = :updatedAt
        WHERE id = :accountId
        """,
    )
    suspend fun updateFetchStatus(
        accountId: String,
        status: String,
        errorCode: String?,
        errorMessage: String?,
        updatedAt: Long,
    )
}

@Dao
interface QuotaItemDao {
    @Query("DELETE FROM quota_items WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<QuotaItemEntity>)

    @Transaction
    suspend fun replaceForAccount(accountId: String, items: List<QuotaItemEntity>) {
        deleteForAccount(accountId)
        if (items.isNotEmpty()) {
            insertAll(items)
        }
    }
}

@Dao
interface CustomScriptDao {
    @Query("SELECT * FROM custom_scripts ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<CustomScriptEntity>>

    @Query("SELECT * FROM custom_scripts ORDER BY updatedAtEpochMs DESC")
    suspend fun getAll(): List<CustomScriptEntity>

    @Query("SELECT * FROM custom_scripts WHERE id = :scriptId LIMIT 1")
    suspend fun getById(scriptId: String): CustomScriptEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(script: CustomScriptEntity)

    @Query("DELETE FROM custom_scripts WHERE id = :scriptId")
    suspend fun deleteById(scriptId: String)
}
