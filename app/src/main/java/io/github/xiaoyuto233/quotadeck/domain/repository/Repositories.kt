package io.github.xiaoyuto233.quotadeck.domain.repository

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.AppLanguage
import io.github.xiaoyuto233.quotadeck.domain.model.AppSettings
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.model.DashboardSortMode
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow

interface AccountRepository {
    fun observeAccountsWithQuotas(): Flow<List<AccountWithQuotas>>
    suspend fun getAccount(accountId: String): Account?
    suspend fun getAllAccounts(): List<Account>
    suspend fun getCredentials(accountId: String): CredentialPayload?
    suspend fun saveAccount(account: Account, credentials: CredentialPayload)
    suspend fun deleteAccount(accountId: String)
    suspend fun updateSortOrders(orderedAccountIds: List<String>)
    suspend fun recordFetchSuccess(
        accountId: String,
        items: List<QuotaItem>,
        fetchedAtEpochMs: Long,
    )
    suspend fun recordFetchFailure(
        accountId: String,
        status: FetchStatus,
        errorCode: String,
        errorMessage: String,
        fetchedAtEpochMs: Long,
        clearCachedQuotas: Boolean,
    )
}

interface ScriptRepository {
    fun observeScripts(): Flow<List<CustomScript>>
    suspend fun getScript(scriptId: String): CustomScript?
    suspend fun getAllScripts(): List<CustomScript>
    suspend fun saveScript(script: CustomScript)
    suspend fun deleteScript(scriptId: String)
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setDynamicColor(enabled: Boolean)
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setSortMode(sortMode: DashboardSortMode)
}
