package io.github.xiaoyuto233.quotadeck.engine.nativeprovider

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeepSeekProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: DeepSeekProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = DeepSeekProvider(
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true; isLenient = true },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses multi-currency balances and forwards Bearer auth`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "is_available": true,
                      "balance_infos": [
                        {
                          "currency": "CNY",
                          "total_balance": "19.50",
                          "granted_balance": "9.50",
                          "topped_up_balance": "10.00"
                        },
                        {
                          "currency": "USD",
                          "total_balance": "5.00",
                          "granted_balance": "0.00",
                          "topped_up_balance": "5.00"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val baseUrl = server.url("/v1").toString()
        val account = Account(
            id = "acc-1",
            platformType = PlatformType.DEEPSEEK,
            alias = "Main DS",
            customBaseUrl = baseUrl,
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "sk-test-123"))

        val recorded = server.takeRequest()
        assertEquals("/user/balance", recorded.path)
        assertEquals("Bearer sk-test-123", recorded.getHeader("Authorization"))

        assertTrue(result is ProviderFetchResult.Success)
        val items = (result as ProviderFetchResult.Success).items
        assertEquals(2, items.size)

        assertEquals(QuotaType.BALANCE, items[0].type)
        assertEquals("CNY", items[0].unit)
        assertEquals(19.50, items[0].remaining!!, 0.001)
        assertTrue(items[0].extra!!.contains("9.50"))
        assertTrue(items[0].extra!!.contains("10.00"))

        assertEquals("USD", items[1].unit)
        assertEquals(5.00, items[1].remaining!!, 0.001)
    }

    @Test
    fun `maps 401 to non-transient INVALID_CREDENTIALS`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        val account = Account(
            id = "acc-2",
            platformType = PlatformType.DEEPSEEK,
            alias = "Bad Key",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "sk-bad"))
        assertTrue(result is ProviderFetchResult.Failure)
        val error = (result as ProviderFetchResult.Failure).error
        assertEquals(ProviderErrorCode.INVALID_CREDENTIALS, error.code)
        assertEquals(401, error.httpStatus)
        assertFalse(error.isTransient)
    }

    @Test
    fun `maps 429 to transient RATE_LIMITED`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("too many requests"))

        val account = Account(
            id = "acc-3",
            platformType = PlatformType.DEEPSEEK,
            alias = "Throttled",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "sk-valid"))
        assertTrue(result is ProviderFetchResult.Failure)
        val error = (result as ProviderFetchResult.Failure).error
        assertEquals(ProviderErrorCode.RATE_LIMITED, error.code)
        assertTrue(error.isTransient)
    }

    @Test
    fun `returns INVALID_CONFIGURATION when API key is blank`() = runTest {
        val account = Account(
            id = "acc-4",
            platformType = PlatformType.DEEPSEEK,
            alias = "Empty Key",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "   "))
        assertTrue(result is ProviderFetchResult.Failure)
        assertEquals(ProviderErrorCode.INVALID_CONFIGURATION, (result as ProviderFetchResult.Failure).error.code)
    }
}
