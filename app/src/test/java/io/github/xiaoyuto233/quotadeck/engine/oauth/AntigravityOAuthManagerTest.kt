package io.github.xiaoyuto233.quotadeck.engine.oauth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AntigravityOAuthManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var manager: AntigravityOAuthManager
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        manager = AntigravityOAuthManager(
            okHttpClient = client,
            json = Json { ignoreUnknownKeys = true; isLenient = true },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `builds PKCE authorization URL with select_account prompt and offline access`() {
        val pkce = manager.generatePkce()
        val url = manager.buildAuthorizationUrl(
            clientId = "12345.apps.googleusercontent.com",
            redirectUri = "http://localhost:51121/oauth-callback",
            pkce = pkce,
        )

        assertTrue(url.contains("client_id=12345.apps.googleusercontent.com"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=${pkce.codeChallenge}"))
        assertTrue(url.contains("state=${pkce.state}"))
        assertTrue(url.contains("access_type=offline"))
        assertTrue(url.contains("prompt=consent%20select_account") || url.contains("prompt=consent+select_account"))
    }

    @Test
    fun `loopback server captures code and validates CSRF state`() = runBlocking {
        val (socket, session) = manager.openLoopbackSession(
            clientId = "client-id",
            preferredPort = 0,
        )

        val waitJob = async(Dispatchers.IO) {
            manager.awaitLoopbackCode(
                serverSocket = socket,
                expectedState = session.pkce.state,
                timeoutMs = 10_000L,
            )
        }

        val callbackRequest = Request.Builder()
            .url("${session.redirectUri}?code=auth_code_xyz&state=${session.pkce.state}")
            .get()
            .build()
        withContext(Dispatchers.IO) {
            client.newCall(callbackRequest).execute().use { resp ->
                assertEquals(200, resp.code)
            }
        }

        val result = waitJob.await()
        assertTrue(result.isSuccess)
        assertEquals("auth_code_xyz", result.getOrNull())
    }

    @Test
    fun `parseCallbackUrl rejects mismatched state`() {
        val res = manager.parseCallbackUrl(
            rawUrl = "http://localhost:51121/oauth-callback?code=abc&state=wrong",
            expectedState = "expected_state",
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("state", ignoreCase = true))
    }

    @Test
    fun `exchangeCodeAndDiscover retrieves refreshToken, cloudaicompanionProject, and email`() = runTest {
        // 1. Token exchange response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"ya29.access","refresh_token":"1//refresh_999","expires_in":3600}"""),
        )
        // 2. loadCodeAssist response (object form cloudaicompanionProject)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"cloudaicompanionProject":{"id":"nice-key-29jrc","name":"nice-key"}}"""),
        )
        // 3. userinfo response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"email":"dev@example.com"}"""),
        )

        val result = manager.exchangeCodeAndDiscover(
            code = "code-123",
            redirectUri = "http://localhost:51121/oauth-callback",
            codeVerifier = "verifier-abc",
            clientId = "client-id",
            clientSecret = "client-secret",
            tokenUrl = server.url("/token").toString(),
            cloudCodeBaseUrl = server.url("/").toString(),
            userInfoUrl = server.url("/userinfo").toString(),
        )

        assertTrue(result is AntigravityOAuthResult.Success)
        val outcome = (result as AntigravityOAuthResult.Success).outcome
        assertEquals("1//refresh_999", outcome.refreshToken)
        assertEquals("nice-key-29jrc", outcome.projectId)
        assertEquals("dev@example.com", outcome.email)
    }
}
