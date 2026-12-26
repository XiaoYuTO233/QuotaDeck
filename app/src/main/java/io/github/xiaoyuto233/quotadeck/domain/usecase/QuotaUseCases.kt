package io.github.xiaoyuto233.quotadeck.domain.usecase

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderError
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderRegistry
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject
import javax.inject.Singleton

data class AccountRefreshOutcome(
    val accountId: String,
    val result: ProviderFetchResult,
)

/**
 * Concurrently refreshes accounts inside a supervisorScope so a single timeout or error
 * never cancels or impacts other accounts.
 */
@Singleton
class RefreshAccountsUseCase @Inject constructor(
    private val accountRepository: AccountRepository,
    private val providerRegistry: ProviderRegistry,
) {
    suspend fun refreshAll(): List<AccountRefreshOutcome> {
        val enabledAccounts = accountRepository.getAllAccounts().filter { it.isEnabled }
        if (enabledAccounts.isEmpty()) return emptyList()
        return supervisorScope {
            enabledAccounts.map { account ->
                async {
                    AccountRefreshOutcome(
                        accountId = account.id,
                        result = refreshSingleInternal(account),
                    )
                }
            }.awaitAll()
        }
    }

    suspend fun refreshAccount(accountId: String): ProviderFetchResult {
        val account = accountRepository.getAccount(accountId)
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Account not found",
                    isTransient = false,
                ),
                fetchedAtEpochMs = System.currentTimeMillis(),
            )
        return refreshSingleInternal(account)
    }

    private suspend fun refreshSingleInternal(account: Account): ProviderFetchResult {
        val now = System.currentTimeMillis()
        val provider = providerRegistry.get(account.platformType)
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.UNSUPPORTED_PLATFORM,
                    message = "Platform ${account.platformType.name} is scheduled for ${account.platformType.phaseLabel}",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            ).also { failure ->
                persistFailure(account.id, failure)
            }

        val credentials = accountRepository.getCredentials(account.id)
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CREDENTIALS,
                    message = "Credentials missing in local vault; please re-enter credentials",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            ).also { failure ->
                persistFailure(account.id, failure)
            }

        val result = try {
            provider.fetch(account, credentials)
        } catch (ex: Exception) {
            ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.UNKNOWN,
                    message = ex.message ?: "Unexpected error",
                    isTransient = true,
                ),
                fetchedAtEpochMs = System.currentTimeMillis(),
            )
        }

        when (result) {
            is ProviderFetchResult.Success -> {
                accountRepository.recordFetchSuccess(
                    accountId = account.id,
                    items = result.items,
                    fetchedAtEpochMs = result.fetchedAtEpochMs,
                )
            }
            is ProviderFetchResult.Failure -> {
                persistFailure(account.id, result)
            }
        }
        return result
    }

    private suspend fun persistFailure(accountId: String, failure: ProviderFetchResult.Failure) {
        // Keep last cached quotas on transient failures; clear stale quotas only if credentials/entitlement are definitively revoked.
        val clearCache = failure.error.code in setOf(
            ProviderErrorCode.INVALID_CREDENTIALS,
            ProviderErrorCode.NO_ENTITLEMENT,
        )
        accountRepository.recordFetchFailure(
            accountId = accountId,
            status = FetchStatus.ERROR,
            errorCode = failure.error.code.name,
            errorMessage = failure.error.message,
            fetchedAtEpochMs = failure.fetchedAtEpochMs,
            clearCachedQuotas = clearCache,
        )
    }
}

/**
 * Tests a candidate account + credential configuration without persisting anything to Room or Vault.
 */
@Singleton
class TestConnectionUseCase @Inject constructor(
    private val providerRegistry: ProviderRegistry,
) {
    suspend operator fun invoke(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult {
        val now = System.currentTimeMillis()
        val provider = providerRegistry.get(account.platformType)
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.UNSUPPORTED_PLATFORM,
                    message = "Platform ${account.platformType.name} is planned for ${account.platformType.phaseLabel}",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        return try {
            provider.fetch(account, credentials)
        } catch (ex: Exception) {
            ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.UNKNOWN,
                    message = ex.message ?: "Unexpected error",
                    isTransient = true,
                ),
                fetchedAtEpochMs = System.currentTimeMillis(),
            )
        }
    }
}
