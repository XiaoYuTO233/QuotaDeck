package io.github.xiaoyuto233.quotadeck.engine.oauth

import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AntigravityProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class PkceParams(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
)

data class AntigravityOAuthSession(
    val authUrl: String,
    val redirectUri: String,
    val pkce: PkceParams,
    val port: Int,
)

data class AntigravityOAuthOutcome(
    val refreshToken: String,
    val accessToken: String,
    val projectId: String?,
    val email: String?,
)

sealed interface AntigravityOAuthResult {
    data class Success(val outcome: AntigravityOAuthOutcome) : AntigravityOAuthResult
    data class Failure(val message: String) : AntigravityOAuthResult
}

@Serializable
private data class OAuthCodeTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
)

/**
 * Google OAuth 2.0 PKCE flow shared by the Antigravity browser sign-in options.
 *
 * Authorization uses an external browser. This manager receives the existing localhost redirect
 * on a temporary IPv4 loopback listener or from a manually pasted redirect URL.
 */
@Singleton
class AntigravityOAuthManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) {
    private val secureRandom = SecureRandom()

    fun generatePkce(): PkceParams {
        val verifierBytes = ByteArray(32).also { secureRandom.nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val challengeBytes = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(challengeBytes)
        val stateBytes = ByteArray(24).also { secureRandom.nextBytes(it) }
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(stateBytes)
        return PkceParams(
            codeVerifier = verifier,
            codeChallenge = challenge,
            state = state,
        )
    }

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String,
        pkce: PkceParams,
        authEndpoint: String = GOOGLE_AUTH_URL,
    ): String {
        return authEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId.trim())
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", ANTIGRAVITY_SCOPES.joinToString(" "))
            .addQueryParameter("access_type", "offline")
            .addQueryParameter("prompt", "consent select_account")
            .addQueryParameter("code_challenge", pkce.codeChallenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", pkce.state)
            .build()
            .toString()
    }

    /**
     * Opens a temporary loopback-only ServerSocket on 127.0.0.1 (preferring port 51121, falling back
     * to an ephemeral port) and returns both the open socket and the ready-to-launch OAuth session.
     */
    fun openLoopbackSession(
        clientId: String,
        preferredPort: Int = DEFAULT_CALLBACK_PORT,
    ): Pair<ServerSocket, AntigravityOAuthSession> {
        val loopback = InetAddress.getByName("127.0.0.1")
        val socket = runCatching { ServerSocket(preferredPort, 4, loopback) }
            .getOrElse { ServerSocket(0, 4, loopback) }
        val port = socket.localPort
        val redirectUri = "http://localhost:$port$CALLBACK_PATH"
        val pkce = generatePkce()
        val authUrl = buildAuthorizationUrl(clientId, redirectUri, pkce)
        return socket to AntigravityOAuthSession(
            authUrl = authUrl,
            redirectUri = redirectUri,
            pkce = pkce,
            port = port,
        )
    }

    /**
     * Waits for this session's redirect. Invalid requests leave the listener open for Google.
     */
    suspend fun awaitLoopbackCode(
        serverSocket: ServerSocket,
        session: AntigravityOAuthSession,
        timeoutMs: Long = 180_000L,
    ): Result<String> = withContext(Dispatchers.IO) {
        val startTime = System.nanoTime()
        fun remainingMs(): Long = timeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime)

