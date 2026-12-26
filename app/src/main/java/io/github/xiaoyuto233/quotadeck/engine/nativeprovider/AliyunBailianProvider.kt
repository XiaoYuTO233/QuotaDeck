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
import io.github.xiaoyuto233.quotadeck.engine.signing.AliyunV3Signer
import io.github.xiaoyuto233.quotadeck.engine.webview.HiddenWebViewExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class AliyunBalanceEnvelope(
    @SerialName("Code") val code: String? = null,
    @SerialName("Message") val message: String? = null,
    @SerialName("Success") val success: Boolean? = null,
    @SerialName("Data") val data: AliyunBalanceData? = null,
)

@Serializable
private data class AliyunBalanceData(
    @SerialName("AvailableAmount") val availableAmount: String? = null,
    @SerialName("AvailableCashAmount") val availableCashAmount: String? = null,
    @SerialName("CreditAmount") val creditAmount: String? = null,
    @SerialName("MybankCreditAmount") val mybankCreditAmount: String? = null,
    @SerialName("Currency") val currency: String? = null,
)

@Serializable
private data class CloudConsoleProbeResult(
    @SerialName("ok") val ok: Boolean = false,
    @SerialName("loggedOut") val loggedOut: Boolean = false,
    @SerialName("balance") val balance: Double? = null,
    @SerialName("currency") val currency: String = "CNY",
    @SerialName("reason") val reason: String? = null,
)

/**
 * Alibaba Cloud Bailian account balance provider supporting two modes:
 * 1. RAM AK/SK mode: lightweight ACS3-HMAC-SHA256 V3 signing against BssOpenApi QueryAccountBalance.
 * 2. Mobile WebView mode: isolated WebView login to billing-cost.console.aliyun.com + DOM probe & Open Console fallback.
 */
