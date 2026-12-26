package io.github.xiaoyuto233.quotadeck.ui.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialVault
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.engine.webview.AndroidWebViewSessionManager
import io.github.xiaoyuto233.quotadeck.engine.webview.CookieSnapshot
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaDeckTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject

/**
 * Isolated in-app WebView activity serving two flows:
 * 1. LOGIN_CAPTURE: sign in to OpenCode Console / ChatGPT / SiliconFlow / Aliyun / Volcengine,
 *    actively verify session & extract tokens/orgId, and return per-account CookieSnapshot.
 * 2. CONSOLE_FALLBACK: open an account's web console with its own decrypted cookies loaded.
 */
@AndroidEntryPoint
class WebViewSessionActivity : AppCompatActivity() {

    @Inject
    lateinit var sessionManager: AndroidWebViewSessionManager

    @Inject
    lateinit var credentialVault: CredentialVault

    @Inject
    lateinit var json: Json

    private var currentUrl by mutableStateOf("")
    private var loadProgress by mutableIntStateOf(0)
    private var sessionPrepared by mutableStateOf(false)
    private var isCapturing by mutableStateOf(false)
    private var sessionReleased = false
    private var webViewRef: WebView? = null
    private var activeProbeDeferred: CompletableDeferred<String>? = null

    private lateinit var mode: String
    private lateinit var initialUrl: String
    private lateinit var captureOrigins: List<String>
    private var platformName: String? = null
    private var accountIdForConsole: String? = null
    private var initialCookieSnapshot: String? = null

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_LOGIN_CAPTURE
        initialUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val titleText = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        platformName = intent.getStringExtra(EXTRA_PLATFORM)
        captureOrigins = intent.getStringArrayListExtra(EXTRA_ORIGINS)
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(CookieSnapshot.normalizeOrigin(initialUrl))
        accountIdForConsole = intent.getStringExtra(EXTRA_ACCOUNT_ID)
        initialCookieSnapshot = intent.getStringExtra(EXTRA_INITIAL_COOKIES)
        currentUrl = initialUrl