        try {
            while (!serverSocket.isClosed && remainingMs() > 0) {
                ensureActive()
                serverSocket.soTimeout = remainingMs().coerceIn(1, 1_000).toInt()
                val client = try {
                    serverSocket.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                client.use { conn ->
                    val requestLine = try {
                        readRequestLine(conn, remainingMs())
                    } catch (_: IOException) {
                        return@use
                    }
                    ensureActive()
                    if (remainingMs() <= 0 || serverSocket.isClosed) return@use

                    val request = requestLine.orEmpty().split(' ', limit = 3)
                    val target = request.getOrNull(1).orEmpty()
                    if (request.first() != "GET" || target.substringBefore('?') != CALLBACK_PATH) {
                        writeHttpHtml(conn, 404, "Not Found", "Invalid OAuth callback path.")
                        return@use
                    }

                    val parsed = parseCallbackUrl(session.redirectUri + target.removePrefix(CALLBACK_PATH), session)
                    when {
                        parsed.isSuccess -> {
                            writeHttpHtml(
                                conn,
                                200,
                                "OK",
                                "<h2>QuotaDeck</h2><p>Google authorization received. Close this tab and return to QuotaDeck.</p>",
                            )
                            return@withContext parsed
                        }
                        parsed.exceptionOrNull() is AuthorizationRejected -> {
                            writeHttpHtml(conn, 400, "Bad Request", "Google authorization was declined or failed.")
                            return@withContext parsed
                        }
                        else -> writeHttpHtml(conn, 400, "Bad Request", "Invalid OAuth callback.")
                    }
                }
            }
            Result.failure(IllegalStateException("OAuth sign-in timed out or was cancelled"))
        } catch (_: IOException) {
            ensureActive()
            Result.failure(IllegalStateException("The local OAuth callback listener closed"))
        } finally {
            runCatching { serverSocket.close() }
        }
    }

    fun parseCallbackUrl(rawUrl: String, session: AntigravityOAuthSession): Result<String> {
        val url = rawUrl.trim().toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid callback URL"))
        val redirect = session.redirectUri.toHttpUrl()
        if (url.scheme != redirect.scheme || url.host != redirect.host || url.port != redirect.port ||
            url.encodedPath != redirect.encodedPath || url.encodedUsername.isNotEmpty() ||
            url.encodedPassword.isNotEmpty() || url.fragment != null
        ) {
            return Result.failure(IllegalArgumentException("Callback URL does not match this sign-in"))
        }
        if (url.queryParameterValues("state").singleOrNull() != session.pkce.state) {
            return Result.failure(IllegalStateException("OAuth state mismatch; please retry sign-in"))
        }
        if (!url.queryParameter("error").isNullOrBlank()) {
            return Result.failure(AuthorizationRejected())
        }
        val code = url.queryParameterValues("code").singleOrNull()?.trim()
        if (code.isNullOrEmpty()) {
            return Result.failure(IllegalArgumentException("Missing or ambiguous authorization code in callback URL"))
        }
        return Result.success(code)
    }

    private class AuthorizationRejected : IllegalStateException("Google authorization was declined or failed")

