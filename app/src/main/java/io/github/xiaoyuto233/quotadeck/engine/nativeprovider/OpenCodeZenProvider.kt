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
import io.github.xiaoyuto233.quotadeck.engine.webview.CookieSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class OpenCodeBillingStatusResponse(
    @SerialName("billingMode") val billingMode: String? = null,
    @SerialName("mode") val mode: String? = null,
    @SerialName("balanceMicroCents") val balanceMicroCents: String? = null,
    @SerialName("availableMicroCents") val availableMicroCents: String? = null,
)

/**
 * OpenCode Zen / Console prepaid PAYG balance provider.
 * Endpoint: GET https://opencode.ai/console/api/billing/status
 *
 * Supports either:
 * - Console session Cookie (`__Host-console_session`) + `x-org-id` header captured via WebView login
 *   (automatically resolves `wrk_...` org ID via `GET /console/api/orgs` when missing or invalid)
 * - Workspace owner/admin read-only API Key (`Authorization: Bearer <key>`)
 */
@Singleton
class OpenCodeZenProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.OPENCODE_ZEN

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val apiKey = credentials.apiKey?.trim().orEmpty()
        val cookieHeader = resolveCookieHeader(credentials.cookiesJson)
        val rawOrgId = sanitizeOrgId(credentials.orgId)

        if (apiKey.isEmpty() && cookieHeader.isEmpty()) {
            return@withContext ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Sign in to OpenCode Console via WebView or provide a workspace Read-Only API Key",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val baseUrl = account.effectiveBaseUrl().ifBlank { DEFAULT_BASE_URL }.trimEnd('/')
        val apiBase = baseUrl.removeSuffix("/console/api/billing/status")

        // Auto-discover real wrk_... / org_... ID when using cookies and orgId is missing/invalid
        val effectiveOrgId = if (cookieHeader.isNotEmpty() && rawOrgId.isEmpty()) {
            discoverOrgId(apiBase, cookieHeader).orEmpty()
        } else {
            rawOrgId
        }

        val url = if (baseUrl.endsWith("/console/api/billing/status")) {
            baseUrl
        } else {
            "$baseUrl/console/api/billing/status"
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (cookieHeader.isNotEmpty()) {
            requestBuilder.header("Cookie", cookieHeader)
            if (effectiveOrgId.isNotEmpty()) {
                requestBuilder.header("x-org-id", effectiveOrgId)
            }
        } else {
            requestBuilder.header("Authorization", "Bearer $apiKey")
            if (effectiveOrgId.isNotEmpty()) {
                requestBuilder.header("x-org-id", effectiveOrgId)
            }
        }

        try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext ProviderFetchResult.Failure(
                        error = mapHttpError(response.code, bodyString),
                        fetchedAtEpochMs = now,
                    )
                }

                val parsed = runCatching {
                    json.decodeFromString<OpenCodeBillingStatusResponse>(bodyString)
                }.getOrElse { ex ->
                    return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "Failed to parse OpenCode Zen billing status: ${ex.message}",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )
                }

                val balanceMicro = parsed.balanceMicroCents?.trim()?.toLongOrNull()
                    ?: parsed.availableMicroCents?.trim()?.toLongOrNull()
                    ?: return@withContext ProviderFetchResult.Failure(
                        error = ProviderError(
                            code = ProviderErrorCode.PARSE_ERROR,
                            message = "Missing balanceMicroCents in OpenCode Console billing response",
                            isTransient = false,
                        ),
                        fetchedAtEpochMs = now,
                    )

                val balanceUsd = balanceMicro.toDouble() / MICRO_CENTS_PER_USD
                val availableUsd = parsed.availableMicroCents?.trim()?.toLongOrNull()
                    ?.let { it.toDouble() / MICRO_CENTS_PER_USD }

                val extraParts = buildList {
                    if (availableUsd != null && availableUsd != balanceUsd) {
                        add("Available: $${String.format(Locale.US, "%.2f", availableUsd)}")
                    }
                    parsed.mode?.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (effectiveOrgId.isNotBlank()) add(effectiveOrgId)
                }

                val item = QuotaItem(
                    id = "opencode_zen_usd",
                    planName = "Zen Balance (USD)",
                    type = QuotaType.BALANCE,
                    remaining = balanceUsd,
                    used = null,
                    total = null,
                    unit = "USD",
                    extra = extraParts.joinToString(" · ").takeIf { it.isNotEmpty() },
                    resetAtEpochMs = null,
                    updatedAtEpochMs = now,
                )

                ProviderFetchResult.Success(items = listOf(item), fetchedAtEpochMs = now)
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

    private fun discoverOrgId(apiBase: String, cookieHeader: String): String? {
        val candidatePaths = listOf("/console/api/orgs", "/api/orgs")
        for (path in candidatePaths) {
            val req = Request.Builder()
                .url("$apiBase$path")
                .header("Accept", "application/json")
                .header("Cookie", cookieHeader)
                .get()
                .build()
            val found = runCatching {
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    extractOrgIdFromJson(json.parseToJsonElement(body))
                }
            }.getOrNull()
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    internal fun extractOrgIdFromJson(element: JsonElement): String? {
        return when (element) {
            is JsonArray -> element.firstNotNullOfOrNull { extractOrgIdFromJson(it) }
            is JsonObject -> {
                for (key in listOf("id", "orgId", "workspaceId", "active_org_id")) {
                    val v = (element[key] as? JsonPrimitive)?.contentOrNull?.trim()
                    if (!v.isNullOrBlank() && sanitizeOrgId(v).isNotEmpty()) {
                        return v
                    }
                }
                for (key in listOf("orgs", "workspaces", "data", "items", "org", "workspace")) {
                    val nested = element[key] ?: continue
                    val found = extractOrgIdFromJson(nested)
                    if (!found.isNullOrBlank()) return found
                }
                null
            }
            else -> null
        }
    }

    internal fun sanitizeOrgId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        // If user pasted a full URL, extract the wrk_/org_ ID from it
        val prefixed = Regex("""\b((?:wrk|org)_[a-zA-Z0-9]+)\b""").find(trimmed)?.groupValues?.getOrNull(1)
        if (!prefixed.isNullOrBlank()) return prefixed
        if (trimmed.lowercase(Locale.US) in RESERVED_NON_ORG_SEGMENTS) return ""
        return trimmed
    }

    private fun resolveCookieHeader(cookiesJson: String?): String {
        val raw = cookiesJson?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val snapshot = CookieSnapshot.decode(raw)
        if (snapshot != null) {
            return snapshot.cookieHeaderFor(DEFAULT_BASE_URL)
                ?: snapshot.cookiesByOrigin.values.firstOrNull { it.isNotBlank() }.orEmpty()
        }
        return raw
    }

    private fun mapHttpError(statusCode: Int, body: String): ProviderError {
        val snippet = body.take(160).replace("\n", " ").trim()
        return when (statusCode) {
            400 -> ProviderError(
                code = ProviderErrorCode.INVALID_CONFIGURATION,
                message = "HTTP 400: Missing or invalid Workspace ID (x-org-id, e.g. wrk_...). Re-sign in via WebView or paste your wrk_... ID ($snippet)",
                httpStatus = 400,
                isTransient = false,
            )
            401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "HTTP 401: OpenCode Console session expired; please sign in again",
                httpStatus = 401,
                isTransient = false,
            )
            403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "HTTP 403: Access denied (check x-org-id or workspace billing:read permission)",
                httpStatus = 403,
                isTransient = false,
            )
            429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "HTTP 429: Rate limited by OpenCode Console",
                httpStatus = 429,
                isTransient = true,
            )
            else -> ProviderError(
                code = ProviderErrorCode.HTTP_ERROR,
                message = "HTTP $statusCode${if (snippet.isNotEmpty()) ": $snippet" else ""}",
                httpStatus = statusCode,
                isTransient = statusCode >= 500,
            )
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://opencode.ai"
        const val CONSOLE_LOGIN_URL = "https://opencode.ai/console"
        const val MICRO_CENTS_PER_USD = 100_000_000.0
        private val RESERVED_NON_ORG_SEGMENTS = setOf(
            "workspace", "workspaces", "console", "login", "auth",
            "api", "orgs", "settings", "billing", "go", "zen", "keys", "models",
        )
    }
}
