package io.github.xiaoyuto233.quotadeck.engine.js

import io.github.xiaoyuto233.quotadeck.data.repository.ScriptTransferSerializer
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.widget.selectHeadlineQuota
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CcSwitchScriptEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var engine: CcSwitchScriptEngine
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        engine = CcSwitchScriptEngine(
            jsEvaluator = QuickJsEvaluatorImpl(),
            okHttpClient = OkHttpClient(),
            json = json,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `executes CC Switch single balance script with placeholder substitution`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"hard_limit_usd": 42.5, "system_hard_limit_usd": 100.0, "plan": {"title": "Relay Pro"}}"""),
        )

        val script = """
            ({
              request: {
                url: "{{baseUrl}}/v1/dashboard/billing/subscription?uid={{userId}}",
                method: "GET",
                headers: {
                  "Authorization": "Bearer {{apiKey}}",
                  "X-Access-Token": "{{accessToken}}"
                }
              },
              extractor: function(response) {
                return {
                  isValid: true,
                  planName: response.plan.title,
                  remaining: response.hard_limit_usd,
                  total: response.system_hard_limit_usd,
                  unit: "USD"
                };
              }
            });
        """.trimIndent()

        val report = engine.execute(
            scriptContent = script,
            context = ScriptPlaceholderContext(
                apiKey = "sk-test-123",
                baseUrl = server.url("/").toString(),
                accessToken = "tok-xyz",
                userId = "u-99",
            ),
            nowEpochMs = 1_700_000_000_000L,
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/dashboard/billing/subscription?uid=u-99", recorded.path)
        assertEquals("Bearer sk-test-123", recorded.getHeader("Authorization"))
        assertEquals("tok-xyz", recorded.getHeader("X-Access-Token"))
        assertEquals(200, report.httpStatus)

        val success = report.result as ProviderFetchResult.Success
        assertEquals(1, success.items.size)
        val item = success.items.first()
        assertEquals("Relay Pro", item.planName)
        assertEquals(QuotaType.BALANCE, item.type)
        assertEquals(42.5, item.remaining!!, 0.001)
        assertEquals(100.0, item.total!!, 0.001)
        assertEquals("USD", item.unit)
    }

    @Test
    fun `executes multi-item array extractor with balance and window resetAt`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"balance": 18.25, "used": 75, "total": 100, "resetAt": "2026-12-27T00:00:00Z"}"""),
        )

        val script = """
            ({
              request: {
                url: "{{baseUrl}}/quota",
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: "{\"user\":\"{{userId}}\"}"
              },
              extractor: function(resp) {
                return [
                  { isValid: true, planName: "Wallet", remaining: resp.balance, unit: "CNY" },
                  { isValid: true, planName: "5h Window", used: resp.used, total: resp.total, unit: "%", resetAt: resp.resetAt }
                ];
              }
            })
        """.trimIndent()

        val report = engine.execute(
            scriptContent = script,
            context = ScriptPlaceholderContext(
                baseUrl = server.url("/").toString(),
                userId = "alice",
            ),
        )

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("""{"user":"alice"}""", recorded.body.readUtf8())

        val success = report.result as ProviderFetchResult.Success
        assertEquals(2, success.items.size)
        assertEquals(QuotaType.BALANCE, success.items[0].type)
        assertEquals("CNY", success.items[0].unit)
        assertEquals(QuotaType.WINDOW, success.items[1].type)
        assertEquals(0.75f, success.items[1].usedFraction!!, 0.001f)
        assertNotNull(success.items[1].resetAtEpochMs)
    }

    @Test
    fun `maps extractor isValid false to failure with invalidMessage`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code": 4001, "msg": "Key expired"}"""),
        )

        val script = """
            ({
              request: { url: "{{baseUrl}}/check" },
              extractor: function(r) {
                return { isValid: false, invalidMessage: r.msg };
              }
            })
        """.trimIndent()

        val report = engine.execute(
            scriptContent = script,
            context = ScriptPlaceholderContext(baseUrl = server.url("/").toString()),
        )

        val failure = report.result as ProviderFetchResult.Failure
        assertEquals("Key expired", failure.error.message)
    }

    @Test
    fun `maps HTTP 401 to INVALID_CREDENTIALS`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))

        val script = """
            ({
              request: { url: "{{baseUrl}}/balance" },
              extractor: function(r) {
                return { isValid: true, planName: "Test", remaining: r.amount };
              }
            })
        """.trimIndent()

        val report = engine.execute(
            scriptContent = script,
            context = ScriptPlaceholderContext(baseUrl = server.url("/").toString()),
        )

        val failure = report.result as ProviderFetchResult.Failure
        assertEquals(ProviderErrorCode.INVALID_CREDENTIALS, failure.error.code)
        assertEquals(401, failure.error.httpStatus)
    }

    @Test
    fun `captures JS syntax error cleanly as PARSE_ERROR`() = runBlocking {
        val report = engine.execute(
            scriptContent = "({ request: { url: 'https://example.com' }, extractor: function( { broken",
            context = ScriptPlaceholderContext(),
        )

        val failure = report.result as ProviderFetchResult.Failure
        assertEquals(ProviderErrorCode.PARSE_ERROR, failure.error.code)
    }

    @Test
    fun `script-only transfer serializer round-trips cleanly with fresh IDs and zero credentials`() {
        val original = CustomScript(
            id = "orig-id-1",
            name = "My Relay",
            description = "Custom relay balance",
            scriptContent = "({ request: { url: '{{baseUrl}}/bal' }, extractor: function(r) { return { isValid: true, remaining: 1 }; } })",
            defaultBaseUrl = "https://relay.example.com",
            updatedAtEpochMs = 1_700_000_000_000L,
        )

        val exportedJson = ScriptTransferSerializer.exportScripts(listOf(original), nowEpochMs = 1_700_000_000_000L)
        assertFalse(exportedJson.contains("apiKey", ignoreCase = false) && exportedJson.contains("sk-"))
        assertFalse(exportedJson.contains("refreshToken"))
        assertFalse(exportedJson.contains("cookiesJson"))

        val imported = ScriptTransferSerializer.importScripts(exportedJson, nowEpochMs = 1_700_000_001_000L).getOrThrow()
        assertEquals(1, imported.size)
        assertNotEquals(original.id, imported.first().id)
        assertEquals(original.name, imported.first().name)
        assertEquals(original.defaultBaseUrl, imported.first().defaultBaseUrl)
        assertEquals(original.scriptContent, imported.first().scriptContent)
    }

    @Test
    fun `selectHeadlineQuota prefers tightest window over balance`() {
        val balance = QuotaItem(
            id = "bal",
            planName = "Balance",
            type = QuotaType.BALANCE,
            remaining = 50.0,
            used = null,
            total = null,
            unit = "USD",
            updatedAtEpochMs = 1L,
        )
        val winLow = QuotaItem(
            id = "w1",
            planName = "Weekly",
            type = QuotaType.WINDOW,
            remaining = 80.0,
            used = 20.0,
            total = 100.0,
            unit = "%",
            updatedAtEpochMs = 1L,
        )
        val winHigh = QuotaItem(
            id = "w2",
            planName = "5h",
            type = QuotaType.WINDOW,
            remaining = 12.0,
            used = 88.0,
            total = 100.0,
            unit = "%",
            updatedAtEpochMs = 1L,
        )

        val selected = selectHeadlineQuota(listOf(balance, winLow, winHigh))
        assertEquals("w2", selected?.id)
        assertTrue(selectHeadlineQuota(emptyList()) == null)
    }
}
