package io.github.xiaoyuto233.quotadeck.engine.nativeprovider

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.engine.webview.HiddenWebViewExecutor
import io.github.xiaoyuto233.quotadeck.engine.webview.WebViewFetchResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CloudBalanceProvidersTest {

    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = OkHttpClient()
    private val stubWebView = object : HiddenWebViewExecutor {
        override suspend fun fetchSameOrigin(
            accountId: String,
            originUrl: String,
            targetPathOrUrl: String,
            cookieSnapshotJson: String?,
            extraHeaders: Map<String, String>,
            timeoutMs: Long,
        ): WebViewFetchResponse = error("Not expected")

        override suspend fun evaluateOnPage(
            accountId: String,
            pageUrl: String,
            cookieSnapshotJson: String?,
            jsAsyncBody: String,
            waitAfterLoadMs: Long,
            timeoutMs: Long,
            desktopUserAgent: Boolean,
        ): WebViewFetchResponse = WebViewFetchResponse(
            statusCode = 200,
            body = """{"ok":true,"balance":321.50,"currency":"CNY"}""",
        )
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `AliyunBailianProvider signs V3 request and parses comma-formatted CNY balance`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "Code": "200",
                      "Success": true,
                      "Data": {
                        "AvailableAmount": "1,234.56",
                        "AvailableCashAmount": "1,000.00",
                        "CreditAmount": "234.56",
                        "Currency": "CNY"
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val provider = AliyunBailianProvider(client, json, stubWebView)
        val account = Account(
            id = "ali-1",
            platformType = PlatformType.ALIYUN_BAILIAN,
            alias = "Bailian RAM",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(accessKeyId = "LTAI123", accessKeySecret = "SECRET123"),
        )

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("QueryAccountBalance", req.getHeader("x-acs-action"))
        assertEquals("2017-12-14", req.getHeader("x-acs-version"))
        assertTrue(req.getHeader("Authorization")!!.startsWith("ACS3-HMAC-SHA256 Credential=LTAI123,"))

        assertTrue(result is ProviderFetchResult.Success)
        val item = (result as ProviderFetchResult.Success).items.single()
        assertEquals(QuotaType.BALANCE, item.type)
        assertEquals("CNY", item.unit)
        assertEquals(1234.56, item.remaining!!, 0.001)
        assertTrue(item.extra!!.contains("1000.00"))
    }

    @Test
    fun `AliyunBailianProvider falls back to WebView console mode when cookies are configured`() = runTest {
        val provider = AliyunBailianProvider(client, json, stubWebView)
        val account = Account("ali-wv", PlatformType.ALIYUN_BAILIAN, "Bailian Web", createdAtEpochMs = 1L)
        val result = provider.fetch(account, CredentialPayload(cookiesJson = """{"cookiesByOrigin":{"https://billing-cost.console.aliyun.com":"sid=1"}}"""))
        assertTrue(result is ProviderFetchResult.Success)
        assertEquals(321.50, (result as ProviderFetchResult.Success).items.single().remaining!!, 0.01)
    }

    @Test
    fun `AliyunBailianProvider maps NoPermission to NO_ENTITLEMENT`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"Code":"NoPermission","Message":"RAM user lacks permission","Success":false}"""),
        )

        val provider = AliyunBailianProvider(client, json, stubWebView)
        val account = Account(
            id = "ali-2",
            platformType = PlatformType.ALIYUN_BAILIAN,
            alias = "NoPerm",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(accessKeyId = "AK", accessKeySecret = "SK"))
        assertTrue(result is ProviderFetchResult.Failure)
        assertEquals(ProviderErrorCode.NO_ENTITLEMENT, (result as ProviderFetchResult.Failure).error.code)
    }

    @Test
    fun `VolcengineArkProvider signs V4 request and parses AvailableBalance`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "ResponseMetadata": { "RequestId": "req-1" },
                      "Result": {
                        "AvailableBalance": "588.20",
                        "CashBalance": "500.20",
                        "CreditLimit": "88.00",
                        "ArrearsBalance": "0.00"
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val provider = VolcengineArkProvider(client, json, stubWebView)
        val account = Account(
            id = "volc-1",
            platformType = PlatformType.VOLCENGINE_ARK,
            alias = "Ark Billing",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(accessKeyId = "AKLT123", accessKeySecret = "SK456"),
        )

        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertTrue(req.path!!.contains("Action=QueryBalanceAcct"))
        assertTrue(req.path!!.contains("Version=2022-01-01"))
        assertTrue(req.getHeader("Authorization")!!.startsWith("HMAC-SHA256 Credential=AKLT123/"))

        assertTrue(result is ProviderFetchResult.Success)
        val item = (result as ProviderFetchResult.Success).items.single()
        assertEquals(QuotaType.BALANCE, item.type)
        assertEquals("CNY", item.unit)
        assertEquals(588.20, item.remaining!!, 0.001)
    }

    @Test
    fun `VolcengineArkProvider maps InvalidAccessKey to INVALID_CREDENTIALS`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody(
                    """
                    {
                      "ResponseMetadata": {
                        "Error": { "Code": "InvalidAccessKey", "Message": "Bad AK" }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val provider = VolcengineArkProvider(client, json, stubWebView)
        val account = Account(
            id = "volc-2",
            platformType = PlatformType.VOLCENGINE_ARK,
            alias = "Bad AK",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(accessKeyId = "BAD", accessKeySecret = "SK"))
        assertTrue(result is ProviderFetchResult.Failure)
        assertEquals(ProviderErrorCode.INVALID_CREDENTIALS, (result as ProviderFetchResult.Failure).error.code)
    }
}
