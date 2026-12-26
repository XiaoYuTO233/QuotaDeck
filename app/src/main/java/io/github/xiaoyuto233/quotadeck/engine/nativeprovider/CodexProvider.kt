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
import io.github.xiaoyuto233.quotadeck.engine.webview.HiddenWebViewExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Base64
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OpenAI Codex (ChatGPT Subscription) quota provider.
 *
 * Strategy for maximum reliability on mobile:
 * 1. Fast path (direct OkHttp): When an `accessToken` JWT is available (extracted during WebView
 *    sign-in or pasted from `~/.codex/auth.json`), call `GET /backend-api/wham/usage` directly with
 *    `Authorization: Bearer <token>`, optional `ChatGPT-Account-Id` (auto-decoded from JWT if
 *    absent), and captured `Cookie` header. Avoids heavy SPA loading and Service Worker aborts.
 * 2. Fallback path (lightweight hidden WebView): If direct OkHttp hits Cloudflare 403, an expired
 *    token (401) that can be refreshed from cookies, or cookies-only mode, load the lightweight
 *    same-origin `/api/auth/session` endpoint (instead of the heavy SPA root) in the Mutex-isolated
 *    hidden WebView, obtain a fresh Bearer token, and fetch `/backend-api/wham/usage` with retry.
 */
