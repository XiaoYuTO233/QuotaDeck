package io.github.xiaoyuto233.quotadeck.engine.webview

data class WebViewFetchResponse(
    val statusCode: Int,
    val body: String,
    val updatedCookieSnapshotJson: String? = null,
    val errorMessage: String? = null,
)

/**
 * Abstraction over hidden off-screen WebView execution with per-account Cookie snapshot isolation.
 * Production binds AndroidWebViewSessionManager; unit tests inject deterministic fakes.
 */
interface HiddenWebViewExecutor {
    /**
     * Loads [originUrl] in an isolated hidden WebView with the account's cookies restored, then executes
     * same-origin `fetch(targetPathOrUrl, { credentials: 'include', headers })` to bypass mobile TLS/Cloudflare blocks.
     */
    suspend fun fetchSameOrigin(
        accountId: String,
        originUrl: String,
        targetPathOrUrl: String,
        cookieSnapshotJson: String?,
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long = 22_000L,
    ): WebViewFetchResponse

    /**
     * Loads [pageUrl] in an isolated hidden WebView, waits briefly for SPA hydration, then runs [jsBody]
     * (an async JS body returning a string/JSON payload) and returns its result alongside refreshed cookies.
     */
    suspend fun evaluateOnPage(
        accountId: String,
        pageUrl: String,
        cookieSnapshotJson: String?,
        jsAsyncBody: String,
        waitAfterLoadMs: Long = 1_800L,
        timeoutMs: Long = 25_000L,
        desktopUserAgent: Boolean = false,
    ): WebViewFetchResponse
}
