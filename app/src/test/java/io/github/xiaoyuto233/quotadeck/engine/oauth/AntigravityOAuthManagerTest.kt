package io.github.xiaoyuto233.quotadeck.engine.oauth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
                session = session,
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
        val (socket, session) = manager.openLoopbackSession("test-client", preferredPort = 0)
        socket.use {
            val result = manager.parseCallbackUrl("${session.redirectUri}?code=abc&state=wrong", session)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()!!.message!!.contains("state", ignoreCase = true))
        }
    }

    @Test
    fun `manual callback requires the exact redirect and a single state and code`() {
        val (socket, session) = manager.openLoopbackSession("test-client", preferredPort = 0)
        socket.use {
            val query = "code=code%2Bvalue&state=${session.pkce.state}"
            val redirect = session.redirectUri
            assertEquals("code+value", manager.parseCallbackUrl("$redirect?$query", session).getOrThrow())
            listOf(
                "$redirect-extra?$query",
                "https://localhost:${session.port}/oauth-callback?$query",
                "http://example.test:${session.port}/oauth-callback?$query",
                "http://localhost:1/oauth-callback?$query",
                "$redirect?$query&code=duplicate",
                "$redirect?$query&state=${session.pkce.state}",
            ).forEach { assertTrue(manager.parseCallbackUrl(it, session).isFailure) }
        }
    }

    @Test
    fun `callback from a different account attempt does not consume the current session`() = runBlocking {
        val (oldSocket, oldSession) = manager.openLoopbackSession("first-client", preferredPort = 0)
        oldSocket.close()
        val (socket, session) = manager.openLoopbackSession("second-client", preferredPort = 0)
        socket.use {
            assertNotEquals(oldSession.pkce.state, session.pkce.state)
            assertNotEquals(oldSession.pkce.codeVerifier, session.pkce.codeVerifier)
            val result = async { manager.awaitLoopbackCode(socket, session, timeoutMs = 5_000L) }

            assertEquals(404, callbackStatus("${session.redirectUri}-extra?code=other&state=${session.pkce.state}"))
            assertEquals(400, callbackStatus("${session.redirectUri}?error=access_denied&state=${oldSession.pkce.state}"))
            assertEquals(400, callbackStatus("${session.redirectUri}?code=old&state=${oldSession.pkce.state}"))
            assertEquals(200, callbackStatus("${session.redirectUri}?code=current&state=${session.pkce.state}"))
            assertEquals("current", result.await().getOrThrow())
            assertTrue(socket.isClosed)
        }
    }

    @Test
    fun `Google denial with valid state closes the listener without echoing error parameters`() = runBlocking {
        val (socket, session) = manager.openLoopbackSession("test-client", preferredPort = 0)
        socket.use {
            val wait = async { manager.awaitLoopbackCode(socket, session, timeoutMs = 5_000L) }
            val url = "${session.redirectUri}?error=access_denied&error_description=do-not-echo&state=${session.pkce.state}"
            withContext(Dispatchers.IO) {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    assertEquals(400, response.code)
                    assertFalse(response.body!!.string().contains("do-not-echo"))
                }
            }
            assertTrue(wait.await().isFailure)
            assertTrue(socket.isClosed)
        }
    }

    @Test
    fun `loopback timeout closes the listener`() = runBlocking {
        val (socket, session) = manager.openLoopbackSession("test-client", preferredPort = 0)
        val result = withTimeout(5_000L) { manager.awaitLoopbackCode(socket, session, timeoutMs = 80L) }
        assertTrue(result.exceptionOrNull()!!.message!!.contains("timed out"))
        assertTrue(socket.isClosed)
    }

    @Test
    fun `cancellation closes the socket and discards the attempt`() = runBlocking {
        val (socket, session) = manager.openLoopbackSession("test-client", preferredPort = 0)
        socket.use {
            val wait = async { manager.awaitLoopbackCode(socket, session, timeoutMs = 30_000L) }
            // A request synchronizes with the listener before cancelling while it waits for Google.
            assertEquals(404, callbackStatus("${session.redirectUri}-extra"))
            withTimeout(5_000L) { wait.cancelAndJoin() }
            assertTrue(socket.isClosed)
        }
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
        val tokenRequest = server.takeRequest()
        assertTrue(tokenRequest.body.readUtf8().contains("code_verifier=verifier-abc"))
    }

    private suspend fun callbackStatus(url: String): Int = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code }
    }
}