@Singleton
class CodexProvider @Inject constructor(
    private val webViewExecutor: HiddenWebViewExecutor,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.CODEX

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult {
        val now = System.currentTimeMillis()
        val hasCookies = !credentials.cookiesJson.isNullOrBlank()
        val authInfo = parseAuthJson(credentials.authJson)

        if (!hasCookies && authInfo.accessToken.isBlank()) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Sign in to ChatGPT via WebView or paste ~/.codex/auth.json",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val origin = account.effectiveBaseUrl().ifBlank { DEFAULT_ORIGIN }.trimEnd('/')
        val cookieHeader = CookieSnapshot.decode(credentials.cookiesJson)?.cookieHeaderFor(origin)

        // Step 1: Fast direct OkHttp call whenever we already have a Bearer accessToken
        var directFailure: ProviderError? = null
        if (authInfo.accessToken.isNotBlank()) {
            val directOutcome = fetchDirectViaOkHttp(
                origin = origin,
                accessToken = authInfo.accessToken,
                accountId = authInfo.accountId,
                cookieHeader = cookieHeader,
            )
            if (directOutcome.statusCode in 200..299 && directOutcome.body.trimStart().startsWith("{")) {
                val parsedObj = runCatching { json.parseToJsonElement(directOutcome.body).jsonObject }.getOrNull()
                if (parsedObj != null) {
                    val items = parseWhamUsage(parsedObj, now)
                    if (items.isNotEmpty()) {
                        return ProviderFetchResult.Success(items = items, fetchedAtEpochMs = now)
                    }
                }
            }
            if (directOutcome.statusCode != 0 && directOutcome.statusCode != 403 && directOutcome.statusCode != 401) {
                directFailure = mapStatusError(directOutcome.statusCode, directOutcome.body)
            }
        }

        // Step 2: Lightweight hidden WebView fallback on /api/auth/session (same-origin, zero SPA redirects)
        val response = if (hasCookies) {
            val fallbackTokenJs = json.encodeToString(authInfo.accessToken)
            val fallbackAccJs = json.encodeToString(authInfo.accountId)
            val jsBody = """
                let token = $fallbackTokenJs;
                let accountId = $fallbackAccJs;

                // Try parsing the already-loaded /api/auth/session document body first
                try {
                  const rawDoc = (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
                  if (rawDoc.startsWith('{')) {
                    const dj = JSON.parse(rawDoc);
                    if (dj && dj.accessToken) token = dj.accessToken;
                    if (!accountId && dj && dj.account && dj.account.id) accountId = dj.account.id;
                  }
                } catch (_) {}

                if (!token) {
                  try {
                    const sr = await fetch('$SESSION_PATH', {
                      method: 'GET',
                      credentials: 'include',
                      headers: { 'Accept': 'application/json' }
                    });
                    if (sr.ok) {
                      const sj = await sr.json();
                      if (sj && sj.accessToken) token = sj.accessToken;
                      if (!accountId && sj && sj.account && sj.account.id) accountId = sj.account.id;
                    }
                  } catch (_) {}
                }

                // Auto-extract chatgpt_account_id from JWT payload if missing
                if (token && !accountId) {
                  try {
                    const parts = token.split('.');
                    if (parts.length >= 2) {
                      const b64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
                      const payload = JSON.parse(atob(b64));
                      const authClaim = payload && payload['https://api.openai.com/auth'];
                      if (authClaim && authClaim.chatgpt_account_id) {
                        accountId = String(authClaim.chatgpt_account_id);
                      }
                    }
                  } catch (_) {}
                }

                const hdrs = { 'Accept': 'application/json' };
                if (token) hdrs['Authorization'] = 'Bearer ' + token;
                if (accountId) hdrs['ChatGPT-Account-Id'] = accountId;

                async function doUsageFetch() {
                  const ur = await fetch('$USAGE_PATH', {
                    method: 'GET',
                    credentials: 'include',
                    headers: hdrs
                  });
                  const bodyText = await ur.text();
                  return JSON.stringify({ status: ur.status, body: bodyText });
                }

                try {
                  return await doUsageFetch();
                } catch (firstErr) {
                  await new Promise(r => setTimeout(r, 600));
                  return await doUsageFetch();
                }
            """.trimIndent()

            webViewExecutor.evaluateOnPage(
                accountId = account.id,
                pageUrl = "$origin$SESSION_PATH",
                cookieSnapshotJson = credentials.cookiesJson,
                jsAsyncBody = jsBody,
                waitAfterLoadMs = 300L,
            )
        } else {
            val extraHeaders = linkedMapOf<String, String>()
            extraHeaders["Authorization"] = "Bearer ${authInfo.accessToken}"
            if (authInfo.accountId.isNotBlank()) {
                extraHeaders["ChatGPT-Account-Id"] = authInfo.accountId
            }
            webViewExecutor.fetchSameOrigin(
                accountId = account.id,
                originUrl = "$origin$SESSION_PATH",
                targetPathOrUrl = USAGE_PATH,
                cookieSnapshotJson = null,
                extraHeaders = extraHeaders,
            )
        }

        if (response.errorMessage != null) {
            val fallbackError = directFailure ?: ProviderError(
                code = ProviderErrorCode.NETWORK_ERROR,
                message = "Codex WebView fetch failed: ${response.errorMessage}",
                isTransient = true,
            )
            return ProviderFetchResult.Failure(
                error = fallbackError,
                fetchedAtEpochMs = now,
            )
        }

        if (response.statusCode !in 200..299) {
            return ProviderFetchResult.Failure(
                error = mapStatusError(response.statusCode, response.body),
                fetchedAtEpochMs = now,
            )
        }

        val rootObj = runCatching {
            json.parseToJsonElement(response.body).jsonObject
        }.getOrElse { ex ->
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = "Failed to parse Codex usage JSON (may have hit login/Cloudflare page): ${ex.message}",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val items = parseWhamUsage(rootObj, now)
        if (items.isEmpty()) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = "No rate_limit windows found in Codex usage response",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        return ProviderFetchResult.Success(items = items, fetchedAtEpochMs = now)
    }

    private data class DirectHttpOutcome(
        val statusCode: Int = 0,
        val body: String = "",
    )

    private suspend fun fetchDirectViaOkHttp(
        origin: String,
        accessToken: String,
        accountId: String,
        cookieHeader: String?,
    ): DirectHttpOutcome = withContext(Dispatchers.IO) {
        try {
            val reqBuilder = Request.Builder()
                .url("$origin$USAGE_PATH")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $accessToken")
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .header("User-Agent", BROWSER_USER_AGENT)
                .get()
            if (accountId.isNotBlank()) {
                reqBuilder.header("ChatGPT-Account-Id", accountId)
            }
            if (!cookieHeader.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookieHeader)
            }
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                DirectHttpOutcome(
                    statusCode = resp.code,
                    body = resp.body?.string().orEmpty(),
                )
            }
        } catch (_: IOException) {
            DirectHttpOutcome()
        } catch (_: Exception) {
            DirectHttpOutcome()
        }
    }

    internal fun parseWhamUsage(root: JsonObject, nowEpochMs: Long): List<QuotaItem> {
        val planType = (root["plan_type"] as? JsonPrimitive)?.content
            ?.takeIf { it.isNotBlank() }
            ?.replaceFirstChar { it.uppercase(Locale.US) }

        val rateLimit = root["rate_limit"] as? JsonObject ?: return emptyList()
        val allowed = (rateLimit["allowed"] as? JsonPrimitive)?.booleanOrNull ?: true
        val limitReached = (rateLimit["limit_reached"] as? JsonPrimitive)?.booleanOrNull ?: false

        val items = mutableListOf<QuotaItem>()

        (rateLimit["primary_window"] as? JsonObject)?.let { primary ->
            parseWindow(
                id = "codex_primary",
                windowObj = primary,
                fallbackLabel = "5h Session",
                planPrefix = planType,
                allowed = allowed,
                limitReached = limitReached,
                nowEpochMs = nowEpochMs,
            )?.let { items += it }
        }

        (rateLimit["secondary_window"] as? JsonObject)?.let { secondary ->
            parseWindow(
                id = "codex_secondary",
                windowObj = secondary,
                fallbackLabel = "Weekly",
                planPrefix = null,
                allowed = allowed,
                limitReached = limitReached,
                nowEpochMs = nowEpochMs,
            )?.let { items += it }
        }

        (root["credits"] as? JsonObject)?.let { credits ->
            val hasCredits = (credits["has_credits"] as? JsonPrimitive)?.booleanOrNull ?: false
            val balance = (credits["balance"] as? JsonPrimitive)?.content?.toDoubleOrNull()
                ?: (credits["balance"] as? JsonPrimitive)?.doubleOrNull
            if (hasCredits && balance != null) {
                items += QuotaItem(
                    id = "codex_credits",
                    planName = "Codex Credits",
                    type = QuotaType.BALANCE,
                    remaining = balance,
                    used = null,
                    total = null,
                    unit = "USD",
                    extra = null,
                    resetAtEpochMs = null,
                    updatedAtEpochMs = nowEpochMs,
                )
            }
        }

        return items
    }

    private fun parseWindow(
        id: String,
        windowObj: JsonObject,
        fallbackLabel: String,
        planPrefix: String?,
        allowed: Boolean,
        limitReached: Boolean,
        nowEpochMs: Long,
    ): QuotaItem? {
        val rawUsed = (windowObj["used_percent"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val usedPct = rawUsed.coerceIn(0.0, 100.0)
        val remainingPct = (100.0 - usedPct).coerceIn(0.0, 100.0)

        val windowSeconds = (windowObj["limit_window_seconds"] as? JsonPrimitive)?.longOrNull
        val windowLabel = when {
            windowSeconds == null -> fallbackLabel
            windowSeconds >= 5 * 86_400L -> "Weekly (7d)"
            windowSeconds in 14_400L..21_600L -> "5h Window"
            windowSeconds >= 86_400L -> "${windowSeconds / 86_400L}d Window"
            else -> "${windowSeconds / 3_600L}h Window"
        }

        val resetAtSec = (windowObj["reset_at"] as? JsonPrimitive)?.longOrNull
        val resetAfterSec = (windowObj["reset_after_seconds"] as? JsonPrimitive)?.longOrNull
        val resetEpochMs = when {
            resetAtSec != null && resetAtSec > 0L ->
                if (resetAtSec > 10_000_000_000L) resetAtSec else resetAtSec * 1000L
            resetAfterSec != null && resetAfterSec > 0L ->
                nowEpochMs + resetAfterSec * 1000L
            else -> null
        }

        val extraParts = buildList {
            if (!planPrefix.isNullOrBlank()) add("Plan: $planPrefix")
            if (!allowed) add("Account blocked")
            else if (limitReached) add("Limit reached")
        }

        return QuotaItem(
            id = id,
            planName = windowLabel,
            type = QuotaType.WINDOW,
            remaining = remainingPct,
            used = usedPct,
            total = 100.0,
            unit = "%",
            extra = extraParts.joinToString(" · ").takeIf { it.isNotEmpty() },
            resetAtEpochMs = resetEpochMs,
            updatedAtEpochMs = nowEpochMs,
        )
    }

    internal fun parseAuthJson(rawAuthJson: String?): ParsedCodexAuth {
        val text = rawAuthJson?.trim().orEmpty()
        if (text.isEmpty()) return ParsedCodexAuth("", "")
        if (!text.startsWith("{")) {
            return ParsedCodexAuth(
                accessToken = text,
                accountId = extractAccountIdFromJwt(text),
            )
        }
        return runCatching {
            val obj = json.parseToJsonElement(text).jsonObject
            val tokensObj = obj["tokens"] as? JsonObject
            val token = firstStr(tokensObj, "access_token", "accessToken")
                ?: firstStr(obj, "access_token", "accessToken")
                ?: ""
            val accountId = firstStr(tokensObj, "account_id", "accountId")
                ?: firstStr(obj, "account_id", "accountId")
                ?: extractAccountIdFromJwt(token)
            ParsedCodexAuth(accessToken = token, accountId = accountId)
        }.getOrDefault(ParsedCodexAuth("", ""))
    }

    internal fun extractAccountIdFromJwt(jwt: String): String {
        val parts = jwt.split(".")
        if (parts.size < 2) return ""
        return runCatching {
            val decoded = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
            val obj = json.parseToJsonElement(decoded).jsonObject
            val authClaim = obj["https://api.openai.com/auth"] as? JsonObject
            (authClaim?.get("chatgpt_account_id") as? JsonPrimitive)?.content?.trim().orEmpty()
        }.getOrDefault("")
    }

    private fun firstStr(obj: JsonObject?, vararg keys: String): String? {
        if (obj == null) return null
        for (k in keys) {
            val v = (obj[k] as? JsonPrimitive)?.content?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        return null
    }

    private fun mapStatusError(statusCode: Int, body: String): ProviderError {
        val snippet = body.take(160).replace("\n", " ").trim()
        return when (statusCode) {
            401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "HTTP 401: ChatGPT / Codex session expired; please sign in again via WebView or update auth.json",
                httpStatus = 401,
                isTransient = false,
            )
            403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "HTTP 403: Blocked by Cloudflare or no Codex subscription access ($snippet)",
                httpStatus = 403,
                isTransient = true,
            )
            429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "HTTP 429: Rate limited by ChatGPT backend",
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

    internal data class ParsedCodexAuth(
        val accessToken: String,
        val accountId: String,
    )

    companion object {
        const val DEFAULT_ORIGIN = "https://chatgpt.com"
        const val SESSION_PATH = "/api/auth/session"
        const val USAGE_PATH = "/backend-api/wham/usage"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
