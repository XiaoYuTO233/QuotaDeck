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
import io.github.xiaoyuto233.quotadeck.engine.signing.VolcengineV4Signer
import io.github.xiaoyuto233.quotadeck.engine.webview.HiddenWebViewExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class VolcengineBalanceResponse(
    @SerialName("ResponseMetadata") val metadata: VolcengineMetadata? = null,
    @SerialName("Result") val result: VolcengineBalanceResult? = null,
)

@Serializable
private data class VolcengineMetadata(
    @SerialName("Error") val error: VolcengineApiError? = null,
)

@Serializable
private data class VolcengineApiError(
    @SerialName("Code") val code: String? = null,
    @SerialName("Message") val message: String? = null,
)

@Serializable
private data class VolcengineBalanceResult(
    @SerialName("AvailableBalance") val availableBalance: String? = null,
    @SerialName("CashBalance") val cashBalance: String? = null,
    @SerialName("ArrearsBalance") val arrearsBalance: String? = null,
    @SerialName("CreditLimit") val creditLimit: String? = null,
    @SerialName("FreezeAmount") val freezeAmount: String? = null,
)

@Serializable
private data class VolcConsoleProbeResult(
    @SerialName("ok") val ok: Boolean = false,
    @SerialName("loggedOut") val loggedOut: Boolean = false,
    @SerialName("balance") val balance: Double? = null,
    @SerialName("currency") val currency: String = "CNY",
    @SerialName("reason") val reason: String? = null,
)

/**
 * Volcengine Ark account balance provider supporting two modes:
 * 1. Billing AK/SK mode: lightweight HMAC-SHA256 V4 signing against billing QueryBalanceAcct.
 * 2. Mobile WebView mode: isolated WebView login to console.volcengine.com/finance/overview + DOM probe & Open Console fallback.
 */
