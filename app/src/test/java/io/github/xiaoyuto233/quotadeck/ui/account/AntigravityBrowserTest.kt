package io.github.xiaoyuto233.quotadeck.ui.account

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.lifecycle.SavedStateHandle
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderRegistry
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import io.github.xiaoyuto233.quotadeck.domain.usecase.TestConnectionUseCase
import io.github.xiaoyuto233.quotadeck.engine.oauth.AntigravityOAuthManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 34], application = Application::class, manifest = Config.NONE)
class AntigravityBrowserTest {
    private lateinit var activity: Activity
    private lateinit var editor: AccountEditorViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        editor = newEditor()
    }

    @After
    fun tearDown() {
        editor.cancelAntigravityOAuth()
        Dispatchers.resetMain()
    }

    @Test
    fun `editor pins the ephemeral tab to a capable installed browser`() {
        addBrowser("test.browser.default", ephemeral = false, priority = 100)
        addBrowser("test.browser.isolated", ephemeral = true)

        startEphemeral()

        val launch = shadowOf(activity).nextStartedActivity
        assertEquals("test.browser.isolated", launch.`package`)
        assertTrue(launch.getBooleanExtra(CustomTabsIntent.EXTRA_ENABLE_EPHEMERAL_BROWSING, false))
        val authUrl = launch.dataString!!.toHttpUrl()
        val redirect = authUrl.queryParameter("redirect_uri")!!.toHttpUrl()
        assertEquals("accounts.google.com", authUrl.host)
        assertEquals("S256", authUrl.queryParameter("code_challenge_method"))
        assertEquals("localhost", redirect.host)
        assertEquals("/oauth-callback", redirect.encodedPath)
        assertTrue(editor.uiState.value.isOAuthInProgress)

        startEphemeral()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(launch.dataString, editor.uiState.value.oauthAuthUrl)
    }

    @Test
    fun `editor reports unsupported isolation and waits for an explicit fallback choice`() {
        addBrowser("test.browser.regular", ephemeral = false)

        startEphemeral()

        assertEquals(AntigravityBrowserError.EPHEMERAL_UNAVAILABLE, editor.uiState.value.oauthBrowserError)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertNull(editor.uiState.value.oauthAuthUrl)
        assertFalse(editor.uiState.value.isOAuthInProgress)

        editor.startAntigravityOAuth()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(editor.uiState.value.oauthAuthUrl!!.startsWith("https://accounts.google.com/"))
        editor.cancelAntigravityOAuth()

        editor.startAntigravityOAuth { url -> launchRegularAntigravityTab(activity, url) }
        val regular = shadowOf(activity).nextStartedActivity
        assertFalse(regular.getBooleanExtra(CustomTabsIntent.EXTRA_ENABLE_EPHEMERAL_BROWSING, false))
        assertNull(editor.uiState.value.oauthBrowserError)
    }

    @Test
    fun `editor does not open an unpinned intent if the selected browser disappears`() {
        addBrowser("test.browser.isolated", ephemeral = true)
        val attempted = mutableListOf<Intent>()
        val removedBrowser = object : ContextWrapper(activity) {
            override fun startActivity(intent: Intent, options: Bundle?) {
                attempted += intent
                throw ActivityNotFoundException()
            }
        }

        editor.startAntigravityOAuth { url -> launchEphemeralAntigravityTab(removedBrowser, url) }

        assertEquals("test.browser.isolated", attempted.single().`package`)
        assertEquals(AntigravityBrowserError.EPHEMERAL_LAUNCH_FAILED, editor.uiState.value.oauthBrowserError)
        assertNull(editor.uiState.value.oauthAuthUrl)
        assertFalse(editor.uiState.value.isOAuthInProgress)
    }

    @Test
    fun `cancelling an editor attempt releases its callback port and allows retry`() = runBlocking {
        addBrowser("test.browser.isolated", ephemeral = true)
        startEphemeral()
        val previous = editor.uiState.value.oauthAuthUrl!!.toHttpUrl()
        editor.cancelAntigravityOAuth()

        assertNull(editor.uiState.value.oauthAuthUrl)
        assertFalse(editor.uiState.value.isOAuthInProgress)
        val port = previous.queryParameter("redirect_uri")!!.toHttpUrl().port
        withTimeout(5_000L) {
            // Closing an accept on the I/O dispatcher can release the underlying port asynchronously.
            while (true) {
                try {
                    ServerSocket().use { probe ->
                        probe.reuseAddress = true
                        probe.bind(InetSocketAddress("127.0.0.1", port))
                    }
                    break
                } catch (_: BindException) {
                    delay(20L)
                }
            }
        }
        startEphemeral()
        val retried = editor.uiState.value.oauthAuthUrl!!.toHttpUrl()
        assertNotEquals(previous.queryParameter("state"), retried.queryParameter("state"))
    }

    @Test
    fun `editor exchanges a manually supplied callback only once`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"access_token":"fixture-access","refresh_token":"fixture-refresh"}"""))
            server.enqueue(MockResponse().setBody("""{"cloudaicompanionProject":"fixture-project"}"""))
            server.enqueue(MockResponse().setBody("""{"email":"fixture@example.test"}"""))
            val localClient = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            editor = newEditor(localClient)
            editor.startAntigravityOAuth()
            val auth = editor.uiState.value.oauthAuthUrl!!.toHttpUrl()
            val redirect = auth.queryParameter("redirect_uri")!!.toHttpUrl()
            val callback = redirect.newBuilder()
                .addQueryParameter("code", "fixture-code")
                .addQueryParameter("state", auth.queryParameter("state"))
                .build()

            editor.updateOAuthManualCallbackInput(callback.toString())
            editor.submitManualAntigravityCallbackUrl()
            editor.submitManualAntigravityCallbackUrl()

            val completed = withTimeout(5_000L) { editor.uiState.first { !it.isOAuthInProgress } }
            assertTrue(completed.oauthAuthorized)
            assertEquals("fixture-refresh", completed.refreshToken)
            assertEquals("fixture-project", completed.projectId)
            assertEquals("fixture@example.test", completed.alias)
            assertNull(completed.oauthAuthUrl)
            assertEquals("", completed.oauthManualCallbackInput)
            assertEquals(3, server.requestCount)
            assertEquals("/token", server.takeRequest(1, TimeUnit.SECONDS)?.path)
        }
    }

    private fun startEphemeral() {
        editor.startAntigravityOAuth { url -> launchEphemeralAntigravityTab(activity, url) }
    }

    private fun addBrowser(packageName: String, ephemeral: Boolean, priority: Int = 0) {
        val packageManager = shadowOf(activity.packageManager)
        val browserActivity = ComponentName(packageName, "$packageName.BrowserActivity")
        packageManager.addActivityIfNotPresent(browserActivity).exported = true
        packageManager.addIntentFilterForActivity(browserActivity, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
            setPriority(priority)
        })
        val browserService = ComponentName(packageName, "$packageName.CustomTabsService")
        packageManager.addServiceIfNotPresent(browserService).exported = true
        packageManager.addIntentFilterForService(browserService, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION).apply {
            if (ephemeral) addCategory(CustomTabsService.CATEGORY_EPHEMERAL_BROWSING)
        })
    }

    private fun newEditor(client: OkHttpClient = OkHttpClient()): AccountEditorViewModel = AccountEditorViewModel(
        appContext = activity.applicationContext,
        savedStateHandle = SavedStateHandle(),
        accountRepository = UnusedAccountRepository,
        scriptRepository = EmptyScriptRepository,
        testConnectionUseCase = TestConnectionUseCase(object : ProviderRegistry {
            override fun get(platformType: PlatformType) = null
        }),
        antigravityOAuthManager = AntigravityOAuthManager(client, Json { ignoreUnknownKeys = true }),
    ).apply {
        selectPlatform(PlatformType.ANTIGRAVITY)
        updateOAuthClientId("fixture.apps.googleusercontent.com")
    }

    private object EmptyScriptRepository : ScriptRepository {
        override fun observeScripts() = emptyFlow<List<CustomScript>>()
        override suspend fun getScript(scriptId: String) = null
        override suspend fun getAllScripts() = emptyList<CustomScript>()
        override suspend fun saveScript(script: CustomScript) = error("Unexpected save")
        override suspend fun deleteScript(scriptId: String) = error("Unexpected delete")
    }

    private object UnusedAccountRepository : AccountRepository {
        override fun observeAccountsWithQuotas() = error("Unexpected observation")
        override suspend fun getAccount(accountId: String) = error("Unexpected read")
        override suspend fun getAllAccounts() = error("Unexpected read")
        override suspend fun getCredentials(accountId: String) = error("Unexpected credential read")
        override suspend fun saveAccount(account: Account, credentials: CredentialPayload) = error("Unexpected save")
        override suspend fun deleteAccount(accountId: String) = error("Unexpected delete")
        override suspend fun updateSortOrders(orderedAccountIds: List<String>) = error("Unexpected update")
        override suspend fun recordFetchSuccess(accountId: String, items: List<QuotaItem>, fetchedAtEpochMs: Long) =
            error("Unexpected update")
        override suspend fun recordFetchFailure(
            accountId: String,
            status: FetchStatus,
            errorCode: String,
            errorMessage: String,
            fetchedAtEpochMs: Long,
            clearCachedQuotas: Boolean,
        ) = error("Unexpected update")
    }
}
