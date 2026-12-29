package io.github.xiaoyuto233.quotadeck.ui.account

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import io.github.xiaoyuto233.quotadeck.domain.usecase.TestConnectionUseCase
import io.github.xiaoyuto233.quotadeck.engine.js.CustomScriptProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AntigravityProvider
import io.github.xiaoyuto233.quotadeck.engine.oauth.AntigravityOAuthManager
import io.github.xiaoyuto233.quotadeck.engine.oauth.AntigravityOAuthResult
import io.github.xiaoyuto233.quotadeck.engine.oauth.AntigravityOAuthSession
import io.github.xiaoyuto233.quotadeck.widget.QuotaWidgetUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.ServerSocket
import java.util.UUID
import javax.inject.Inject

enum class EditorValidationError {
    ALIAS_REQUIRED,
    KEY_REQUIRED,
    AK_SK_REQUIRED,
    OAUTH_REQUIRED,
    OAUTH_CLIENT_ID_REQUIRED,
    OAUTH_CLIENT_ID_INVALID_FORMAT,
    WEBVIEW_REQUIRED,
    SCRIPT_REQUIRED,
    INVALID_BASE_URL,
}

data class AccountEditorUiState(
    val accountId: String? = null,
    val isEditing: Boolean = false,
    val selectedPlatform: PlatformType = PlatformType.DEEPSEEK,
    val alias: String = "",
    val apiKey: String = "",
    val accessKeyId: String = "",
    val accessKeySecret: String = "",
    val refreshToken: String = "",
    val projectId: String = "",
    val oauthClientId: String = io.github.xiaoyuto233.quotadeck.BuildConfig.DEFAULT_ANTIGRAVITY_CLIENT_ID,
    val oauthClientSecret: String = io.github.xiaoyuto233.quotadeck.BuildConfig.DEFAULT_ANTIGRAVITY_CLIENT_SECRET,
    val orgId: String = "",
    val cookiesJson: String = "",
    val authJson: String = "",
    val availableScripts: List<CustomScript> = emptyList(),
    val selectedScriptId: String? = null,
    val scriptAccessToken: String = "",
    val scriptUserId: String = "",
    val hasExistingSecret: Boolean = false,
    val customBaseUrl: String = "",
    val isTesting: Boolean = false,
    val isSaving: Boolean = false,
    val isOAuthInProgress: Boolean = false,
    val oauthAuthUrl: String? = null,
    val oauthManualCallbackInput: String = "",
    val oauthBrowserError: AntigravityBrowserError? = null,
    val oauthErrorMessage: String? = null,
    val oauthAuthorized: Boolean = false,
    val webviewCaptureSuccess: Boolean? = null,
    val webviewCaptureCookieCount: Int = 0,
    val webviewCaptureVerified: Boolean = false,
    val webviewCaptureNote: String? = null,
    val validationError: EditorValidationError? = null,
    val testResult: ProviderFetchResult? = null,
    val savedSuccessfully: Boolean = false,
) {
    val hasCapturedCookies: Boolean
        get() = cookiesJson.isNotBlank()

    val selectedScript: CustomScript?
        get() = availableScripts.firstOrNull { it.id == selectedScriptId }
}