    private fun readRequestLine(socket: Socket, remainingMs: Long): String? {
        val input = BufferedInputStream(socket.getInputStream())
        val readTimeoutMs = remainingMs.coerceIn(1, 1_000)
        socket.soTimeout = readTimeoutMs.toInt()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs)
        val line = StringBuilder()
        while (line.length < 8_192 && System.nanoTime() < deadline) {
            when (val byte = input.read()) {
                -1 -> return null
                '\n'.code -> return line.toString().removeSuffix("\r")
                else -> line.append(byte.toChar())
            }
        }
        return null
    }

    /**
     * Exchanges the OAuth authorization code for a refresh_token + access_token, then automatically
     * queries `v1internal:loadCodeAssist` to discover `projectId` and `userinfo` for the account email.
     */
    suspend fun exchangeCodeAndDiscover(
        code: String,
        redirectUri: String,
        codeVerifier: String,
        clientId: String,
        clientSecret: String?,
        tokenUrl: String = AntigravityProvider.DEFAULT_TOKEN_URL,
        cloudCodeBaseUrl: String = AntigravityProvider.DEFAULT_CLOUDCODE_BASE,
        userInfoUrl: String = GOOGLE_USERINFO_URL,
    ): AntigravityOAuthResult = withContext(Dispatchers.IO) {
        val formBuilder = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code.trim())
            .add("redirect_uri", redirectUri)
            .add("code_verifier", codeVerifier)
            .add("client_id", clientId.trim())
        if (!clientSecret.isNullOrBlank()) {
            formBuilder.add("client_secret", clientSecret.trim())
        }

        val tokenReq = Request.Builder()
            .url(tokenUrl)
            .post(formBuilder.build())
            .build()

        val tokenResp = try {
            okHttpClient.newCall(tokenReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val parsed = runCatching { json.decodeFromString<OAuthCodeTokenResponse>(body) }.getOrNull()
                if (!resp.isSuccessful || parsed?.accessToken.isNullOrBlank()) {
                    return@withContext AntigravityOAuthResult.Failure(
                        "Google token exchange failed (HTTP ${resp.code})",
                    )
                }
                parsed!!
            }
        } catch (_: IOException) {
            ensureActive()
            return@withContext AntigravityOAuthResult.Failure("Network error during Google token exchange")
        }

        ensureActive()
        val accessToken = tokenResp.accessToken!!
        val refreshToken = tokenResp.refreshToken?.trim().orEmpty()
        if (refreshToken.isEmpty()) {
            return@withContext AntigravityOAuthResult.Failure(
                "Google did not return a refresh_token. Please ensure consent was approved and retry.",
            )
        }

        val discoveredProjectId = withTimeoutOrNull(10_000L) {
            discoverProjectId(accessToken, cloudCodeBaseUrl)
        }
        ensureActive()
        val discoveredEmail = withTimeoutOrNull(8_000L) {
            fetchUserEmail(accessToken, userInfoUrl)
        }

        AntigravityOAuthResult.Success(
            AntigravityOAuthOutcome(
                refreshToken = refreshToken,
                accessToken = accessToken,
                projectId = discoveredProjectId,
                email = discoveredEmail,
            ),
        )
    }

    /**
     * Calls `POST /v1internal:loadCodeAssist` to resolve `cloudaicompanionProject` (projectId).
     */
    fun discoverProjectId(
        accessToken: String,
        cloudCodeBaseUrl: String = AntigravityProvider.DEFAULT_CLOUDCODE_BASE,
    ): String? = runCatching {
        val url = "${cloudCodeBaseUrl.trimEnd('/')}/v1internal:loadCodeAssist"
        val body = """{"metadata":{"ideType":"ANTIGRAVITY","platform":"PLATFORM_UNSPECIFIED","pluginType":"GEMINI"}}"""
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", AntigravityProvider.USER_AGENT)
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            extractProjectId(obj)
        }
    }.getOrNull()

    private fun extractProjectId(obj: JsonObject): String? {
        val projElem = obj["cloudaicompanionProject"] ?: return null
        return when (projElem) {
            is JsonPrimitive -> projElem.content.trim().takeIf { it.isNotEmpty() }
            is JsonObject -> (projElem["id"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }
    }

    private fun fetchUserEmail(accessToken: String, userInfoUrl: String): String? {
        val req = Request.Builder()
            .url(userInfoUrl)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                (obj["email"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun writeHttpHtml(socket: Socket, code: Int, reason: String, htmlBody: String) {
        val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>body{font-family:sans-serif;padding:32px;text-align:center;color:#0f172a}</style></head><body>$htmlBody</body></html>"
        val bodyBytes = html.toByteArray(Charsets.UTF_8)
        val response = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            val out = socket.getOutputStream()
            out.write(response.toByteArray(Charsets.UTF_8))
            out.write(bodyBytes)
            out.flush()
        }
    }

    companion object {
        const val GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        const val GOOGLE_USERINFO_URL = "https://www.googleapis.com/oauth2/v1/userinfo?alt=json"
        const val DEFAULT_CALLBACK_PORT = 51121
        const val CALLBACK_PATH = "/oauth-callback"

        val ANTIGRAVITY_SCOPES = listOf(
            "https://www.googleapis.com/auth/cloud-platform",
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/userinfo.profile",
            "https://www.googleapis.com/auth/cclog",
            "https://www.googleapis.com/auth/experimentsandconfigs",
        )
    }
}
