package io.github.xiaoyuto233.quotadeck.domain.provider

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem

enum class ProviderErrorCode {
    INVALID_CREDENTIALS,
    NO_ENTITLEMENT,
    RATE_LIMITED,
    REGION_RESTRICTED,
    UNSUPPORTED_PLATFORM,
    INVALID_CONFIGURATION,
    NETWORK_ERROR,
    PARSE_ERROR,
    HTTP_ERROR,
    UNKNOWN,
}

data class ProviderError(
    val code: ProviderErrorCode,
    val message: String,
    val httpStatus: Int? = null,
    val isTransient: Boolean = code in setOf(
        ProviderErrorCode.NETWORK_ERROR,
        ProviderErrorCode.RATE_LIMITED,
        ProviderErrorCode.HTTP_ERROR,
    ),
)

sealed interface ProviderFetchResult {
    data class Success(
        val items: List<QuotaItem>,
        val fetchedAtEpochMs: Long,
    ) : ProviderFetchResult

    data class Failure(
        val error: ProviderError,
        val fetchedAtEpochMs: Long,
    ) : ProviderFetchResult
}

interface QuotaProvider {
    val supportedPlatform: PlatformType

    suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult
}

interface ProviderRegistry {
    fun get(platformType: PlatformType): QuotaProvider?
}
