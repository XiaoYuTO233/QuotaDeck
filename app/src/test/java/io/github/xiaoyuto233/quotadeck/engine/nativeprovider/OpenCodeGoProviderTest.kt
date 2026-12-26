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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class OpenCodeGoProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: OpenCodeGoProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = OpenCodeGoProvider(
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true; isLenient = true },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses rolling weekly monthly windows with ISO resetsAt`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "usage": {
                        "rolling": {
                          "percent": 25.5,
                          "resetsAt": "2026-12-26T12:00:00Z"
                        },
                        "weekly": {
                          "percent": 60,
                          "resetsAt": "2026-12-31T00:00:00Z"
                        },
                        "monthly": {
                          "percent": 82.25,
                          "resetsAt": "2027-01-01T00:00:00Z"
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val account = Account(
            id = "go-1",
            platformType = PlatformType.OPENCODE_GO,
            alias = "Go Personal",
            customBaseUrl = server.url("/zen/go").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "oc-key-1"))

        val recorded = server.takeRequest()
        assertEquals("/zen/go/v1/usage", recorded.path)
        assertEquals("Bearer oc-key-1", recorded.getHeader("Authorization"))

        assertTrue(result is ProviderFetchResult.Success)
        val items = (result as ProviderFetchResult.Success).items
        assertEquals(3, items.size)

        assertEquals("rolling_5h", items[0].id)
        assertEquals(QuotaType.WINDOW, items[0].type)
        assertEquals(25.5, items[0].used!!, 0.01)
        assertEquals(74.5, items[0].remaining!!, 0.01)
        assertEquals(Instant.parse("2026-12-26T12:00:00Z").toEpochMilli(), items[0].resetAtEpochMs)

        assertEquals("weekly", items[1].id)
        assertEquals(60.0, items[1].used!!, 0.01)

        assertEquals("monthly", items[2].id)
        assertEquals(82.25, items[2].used!!, 0.01)
    }

    @Test
    fun `supports alternate rollingUsage and resetInSec fields`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "rollingUsage": {
                        "usagePercent": 12.0,
                        "resetInSec": 3600
                      },
                      "weeklyUsage": {
                        "usedMicroCents": 300000000,
                        "limitMicroCents": 1000000000
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val account = Account(
            id = "go-2",
            platformType = PlatformType.OPENCODE_GO,
            alias = "Go Alt",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "oc-key-2"))
        assertTrue(result is ProviderFetchResult.Success)
        val items = (result as ProviderFetchResult.Success).items
        assertEquals(2, items.size)
        assertEquals(12.0, items[0].used!!, 0.01)
        assertNotNull(items[0].resetAtEpochMs)
        assertEquals(30.0, items[1].used!!, 0.01)
    }

    @Test
    fun `maps 403 to NO_ENTITLEMENT indicating missing Go subscription`() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"Workspace access denied"}"""))

        val account = Account(
            id = "go-3",
            platformType = PlatformType.OPENCODE_GO,
            alias = "Zen Only Key",
            customBaseUrl = server.url("/zen/go").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(account, CredentialPayload(apiKey = "oc-zen-only"))
        assertTrue(result is ProviderFetchResult.Failure)
        val error = (result as ProviderFetchResult.Failure).error
        assertEquals(ProviderErrorCode.NO_ENTITLEMENT, error.code)
        assertEquals(403, error.httpStatus)
        assertFalse(error.isTransient)
    }
}
