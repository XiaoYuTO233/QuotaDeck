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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provider for OpenCode Go subscription quota windows (5h rolling / weekly / monthly).
 * Endpoint: GET https://opencode.ai/zen/go/v1/usage
 */
@Singleton
class OpenCodeGoProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.OPENCODE_GO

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
                    message = "Missing OpenCode API Key",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val url = buildUsageUrl(account.effectiveBaseUrl())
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

                val rootObj = runCatching {
                    json.parseToJsonElement(bodyString).jsonObject
                }.getOrElse { ex ->
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "Invalid JSON from OpenCode Go: ${ex.message}",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
                }

                val items = parseUsageWindows(rootObj, now)
                if (items.isEmpty()) {
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "No rolling/weekly/monthly usage windows found in OpenCode Go response",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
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

    internal fun parseUsageWindows(root: JsonObject, nowEpochMs: Long): List<QuotaItem> {
        val usageNode = (root["usage"] as? JsonObject) ?: root
        val specs = listOf(
            WindowSpec(
                id = "rolling_5h",
                label = "5h Rolling",
                candidateKeys = listOf("rolling", "rollingUsage", "fiveHour", "5h"),
            ),
            WindowSpec(
                id = "weekly",
                label = "Weekly",
                candidateKeys = listOf("weekly", "weeklyUsage", "week"),
            ),
            WindowSpec(
                id = "monthly",
                label = "Monthly",
                candidateKeys = listOf("monthly", "monthlyUsage", "month"),
            ),
        )

        return specs.mapNotNull { spec ->
            val windowObj = spec.candidateKeys
                .firstNotNullOfOrNull { key -> usageNode[key] as? JsonObject }
                ?: return@mapNotNull null

            val usedPercent = extractUsedPercent(windowObj) ?: return@mapNotNull null
            val resetAtEpochMs = extractResetEpochMs(windowObj, nowEpochMs)
            val statusText = (windowObj["status"] as? JsonPrimitive)?.content
                ?.takeIf { it.isNotBlank() && !it.equals("ok", ignoreCase = true) && !it.equals("active", ignoreCase = true) }

            QuotaItem(
                id = spec.id,
                planName = spec.label,
                type = QuotaType.WINDOW,
                remaining = (100.0 - usedPercent).coerceIn(0.0, 100.0),
                used = usedPercent.coerceIn(0.0, 100.0),
                total = 100.0,
                unit = "%",
                extra = statusText,
                resetAtEpochMs = resetAtEpochMs,
                updatedAtEpochMs = nowEpochMs,
            )
        }
    }

    /**
     * Supports:
     * - Official `/zen/go/v1/usage` `percent` / `usagePercent` in 0..100 (e.g. 12.5 means 12.5%, 0.5 means 0.5%)
     * - `usedMicroCents` / `limitMicroCents` meter format
     * - `used` / `limit` (or `total`) numeric ratio
     */
    private fun extractUsedPercent(obj: JsonObject): Double? {
        val directPercent = firstNumber(obj, "percent", "usagePercent", "usedPercent", "used_percent")
        if (directPercent != null) {
            return directPercent.coerceIn(0.0, 100.0)
        }

        val fractional = firstNumber(obj, "fraction", "ratio")
        if (fractional != null) {
            return (fractional * 100.0).coerceIn(0.0, 100.0)
        }

        val usedMicro = firstNumber(obj, "usedMicroCents")
        val limitMicro = firstNumber(obj, "limitMicroCents")
        if (usedMicro != null && limitMicro != null && limitMicro > 0.0) {
            return ((usedMicro / limitMicro) * 100.0).coerceIn(0.0, 100.0)
        }

        val used = firstNumber(obj, "used")
        val limit = firstNumber(obj, "limit", "total")
        if (used != null && limit != null && limit > 0.0) {
            return ((used / limit) * 100.0).coerceIn(0.0, 100.0)
        }
        return null
    }

    private fun extractResetEpochMs(obj: JsonObject, nowEpochMs: Long): Long? {
        val isoCandidate = firstString(obj, "resetsAt", "resetAt", "resets_at", "reset_at", "endsAt")
        if (isoCandidate != null) {
            runCatching { Instant.parse(isoCandidate).toEpochMilli() }
                .getOrNull()
                ?.let { return it }
            isoCandidate.toLongOrNull()?.let { numeric ->
                return if (numeric > 10_000_000_000L) numeric else numeric * 1000L
            }
        }

        val epochNumeric = firstLong(obj, "resetsAt", "resetAt", "resetAtEpochMs", "resets_at")
        if (epochNumeric != null && epochNumeric > 0L) {
            return if (epochNumeric > 10_000_000_000L) epochNumeric else epochNumeric * 1000L
        }

        val resetInSec = firstLong(obj, "resetInSec", "reset_in_sec", "resetInSeconds")
        if (resetInSec != null && resetInSec > 0L) {
            return nowEpochMs + resetInSec * 1000L
        }

        return null
    }

    private fun firstNumber(obj: JsonObject, vararg keys: String): Double? {
        for (key in keys) {
            val primitive = obj[key] as? JsonPrimitive ?: continue
            primitive.doubleOrNull?.let { return it }
            primitive.content.toDoubleOrNull()?.let { return it }
        }
        return null
    }

    private fun firstLong(obj: JsonObject, vararg keys: String): Long? {
        for (key in keys) {
            val primitive = obj[key] as? JsonPrimitive ?: continue
            primitive.longOrNull?.let { return it }
            primitive.content.toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun firstString(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val elem: JsonElement = obj[key] ?: continue
            val primitive = elem as? JsonPrimitive ?: continue
            if (primitive.isString && primitive.content.isNotBlank()) {
                return primitive.content
            }
        }
        return null
    }

    private fun buildUsageUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/v1/usage") -> clean
            clean.endsWith("/zen/go") -> "$clean/v1/usage"
            else -> "$clean/zen/go/v1/usage"
        }
    }

    private fun mapHttpError(statusCode: Int, body: String): ProviderError {
        val snippet = body.take(160).replace("\n", " ").trim()
        return when (statusCode) {
            401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "HTTP 401: Invalid or revoked OpenCode API Key",
                httpStatus = 401,
                isTransient = false,
            )
            403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "HTTP 403: Valid key, but this workspace has no active OpenCode Go subscription",
                httpStatus = 403,
                isTransient = false,
            )
            429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "HTTP 429: Rate limited by OpenCode, please retry later",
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

    private data class WindowSpec(
        val id: String,
        val label: String,
        val candidateKeys: List<String>,
    )
}