@HiltViewModel
class AccountEditorViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    savedStateHandle: SavedStateHandle,
    private val accountRepository: AccountRepository,
    private val scriptRepository: ScriptRepository,
    private val testConnectionUseCase: TestConnectionUseCase,
    private val antigravityOAuthManager: AntigravityOAuthManager,
) : ViewModel() {

    private val editAccountId: String? = savedStateHandle["accountId"]

    private val _uiState = MutableStateFlow(
        AccountEditorUiState(
            accountId = editAccountId,
            isEditing = !editAccountId.isNullOrBlank(),
        ),
    )
    val uiState: StateFlow<AccountEditorUiState> = _uiState.asStateFlow()

    private var loadedExistingAccount: Account? = null
    private var loadedExistingCredentials: CredentialPayload? = null
    private data class OAuthAttempt(
        val socket: ServerSocket,
        val session: AntigravityOAuthSession,
        val clientId: String,
        val clientSecret: String?,
        val cloudCodeBaseUrl: String,
    )

    private var oauthAttempt: OAuthAttempt? = null
    private var oauthJob: Job? = null

    init {
        viewModelScope.launch {
            scriptRepository.observeScripts().collect { scripts ->
                _uiState.update { st ->
                    val currentValid = st.selectedScriptId?.takeIf { id -> scripts.any { it.id == id } }
                    val autoSelected = currentValid ?: if (st.selectedPlatform == PlatformType.CUSTOM_SCRIPT) {
                        scripts.firstOrNull()?.id
                    } else {
                        null
                    }
                    st.copy(
                        availableScripts = scripts,
                        selectedScriptId = autoSelected,
                    )
                }
            }
        }
        if (!editAccountId.isNullOrBlank()) {
            loadAccount(editAccountId)
        }
    }

    private fun loadAccount(accountId: String) {
        viewModelScope.launch {
            val account = accountRepository.getAccount(accountId) ?: return@launch
            val creds = accountRepository.getCredentials(accountId)
            loadedExistingAccount = account
            loadedExistingCredentials = creds
            _uiState.update {
                it.copy(
                    accountId = account.id,
                    isEditing = true,
                    selectedPlatform = account.platformType,
                    alias = account.alias,
                    apiKey = creds?.apiKey.orEmpty(),
                    accessKeyId = creds?.accessKeyId.orEmpty(),
                    accessKeySecret = creds?.accessKeySecret.orEmpty(),
                    refreshToken = creds?.refreshToken.orEmpty(),
                    projectId = creds?.projectId.orEmpty(),
                    oauthClientId = creds?.extraFields?.get(AntigravityProvider.KEY_CLIENT_ID).orEmpty(),
                    oauthClientSecret = creds?.extraFields?.get(AntigravityProvider.KEY_CLIENT_SECRET).orEmpty(),
                    orgId = creds?.orgId.orEmpty(),
                    cookiesJson = creds?.cookiesJson.orEmpty(),
                    authJson = creds?.authJson.orEmpty(),
                    selectedScriptId = account.customScriptId ?: it.selectedScriptId,
                    scriptAccessToken = creds?.extraFields?.get(CustomScriptProvider.KEY_ACCESS_TOKEN).orEmpty(),
                    scriptUserId = creds?.extraFields?.get(CustomScriptProvider.KEY_USER_ID).orEmpty(),
                    hasExistingSecret = creds != null,
                    oauthAuthorized = !creds?.refreshToken.isNullOrBlank(),
                    customBaseUrl = account.customBaseUrl.orEmpty(),
                )
            }
        }
    }

    fun selectPlatform(platform: PlatformType) {
        if (!platform.isAvailable || _uiState.value.isEditing) return
        cancelAntigravityOAuth()
        _uiState.update {
            it.copy(
                selectedPlatform = platform,
                selectedScriptId = if (platform == PlatformType.CUSTOM_SCRIPT) {
                    it.selectedScriptId ?: it.availableScripts.firstOrNull()?.id
                } else {
                    it.selectedScriptId
                },
                testResult = null,
                validationError = null,
                webviewCaptureSuccess = null,
                webviewCaptureNote = null,
            )
        }
    }

    fun selectCustomScript(scriptId: String) = _uiState.update {
        it.copy(selectedScriptId = scriptId, validationError = null, testResult = null)
    }

    fun updateScriptAccessToken(value: String) = _uiState.update {
        it.copy(scriptAccessToken = value, validationError = null, testResult = null)
    }

    fun updateScriptUserId(value: String) = _uiState.update {
        it.copy(scriptUserId = value, validationError = null, testResult = null)
    }

    fun updateAlias(value: String) = _uiState.update { it.copy(alias = value, validationError = null) }
    fun updateApiKey(value: String) = _uiState.update { it.copy(apiKey = value, validationError = null, testResult = null) }
    fun updateAccessKeyId(value: String) = _uiState.update { it.copy(accessKeyId = value, validationError = null, testResult = null) }
    fun updateAccessKeySecret(value: String) = _uiState.update { it.copy(accessKeySecret = value, validationError = null, testResult = null) }
    fun updateRefreshToken(value: String) = _uiState.update { it.copy(refreshToken = value, validationError = null, testResult = null) }
    fun updateProjectId(value: String) = _uiState.update { it.copy(projectId = value, validationError = null, testResult = null) }
    fun updateOAuthClientId(value: String) = _uiState.update { it.copy(oauthClientId = value, validationError = null, testResult = null) }
    fun updateOAuthClientSecret(value: String) = _uiState.update { it.copy(oauthClientSecret = value, validationError = null, testResult = null) }
    fun updateOrgId(value: String) = _uiState.update { it.copy(orgId = value, validationError = null, testResult = null) }
    fun updateAuthJson(value: String) = _uiState.update { it.copy(authJson = value, validationError = null, testResult = null) }
    fun updateCustomBaseUrl(value: String) = _uiState.update { it.copy(customBaseUrl = value, validationError = null, testResult = null) }
    fun updateOAuthManualCallbackInput(value: String) = _uiState.update { it.copy(oauthManualCallbackInput = value, oauthErrorMessage = null) }

    fun applySmartPastedAkSk(rawClipboard: String?): Boolean {
        val parsed = AkSkClipboardParser.parse(rawClipboard) ?: return false
        _uiState.update {
            it.copy(
                accessKeyId = parsed.accessKeyId,
                accessKeySecret = parsed.accessKeySecret,
                validationError = null,
                testResult = null,
            )
        }
        return true
    }

    fun onWebViewSessionCaptured(
        cookiesJson: String?,
        cookieCount: Int,
        verified: Boolean,
        extractedAuthJson: String?,
        detectedOrgId: String?,
        suggestedAlias: String?,
        summaryNote: String?,
    ) {
        val hasSession = (cookieCount > 0 && !cookiesJson.isNullOrBlank()) || !extractedAuthJson.isNullOrBlank()
        _uiState.update { current ->
            current.copy(
                cookiesJson = if (hasSession && !cookiesJson.isNullOrBlank()) cookiesJson else current.cookiesJson,
                authJson = if (!extractedAuthJson.isNullOrBlank()) extractedAuthJson else current.authJson,
                orgId = if (!detectedOrgId.isNullOrBlank() &&
                    (current.orgId.isBlank() || current.orgId.equals("workspace", ignoreCase = true))
                ) {
                    detectedOrgId
                } else {
                    current.orgId
                },
                alias = if (current.alias.isBlank() && !suggestedAlias.isNullOrBlank()) {
                    suggestedAlias
                } else {
                    current.alias
                },
                webviewCaptureSuccess = hasSession,
                webviewCaptureCookieCount = cookieCount,
                webviewCaptureVerified = verified,
                webviewCaptureNote = summaryNote,
                validationError = null,
                testResult = null,
            )
        }
    }

    fun applyAntigravityJsonImport(rawClipboard: String?): Boolean {
        val text = rawClipboard?.trim().orEmpty()
        if (!text.startsWith("{")) return false
        return runCatching {
            val jsonParser = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            val root = jsonParser.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject ?: return false
            // Support either top-level fields or nested {"installed":{...}} / {"accounts":[{...}]}
            val installed = root["installed"] as? kotlinx.serialization.json.JsonObject
            val accountsArr = root["accounts"] as? kotlinx.serialization.json.JsonArray
            val firstAccount = accountsArr?.firstOrNull() as? kotlinx.serialization.json.JsonObject
            val sources = listOfNotNull(firstAccount, installed, root)

            fun findStr(vararg keys: String): String? {
                for (src in sources) {
                    for (k in keys) {
                        val v = (src[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                        if (!v.isNullOrEmpty()) return v
                    }
                }
                return null
            }

            val rt = findStr("refresh_token", "refreshToken")
            val pid = findStr("project_id", "projectId", "managedProjectId", "project")
            val cid = findStr("client_id", "clientId")
            val cs = findStr("client_secret", "clientSecret")
            val email = findStr("email", "account")
            if (rt == null && cid == null && pid == null) return false

            _uiState.update { st ->
                st.copy(
                    refreshToken = rt ?: st.refreshToken,
                    projectId = pid ?: st.projectId,
                    oauthClientId = cid ?: st.oauthClientId,
                    oauthClientSecret = cs ?: st.oauthClientSecret,
                    alias = if (st.alias.isBlank() && !email.isNullOrBlank()) email else st.alias,
                    authJson = text,
                    oauthAuthorized = !rt.isNullOrBlank() || st.oauthAuthorized,
                    validationError = null,
                    oauthErrorMessage = null,
                    testResult = null,
                )
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Opens the shared loopback session. Without a launcher, the URL is available for Incognito copy.
     */
    internal fun startAntigravityOAuth(launchBrowser: ((String) -> AntigravityBrowserError?)? = null) {
        val state = _uiState.value
        if (state.selectedPlatform != PlatformType.ANTIGRAVITY ||
            state.isOAuthInProgress || state.isSaving || state.isTesting
        ) return

        val clientId = state.oauthClientId.trim()
        if (clientId.isEmpty()) {
            _uiState.update { it.copy(validationError = EditorValidationError.OAUTH_CLIENT_ID_REQUIRED) }
            return
        }
        if (!clientId.endsWith(".apps.googleusercontent.com")) {
            _uiState.update { it.copy(validationError = EditorValidationError.OAUTH_CLIENT_ID_INVALID_FORMAT) }
            return
        }

        val (socket, session) = try {
            antigravityOAuthManager.openLoopbackSession(clientId)
        } catch (_: IOException) {
            _uiState.update {
                it.copy(oauthBrowserError = null, oauthErrorMessage = "Failed to open the local OAuth callback port")
            }
            return
        }

        val attempt = OAuthAttempt(
            socket = socket,
            session = session,
            clientId = clientId,
            clientSecret = state.oauthClientSecret.trim().ifEmpty { null },
            cloudCodeBaseUrl = state.customBaseUrl.trim().ifEmpty { AntigravityProvider.DEFAULT_CLOUDCODE_BASE },
        )
        oauthAttempt = attempt
        _uiState.update {
            it.copy(
                isOAuthInProgress = true,
                oauthAuthUrl = session.authUrl,
                oauthManualCallbackInput = "",
                oauthErrorMessage = null,
                oauthBrowserError = null,
                validationError = null,
            )
        }

        val launchError = launchBrowser?.invoke(session.authUrl)
        if (launchError != null) {
            cancelAntigravityOAuth()
            _uiState.update { it.copy(oauthBrowserError = launchError) }
            return
        }

        oauthJob = viewModelScope.launch {
            val codeResult = antigravityOAuthManager.awaitLoopbackCode(socket, session)
            if (oauthAttempt !== attempt) return@launch
            if (codeResult.isSuccess) {
                markOAuthExchanging()
                completeOAuthCodeExchange(codeResult.getOrThrow(), attempt)
            } else {
                clearOAuthAttempt()
                _uiState.update {
                    it.copy(
                        isOAuthInProgress = false,
                        oauthAuthUrl = null,
                        oauthManualCallbackInput = "",
                        oauthErrorMessage = codeResult.exceptionOrNull()?.message ?: "OAuth cancelled",
                    )
                }
            }
        }
    }

    fun submitManualAntigravityCallbackUrl() {
        val attempt = oauthAttempt ?: return
        val state = _uiState.value
        if (state.oauthAuthUrl == null) return
        val codeResult = antigravityOAuthManager.parseCallbackUrl(state.oauthManualCallbackInput, attempt.session)
        if (codeResult.isFailure) {
            _uiState.update {
                it.copy(oauthErrorMessage = codeResult.exceptionOrNull()?.message ?: "Invalid callback URL")
            }
            return
        }
        markOAuthExchanging()
        oauthJob?.cancel()
        runCatching { attempt.socket.close() }
        oauthJob = viewModelScope.launch {
            completeOAuthCodeExchange(codeResult.getOrThrow(), attempt)
        }
    }

    fun cancelAntigravityOAuth() {
        oauthJob?.cancel()
        clearOAuthAttempt()
        _uiState.update {
            it.copy(
                isOAuthInProgress = false,
                oauthAuthUrl = null,
                oauthManualCallbackInput = "",
                oauthErrorMessage = null,
                oauthBrowserError = null,
            )
        }
    }

    private fun clearOAuthAttempt() {
        runCatching { oauthAttempt?.socket?.close() }
        oauthAttempt = null
        oauthJob = null
    }

    private fun markOAuthExchanging() {
        _uiState.update { it.copy(oauthAuthUrl = null, oauthManualCallbackInput = "", oauthErrorMessage = null) }
    }

    private suspend fun completeOAuthCodeExchange(code: String, attempt: OAuthAttempt) {
        val result = antigravityOAuthManager.exchangeCodeAndDiscover(
            code = code,
            redirectUri = attempt.session.redirectUri,
            codeVerifier = attempt.session.pkce.codeVerifier,
            clientId = attempt.clientId,
            clientSecret = attempt.clientSecret,
            cloudCodeBaseUrl = attempt.cloudCodeBaseUrl,
        )
        if (oauthAttempt !== attempt) return
        clearOAuthAttempt()

        when (result) {
            is AntigravityOAuthResult.Success -> {
                val outcome = result.outcome
                _uiState.update { st ->
                    st.copy(
                        isOAuthInProgress = false,
                        oauthAuthorized = true,
                        refreshToken = outcome.refreshToken,
                        projectId = outcome.projectId ?: st.projectId,
                        alias = if (st.alias.isBlank() && !outcome.email.isNullOrBlank()) {
                            outcome.email
                        } else {
                            st.alias
                        },
                        testResult = null,
                    )
                }
            }
            is AntigravityOAuthResult.Failure -> {
                _uiState.update {
                    it.copy(
                        isOAuthInProgress = false,
                        oauthErrorMessage = result.message,
                    )
                }
            }
        }
    }

    override fun onCleared() {
        cancelAntigravityOAuth()
        super.onCleared()
    }

    fun testConnection() {
        val state = _uiState.value
        if (state.isOAuthInProgress) return
        val validation = validate(state, requireAlias = false)
        if (validation != null) {
            _uiState.update { it.copy(validationError = validation) }
            return
        }

        val candidateAccount = buildAccount(state)
        val candidateCreds = buildCredentials(state)

        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, testResult = null) }
            try {
                val result = testConnectionUseCase(candidateAccount, candidateCreds)
                _uiState.update { it.copy(testResult = result) }
            } finally {
                _uiState.update { it.copy(isTesting = false) }
            }
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.isOAuthInProgress) return
        val validation = validate(state, requireAlias = true)
        if (validation != null) {
            _uiState.update { it.copy(validationError = validation) }
            return
        }

        val account = buildAccount(state)
        val creds = buildCredentials(state)
        val lastTestSuccess = state.testResult as? ProviderFetchResult.Success

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                accountRepository.saveAccount(account, creds)
                if (lastTestSuccess != null) {
                    accountRepository.recordFetchSuccess(
                        accountId = account.id,
                        items = lastTestSuccess.items,
                        fetchedAtEpochMs = lastTestSuccess.fetchedAtEpochMs,
                    )
                }
                QuotaWidgetUpdater.updateAll(appContext)
                _uiState.update { it.copy(savedSuccessfully = true) }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private fun validate(state: AccountEditorUiState, requireAlias: Boolean): EditorValidationError? {
        if (requireAlias && state.alias.trim().isEmpty()) {
            return EditorValidationError.ALIAS_REQUIRED
        }
        val baseUrl = state.customBaseUrl.trim()
        if (baseUrl.isNotEmpty() && !baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            return EditorValidationError.INVALID_BASE_URL
        }

        val existing = loadedExistingCredentials
        return when (state.selectedPlatform) {
            PlatformType.DEEPSEEK, PlatformType.OPENCODE_GO -> {
                val key = state.apiKey.trim().ifEmpty { existing?.apiKey.orEmpty() }
                if (key.isEmpty()) EditorValidationError.KEY_REQUIRED else null
            }
            PlatformType.ALIYUN_BAILIAN, PlatformType.VOLCENGINE_ARK -> {
                val ak = state.accessKeyId.trim().ifEmpty { existing?.accessKeyId.orEmpty() }
                val sk = state.accessKeySecret.trim().ifEmpty { existing?.accessKeySecret.orEmpty() }
                val cookies = state.cookiesJson.trim().ifEmpty { existing?.cookiesJson.orEmpty() }
                if ((ak.isNotEmpty() && sk.isNotEmpty()) || cookies.isNotEmpty()) {
                    null
                } else {
                    EditorValidationError.AK_SK_REQUIRED
                }
            }
            PlatformType.ANTIGRAVITY -> {
                val rt = state.refreshToken.trim().ifEmpty { existing?.refreshToken.orEmpty() }
                val cid = state.oauthClientId.trim()
                    .ifEmpty { existing?.extraFields?.get(AntigravityProvider.KEY_CLIENT_ID).orEmpty() }
                val authJson = state.authJson.trim().ifEmpty { existing?.authJson.orEmpty() }
                if (authJson.isNotEmpty() || (rt.isNotEmpty() && cid.isNotEmpty())) {
                    null
                } else {
                    EditorValidationError.OAUTH_REQUIRED
                }
            }
            PlatformType.OPENCODE_ZEN -> {
                val cookies = state.cookiesJson.trim().ifEmpty { existing?.cookiesJson.orEmpty() }
                val key = state.apiKey.trim().ifEmpty { existing?.apiKey.orEmpty() }
                if (cookies.isEmpty() && key.isEmpty()) EditorValidationError.WEBVIEW_REQUIRED else null
            }
            PlatformType.CODEX -> {
                val cookies = state.cookiesJson.trim().ifEmpty { existing?.cookiesJson.orEmpty() }
                val auth = state.authJson.trim().ifEmpty { existing?.authJson.orEmpty() }
                if (cookies.isEmpty() && auth.isEmpty()) EditorValidationError.WEBVIEW_REQUIRED else null
            }
            PlatformType.SILICONFLOW -> {
                val cookies = state.cookiesJson.trim().ifEmpty { existing?.cookiesJson.orEmpty() }
                if (cookies.isEmpty()) EditorValidationError.WEBVIEW_REQUIRED else null
            }
            PlatformType.CUSTOM_SCRIPT -> {
                if (state.selectedScriptId.isNullOrBlank()) EditorValidationError.SCRIPT_REQUIRED else null
            }
        }
    }

    private fun buildAccount(state: AccountEditorUiState): Account {
        val existing = loadedExistingAccount
        val now = System.currentTimeMillis()
        return Account(
            id = existing?.id ?: state.accountId ?: UUID.randomUUID().toString(),
            platformType = state.selectedPlatform,
            alias = state.alias.trim().ifEmpty { state.selectedPlatform.name },
            customBaseUrl = state.customBaseUrl.trim().takeIf { it.isNotEmpty() },
            customScriptId = if (state.selectedPlatform == PlatformType.CUSTOM_SCRIPT) {
                state.selectedScriptId
            } else {
                existing?.customScriptId
            },
            sortOrder = existing?.sortOrder ?: 0,
            isEnabled = existing?.isEnabled ?: true,
            lastFetchStatus = existing?.lastFetchStatus ?: FetchStatus.IDLE,
            lastErrorCode = existing?.lastErrorCode,
            lastErrorMessage = existing?.lastErrorMessage,
            lastUpdatedAtEpochMs = existing?.lastUpdatedAtEpochMs,
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
        )
    }

    private fun buildCredentials(state: AccountEditorUiState): CredentialPayload {
        val base = loadedExistingCredentials ?: CredentialPayload()
        val extra = base.extraFields.toMutableMap()
        if (state.oauthClientId.isNotBlank()) {
            extra[AntigravityProvider.KEY_CLIENT_ID] = state.oauthClientId.trim()
        }
        if (state.oauthClientSecret.isNotBlank()) {
            extra[AntigravityProvider.KEY_CLIENT_SECRET] = state.oauthClientSecret.trim()
        }
        if (state.scriptAccessToken.isNotBlank()) {
            extra[CustomScriptProvider.KEY_ACCESS_TOKEN] = state.scriptAccessToken.trim()
        }
        if (state.scriptUserId.isNotBlank()) {
            extra[CustomScriptProvider.KEY_USER_ID] = state.scriptUserId.trim()
        }
        return base.copy(
            apiKey = state.apiKey.trim().ifEmpty { base.apiKey },
            accessKeyId = state.accessKeyId.trim().ifEmpty { base.accessKeyId },
            accessKeySecret = state.accessKeySecret.trim().ifEmpty { base.accessKeySecret },
            refreshToken = state.refreshToken.trim().ifEmpty { base.refreshToken },
            projectId = state.projectId.trim().ifEmpty { base.projectId },
            orgId = state.orgId.trim().ifEmpty { base.orgId },
            cookiesJson = state.cookiesJson.trim().ifEmpty { base.cookiesJson },
            authJson = state.authJson.trim().ifEmpty { base.authJson },
            extraFields = extra,
        )
    }
}
