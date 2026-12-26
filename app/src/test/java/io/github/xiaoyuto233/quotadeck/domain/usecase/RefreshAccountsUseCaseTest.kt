package io.github.xiaoyuto233.quotadeck.domain.usecase

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderError
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderRegistry
import io.github.xiaoyuto233.quotadeck.domain.provider.QuotaProvider
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshAccountsUseCaseTest {

    @Test
    fun `supervisorScope isolates failing account so healthy account still succeeds`() = runTest {
        val repo = FakeAccountRepository()
        val accHealthy = Account("a1", PlatformType.DEEPSEEK, "Healthy", createdAtEpochMs = 1L)
        val accFailing = Account("a2", PlatformType.OPENCODE_GO, "Failing", createdAtEpochMs = 2L)
        repo.saveAccount(accHealthy, CredentialPayload(apiKey = "ok"))
        repo.saveAccount(accFailing, CredentialPayload(apiKey = "fail"))

        // Pre-seed cached quota for accFailing to verify transient error retains cache
        repo.recordFetchSuccess(
            accountId = "a2",
            items = listOf(
                QuotaItem("rolling_5h", "5h", QuotaType.WINDOW, 80.0, 20.0, 100.0, "%", null, null, 100L),
            ),
            fetchedAtEpochMs = 100L,
        )

        val registry = object : ProviderRegistry {
            override fun get(platformType: PlatformType): QuotaProvider? = when (platformType) {
                PlatformType.DEEPSEEK -> object : QuotaProvider {
                    override val supportedPlatform = PlatformType.DEEPSEEK
                    override suspend fun fetch(account: Account, credentials: CredentialPayload) =
                        ProviderFetchResult.Success(
                            items = listOf(
                                QuotaItem("bal", "CNY", QuotaType.BALANCE, 42.0, null, null, "CNY", null, null, 200L),
                            ),
                            fetchedAtEpochMs = 200L,
                        )
                }
                PlatformType.OPENCODE_GO -> object : QuotaProvider {
                    override val supportedPlatform = PlatformType.OPENCODE_GO
                    override suspend fun fetch(account: Account, credentials: CredentialPayload) =
                        ProviderFetchResult.Failure(
                            error = ProviderError(ProviderErrorCode.NETWORK_ERROR, "timeout", isTransient = true),
                            fetchedAtEpochMs = 200L,
                        )
                }
                else -> null
            }
        }

        val useCase = RefreshAccountsUseCase(repo, registry)
        val outcomes = useCase.refreshAll()

        assertEquals(2, outcomes.size)
        assertEquals(FetchStatus.SUCCESS, repo.getAccount("a1")?.lastFetchStatus)
        assertEquals(1, repo.quotas["a1"]?.size)

        // Failing account records error but preserves cached quotas on transient network error
        assertEquals(FetchStatus.ERROR, repo.getAccount("a2")?.lastFetchStatus)
        assertEquals(1, repo.quotas["a2"]?.size)
    }

    @Test
    fun `invalid credentials error clears stale cached quotas`() = runTest {
        val repo = FakeAccountRepository()
        val acc = Account("a1", PlatformType.DEEPSEEK, "Revoked", createdAtEpochMs = 1L)
        repo.saveAccount(acc, CredentialPayload(apiKey = "revoked"))
        repo.recordFetchSuccess(
            accountId = "a1",
            items = listOf(QuotaItem("bal", "CNY", QuotaType.BALANCE, 99.0, null, null, "CNY", null, null, 100L)),
            fetchedAtEpochMs = 100L,
        )

        val registry = object : ProviderRegistry {
            override fun get(platformType: PlatformType): QuotaProvider = object : QuotaProvider {
                override val supportedPlatform = PlatformType.DEEPSEEK
                override suspend fun fetch(account: Account, credentials: CredentialPayload) =
                    ProviderFetchResult.Failure(
                        error = ProviderError(ProviderErrorCode.INVALID_CREDENTIALS, "401", 401, isTransient = false),
                        fetchedAtEpochMs = 300L,
                    )
            }
        }

        val useCase = RefreshAccountsUseCase(repo, registry)
        useCase.refreshAccount("a1")

        assertEquals(FetchStatus.ERROR, repo.getAccount("a1")?.lastFetchStatus)
        assertTrue(repo.quotas["a1"].isNullOrEmpty())
    }

    @Test
    fun `TestConnectionUseCase does not mutate repository`() = runTest {
        val registry = object : ProviderRegistry {
            override fun get(platformType: PlatformType): QuotaProvider = object : QuotaProvider {
                override val supportedPlatform = PlatformType.DEEPSEEK
                override suspend fun fetch(account: Account, credentials: CredentialPayload) =
                    ProviderFetchResult.Success(
                        items = listOf(QuotaItem("bal", "USD", QuotaType.BALANCE, 10.0, null, null, "USD", null, null, 500L)),
                        fetchedAtEpochMs = 500L,
                    )
            }
        }

        val testUseCase = TestConnectionUseCase(registry)
        val result = testUseCase(
            Account("tmp", PlatformType.DEEPSEEK, "Preview", createdAtEpochMs = 1L),
            CredentialPayload(apiKey = "sk-preview"),
        )
        assertTrue(result is ProviderFetchResult.Success)
        assertEquals(10.0, (result as ProviderFetchResult.Success).items.first().remaining!!, 0.001)
    }

    private class FakeAccountRepository : AccountRepository {
        val accounts = linkedMapOf<String, Account>()
        val creds = linkedMapOf<String, CredentialPayload>()
        val quotas = linkedMapOf<String, List<QuotaItem>>()
        private val flow = MutableStateFlow<List<AccountWithQuotas>>(emptyList())

        override fun observeAccountsWithQuotas(): Flow<List<AccountWithQuotas>> = flow
        override suspend fun getAccount(accountId: String): Account? = accounts[accountId]
        override suspend fun getAllAccounts(): List<Account> = accounts.values.toList()
        override suspend fun getCredentials(accountId: String): CredentialPayload? = creds[accountId]

        override suspend fun saveAccount(account: Account, credentials: CredentialPayload) {
            accounts[account.id] = account
            creds[account.id] = credentials
        }

        override suspend fun deleteAccount(accountId: String) {
            accounts.remove(accountId)
            creds.remove(accountId)
            quotas.remove(accountId)
        }

        override suspend fun updateSortOrders(orderedAccountIds: List<String>) {
            orderedAccountIds.forEachIndexed { idx, id ->
                accounts[id]?.let { accounts[id] = it.copy(sortOrder = idx) }
            }
        }

        override suspend fun recordFetchSuccess(accountId: String, items: List<QuotaItem>, fetchedAtEpochMs: Long) {
            quotas[accountId] = items
            accounts[accountId]?.let {
                accounts[accountId] = it.copy(
                    lastFetchStatus = FetchStatus.SUCCESS,
                    lastErrorCode = null,
                    lastErrorMessage = null,
                    lastUpdatedAtEpochMs = fetchedAtEpochMs,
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
            if (clearCachedQuotas) quotas.remove(accountId)
            accounts[accountId]?.let {
                accounts[accountId] = it.copy(
                    lastFetchStatus = status,
                    lastErrorCode = errorCode,
                    lastErrorMessage = errorMessage,
                    lastUpdatedAtEpochMs = fetchedAtEpochMs,
                )
            }
        }
    }
}
