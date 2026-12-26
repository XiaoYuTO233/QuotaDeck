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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class SiliconFlowProbeResult(
    @SerialName("ok") val ok: Boolean = false,
    @SerialName("loggedOut") val loggedOut: Boolean = false,
    @SerialName("totalBalance") val totalBalance: Double? = null,
    @SerialName("chargeBalance") val chargeBalance: Double? = null,
    @SerialName("giftBalance") val giftBalance: Double? = null,
    @SerialName("currency") val currency: String = "CNY",
    @SerialName("source") val source: String? = null,
    @SerialName("reason") val reason: String? = null,
)

/**
 * SiliconFlow (硅基流动) China console balance provider.
 *
 * Strategy:
 * 1. Direct OkHttp 2-step Console Wallet API (fast & reliable):
 *    - `GET https://cloud.siliconflow.cn/me/expensebill` with captured console cookies -> read
 *      `x-subject-id` response header (detects login redirects to `account.siliconflow.cn/login`).
 *    - `GET https://cloud.siliconflow.cn/walletd-server/api/v1/subject/profile/peek` with
 *      `Cookie` + `x-subject-id` -> parse `financialInfo.balance` (integer string in 10^-12 CNY).
 * 2. Fallback: Isolated hidden WebView on `/me/expensebill` running the same 2-step fetch plus
 *    8-second SPA DOM polling, with an "Open Console" button always available on the card.
 */
