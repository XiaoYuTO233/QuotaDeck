package io.github.xiaoyuto233.quotadeck.engine.nativeprovider

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.engine.webview.CookieSnapshot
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

class WebViewProvidersTest {

    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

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
    fun `OpenCodeZenProvider converts microCents to USD using isolated Console cookie and x-org-id`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "billingMode": "prepaid",
                      "mode": "pay-as-you-go",
                      "balanceMicroCents": "1234560000",
                      "availableMicroCents": "1500000000"
                    }
                    """.trimIndent(),
                ),
        )

        val snapshotJson = CookieSnapshot.encode(
            CookieSnapshot(
                cookiesByOrigin = mapOf("https://opencode.ai" to "__Host-console_session=sess_abc"),
            ),
        )
        val provider = OpenCodeZenProvider(OkHttpClient(), json)
        val account = Account(
            id = "zen-1",
            platformType = PlatformType.OPENCODE_ZEN,
            alias = "Zen Console",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(cookiesJson = snapshotJson, orgId = "org_test_42"),
        )

        val req = server.takeRequest()
        assertEquals("/console/api/billing/status", req.path)
        assertEquals("__Host-console_session=sess_abc", req.getHeader("Cookie"))
        assertEquals("org_test_42", req.getHeader("x-org-id"))

        assertTrue(result is ProviderFetchResult.Success)
        val item = (result as ProviderFetchResult.Success).items.single()
        assertEquals(QuotaType.BALANCE, item.type)
        assertEquals("USD", item.unit)
        assertEquals(12.3456, item.remaining!!, 0.0001)
    }

    @Test
    fun `OpenCodeZenProvider ignores invalid workspace orgId and auto-discovers real wrk id via console api orgs`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"id":"wrk_01REALORG123","name":"My Workspace"}]"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"pay-as-you-go","balanceMicroCents":"500000000"}"""),
        )

        val snapshotJson = CookieSnapshot.encode(
            CookieSnapshot(
                cookiesByOrigin = mapOf("https://opencode.ai" to "__Host-console_session=sess_xyz"),
            ),
        )
        val provider = OpenCodeZenProvider(OkHttpClient(), json)
        val account = Account(
            id = "zen-auto",
            platformType = PlatformType.OPENCODE_ZEN,
            alias = "OpenCode",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(cookiesJson = snapshotJson, orgId = "workspace"),
        )

        val orgsReq = server.takeRequest()
        assertEquals("/console/api/orgs", orgsReq.path)
        assertEquals("__Host-console_session=sess_xyz", orgsReq.getHeader("Cookie"))

        val billingReq = server.takeRequest()
        assertEquals("/console/api/billing/status", billingReq.path)
        assertEquals("wrk_01REALORG123", billingReq.getHeader("x-org-id"))

        assertTrue(result is ProviderFetchResult.Success)
        val item = (result as ProviderFetchResult.Success).items.single()
        assertEquals(5.0, item.remaining!!, 0.0001)
    }

    @Test
    fun `CodexProvider parses primary secondary windows and falls back to hidden WebView on Cloudflare 403`() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("<html>Just a moment...</html>"))

        var capturedHeaders: Map<String, String> = emptyMap()
        val fakeWebView = object : HiddenWebViewExecutor {
            override suspend fun fetchSameOrigin(
                accountId: String,
                originUrl: String,
                targetPathOrUrl: String,
                cookieSnapshotJson: String?,
                extraHeaders: Map<String, String>,
                timeoutMs: Long,
            ): WebViewFetchResponse {
                capturedHeaders = extraHeaders
                return WebViewFetchResponse(
                    statusCode = 200,
                    body = """
                    {
                      "plan_type": "plus",
                      "rate_limit": {
                        "allowed": true,
                        "limit_reached": false,
                        "primary_window": {
                          "used_percent": 35,
                          "limit_window_seconds": 18000,
                          "reset_at": 1766940073
                        },
                        "secondary_window": {
                          "used_percent": 18,
                          "limit_window_seconds": 604800,
                          "reset_at": 1767265215
                        }
                      }
                    }
                    """.trimIndent(),
                )
            }

            override suspend fun evaluateOnPage(
                accountId: String,
                pageUrl: String,
                cookieSnapshotJson: String?,
                jsAsyncBody: String,
                waitAfterLoadMs: Long,
                timeoutMs: Long,
                desktopUserAgent: Boolean,
            ): WebViewFetchResponse = error("Not expected")
        }

        val provider = CodexProvider(fakeWebView, OkHttpClient(), json)
        val account = Account(
            id = "codex-1",
            platformType = PlatformType.CODEX,
            alias = "Codex Plus",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )
        val authJson = """{"tokens":{"access_token":"jwt_tok","account_id":"acct_99"}}"""

        val result = provider.fetch(account, CredentialPayload(authJson = authJson))

        assertEquals("Bearer jwt_tok", capturedHeaders["Authorization"])
        assertEquals("acct_99", capturedHeaders["ChatGPT-Account-Id"])

        assertTrue(result is ProviderFetchResult.Success)
        val items = (result as ProviderFetchResult.Success).items
        assertEquals(2, items.size)
        assertEquals("5h Window", items[0].planName)
        assertEquals(35.0, items[0].used!!, 0.01)
        assertEquals(65.0, items[0].remaining!!, 0.01)
        assertEquals("Weekly (7d)", items[1].planName)
        assertEquals(18.0, items[1].used!!, 0.01)
    }

    @Test
    fun `CodexProvider succeeds directly via OkHttp and extracts chatgpt_account_id from JWT without launching WebView`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"plan_type":"pro","rate_limit":{"allowed":true,"primary_window":{"used_percent":22,"limit_window_seconds":18000}}}"""),
        )

        val neverUsedWebView = object : HiddenWebViewExecutor {
            override suspend fun fetchSameOrigin(
                accountId: String,
                originUrl: String,
                targetPathOrUrl: String,
                cookieSnapshotJson: String?,
                extraHeaders: Map<String, String>,
                timeoutMs: Long,
            ): WebViewFetchResponse = error("WebView should not be invoked when OkHttp succeeds")

            override suspend fun evaluateOnPage(
                accountId: String,
                pageUrl: String,
                cookieSnapshotJson: String?,
                jsAsyncBody: String,
                waitAfterLoadMs: Long,
                timeoutMs: Long,
                desktopUserAgent: Boolean,
            ): WebViewFetchResponse = error("WebView should not be invoked when OkHttp succeeds")
        }

        // Build a mock JWT carrying https://api.openai.com/auth.chatgpt_account_id
        val headerB64 = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"RS256"}""".toByteArray())
        val payloadB64 = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"https://api.openai.com/auth":{"chatgpt_account_id":"acct_from_jwt"}}""".toByteArray())
        val fakeJwt = "$headerB64.$payloadB64.sig"

        val baseOrigin = server.url("/").toString().trimEnd('/')
        val cookies = CookieSnapshot.encode(CookieSnapshot(mapOf(baseOrigin to "__Secure-next-auth.session-token=sess1")))
        val account = Account(
            id = "codex-direct",
            platformType = PlatformType.CODEX,
            alias = "Yeah ZL",
            customBaseUrl = baseOrigin,
            createdAtEpochMs = 1L,
        )

        val res = CodexProvider(neverUsedWebView, OkHttpClient(), json).fetch(
            account,
            CredentialPayload(
                cookiesJson = cookies,
                authJson = """{"tokens":{"access_token":"$fakeJwt"}}""",
            ),
        )

        val req = server.takeRequest()
        assertEquals("/backend-api/wham/usage", req.path)
        assertEquals("Bearer $fakeJwt", req.getHeader("Authorization"))
        assertEquals("acct_from_jwt", req.getHeader("ChatGPT-Account-Id"))
        assertEquals("__Secure-next-auth.session-token=sess1", req.getHeader("Cookie"))
        assertTrue(res is ProviderFetchResult.Success)
        assertEquals(22.0, (res as ProviderFetchResult.Success).items.single().used!!, 0.01)
    }

    @Test
    fun `SiliconFlowProvider fetches 2-step x-subject-id wallet balance directly via OkHttp`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("x-subject-id", "subj_12345")
                .setBody("<html>ok</html>"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"financialInfo":{"balance":"123450000000000"}}"""),
        )

        val neverUsedWebView = object : HiddenWebViewExecutor {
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
            ): WebViewFetchResponse = error("Not expected when direct wallet API succeeds")
        }

        val baseOrigin = server.url("/").toString().trimEnd('/')
        val cookies = CookieSnapshot.encode(
            CookieSnapshot(
                mapOf(
                    "https://siliconflow.cn" to "__SF_auth.session-token=sf_tok",
                    "https://cloud.siliconflow.cn" to "theme=light",
                ),
            ),
        )
        val account = Account(
            id = "sf-direct",
            platformType = PlatformType.SILICONFLOW,
            alias = "SF Direct",
            customBaseUrl = baseOrigin,
            createdAtEpochMs = 1L,
        )

        val res = SiliconFlowProvider(neverUsedWebView, OkHttpClient(), json).fetch(
            account,
            CredentialPayload(cookiesJson = cookies),
        )

        val step1 = server.takeRequest()
        assertEquals("/me/expensebill", step1.path)
        assertTrue(step1.getHeader("Cookie").orEmpty().contains("__SF_auth.session-token=sf_tok"))

        val step2 = server.takeRequest()
        assertEquals("/walletd-server/api/v1/subject/profile/peek", step2.path)
        assertEquals("subj_12345", step2.getHeader("x-subject-id"))

        assertTrue(res is ProviderFetchResult.Success)
        val item = (res as ProviderFetchResult.Success).items.single()
        assertEquals(123.45, item.remaining!!, 0.001)
        assertEquals("CNY", item.unit)
    }

    @Test
    fun `SiliconFlowProvider parses probe JSON and surfaces Open Console hint when layout changes`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>no subject header</html>"))
        val okExecutor = object : HiddenWebViewExecutor {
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
                body = """{"ok":true,"totalBalance":68.5,"chargeBalance":50.0,"giftBalance":18.5,"currency":"CNY"}""",
            )
        }

        val account = Account(
            id = "sf-1",
            platformType = PlatformType.SILICONFLOW,
            alias = "SF",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )
        val cookies = CookieSnapshot.encode(CookieSnapshot(mapOf("https://cloud.siliconflow.cn" to "sid=xyz")))

        val okRes = SiliconFlowProvider(okExecutor, OkHttpClient(), json).fetch(account, CredentialPayload(cookiesJson = cookies))
        assertTrue(okRes is ProviderFetchResult.Success)
        assertEquals(68.5, (okRes as ProviderFetchResult.Success).items.single().remaining!!, 0.01)

        // Fallback failure scenario
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>no subject header</html>"))
        val failExecutor = object : HiddenWebViewExecutor {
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
                body = """{"ok":false,"loggedOut":false,"reason":"dom_not_matched"}""",
            )
        }
        val failRes = SiliconFlowProvider(failExecutor, OkHttpClient(), json).fetch(account, CredentialPayload(cookiesJson = cookies))
        assertTrue(failRes is ProviderFetchResult.Failure)
        val err = (failRes as ProviderFetchResult.Failure).error
        assertEquals(ProviderErrorCode.PARSE_ERROR, err.code)
        assertTrue(err.message.contains("Open Console"))
    }

    @Test
    fun `CodexProvider loads lightweight api-auth-session page when only WebView cookies are set`() = runTest {
        var executedPageUrl = ""
        var executedJs = ""
        val cookieExecutor = object : HiddenWebViewExecutor {
            override suspend fun fetchSameOrigin(
                accountId: String,
                originUrl: String,
                targetPathOrUrl: String,
                cookieSnapshotJson: String?,
                extraHeaders: Map<String, String>,
                timeoutMs: Long,
            ): WebViewFetchResponse = error("Should use evaluateOnPage for cookie session exchange")

            override suspend fun evaluateOnPage(
                accountId: String,
                pageUrl: String,
                cookieSnapshotJson: String?,
                jsAsyncBody: String,
                waitAfterLoadMs: Long,
                timeoutMs: Long,
                desktopUserAgent: Boolean,
            ): WebViewFetchResponse {
                executedPageUrl = pageUrl
                executedJs = jsAsyncBody
                return WebViewFetchResponse(
                    statusCode = 200,
                    body = """{"plan_type":"plus","rate_limit":{"allowed":true,"primary_window":{"used_percent":12,"limit_window_seconds":18000}}}""",
                )
            }
        }

        val cookies = CookieSnapshot.encode(CookieSnapshot(mapOf("https://chatgpt.com" to "__Secure-next-auth.session-token=tok")))
        val account = Account("codex-wv", PlatformType.CODEX, "Codex Web", createdAtEpochMs = 1L)
        val res = CodexProvider(cookieExecutor, OkHttpClient(), json).fetch(account, CredentialPayload(cookiesJson = cookies))

        assertEquals("https://chatgpt.com/api/auth/session", executedPageUrl)
        assertTrue(executedJs.contains("/api/auth/session"))
        assertTrue(executedJs.contains("/backend-api/wham/usage"))
        assertTrue(res is ProviderFetchResult.Success)
        assertEquals(12.0, (res as ProviderFetchResult.Success).items.single().used!!, 0.01)
    }

    @Test
    fun `CookieSnapshot formats __Host- cookies with Secure and Path without Domain`() {
        val headers = CookieSnapshot.buildSetCookieHeaders(
            "__Host-console_session=abc123; theme=dark",
            "https://opencode.ai",
        )
        assertEquals(2, headers.size)
        assertEquals("__Host-console_session=abc123; Path=/; Secure", headers[0])
        assertEquals("theme=dark; Path=/; Secure", headers[1])

        val restoreEntries = CookieSnapshot.buildRestoreEntries(
            "login_aliyunid_ticket=xyz; __Host-local=1",
            "https://billing-cost.console.aliyun.com",
        )
        assertTrue(restoreEntries.any { it.first == "https://aliyun.com" && it.second.contains("Domain=.aliyun.com") })
        assertTrue(restoreEntries.none { it.second.contains("__Host-local") && it.second.contains("Domain=") })
    }
}
