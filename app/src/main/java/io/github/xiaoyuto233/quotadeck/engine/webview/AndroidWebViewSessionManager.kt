package io.github.xiaoyuto233.quotadeck.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Serializes all process-global Android WebView CookieManager operations behind a single Mutex,
 * restoring an account's encrypted Cookie snapshot before each task and wiping cookies afterwards
 * so multiple accounts on the same platform never leak or overwrite each other's sessions.
 */
@Singleton
class AndroidWebViewSessionManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val json: Json,
) : HiddenWebViewExecutor {

    private val sessionMutex = Mutex()

    suspend fun acquireInteractiveSession(
        origins: List<String>,
        cookieSnapshotJson: String?,
    ) {
        sessionMutex.lock()
        try {
            withContext(Dispatchers.Main) {
                clearAllCookies()
                restoreCookies(origins, cookieSnapshotJson)
            }
        } catch (t: Throwable) {
            if (sessionMutex.isLocked) {
                sessionMutex.unlock()
            }
            throw t
        }
    }

    suspend fun captureAndReleaseInteractiveSession(
        origins: List<String>,
        clearAfterCapture: Boolean = true,
    ): CookieSnapshot {
        return try {
            withContext(Dispatchers.Main) {
                val cm = CookieManager.getInstance()
                cm.flush()
                val captured = linkedMapOf<String, String>()
                origins.map { CookieSnapshot.normalizeOrigin(it) }.distinct().forEach { origin ->
                    val cookie = cm.getCookie(origin)
                    if (!cookie.isNullOrBlank()) {
                        captured[origin] = cookie
                    }
                }
                if (clearAfterCapture) {
                    clearAllCookies()
                }
                CookieSnapshot(
                    cookiesByOrigin = captured,
                    capturedAtEpochMs = System.currentTimeMillis(),
                )
            }
        } finally {
            if (sessionMutex.isLocked) {
                sessionMutex.unlock()
            }
        }
    }

    suspend fun abortInteractiveSession() {
        try {
            withContext(Dispatchers.Main) {
                clearAllCookies()
            }
        } finally {
            if (sessionMutex.isLocked) {
                sessionMutex.unlock()
            }
        }
    }

    /**
     * Non-blocking main-thread-safe cleanup used from Activity.onDestroy() so back-swipe
     * or unexpected destruction can never deadlock the Main Looper.
     */
    fun releaseInteractiveSessionNonBlocking() {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        if (sessionMutex.isLocked) {
            runCatching { sessionMutex.unlock() }
        }
    }

    override suspend fun fetchSameOrigin(
        accountId: String,
        originUrl: String,
        targetPathOrUrl: String,
        cookieSnapshotJson: String?,
        extraHeaders: Map<String, String>,
        timeoutMs: Long,
    ): WebViewFetchResponse {
        val headersJson = json.encodeToString(extraHeaders)
        val escapedTarget = json.encodeToString(targetPathOrUrl)
        val jsAsyncBody = """
            const hdrs = Object.assign({ 'Accept': 'application/json' }, $headersJson);
            const resp = await fetch($escapedTarget, {
              method: 'GET',
              credentials: 'include',
              headers: hdrs
            });
            const text = await resp.text();
            return JSON.stringify({ status: resp.status, body: text });
        """.trimIndent()

        val raw = runHiddenWebView(
            pageUrl = originUrl,
            origins = listOf(originUrl),
            cookieSnapshotJson = cookieSnapshotJson,
            jsAsyncBody = jsAsyncBody,
            waitAfterLoadMs = 600L,
            timeoutMs = timeoutMs,
        )
        if (raw.errorMessage != null) return raw

        return parseWrappedFetchResult(raw)
    }

    override suspend fun evaluateOnPage(
        accountId: String,
        pageUrl: String,
        cookieSnapshotJson: String?,
        jsAsyncBody: String,
        waitAfterLoadMs: Long,
        timeoutMs: Long,
        desktopUserAgent: Boolean,
    ): WebViewFetchResponse {
        val origin = CookieSnapshot.normalizeOrigin(pageUrl)
        val raw = runHiddenWebView(
            pageUrl = pageUrl,
            origins = listOf(origin),
            cookieSnapshotJson = cookieSnapshotJson,
            jsAsyncBody = jsAsyncBody,
            waitAfterLoadMs = waitAfterLoadMs,
            timeoutMs = timeoutMs,
            desktopUserAgent = desktopUserAgent,
        )
        if (raw.errorMessage != null) return raw
        return parseWrappedFetchResult(raw)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runHiddenWebView(
        pageUrl: String,
        origins: List<String>,
        cookieSnapshotJson: String?,
        jsAsyncBody: String,
        waitAfterLoadMs: Long,
        timeoutMs: Long,
        desktopUserAgent: Boolean = false,
    ): WebViewFetchResponse = sessionMutex.withLock {
        withContext(Dispatchers.Main) {
            clearAllCookies()
            restoreCookies(origins, cookieSnapshotJson)

            val pageLoaded = CompletableDeferred<String?>()
            val jsResult = CompletableDeferred<Pair<String?, String?>>()
            val webView = WebView(appContext)

            try {
                // Give the off-screen WebView a real desktop viewport so SPAs render innerText properly
                val wSpec = android.view.View.MeasureSpec.makeMeasureSpec(1280, android.view.View.MeasureSpec.EXACTLY)
                val hSpec = android.view.View.MeasureSpec.makeMeasureSpec(900, android.view.View.MeasureSpec.EXACTLY)
                webView.measure(wSpec, hSpec)
                webView.layout(0, 0, 1280, 900)

                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(webView, true)

                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    if (desktopUserAgent) {
                        userAgentString = DESKTOP_USER_AGENT
                    } else {
                        val defaultUa = userAgentString.orEmpty()
                        if (defaultUa.contains("; wv)")) {
                            userAgentString = defaultUa.replace("; wv)", ")")
                        }
                    }
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onSuccess(payload: String?) {
                        if (!jsResult.isCompleted) {
                            jsResult.complete((payload ?: "") to null)
                        }
                    }

                    @JavascriptInterface
                    fun onError(message: String?) {
                        if (!jsResult.isCompleted) {
                            jsResult.complete(null to (message ?: "JS execution error"))
                        }
                    }
                }
                webView.addJavascriptInterface(bridge, BRIDGE_NAME)

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (url.isNullOrBlank() || url == "about:blank" || url.startsWith("chrome-error://")) {
                            return
                        }
                        if (!pageLoaded.isCompleted) {
                            pageLoaded.complete(null)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true && !pageLoaded.isCompleted) {
                            val desc = error?.description?.toString().orEmpty()
                            val code = error?.errorCode ?: 0
                            pageLoaded.complete("Page load failed ($code): $desc")
                        }
                    }
                }

                webView.loadUrl(pageUrl)

                val loadError = withTimeoutOrNull(timeoutMs / 2) { pageLoaded.await() }
                if (loadError == null && !pageLoaded.isCompleted) {
                    return@withContext WebViewFetchResponse(
                        statusCode = 0,
                        body = "",
                        errorMessage = "Timed out loading $pageUrl in hidden WebView",
                    )
                }
                if (!loadError.isNullOrBlank()) {
                    return@withContext WebViewFetchResponse(
                        statusCode = 0,
                        body = "",
                        errorMessage = loadError,
                    )
                }

                if (waitAfterLoadMs > 0) {
                    delay(waitAfterLoadMs)
                }

                // If Cloudflare challenge interstitial is active, give it a brief window to finish redirecting
                for (i in 0 until 6) {
                    val title = webView.title.orEmpty()
                    if (title.contains("Just a moment", ignoreCase = true) ||
                        title.contains("Attention Required", ignoreCase = true)
                    ) {
                        delay(700L)
                    } else {
                        break
                    }
                }

                val wrappedJs = """
                    (async function() {
                      try {
                        const __res = await (async function() {
                          $jsAsyncBody
                        })();
                        window.$BRIDGE_NAME.onSuccess(typeof __res === 'string' ? __res : JSON.stringify(__res ?? ''));
                      } catch (e) {
                        const __loc = (typeof location !== 'undefined' && location.href) ? location.href : '';
                        const __msg = String(e && e.message ? e.message : e);
                        window.$BRIDGE_NAME.onError(__loc ? (__msg + ' [' + __loc + ']') : __msg);
                      }
                    })();
                """.trimIndent()
                webView.evaluateJavascript(wrappedJs, null)

                val outcome = withTimeoutOrNull(timeoutMs / 2) { jsResult.await() }
                val updatedCookies = captureCookies(origins)
                val updatedJson = if (updatedCookies.hasAnyCookie()) {
                    CookieSnapshot.encode(updatedCookies)
                } else {
                    cookieSnapshotJson
                }

                if (outcome == null) {
                    WebViewFetchResponse(
                        statusCode = 0,
                        body = "",
                        updatedCookieSnapshotJson = updatedJson,
                        errorMessage = "Timed out waiting for WebView script result",
                    )
                } else {
                    val (payload, err) = outcome
                    if (err != null) {
                        WebViewFetchResponse(
                            statusCode = 0,
                            body = "",
                            updatedCookieSnapshotJson = updatedJson,
                            errorMessage = err,
                        )
                    } else {
                        WebViewFetchResponse(
                            statusCode = 200,
                            body = payload.orEmpty(),
                            updatedCookieSnapshotJson = updatedJson,
                        )
                    }
                }
            } finally {
                webView.stopLoading()
                webView.removeJavascriptInterface(BRIDGE_NAME)
                webView.destroy()
                clearAllCookies()
            }
        }
    }

    private fun parseWrappedFetchResult(raw: WebViewFetchResponse): WebViewFetchResponse {
        return runCatching {
            val obj = json.parseToJsonElement(raw.body) as? kotlinx.serialization.json.JsonObject
            if (obj != null && obj.containsKey("status") && obj.containsKey("body")) {
                val status = (obj["status"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    ?: raw.statusCode
                val body = (obj["body"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: raw.body
                raw.copy(statusCode = status, body = body)
            } else {
                raw
            }
        }.getOrDefault(raw)
    }

    private suspend fun clearAllCookies() {
        val cm = CookieManager.getInstance()
        suspendCancellableCoroutine { cont ->
            cm.removeAllCookies {
                cm.flush()
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    private fun restoreCookies(origins: List<String>, cookieSnapshotJson: String?) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val snapshot = CookieSnapshot.decode(cookieSnapshotJson)
        if (snapshot != null) {
            snapshot.cookiesByOrigin.forEach { (origin, cookieHeader) ->
                CookieSnapshot.buildRestoreEntries(cookieHeader, origin).forEach { (target, setCookie) ->
                    cm.setCookie(target, setCookie)
                }
            }
        } else if (!cookieSnapshotJson.isNullOrBlank()) {
            val primaryOrigin = origins.firstOrNull()?.let { CookieSnapshot.normalizeOrigin(it) } ?: return
            CookieSnapshot.buildRestoreEntries(cookieSnapshotJson, primaryOrigin).forEach { (target, setCookie) ->
                cm.setCookie(target, setCookie)
            }
        }
        cm.flush()
    }

    private fun captureCookies(origins: List<String>): CookieSnapshot {
        val cm = CookieManager.getInstance()
        cm.flush()
        val map = linkedMapOf<String, String>()
        origins.map { CookieSnapshot.normalizeOrigin(it) }.distinct().forEach { origin ->
            val cookie = cm.getCookie(origin)
            if (!cookie.isNullOrBlank()) {
                map[origin] = cookie
            }
        }
        return CookieSnapshot(cookiesByOrigin = map)
    }

    companion object {
        private const val BRIDGE_NAME = "__QuotaDeckBridge"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
