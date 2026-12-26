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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class GoogleTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("error") val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

/**
 * Google Antigravity cloud quota provider.
 *
 * Exchanges a stored OAuth refresh_token on demand (read-only; never mutates desktop sessions)
 * or uses a supplied access_token, then calls `POST /v1internal:fetchAvailableModels` with
 * `User-Agent: antigravity/cli/1.0`.
 */
@Singleton
class AntigravityProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.ANTIGRAVITY

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val parsed = parseCredentialInputs(credentials)

        val tokenEndpoint = credentials.extraFields[KEY_TOKEN_URL]
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_TOKEN_URL

        val accessToken = when {
            parsed.refreshToken.isNotBlank() -> {
                if (parsed.clientId.isBlank()) {
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.INVALID_CONFIGURATION,
                            message = "OAuth client_id is required alongside refresh_token (paste OAuth JSON or enter client_id)",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
                }
                when (val tokenResult = exchangeRefreshToken(tokenEndpoint, parsed)) {
                    is TokenResult.Ok -> tokenResult.accessToken
                    is TokenResult.Err -> return@withContext ProviderFetchResult.Failure(
                        error = tokenResult.error,
                        fetchedAtEpochMs = now,
                    )
                }
            }
            parsed.directAccessToken.isNotBlank() -> parsed.directAccessToken
            else -> return@withContext ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Missing Antigravity OAuth refresh_token (or access_token)",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val baseUrl = account.effectiveBaseUrl().ifBlank { DEFAULT_CLOUDCODE_BASE }.trimEnd('/')
        val resolvedProjectId = parsed.projectId.ifBlank {
            discoverProjectId(baseUrl, accessToken).orEmpty()
        }
        val url = if (baseUrl.endsWith(":fetchAvailableModels")) {
            baseUrl
        } else {
            "$baseUrl/v1internal:fetchAvailableModels"
        }

        val requestPayload = if (resolvedProjectId.isNotBlank()) {
            """{"project":"${escapeJson(resolvedProjectId)}"}"""
        } else {
            "{}"
        }

        val request = Request.Builder()
            .url(url)
            .post(requestPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", USER_AGENT)
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext ProviderFetchResult.Failure(
                        error = mapCloudCodeError(response.code, bodyString),
                        fetchedAtEpochMs = now,
                    )
                }

                val rootObj = runCatching {
                    json.parseToJsonElement(bodyString).jsonObject
                }.getOrElse { ex ->
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "Invalid JSON from Antigravity API: ${ex.message}",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
                }

                val items = parseModelQuotas(rootObj, now)
                if (items.isEmpty()) {
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "No model quota pools found in Antigravity response",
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
        }
    }

    internal fun parseModelQuotas(root: JsonObject, nowEpochMs: Long): List<QuotaItem> {
        val modelsObj = root["models"] as? JsonObject ?: return emptyList()
        val rawEntries = mutableListOf<RawModelQuota>()

        for ((modelId, element) in modelsObj) {
            val modelObj = element as? JsonObject ?: continue
            val quotaInfo = modelObj["quotaInfo"] as? JsonObject ?: continue
            val displayName = (modelObj["displayName"] as? JsonPrimitive)?.content
                ?.takeIf { it.isNotBlank() } ?: modelId
            val resetTimeStr = (quotaInfo["resetTime"] as? JsonPrimitive)?.content
                ?.takeIf { it.isNotBlank() }
            val remainingFraction = (quotaInfo["remainingFraction"] as? JsonPrimitive)?.doubleOrNull

            // Per upstream behavior: when quotaInfo exists with resetTime but remainingFraction is omitted,
            // the quota pool is exhausted (0% remaining).
            val effectiveRemainingFraction = when {
                remainingFraction != null -> remainingFraction.coerceIn(0.0, 1.0)
                resetTimeStr != null -> 0.0
                else -> continue
            }
            val resetEpochMs = resetTimeStr?.let {
                runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
            }

            rawEntries += RawModelQuota(
                groupKey = classifyModelPool(modelId, displayName),
                modelName = displayName,
                remainingFraction = effectiveRemainingFraction,
                resetAtEpochMs = resetEpochMs,
            )
        }

        if (rawEntries.isEmpty()) return emptyList()

        // Group models into logical quota pools and pick the tightest (lowest remaining) metric per pool
        val grouped = rawEntries.groupBy { it.groupKey }
        val poolOrder = listOf("Claude / GPT", "Gemini Pro", "Gemini Flash", "Other Models")
        val orderedKeys = grouped.keys.sortedBy { key ->
            val idx = poolOrder.indexOf(key)
            if (idx >= 0) idx else poolOrder.size
        }

        return orderedKeys.mapNotNull { groupName ->
            val members = grouped[groupName] ?: return@mapNotNull null
            val tightest = members.minByOrNull { it.remainingFraction } ?: return@mapNotNull null
            val remainingPct = (tightest.remainingFraction * 100.0).coerceIn(0.0, 100.0)
            val usedPct = (100.0 - remainingPct).coerceIn(0.0, 100.0)
            val sampleNames = members.map { it.modelName }.distinct().take(3).joinToString(", ")

            QuotaItem(
                id = "agy_${groupName.lowercase().replace(Regex("[^a-z0-9]+"), "_")}",
                planName = groupName,
                type = QuotaType.WINDOW,
                remaining = remainingPct,
                used = usedPct,
                total = 100.0,
                unit = "%",
                extra = sampleNames.takeIf { it.isNotBlank() },
                resetAtEpochMs = tightest.resetAtEpochMs,
                updatedAtEpochMs = nowEpochMs,
            )
        }
    }

    private fun classifyModelPool(modelId: String, displayName: String): String {
        val combined = "$modelId $displayName".lowercase()
        return when {
            combined.contains("claude") || combined.contains("opus") ||
                combined.contains("sonnet") || combined.contains("gpt") -> "Claude / GPT"
            combined.contains("flash") -> "Gemini Flash"
            combined.contains("gemini") -> "Gemini Pro"
            else -> "Other Models"
        }
    }

    private fun exchangeRefreshToken(
        tokenUrl: String,
        inputs: ParsedAntigravityCreds,
    ): TokenResult {
        val formBuilder = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", inputs.refreshToken)
            .add("client_id", inputs.clientId)
        if (inputs.clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", inputs.clientSecret)
        }

        val request = Request.Builder()
            .url(tokenUrl)
            .post(formBuilder.build())
            .build()

        return try {
            okHttpClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                val tokenResp = runCatching {
                    json.decodeFromString<GoogleTokenResponse>(bodyString)
                }.getOrNull()

                if (response.isSuccessful && !tokenResp?.accessToken.isNullOrBlank()) {
                    TokenResult.Ok(tokenResp!!.accessToken!!)
                } else {
                    val errName = tokenResp?.error.orEmpty()
                    val desc = tokenResp?.errorDescription ?: bodyString.take(160)
                    val code = if (errName == "invalid_grant" || response.code == 400 || response.code == 401) {
                        ProviderErrorCode.INVALID_CREDENTIALS
                    } else {
                        ProviderErrorCode.HTTP_ERROR
                    }
                    TokenResult.Err(
                        ProviderError(
                            code = code,
                            message = "Google OAuth refresh failed (${errName.ifEmpty { "HTTP ${response.code}" }}): $desc",
                            httpStatus = response.code,
                            isTransient = response.code >= 500,
                        ),
                    )
                }
            }
        } catch (ex: IOException) {
            TokenResult.Err(
                ProviderError(
                    code = ProviderErrorCode.NETWORK_ERROR,
                    message = "OAuth token refresh network error: ${ex.message}",
                    isTransient = true,
                ),
            )
        }
    }

    private fun mapCloudCodeError(statusCode: Int, body: String): ProviderError {
        val snippet = body.take(200).replace("\n", " ").trim()
        return when {
            body.contains("FAILED_PRECONDITION", ignoreCase = true) ||
                body.contains("not available in your country", ignoreCase = true) ||
                body.contains("unsupported location", ignoreCase = true) -> ProviderError(
                code = ProviderErrorCode.REGION_RESTRICTED,
                message = "FAILED_PRECONDITION: Antigravity is unavailable in the current network region. Please check your proxy region.",
                httpStatus = statusCode,
                isTransient = true,
            )
            statusCode == 401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "HTTP 401: Antigravity OAuth token expired or revoked",
                httpStatus = 401,
                isTransient = false,
            )
            statusCode == 403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "HTTP 403: Antigravity access denied ($snippet)",
                httpStatus = 403,
                isTransient = false,
            )
            statusCode == 429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "HTTP 429: Rate limited by Google Cloud Code API",
                httpStatus = 429,
                isTransient = true,
            )
            else -> ProviderError(
                code = ProviderErrorCode.HTTP_ERROR,
                message = "HTTP $statusCode: $snippet",
                httpStatus = statusCode,
                isTransient = statusCode >= 500,
            )
        }
    }

    internal fun parseCredentialInputs(credentials: CredentialPayload): ParsedAntigravityCreds {
        var refreshToken = credentials.refreshToken?.trim().orEmpty()
        var projectId = credentials.projectId?.trim().orEmpty()
        var clientId = credentials.extraFields[KEY_CLIENT_ID]?.trim().orEmpty()
        var clientSecret = credentials.extraFields[KEY_CLIENT_SECRET]?.trim().orEmpty()
        var accessToken = credentials.apiKey?.trim().orEmpty()

        val rawJson = credentials.authJson?.trim().orEmpty()
        if (rawJson.startsWith("{")) {
            runCatching {
                val obj = json.parseToJsonElement(rawJson).jsonObject
                if (refreshToken.isEmpty()) {
                    refreshToken = firstStr(obj, "refresh_token", "refreshToken").orEmpty()
                }
                if (projectId.isEmpty()) {
                    projectId = firstStr(obj, "project_id", "projectId", "managedProjectId", "project").orEmpty()
                }
                if (clientId.isEmpty()) {
                    clientId = firstStr(obj, "client_id", "clientId").orEmpty()
                }
                if (clientSecret.isEmpty()) {
                    clientSecret = firstStr(obj, "client_secret", "clientSecret").orEmpty()
                }
                if (accessToken.isEmpty()) {
                    accessToken = firstStr(obj, "access_token", "accessToken").orEmpty()
                }
            }
        }

        return ParsedAntigravityCreds(
            refreshToken = refreshToken,
            projectId = projectId,
            clientId = clientId,
            clientSecret = clientSecret,
            directAccessToken = accessToken,
        )
    }

    private fun firstStr(obj: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = (obj[k] as? JsonPrimitive)?.content?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        return null
    }

    private fun discoverProjectId(baseUrl: String, accessToken: String): String? {
        if (baseUrl.endsWith(":fetchAvailableModels")) return null
        val url = "${baseUrl.trimEnd('/')}/v1internal:loadCodeAssist"
        val body = """{"metadata":{"ideType":"ANTIGRAVITY","platform":"PLATFORM_UNSPECIFIED","pluginType":"GEMINI"}}"""
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", USER_AGENT)
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                when (val proj = obj["cloudaicompanionProject"]) {
                    is JsonPrimitive -> proj.content.trim().takeIf { it.isNotEmpty() }
                    is JsonObject -> (proj["id"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                    else -> null
                }
            }
        }.getOrNull()
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    internal data class ParsedAntigravityCreds(
        val refreshToken: String,
        val projectId: String,
        val clientId: String,
        val clientSecret: String,
        val directAccessToken: String,
    )

    private data class RawModelQuota(
        val groupKey: String,
        val modelName: String,
        val remainingFraction: Double,
        val resetAtEpochMs: Long?,
    )

    private sealed interface TokenResult {
        data class Ok(val accessToken: String) : TokenResult
        data class Err(val error: ProviderError) : TokenResult
    }

    companion object {
        const val DEFAULT_CLOUDCODE_BASE = "https://cloudcode-pa.googleapis.com"
        const val DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val USER_AGENT = "antigravity/cli/1.0"
        const val KEY_CLIENT_ID = "oauth_client_id"
        const val KEY_CLIENT_SECRET = "oauth_client_secret"
        const val KEY_TOKEN_URL = "oauth_token_url"
    }
}
