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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AntigravityProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: AntigravityProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = AntigravityProvider(
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true; isLenient = true },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `exchanges refresh token and pools model quotas including omitted remainingFraction as exhausted`() = runTest {
        // 1. OAuth token refresh response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"ya29.test_access_token","expires_in":3600}"""),
        )
        // 2. fetchAvailableModels response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "models": {
                        "claude-sonnet-4-5": {
                          "displayName": "Claude Sonnet 4.5",
                          "quotaInfo": {
                            "remainingFraction": 0.4,
                            "resetTime": "2026-12-26T15:00:00Z"
                          }
                        },
                        "claude-opus-4-5": {
                          "displayName": "Claude Opus 4.5",
                          "quotaInfo": {
                            "resetTime": "2026-12-26T15:00:00Z"
                          }
                        },
                        "gemini-2.5-pro": {
                          "displayName": "Gemini 2.5 Pro",
                          "quotaInfo": {
                            "remainingFraction": 0.75,
                            "resetTime": "2026-12-27T00:00:00Z"
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val account = Account(
            id = "agy-1",
            platformType = PlatformType.ANTIGRAVITY,
            alias = "Agy Pro",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(
                refreshToken = "1//refresh_test",
                projectId = "proj-123",
                extraFields = mapOf(
                    AntigravityProvider.KEY_CLIENT_ID to "client-123.apps.googleusercontent.com",
                    AntigravityProvider.KEY_TOKEN_URL to server.url("/token").toString(),
                ),
            ),
        )

        val tokenReq = server.takeRequest()
        assertEquals("/token", tokenReq.path)
        assertTrue(tokenReq.body.readUtf8().contains("grant_type=refresh_token"))

        val modelsReq = server.takeRequest()
        assertEquals("/v1internal:fetchAvailableModels", modelsReq.path)
        assertEquals("Bearer ya29.test_access_token", modelsReq.getHeader("Authorization"))
        assertTrue(modelsReq.getHeader("User-Agent")!!.startsWith("antigravity"))
        assertTrue(modelsReq.body.readUtf8().contains("proj-123"))

        assertTrue(result is ProviderFetchResult.Success)
        val items = (result as ProviderFetchResult.Success).items
        assertEquals(2, items.size)

        // Claude pool picks tightest (exhausted Opus = 0% left / 100% used)
        val claudePool = items.first { it.planName == "Claude / GPT" }
        assertEquals(QuotaType.WINDOW, claudePool.type)
        assertEquals(0.0, claudePool.remaining!!, 0.01)
        assertEquals(100.0, claudePool.used!!, 0.01)

        // Gemini Pro pool = 75% left / 25% used
        val geminiPool = items.first { it.planName == "Gemini Pro" }
        assertEquals(75.0, geminiPool.remaining!!, 0.01)
        assertEquals(25.0, geminiPool.used!!, 0.01)
    }

    @Test
    fun `maps FAILED_PRECONDITION to REGION_RESTRICTED`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"code":400,"status":"FAILED_PRECONDITION","message":"Service not available in your country"}}"""),
        )

        val account = Account(
            id = "agy-2",
            platformType = PlatformType.ANTIGRAVITY,
            alias = "Blocked Region",
            customBaseUrl = server.url("/").toString(),
            createdAtEpochMs = 1L,
        )

        val result = provider.fetch(
            account,
            CredentialPayload(apiKey = "direct-access-token", projectId = "proj-blocked"),
        )
        assertTrue(result is ProviderFetchResult.Failure)
        val err = (result as ProviderFetchResult.Failure).error
        assertEquals(ProviderErrorCode.REGION_RESTRICTED, err.code)
        assertTrue(err.message.contains("proxy", ignoreCase = true))
    }
}