@Singleton
class AliyunBailianProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val webViewExecutor: HiddenWebViewExecutor,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.ALIYUN_BAILIAN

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
                message = "Sign in to Alibaba Cloud Console via WebView or provide RAM AccessKey ID & Secret",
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
            pageUrl = CONSOLE_BILLING_URL,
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
                    message = "Alibaba Cloud WebView probe failed: ${response.errorMessage}. Tap \"Open Console\" on the card.",
                    isTransient = true,
                ),
                fetchedAtEpochMs = now,
            )
        }
        val probe = runCatching {
            json.decodeFromString<CloudConsoleProbeResult>(response.body)
        }.getOrNull()

        if (probe?.loggedOut == true) {
            return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CREDENTIALS,
                    message = "Alibaba Cloud console session expired; please sign in again via WebView",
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
                        id = "aliyun_balance_$currency",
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
                message = "Could not automatically read Alibaba Cloud console balance (${probe?.reason ?: "layout changed"}). Tap \"Open Console\" on the card or configure RAM AK/SK.",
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
        val parsedUrl = baseUrl.toHttpUrlOrNull()
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Invalid Alibaba Cloud endpoint URL: $baseUrl",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )

        val hostHeader = if (
            (parsedUrl.scheme == "https" && parsedUrl.port == 443) ||
            (parsedUrl.scheme == "http" && parsedUrl.port == 80)
        ) {
            parsedUrl.host
        } else {
            "${parsedUrl.host}:${parsedUrl.port}"
        }

        val signed = AliyunV3Signer.sign(
            method = "POST",
            host = hostHeader,
            canonicalPath = parsedUrl.encodedPath.ifEmpty { "/" },
            action = ACTION,
            version = VERSION,
            body = ByteArray(0),
            accessKeyId = ak,
            accessKeySecret = sk,
        )

        val requestBuilder = Request.Builder()
            .url(parsedUrl)
            .post(ByteArray(0).toRequestBody("application/json; charset=utf-8".toMediaType()))
        signed.headers.forEach { (k, v) ->
            if (!k.equals("host", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }

        return try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                val envelope = runCatching {
                    json.decodeFromString<AliyunBalanceEnvelope>(bodyString)
                }.getOrNull()

                if (!response.isSuccessful || envelope?.success == false || envelope?.data == null) {
                    return ProviderFetchResult.Failure(
                        error = mapAliyunError(response.code, envelope?.code, envelope?.message, bodyString),
                        fetchedAtEpochMs = now,
                    )
                }

                val data = envelope.data
                val currency = data.currency?.uppercase(Locale.US)?.ifBlank { "CNY" } ?: "CNY"
                val available = parseAmount(data.availableAmount)
                val cash = parseAmount(data.availableCashAmount)
                val credit = parseAmount(data.creditAmount)
                val displayAmount = available ?: cash ?: 0.0

                val extraParts = buildList {
                    if (cash != null) add("Cash: ${formatDecimal(cash)}")
                    if (credit != null && credit != 0.0) add("Credit: ${formatDecimal(credit)}")
                }

                val item = QuotaItem(
                    id = "aliyun_balance_$currency",
                    planName = "Cloud Balance ($currency)",
                    type = QuotaType.BALANCE,
                    remaining = displayAmount,
                    used = null,
                    total = null,
                    unit = currency,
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

    private fun mapAliyunError(
        httpStatus: Int,
        apiCode: String?,
        apiMessage: String?,
        rawBody: String,
    ): ProviderError {
        val codeStr = apiCode.orEmpty()
        val detail = apiMessage?.takeIf { it.isNotBlank() } ?: rawBody.take(160).replace("\n", " ")
        return when {
            codeStr.contains("InvalidAccessKeyId", ignoreCase = true) ||
                codeStr.contains("SignatureDoesNotMatch", ignoreCase = true) ||
                httpStatus == 401 -> ProviderError(
                code = ProviderErrorCode.INVALID_CREDENTIALS,
                message = "Alibaba Cloud auth failed (${codeStr.ifEmpty { "HTTP $httpStatus" }}): $detail",
                httpStatus = httpStatus,
                isTransient = false,
            )
            codeStr.contains("Forbidden", ignoreCase = true) ||
                codeStr.contains("NoPermission", ignoreCase = true) ||
                httpStatus == 403 -> ProviderError(
                code = ProviderErrorCode.NO_ENTITLEMENT,
                message = "RAM sub-account lacks BssOpenApi QueryAccountBalance permission: $detail",
                httpStatus = httpStatus,
                isTransient = false,
            )
            codeStr.contains("Throttling", ignoreCase = true) || httpStatus == 429 -> ProviderError(
                code = ProviderErrorCode.RATE_LIMITED,
                message = "Alibaba Cloud rate limited: $detail",
                httpStatus = httpStatus,
                isTransient = true,
            )
            else -> ProviderError(
                code = ProviderErrorCode.HTTP_ERROR,
                message = "Alibaba Cloud error (${codeStr.ifEmpty { "HTTP $httpStatus" }}): $detail",
                httpStatus = httpStatus,
                isTransient = httpStatus >= 500,
            )
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://business.aliyuncs.com/"
        const val CONSOLE_BILLING_URL = "https://billing-cost.console.aliyun.com/home"
        const val ACTION = "QueryAccountBalance"
        const val VERSION = "2017-12-14"
        val CAPTURE_ORIGINS = arrayListOf(
            "https://billing-cost.console.aliyun.com",
            "https://usercenter2.aliyun.com",
            "https://home.console.aliyun.com",
            "https://account.aliyun.com",
            "https://aliyun.com",
            "https://www.aliyun.com",
        )

        private val CONSOLE_BALANCE_PROBE_JS = """
            function isLoginPage() {
              const h = (location.hostname || '').toLowerCase();
              const href = (location.href || '').toLowerCase();
              return h.includes('account.aliyun.com') || h.includes('signin.aliyun.com') ||
                h.includes('passport.aliyun.com') || href.includes('/login.htm');
            }
            function collectText() {
              let out = '';
              try {
                if (document.body) {
                  out += (document.body.innerText || '') + '\n' + (document.body.textContent || '');
                }
                const frames = document.querySelectorAll('iframe');
                for (let i = 0; i < frames.length; i++) {
                  try {
                    const fd = frames[i].contentDocument;
                    if (fd && fd.body) {
                      out += '\n' + (fd.body.innerText || fd.body.textContent || '');
                    }
                  } catch (_) {}
                }
              } catch (_) {}
              return out;
            }
            const patterns = [
              /(?:可用额度|可用余额|现金余额|账户余额|当前余额|Available Amount|Cash Balance|Available Balance)[^\d¥￥-]{0,30}[¥￥]?\s*(-?[0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)/i,
              /[¥￥]\s*(-?[0-9]+(?:,[0-9]{3})*\.[0-9]{2})/
            ];
            for (let attempt = 0; attempt < 18; attempt++) {
              if (isLoginPage()) {
                return JSON.stringify({ ok: false, loggedOut: true, reason: 'login_required' });
              }
              const text = collectText();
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
