package io.github.xiaoyuto233.quotadeck.engine.nativeprovider

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderError
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.provider.QuotaProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class DeepSeekBalanceResponse(
    @SerialName("is_available") val isAvailable: Boolean = true,
    @SerialName("balance_infos") val balanceInfos: List<DeepSeekBalanceInfo> = emptyList(),
)

@Serializable
private data class DeepSeekBalanceInfo(
    @SerialName("currency") val currency: String = "CNY",
    @SerialName("total_balance") val totalBalance: String = "0",
    @SerialName("granted_balance") val grantedBalance: String = "0",
    @SerialName("topped_up_balance") val toppedUpBalance: String = "0",
)

@Singleton
class DeepSeekProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.DEEPSEEK

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val apiKey = credentials.apiKey?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Missing DeepSeek API Key",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val url = buildBalanceUrl(account.effectiveBaseUrl())
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $apiKey")
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext ProviderFetchResult.Failure(
                        error = mapHttpError(response.code, bodyString),
                        fetchedAtEpochMs = now,
                    )
                }

                val parsed = runCatching {
                    json.decodeFromString<DeepSeekBalanceResponse>(bodyString)
                }.getOrElse { ex ->
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "Failed to parse DeepSeek balance response: ${ex.message}",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
                }

                val items = if (parsed.balanceInfos.isEmpty()) {
                    listOf(
                        QuotaItem(
                            id = "balance_default",
                            planName = if (parsed.isAvailable) "Balance" else "Balance (Unavailable)",
                            type = QuotaType.BALANCE,
                            remaining = 0.0,
                            used = null,
                            total = null,
                            unit = "CNY",
                            extra = null,
                            resetAtEpochMs = null,
                            updatedAtEpochMs = now,
                        ),
                    )
                } else {
                    parsed.balanceInfos.mapIndexed { index, info ->
                        val currency = info.currency.uppercase(Locale.US).ifBlank { "CNY" }
                        val total = info.totalBalance.toDoubleOrNull() ?: 0.0
                        val granted = info.grantedBalance.toDoubleOrNull()
                        val toppedUp = info.toppedUpBalance.toDoubleOrNull()
                        val extraParts = buildList {
                            if (granted != null) add("Granted: ${formatDecimal(granted)}")
                            if (toppedUp != null) add("Topped-up: ${formatDecimal(toppedUp)}")
                            if (!parsed.isAvailable) add("Account unavailable")
                        }
                        QuotaItem(
                            id = "balance_${currency}_$index",
                            planName = "$currency Balance",
                            type = QuotaType.BALANCE,
                            remaining = total,
                            used = null,
                            total = null,
                            unit = currency,
                            extra = extraParts.joinToString(" · ").takeIf { it.isNotEmpty() },
                            resetAtEpochMs = null,
                            updatedAtEpochMs = now,
                        )
                    }
                }

                ProviderFetchResult.Success(items = items, fetchedAtEpochMs = now)
            }
        } catch (ex: IOException) {
            ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.NETWORK_ERROR,
                    message = ex.message ?: "Network error",
                    isTransient = true,
                ),
                fetchedAtEpochMs = now,
            )
        } catch (ex: IllegalArgumentException) {
            ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Invalid Base URL: ${ex.message}",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }
    }

    private fun buildBalanceUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/user/balance") -> clean
            clean.endsWith("/v1") -> "${clean.removeSuffix("/v1")}/user/balance"
            else -> "$clean/user/balance"
        }
    }

    private fun mapHttpError(statusCode: Int, body: String): ProviderError {
        val snippet = body.take(160).replace("\n", " ").trim()
        return when (statusCode) {
            401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "HTTP 401: Invalid or revoked DeepSeek API Key",
                httpStatus = 401,
                isTransient = false,
            )
            403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "HTTP 403: Access denied by DeepSeek",
                httpStatus = 403,
                isTransient = false,
            )
            429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "HTTP 429: Rate limited, please retry later",
                httpStatus = 429,
                isTransient = true,
            )
            else -> ProviderError(
                code = ProviderErrorCode.HTTP_ERROR,
                message = buildString {
                    append("HTTP $statusCode")
                    if (snippet.isNotEmpty()) append(": $snippet")
                },
                httpStatus = statusCode,
                isTransient = statusCode >= 500,
            )
        }
    }

    private fun formatDecimal(value: Double): String = String.format(Locale.US, "%.2f", value)
}