@Singleton
class SiliconFlowProvider @Inject constructor(
    private val webViewExecutor: HiddenWebViewExecutor,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.SILICONFLOW

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult {
        val now = System.currentTimeMillis()
        if (credentials.cookiesJson.isNullOrBlank()) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Please sign in to cloud.siliconflow.cn via built-in WebView first",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val origin = account.effectiveBaseUrl()
            .ifBlank { DEFAULT_CONSOLE_ORIGIN }
            .trimEnd('/')
        val cookieHeader = resolveMergedCookieHeader(credentials.cookiesJson, origin)

        // Step 1: Try direct 2-step Console Wallet API over OkHttp first
        if (cookieHeader.isNotBlank()) {
            when (val direct = fetchDirectConsoleWallet(origin, cookieHeader, now)) {
                is DirectWalletOutcome.Success -> return direct.result
                is DirectWalletOutcome.DefinitiveError -> return direct.result
                DirectWalletOutcome.FallbackToWebView -> Unit
            }
        }

        // Step 2: Hidden WebView fallback on /me/expensebill (runs 2-step wallet API + DOM polling)
        val pageUrl = "$origin$EXPENSE_BILL_PATH"
        val response = webViewExecutor.evaluateOnPage(
            accountId = account.id,
            pageUrl = pageUrl,
            cookieSnapshotJson = credentials.cookiesJson,
            jsAsyncBody = CONSOLE_PROBE_JS,
            waitAfterLoadMs = 1_200L,
            timeoutMs = 28_000L,
            desktopUserAgent = true,
        )

        if (response.errorMessage != null) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.NETWORK_ERROR,
                    message = "SiliconFlow console probe error: ${response.errorMessage}. You can tap \"Open Console\" to view directly.",
                    isTransient = true,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val probe = runCatching {
            json.decodeFromString<SiliconFlowProbeResult>(response.body)
        }.getOrElse { ex ->
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = "Unable to parse SiliconFlow console page (${ex.message}). Tap \"Open Console\" to inspect directly.",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        if (probe.loggedOut) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CREDENTIALS,
                    message = "SiliconFlow console session expired; please sign in again via WebView",
                    httpStatus = 401,
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val total = probe.totalBalance ?: probe.chargeBalance
        if (!probe.ok || total == null) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = buildString {
                        append("Could not automatically extract SiliconFlow balance")
                        if (!probe.reason.isNullOrBlank()) append(" (${probe.reason})")
                        append(". Tap \"Open Console\" on the card to view directly.")
                    },
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }

        val extraParts = buildList {
            if (probe.giftBalance != null) add("Gift: ${formatDecimal(probe.giftBalance)}")
            if (probe.chargeBalance != null) add("Paid: ${formatDecimal(probe.chargeBalance)}")
        }

        val item = QuotaItem(
            id = "siliconflow_balance_${probe.currency.uppercase(Locale.US)}",
            planName = "Console Balance (${probe.currency.uppercase(Locale.US)})",
            type = QuotaType.BALANCE,
            remaining = total,
            used = null,
            total = null,
            unit = probe.currency.uppercase(Locale.US),
            extra = extraParts.joinToString(" · ").takeIf { it.isNotEmpty() },
            resetAtEpochMs = null,
            updatedAtEpochMs = now,
        )

        return ProviderFetchResult.Success(items = listOf(item), fetchedAtEpochMs = now)
    }

    private sealed interface DirectWalletOutcome {
        data class Success(val result: ProviderFetchResult.Success) : DirectWalletOutcome
        data class DefinitiveError(val result: ProviderFetchResult.Failure) : DirectWalletOutcome
        data object FallbackToWebView : DirectWalletOutcome
    }

    private suspend fun fetchDirectConsoleWallet(
        origin: String,
        cookieHeader: String,
        now: Long,
    ): DirectWalletOutcome = withContext(Dispatchers.IO) {
        val noRedirectClient = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        var currentUrl = "$origin$EXPENSE_BILL_PATH"
        var subjectId: String? = null

        // Step A: GET /me/expensebill (follow up to 3 same-origin redirects) to extract x-subject-id
        try {
            for (attempt in 0 until 4) {
                val req = Request.Builder()
                    .url(currentUrl)
                    .header("Cookie", cookieHeader)
                    .header("Accept", "text/html,application/xhtml+xml,application/json")
                    .header("User-Agent", DESKTOP_UA)
                    .get()
                    .build()
                var shouldBreak = false
                noRedirectClient.newCall(req).execute().use { resp ->
                    val hdrSubject = resp.header("x-subject-id")?.trim()
                    if (!hdrSubject.isNullOrEmpty()) {
                        subjectId = hdrSubject
                        shouldBreak = true
                        return@use
                    }
                    if (resp.code == 401) {
                        return@withContext DirectWalletOutcome.DefinitiveError(
                            ProviderFetchResult.Failure(
                                error = ProviderError(
                                    code = ProviderErrorCode.INVALID_CREDENTIALS,
                                    message = "SiliconFlow console session expired (HTTP 401); please sign in again via WebView",
                                    httpStatus = 401,
                                    isTransient = false,
                                ),
                                fetchedAtEpochMs = now,
                            ),
                        )
                    }
                    if (resp.code in 300..399) {
                        val loc = resp.header("Location")?.trim().orEmpty()
                        if (loc.contains("account.siliconflow.cn/login", ignoreCase = true) ||
                            loc.contains("/login", ignoreCase = true)
                        ) {
                            return@withContext DirectWalletOutcome.DefinitiveError(
                                ProviderFetchResult.Failure(
                                    error = ProviderError(
                                        code = ProviderErrorCode.INVALID_CREDENTIALS,
                                        message = "SiliconFlow console session expired; please sign in again via WebView",
                                        httpStatus = 401,
                                        isTransient = false,
                                    ),
                                    fetchedAtEpochMs = now,
                                ),
                            )
                        }
                        val nextUrl = currentUrl.toHttpUrlOrNull()?.resolve(loc)?.toString()
                        if (nextUrl != null && nextUrl.startsWith(origin, ignoreCase = true)) {
                            currentUrl = nextUrl
                        } else {
                            return@withContext DirectWalletOutcome.FallbackToWebView
                        }
                    } else {
                        shouldBreak = true
                    }
                }
                if (shouldBreak) break
            }
        } catch (_: IOException) {
            return@withContext DirectWalletOutcome.FallbackToWebView
        }

        val resolvedSubject = subjectId?.takeIf { it.isNotBlank() }
            ?: return@withContext DirectWalletOutcome.FallbackToWebView

        // Step B: GET /walletd-server/api/v1/subject/profile/peek with x-subject-id
        val peekReq = Request.Builder()
            .url("$origin$WALLET_PEEK_PATH")
            .header("Cookie", cookieHeader)
            .header("x-subject-id", resolvedSubject)
            .header("Accept", "application/json")
            .header("Referer", "$origin$EXPENSE_BILL_PATH")
            .header("User-Agent", DESKTOP_UA)
            .get()
            .build()

        try {
            okHttpClient.newCall(peekReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@withContext DirectWalletOutcome.DefinitiveError(
                        ProviderFetchResult.Failure(
                            error = ProviderError(
                                code = ProviderErrorCode.INVALID_CREDENTIALS,
                                message = "SiliconFlow console session expired (HTTP 401); please sign in again",
                                httpStatus = 401,
                                isTransient = false,
                            ),
                            fetchedAtEpochMs = now,
                        ),
                    )
                }
                if (resp.code == 403) {
                    return@withContext DirectWalletOutcome.DefinitiveError(
                        ProviderFetchResult.Failure(
                            error = ProviderError(
                                code = ProviderErrorCode.NO_ENTITLEMENT,
                                message = "HTTP 403: SiliconFlow console balance access denied",
                                httpStatus = 403,
                                isTransient = false,
                            ),
                            fetchedAtEpochMs = now,
                        ),
                    )
                }
                if (resp.code == 429) {
                    return@withContext DirectWalletOutcome.DefinitiveError(
                        ProviderFetchResult.Failure(
                            error = ProviderError(
                                code = ProviderErrorCode.RATE_LIMITED,
                                message = "HTTP 429: SiliconFlow rate limited",
                                httpStatus = 429,
                                isTransient = true,
                            ),
                            fetchedAtEpochMs = now,
                        ),
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext DirectWalletOutcome.FallbackToWebView
                }

                val parsedBalance = parseWalletPeekBalanceCny(body)
                    ?: return@withContext DirectWalletOutcome.FallbackToWebView

                val item = QuotaItem(
                    id = "siliconflow_balance_CNY",
                    planName = "Console Balance (CNY)",
                    type = QuotaType.BALANCE,
                    remaining = parsedBalance,
                    used = null,
                    total = null,
                    unit = "CNY",
                    extra = "Via Console Wallet",
                    resetAtEpochMs = null,
                    updatedAtEpochMs = now,
                )
                DirectWalletOutcome.Success(
                    ProviderFetchResult.Success(items = listOf(item), fetchedAtEpochMs = now),
                )
            }
        } catch (_: IOException) {
            DirectWalletOutcome.FallbackToWebView
        }
    }

    /**
     * Parses `financialInfo.balance` (or `data.financialInfo.balance`) integer string scaled by 10^-12 CNY.
     */
    internal fun parseWalletPeekBalanceCny(body: String): Double? {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val data = (root["data"] as? JsonObject) ?: root
            val financialInfo = (data["financialInfo"] as? JsonObject)
                ?: (root["financialInfo"] as? JsonObject)
                ?: return@runCatching null
            val rawBalance = (financialInfo["balance"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?: return@runCatching null
            if (rawBalance.isEmpty() || rawBalance.contains('.')) return@runCatching null
            val scaled = BigDecimal(rawBalance)
            scaled.divide(PICO_CNY_DIVISOR, 4, RoundingMode.HALF_UP).toDouble()
        }.getOrNull()
    }

    private fun resolveMergedCookieHeader(cookiesJson: String, origin: String): String {
        val snapshot = CookieSnapshot.decode(cookiesJson)
        if (snapshot != null) {
            return snapshot.mergedCookieHeader(
                preferredOrigins = listOf(origin, DEFAULT_CONSOLE_ORIGIN, "https://siliconflow.cn"),
            )
        }
        return cookiesJson.trim()
    }

    private fun formatDecimal(value: Double): String = String.format(Locale.US, "%.2f", value)

    companion object {
        const val DEFAULT_CONSOLE_ORIGIN = "https://cloud.siliconflow.cn"
        const val EXPENSE_BILL_PATH = "/me/expensebill"
        const val WALLET_PEEK_PATH = "/walletd-server/api/v1/subject/profile/peek"
        const val CONSOLE_LOGIN_URL = "https://cloud.siliconflow.cn/me/expensebill"
        val CAPTURE_ORIGINS = arrayListOf(
            "https://cloud.siliconflow.cn",
            "https://siliconflow.cn",
            "https://account.siliconflow.cn",
        )
        private val PICO_CNY_DIVISOR = BigDecimal("1000000000000")
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val CONSOLE_PROBE_JS = """
            if (location.hostname.includes('account.siliconflow') || location.pathname.includes('/login')) {
              return JSON.stringify({ ok: false, loggedOut: true, reason: 'redirected_to_login' });
            }

            // 1. Official 2-step console wallet API (x-subject-id from /me/expensebill -> walletd-server)
            try {
              const pageResp = await fetch('/me/expensebill', { credentials: 'include' });
              if (pageResp.status === 401) {
                return JSON.stringify({ ok: false, loggedOut: true, reason: 'http_401' });
              }
              const subjectId = pageResp.headers.get('x-subject-id');
              if (subjectId) {
                const wr = await fetch('/walletd-server/api/v1/subject/profile/peek', {
                  credentials: 'include',
                  headers: { 'Accept': 'application/json', 'x-subject-id': subjectId }
                });
                if (wr.status === 401) {
                  return JSON.stringify({ ok: false, loggedOut: true, reason: 'http_401' });
                }
                if (wr.ok) {
                  const wj = await wr.json();
                  const fi = (wj && wj.data && wj.data.financialInfo) || (wj && wj.financialInfo);
                  if (fi && fi.balance !== undefined && fi.balance !== null && String(fi.balance).trim() !== '') {
                    const num = Number(fi.balance) / 1e12;
                    if (!Number.isNaN(num)) {
                      return JSON.stringify({ ok: true, totalBalance: num, currency: 'CNY', source: 'walletd_peek' });
                    }
                  }
                }
              }
            } catch (_) {}

            // 2. Poll rendered DOM up to 7 seconds for async React hydration
            const patterns = [
              /(?:总余额|可用余额|账户余额|当前余额|Total Balance|Balance)[^\d¥￥-]{0,24}[¥￥]?\s*(-?[0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)/i,
              /[¥￥]\s*(-?[0-9]+(?:,[0-9]{3})*\.[0-9]{2})/
            ];
            for (let attempt = 0; attempt < 14; attempt++) {
              if (location.hostname.includes('account.siliconflow') || location.pathname.includes('/login')) {
                return JSON.stringify({ ok: false, loggedOut: true, reason: 'redirected_to_login' });
              }
              const text = ((document.body && document.body.innerText) || (document.body && document.body.textContent) || '');
              for (const re of patterns) {
                const m = text.match(re);
                if (m && m[1]) {
                  const val = Number(m[1].replace(/,/g, ''));
                  if (!Number.isNaN(val)) {
                    return JSON.stringify({ ok: true, totalBalance: val, currency: 'CNY', source: 'dom' });
                  }
                }
              }
              await new Promise(r => setTimeout(r, 500));
            }
            const loc = location.hostname + location.pathname;
            return JSON.stringify({ ok: false, loggedOut: false, reason: 'dom_not_matched:' + loc });
        """.trimIndent()
    }
}
