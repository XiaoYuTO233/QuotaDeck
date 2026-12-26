package io.github.xiaoyuto233.quotadeck.ui.account

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.usecase.TestConnectionUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

enum class EditorValidationError {
    ALIAS_REQUIRED,
    KEY_REQUIRED,
    INVALID_BASE_URL,
}

data class AccountEditorUiState(
    val accountId: String? = null,
    val isEditing: Boolean = false,
    val selectedPlatform: PlatformType = PlatformType.DEEPSEEK,
    val alias: String = "",
    val apiKey: String = "",
    val hasExistingKey: Boolean = false,
    val customBaseUrl: String = "",
    val isTesting: Boolean = false,
    val isSaving: Boolean = false,
    val validationError: EditorValidationError? = null,
    val testResult: ProviderFetchResult? = null,
    val savedSuccessfully: Boolean = false,
)

@HiltViewModel
class AccountEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val accountRepository: AccountRepository,
    private val testConnectionUseCase: TestConnectionUseCase,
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

    init {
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
                    hasExistingKey = !creds?.apiKey.isNullOrBlank(),
                    customBaseUrl = account.customBaseUrl.orEmpty(),
                )
            }
        }
    }

    fun selectPlatform(platform: PlatformType) {
        if (!platform.isAvailable || _uiState.value.isEditing) return
        _uiState.update {
            it.copy(
                selectedPlatform = platform,
                testResult = null,
                validationError = null,
            )
        }
    }

    fun updateAlias(value: String) {
        _uiState.update { it.copy(alias = value, validationError = null) }
    }

    fun updateApiKey(value: String) {
        _uiState.update { it.copy(apiKey = value, validationError = null, testResult = null) }
    }

    fun updateCustomBaseUrl(value: String) {
        _uiState.update { it.copy(customBaseUrl = value, validationError = null, testResult = null) }
    }

    fun testConnection() {
        val state = _uiState.value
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
        val effectiveKey = state.apiKey.trim().ifEmpty { loadedExistingCredentials?.apiKey.orEmpty() }
        if (effectiveKey.isEmpty()) {
            return EditorValidationError.KEY_REQUIRED
        }
        val baseUrl = state.customBaseUrl.trim()
        if (baseUrl.isNotEmpty() && !baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            return EditorValidationError.INVALID_BASE_URL
        }
        return null
    }

    private fun buildAccount(state: AccountEditorUiState): Account {
        val existing = loadedExistingAccount
        val now = System.currentTimeMillis()
        return Account(
            id = existing?.id ?: state.accountId ?: UUID.randomUUID().toString(),
            platformType = state.selectedPlatform,
            alias = state.alias.trim().ifEmpty { state.selectedPlatform.name },
            customBaseUrl = state.customBaseUrl.trim().takeIf { it.isNotEmpty() },
            customScriptId = existing?.customScriptId,
            sortOrder = existing?.sortOrder ?: 0,
            isEnabled = existing?.isEnabled ?: true,
            lastFetchStatus = existing?.lastFetchStatus
                ?: io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus.IDLE,
            lastErrorCode = existing?.lastErrorCode,
            lastErrorMessage = existing?.lastErrorMessage,
            lastUpdatedAtEpochMs = existing?.lastUpdatedAtEpochMs,
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
        )
    }

    private fun buildCredentials(state: AccountEditorUiState): CredentialPayload {
        val base = loadedExistingCredentials ?: CredentialPayload()
        val key = state.apiKey.trim().ifEmpty { base.apiKey.orEmpty() }
        return base.copy(apiKey = key)
    }
}