        // Properly handle Android back gesture / back button without blocking Main Thread!
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        closeWithoutCapture()
                    }
                }
            },
        )

        lifecycleScope.launch {
            val cookiesToLoad = if (mode == MODE_CONSOLE_FALLBACK && !accountIdForConsole.isNullOrBlank()) {
                credentialVault.load(accountIdForConsole!!)?.cookiesJson
            } else {
                initialCookieSnapshot
            }
            sessionManager.acquireInteractiveSession(captureOrigins, cookiesToLoad)
            sessionPrepared = true
        }

        setContent {
            QuotaDeckTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text(
                                        text = titleText.ifBlank { stringResource(R.string.webview_default_title) },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = currentUrl,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            navigationIcon = {
                                IconButton(
                                    onClick = { closeWithoutCapture() },
                                    enabled = !isCapturing,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.action_cancel),
                                    )
                                }
                            },
                            actions = {
                                if (mode == MODE_LOGIN_CAPTURE) {
                                    TextButton(
                                        onClick = { completeAndCapture() },
                                        enabled = sessionPrepared && !isCapturing,
                                    ) {
                                        if (isCapturing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Icon(Icons.Rounded.Check, contentDescription = null)
                                        }
                                        Text(stringResource(R.string.webview_action_capture))
                                    }
                                }
                            },
                        )
                    },
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (loadProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (sessionPrepared && initialUrl.isNotBlank()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    createWebView(ctx).also { webViewRef = it }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(ctx: Context): WebView {
        return WebView(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                val defaultUa = userAgentString.orEmpty()
                if (defaultUa.contains("; wv)")) {
                    userAgentString = defaultUa.replace("; wv)", ")")
                }
            }

            addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onProbeDone(payload: String?) {
                        activeProbeDeferred?.complete(payload.orEmpty())
                    }
                },
                PROBE_BRIDGE,
            )

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadProgress = newProgress
                }
            }
            loadUrl(initialUrl)
        }
    }

    private fun completeAndCapture() {
        if (sessionReleased || isCapturing) return
        isCapturing = true
        lifecycleScope.launch {
            // Probe live session info inside the authenticated WebView before clearing cookies!
            val probeInfo = runPlatformSessionProbe()

            sessionReleased = true
            val allOrigins = buildList {
                addAll(captureOrigins)
                if (currentUrl.startsWith("http")) {
                    add(CookieSnapshot.normalizeOrigin(currentUrl))
                }
            }
            val snapshot = sessionManager.captureAndReleaseInteractiveSession(allOrigins)

            val detectedOrgId = probeInfo.orgId ?: extractOpenCodeOrgId(currentUrl)
            val cookieCount = snapshot.cookiesByOrigin.values
                .sumOf { CookieSnapshot.parseCookiePairs(it).size }

            val data = Intent().apply {
                putExtra(RESULT_COOKIES_JSON, CookieSnapshot.encode(snapshot))
                putExtra(RESULT_COOKIE_COUNT, cookieCount)
                putExtra(RESULT_VERIFIED, probeInfo.verified || cookieCount > 0)
                if (!probeInfo.authJson.isNullOrBlank()) {
                    putExtra(RESULT_AUTH_JSON, probeInfo.authJson)
                }
                if (!probeInfo.suggestedAlias.isNullOrBlank()) {
                    putExtra(RESULT_SUGGESTED_ALIAS, probeInfo.suggestedAlias)
                }
                if (!detectedOrgId.isNullOrBlank()) {
                    putExtra(RESULT_ORG_ID, detectedOrgId)
                }
                if (!probeInfo.summaryNote.isNullOrBlank()) {
                    putExtra(RESULT_SUMMARY_NOTE, probeInfo.summaryNote)
                }
                putExtra(RESULT_LAST_URL, currentUrl)
            }
            setResult(RESULT_OK, data)
            finish()
        }
    }

    private suspend fun runPlatformSessionProbe(): SessionProbeInfo {
        val wv = webViewRef ?: return SessionProbeInfo()
        val platform = platformName?.let { runCatching { PlatformType.valueOf(it) }.getOrNull() }
            ?: return SessionProbeInfo()

        val probeJs = when (platform) {
            PlatformType.CODEX -> """
                const r = await fetch('/api/auth/session', { credentials: 'include', headers: { 'Accept': 'application/json' } });
                if (!r.ok) return JSON.stringify({ verified: false, note: 'HTTP ' + r.status });
                const j = await r.json();
                const tok = j.accessToken || '';
                const accId = (j.account && j.account.id) || j.accountId || '';
                const name = (j.user && (j.user.name || j.user.email)) || '';
                return JSON.stringify({
                  verified: Boolean(tok),
                  accessToken: tok,
                  accountId: accId,
                  alias: name,
                  note: tok ? 'ChatGPT session token verified' : 'Not signed in to ChatGPT'
                });
            """.trimIndent()

            PlatformType.OPENCODE_ZEN -> """
                let orgId = '';
                let alias = '';
                let verified = false;
                let note = '';
                const liveUrl = (typeof location !== 'undefined' && location.href) ? String(location.href) : '';

                // 1. Check live SPA URL (captures pushState navigations not seen by onPageFinished)
                const urlMatch = liveUrl.match(/\b((?:wrk|org)_[a-zA-Z0-9]+)\b/);
                if (urlMatch) orgId = urlMatch[1];

                // 2. Query /console/api/orgs (does not require x-org-id, unlike /orgs/current)
                const orgEndpoints = ['/console/api/orgs', '/api/orgs'];
                for (const ep of orgEndpoints) {
                  try {
                    const r = await fetch(ep, { credentials: 'include', headers: { 'Accept': 'application/json' } });
                    if (r.ok) {
                      const j = await r.json();
                      const list = Array.isArray(j) ? j : (Array.isArray(j && j.orgs) ? j.orgs : (Array.isArray(j && j.data) ? j.data : (Array.isArray(j && j.workspaces) ? j.workspaces : [])));
                      const first = list.length > 0 ? list[0] : (j && (j.id || j.orgId) ? j : null);
                      if (first) {
                        const foundId = first.id || first.orgId || first.workspaceId || '';
                        const foundName = first.name || first.slug || '';
                        if (!orgId && foundId) orgId = String(foundId);
                        if (!alias && foundName) alias = String(foundName);
                        verified = true;
                        note = orgId ? ('OpenCode workspace verified: ' + orgId) : 'OpenCode Console session verified';
                        break;
                      }
                    }
                  } catch (_) {}
                }

                // 3. Fallback: scan rendered links/HTML for wrk_... workspace ID
                if (!orgId && document && document.documentElement) {
                  const htmlMatch = document.documentElement.innerHTML.match(/\b(wrk_[a-zA-Z0-9]{8,})\b/);
                  if (htmlMatch) orgId = htmlMatch[1];
                }

                if (orgId && !verified) {
                  try {
                    const cr = await fetch('/console/api/orgs/current', {
                      credentials: 'include',
                      headers: { 'Accept': 'application/json', 'x-org-id': orgId }
                    });
                    if (cr.ok) {
                      const cj = await cr.json();
                      alias = alias || cj.name || (cj.org && cj.org.name) || '';
                      verified = true;
                      note = 'OpenCode workspace verified: ' + orgId;
                    }
                  } catch (_) {}
                }

                return JSON.stringify({
                  verified: verified || Boolean(orgId),
                  orgId: orgId,
                  alias: alias,
                  note: note || (orgId ? ('Detected workspace: ' + orgId) : 'Console cookies captured')
                });
            """.trimIndent()

            PlatformType.SILICONFLOW -> """
                try {
                  const pr = await fetch('/me/expensebill', { credentials: 'include' });
                  const sid = pr.headers.get('x-subject-id');
                  if (sid) {
                    const wr = await fetch('/walletd-server/api/v1/subject/profile/peek', {
                      credentials: 'include',
                      headers: { 'Accept': 'application/json', 'x-subject-id': sid }
                    });
                    if (wr.ok) {
                      const wj = await wr.json();
                      const fi = (wj && wj.data && wj.data.financialInfo) || (wj && wj.financialInfo);
                      if (fi && fi.balance !== undefined && fi.balance !== null) {
                        const cny = (Number(fi.balance) / 1e12).toFixed(2);
                        return JSON.stringify({ verified: true, note: 'SiliconFlow balance verified: ¥' + cny });
                      }
                    }
                  }
                } catch (_) {}
                return JSON.stringify({ verified: false, note: 'Console cookies captured' });
            """.trimIndent()

            else -> return SessionProbeInfo()
        }

        val deferred = CompletableDeferred<String>()
        activeProbeDeferred = deferred
        val wrapped = """
            (async function() {
              try {
                const __res = await (async function() { $probeJs })();
                window.$PROBE_BRIDGE.onProbeDone(typeof __res === 'string' ? __res : JSON.stringify(__res ?? ''));
              } catch (e) {
                window.$PROBE_BRIDGE.onProbeDone(JSON.stringify({ verified: false, note: String(e && e.message ? e.message : e) }));
              }
            })();
        """.trimIndent()

        wv.evaluateJavascript(wrapped, null)
        val raw = withTimeoutOrNull(6_000L) { deferred.await() } ?: return SessionProbeInfo()
        activeProbeDeferred = null

        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val verified = (obj["verified"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            val accessToken = (obj["accessToken"] as? JsonPrimitive)?.content?.trim().orEmpty()
            val accountId = (obj["accountId"] as? JsonPrimitive)?.content?.trim().orEmpty()
            val orgId = (obj["orgId"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
            val alias = (obj["alias"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
            val note = (obj["note"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
            val authJson = if (accessToken.isNotEmpty()) {
                val accPart = if (accountId.isNotEmpty()) ""","account_id":"$accountId"""" else ""
                """{"tokens":{"access_token":"$accessToken"$accPart}}"""
            } else {
                null
            }
            SessionProbeInfo(
                verified = verified,
                authJson = authJson,
                orgId = orgId,
                suggestedAlias = alias,
                summaryNote = note,
            )
        }.getOrDefault(SessionProbeInfo())
    }

    private fun closeWithoutCapture() {
        if (sessionReleased) {
            finish()
            return
        }
        sessionReleased = true
        lifecycleScope.launch {
            if (mode == MODE_CONSOLE_FALLBACK && !accountIdForConsole.isNullOrBlank()) {
                val snapshot = sessionManager.captureAndReleaseInteractiveSession(captureOrigins)
                if (snapshot.hasAnyCookie()) {
                    val existing = credentialVault.load(accountIdForConsole!!)
                    if (existing != null) {
                        credentialVault.save(
                            accountIdForConsole!!,
                            existing.copy(cookiesJson = CookieSnapshot.encode(snapshot)),
                        )
                    }
                }
            } else {
                sessionManager.abortInteractiveSession()
            }
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onDestroy() {
        webViewRef?.apply {
            stopLoading()
            removeJavascriptInterface(PROBE_BRIDGE)
            destroy()
        }
        webViewRef = null
        if (!sessionReleased && sessionPrepared) {
            sessionReleased = true
            // Non-blocking cleanup so back-swipe or system kill NEVER deadlocks the Main Thread!
            sessionManager.releaseInteractiveSessionNonBlocking()
        }
        super.onDestroy()
    }

    private fun extractOpenCodeOrgId(url: String): String? {
        val prefixed = Regex("""\b((?:wrk|org)_[a-zA-Z0-9]+)\b""").find(url)?.groupValues?.getOrNull(1)
        if (!prefixed.isNullOrBlank()) return prefixed
        val regex = Regex("""opencode\.ai/(?:console/workspace|console|workspace)/([a-zA-Z0-9_-]+)""")
        val match = regex.find(url)?.groupValues?.getOrNull(1)
        return match?.takeUnless {
            it.lowercase() in setOf(
                "workspace", "workspaces", "console", "login", "auth",
                "api", "orgs", "settings", "billing", "go", "zen", "keys", "models",
            )
        }
    }

    private data class SessionProbeInfo(
        val verified: Boolean = false,
        val authJson: String? = null,
        val orgId: String? = null,
        val suggestedAlias: String? = null,
        val summaryNote: String? = null,
    )

    companion object {
        private const val PROBE_BRIDGE = "__QuotaDeckSessionProbe"

        const val MODE_LOGIN_CAPTURE = "login_capture"
        const val MODE_CONSOLE_FALLBACK = "console_fallback"

        const val EXTRA_MODE = "mode"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ORIGINS = "origins"
        const val EXTRA_PLATFORM = "platform"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_INITIAL_COOKIES = "initial_cookies"

        const val RESULT_COOKIES_JSON = "result_cookies_json"
        const val RESULT_COOKIE_COUNT = "result_cookie_count"
        const val RESULT_VERIFIED = "result_verified"
        const val RESULT_AUTH_JSON = "result_auth_json"
        const val RESULT_SUGGESTED_ALIAS = "result_suggested_alias"
        const val RESULT_ORG_ID = "result_org_id"
        const val RESULT_SUMMARY_NOTE = "result_summary_note"
        const val RESULT_LAST_URL = "result_last_url"

        fun createLoginIntent(
            context: Context,
            url: String,
            title: String,
            origins: ArrayList<String>,
            platform: PlatformType? = null,
            initialCookiesJson: String? = null,
        ): Intent = Intent(context, WebViewSessionActivity::class.java).apply {
            putExtra(EXTRA_MODE, MODE_LOGIN_CAPTURE)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_TITLE, title)
            putStringArrayListExtra(EXTRA_ORIGINS, origins)
            if (platform != null) {
                putExtra(EXTRA_PLATFORM, platform.name)
            }
            if (!initialCookiesJson.isNullOrBlank()) {
                putExtra(EXTRA_INITIAL_COOKIES, initialCookiesJson)
            }
        }

        fun createConsoleFallbackIntent(
            context: Context,
            accountId: String,
            url: String,
            title: String,
            origins: ArrayList<String>,
        ): Intent = Intent(context, WebViewSessionActivity::class.java).apply {
            putExtra(EXTRA_MODE, MODE_CONSOLE_FALLBACK)
            putExtra(EXTRA_ACCOUNT_ID, accountId)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_TITLE, title)
            putStringArrayListExtra(EXTRA_ORIGINS, origins)
        }
    }
}