@Singleton
class VolcengineArkProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val webViewExecutor: HiddenWebViewExecutor,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.VOLCENGINE_ARK

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val ak = credentials.accessKeyId?.trim().orEmpty()
        val sk = credentials.accessKeySecret?.trim().orEmpty()
        val cookies = credentials.cookiesJson?.trim().orEmpty()

        if (ak.isNotEmpty() && sk.isNotEmpty()) {
            return@withContext fetchViaSignedApi(account, ak, sk, now)
        }
        if (cookies.isNotEmpty()) {
            return@withContext fetchViaConsoleWebView(account, cookies, now)
        }

        ProviderFetchResult.Failure(
            error = ProviderError(
                code = ProviderErrorCode.INVALID_CONFIGURATION,
                message = "Sign in to Volcengine Console via WebView or provide billing AccessKey ID & Secret",
                isTransient = false,
            ),
            fetchedAtEpochMs = now,
        )
    }

    private suspend fun fetchViaConsoleWebView(
        account: Account,
        cookiesJson: String,
        now: Long,
    ): ProviderFetchResult {
        val response = webViewExecutor.evaluateOnPage(
            accountId = account.id,
            pageUrl = CONSOLE_FINANCE_URL,
            cookieSnapshotJson = cookiesJson,
            jsAsyncBody = CONSOLE_BALANCE_PROBE_JS,
            waitAfterLoadMs = 1_200L,
            timeoutMs = 28_000L,
            desktopUserAgent = true,
        )
        if (response.errorMessage != null) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.NETWORK_ERROR,
                    message = "Volcengine WebView probe failed: ${response.errorMessage}. Tap \"Open Console\" on the card.",
                    isTransient = true,
                ),
                fetchedAtEpochMs = now,
            )
        }
        val probe = runCatching {
            json.decodeFromString<VolcConsoleProbeResult>(response.body)
        }.getOrNull()

        if (probe?.loggedOut == true) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CREDENTIALS,
                    message = "Volcengine console session expired; please sign in again via WebView",
                    httpStatus = 401,
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )
        }
        if (probe?.ok == true && probe.balance != null) {
            val currency = probe.currency.uppercase(Locale.US).ifBlank { "CNY" }
            return ProviderFetchResult.Success(
                items = listOf(
                    QuotaItem(
                        id = "volcengine_balance_$currency",
                        planName = "Cloud Balance ($currency)",
                        type = QuotaType.BALANCE,
                        remaining = probe.balance,
                        used = null,
                        total = null,
                        unit = currency,
                        extra = "Via WebView Console",
                        resetAtEpochMs = null,
                        updatedAtEpochMs = now,
                    ),
                ),
                fetchedAtEpochMs = now,
            )
        }
        return ProviderFetchResult.Failure(
            error = ProviderError(
                code = ProviderErrorCode.PARSE_ERROR,
                message = "Could not automatically read Volcengine console balance (${probe?.reason ?: "layout changed"}). Tap \"Open Console\" on the card or configure AK/SK.",
                isTransient = false,
            ),
            fetchedAtEpochMs = now,
        )
    }

    private fun fetchViaSignedApi(
        account: Account,
        ak: String,
        sk: String,
        now: Long,
    ): ProviderFetchResult {
        val baseUrl = account.effectiveBaseUrl().ifBlank { DEFAULT_ENDPOINT }
        val baseParsed = baseUrl.toHttpUrlOrNull()
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Invalid Volcengine endpoint URL: $baseUrl",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )

        val queryParams = linkedMapOf(
            "Action" to ACTION,
            "Version" to VERSION,
        )
        val requestUrl = baseParsed.newBuilder()
            .setQueryParameter("Action", ACTION)
            .setQueryParameter("Version", VERSION)
            .build()

        val hostHeader = if (
            (requestUrl.scheme == "https" && requestUrl.port == 443) ||
            (requestUrl.scheme == "http" && requestUrl.port == 80)
        ) {
            requestUrl.host
        } else {
            "${requestUrl.host}:${requestUrl.port}"
        }

        val signed = VolcengineV4Signer.sign(
            method = "GET",
            host = hostHeader,
            canonicalPath = requestUrl.encodedPath.ifEmpty { "/" },
            queryParams = queryParams,
            region = REGION,
            service = SERVICE,
            body = ByteArray(0),
            accessKeyId = ak,
            secretAccessKey = sk,
        )

        val requestBuilder = Request.Builder()
            .url(requestUrl)
            .get()
        signed.headers.forEach { (k, v) ->
            if (!k.equals("host", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }

        return try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                val parsed = runCatching {
                    json.decodeFromString<VolcengineBalanceResponse>(bodyString)
                }.getOrNull()

                val apiError = parsed?.metadata?.error
                if (!response.isSuccessful || apiError != null || parsed?.result == null) {
                    return ProviderFetchResult.Failure(
                        error = mapVolcError(response.code, apiError?.code, apiError?.message, bodyString),
                        fetchedAtEpochMs = now,
                    )
                }

                val res = parsed.result
                val available = parseAmount(res.availableBalance)
                val cash = parseAmount(res.cashBalance)
                val arrears = parseAmount(res.arrearsBalance)
                val credit = parseAmount(res.creditLimit)
                val displayAmount = available ?: cash ?: 0.0

                val extraParts = buildList {
                    if (cash != null) add("Cash: ${formatDecimal(cash)}")
                    if (credit != null && credit != 0.0) add("Credit: ${formatDecimal(credit)}")
                    if (arrears != null && arrears != 0.0) add("Arrears: ${formatDecimal(arrears)}")
                }

                val item = QuotaItem(
                    id = "volcengine_balance_CNY",
                    planName = "Cloud Balance (CNY)",
                    type = QuotaType.BALANCE,
                    remaining = displayAmount,
                    used = null,
                    total = null,
                    unit = "CNY",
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

    private fun parseAmount(raw: String?): Double? =
        raw?.replace(",", "")?.trim()?.toDoubleOrNull()

    private fun formatDecimal(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun mapVolcError(
        httpStatus: Int,
        apiCode: String?,
        apiMessage: String?,
        rawBody: String,
    ): ProviderError {
        val codeStr = apiCode.orEmpty()
        val detail = apiMessage?.takeIf { it.isNotBlank() } ?: rawBody.take(160).replace("\n", " ")
        return when {
            codeStr.contains("Signature", ignoreCase = true) ||
                codeStr.contains("InvalidAccessKey", ignoreCase = true) ||
                codeStr.contains("AuthFailure", ignoreCase = true) ||
                httpStatus == 401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "Volcengine auth failed (${codeStr.ifEmpty { "HTTP $httpStatus" }}): $detail",
                httpStatus = httpStatus,
                isTransient = false,
            )
            codeStr.contains("AccessDenied", ignoreCase = true) ||
                codeStr.contains("Unauthorized", ignoreCase = true) ||
                httpStatus == 403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "Volcengine IAM lacks billing QueryBalanceAcct permission: $detail",
                httpStatus = httpStatus,
                isTransient = false,
            )
            codeStr.contains("FlowLimit", ignoreCase = true) ||
                codeStr.contains("Throttl", ignoreCase = true) ||
                httpStatus == 429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "Volcengine rate limited: $detail",
                httpStatus = httpStatus,
                isTransient = true,
            )
            else -> ProviderError(
                code = ProviderErrorCode.HTTP_ERROR,
                message = "Volcengine error (${codeStr.ifEmpty { "HTTP $httpStatus" }}): $detail",
                httpStatus = httpStatus,
                isTransient = httpStatus >= 500,
            )
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://open.volcengineapi.com/"
        const val CONSOLE_FINANCE_URL = "https://console.volcengine.com/finance/overview"
        const val ACTION = "QueryBalanceAcct"
        const val VERSION = "2022-01-01"
        const val REGION = "cn-north-1"
        const val SERVICE = "billing"
        val CAPTURE_ORIGINS = arrayListOf(
            "https://console.volcengine.com",
            "https://volcengine.com",
            "https://www.volcengine.com",
        )

        private val CONSOLE_BALANCE_PROBE_JS = """
            const patterns = [
              /(?:可用余额|现金余额|账户余额|可用额度|Available Balance)[^\d¥￥-]{0,30}[¥￥]?\s*(-?[0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)/i,
              /[¥￥]\s*(-?[0-9]+(?:,[0-9]{3})*\.[0-9]{2})/
            ];
            for (let attempt = 0; attempt < 18; attempt++) {
              if (location.pathname.includes('/auth/login') || location.href.toLowerCase().includes('/login')) {
                return JSON.stringify({ ok: false, loggedOut: true, reason: 'login_required' });
              }
              const text = ((document.body && document.body.innerText) || (document.body && document.body.textContent) || '');
              for (const re of patterns) {
                const m = text.match(re);
                if (m && m[1]) {
                  const v = Number(m[1].replace(/,/g, ''));
                  if (!Number.isNaN(v)) {
                    return JSON.stringify({ ok: true, balance: v, currency: 'CNY' });
                  }
                }
              }
              await new Promise(r => setTimeout(r, 500));
            }
            const loc = (location.hostname || '') + (location.pathname || '');
            const title = (document.title || '').slice(0, 40);
            return JSON.stringify({ ok: false, loggedOut: false, reason: 'dom_not_matched:' + loc + (title ? ' (' + title + ')' : '') });
        """.trimIndent()
    }
}
