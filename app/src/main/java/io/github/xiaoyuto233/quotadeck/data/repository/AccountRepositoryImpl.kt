package io.github.xiaoyuto233.quotadeck.data.repository

import androidx.room.withTransaction
import io.github.xiaoyuto233.quotadeck.data.local.db.AccountDao
import io.github.xiaoyuto233.quotadeck.data.local.db.AccountEntity
import io.github.xiaoyuto233.quotadeck.data.local.db.QuotaDeckDatabase
import io.github.xiaoyuto233.quotadeck.data.local.db.QuotaItemDao
import io.github.xiaoyuto233.quotadeck.data.local.db.QuotaItemEntity
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialVault
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepositoryImpl @Inject constructor(
    private val database: QuotaDeckDatabase,
    private val accountDao: AccountDao,
    private val quotaItemDao: QuotaItemDao,
    private val credentialVault: CredentialVault,
) : AccountRepository {

    override fun observeAccountsWithQuotas(): Flow<List<AccountWithQuotas>> =
        accountDao.observeAccountsWithQuotas().map { list -> list.map { it.toDomain() } }

    override suspend fun getAccount(accountId: String): Account? =
        accountDao.getById(accountId)?.toDomain()

    override suspend fun getAllAccounts(): List<Account> =
        accountDao.getAll().map { it.toDomain() }

    override suspend fun getCredentials(accountId: String): CredentialPayload? =
        credentialVault.load(accountId)

    override suspend fun saveAccount(account: Account, credentials: CredentialPayload) {
        val existing = accountDao.getById(account.id)
        val sortOrder = existing?.sortOrder ?: (accountDao.getMaxSortOrder() + 1)
        val entity = AccountEntity.fromDomain(account.copy(sortOrder = sortOrder))
        credentialVault.save(account.id, credentials)
        accountDao.upsert(entity)
    }

    override suspend fun deleteAccount(accountId: String) {
        accountDao.deleteById(accountId)
        credentialVault.delete(accountId)
    }

    override suspend fun updateSortOrders(orderedAccountIds: List<String>) {
        database.withTransaction {
            orderedAccountIds.forEachIndexed { index, accountId ->
                accountDao.updateSortOrder(accountId, index)
            }
        }
    }

    override suspend fun recordFetchSuccess(
        accountId: String,
        items: List<QuotaItem>,
        fetchedAtEpochMs: Long,
    ) {
        database.withTransaction {
            quotaItemDao.replaceForAccount(
                accountId = accountId,
                items = items.mapIndexed { index, item ->
                    QuotaItemEntity.fromDomain(accountId, item, index)
                },
            )
            accountDao.updateFetchStatus(
                accountId = accountId,
                status = FetchStatus.SUCCESS.name,
                errorCode = null,
                errorMessage = null,
                updatedAt = fetchedAtEpochMs,
            )
        }
    }

    override suspend fun recordFetchFailure(
        accountId: String,
        status: FetchStatus,
        errorCode: String,
        errorMessage: String,
        fetchedAtEpochMs: Long,
        clearCachedQuotas: Boolean,
    ) {
        database.withTransaction {
            if (clearCachedQuotas) {
                quotaItemDao.deleteForAccount(accountId)
            }
            accountDao.updateFetchStatus(
                accountId = accountId,
                status = status.name,
                errorCode = errorCode,
                errorMessage = errorMessage,
                updatedAt = fetchedAtEpochMs,
            )
        }
    }
}
