package io.github.xiaoyuto233.quotadeck.ui.script

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import io.github.xiaoyuto233.quotadeck.engine.js.CcSwitchScriptEngine
import io.github.xiaoyuto233.quotadeck.engine.js.ScriptExecutionReport
import io.github.xiaoyuto233.quotadeck.engine.js.ScriptPlaceholderContext
import io.github.xiaoyuto233.quotadeck.engine.js.StarterScriptTemplate
import io.github.xiaoyuto233.quotadeck.engine.js.StarterScriptTemplates
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

enum class ScriptValidationError {
    NAME_REQUIRED,
    CODE_REQUIRED,
}

data class ScriptEditorUiState(
    val scriptId: String? = null,
    val isEditing: Boolean = false,
    val name: String = "",
    val description: String = "",
    val defaultBaseUrl: String = "",
    val scriptContent: String = StarterScriptTemplates.all.first().scriptContent,
    // Temporary in-memory sandbox test inputs (never persisted)
    val testApiKey: String = "",
    val testAccessToken: String = "",
    val testUserId: String = "",
    val testBaseUrlOverride: String = "",
    val isTesting: Boolean = false,
    val testReport: ScriptExecutionReport? = null,
    val validationError: ScriptValidationError? = null,
    val isSaving: Boolean = false,
    val savedSuccessfully: Boolean = false,
)

@HiltViewModel
class ScriptEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val scriptRepository: ScriptRepository,
    private val scriptEngine: CcSwitchScriptEngine,
) : ViewModel() {

    private val editScriptId: String? = savedStateHandle["scriptId"]

    private val _uiState = MutableStateFlow(
        ScriptEditorUiState(
            scriptId = editScriptId,
            isEditing = !editScriptId.isNullOrBlank(),
        ),
    )
    val uiState: StateFlow<ScriptEditorUiState> = _uiState.asStateFlow()

    init {
        if (!editScriptId.isNullOrBlank()) {
            loadScript(editScriptId)
        }
    }

    private fun loadScript(scriptId: String) {
        viewModelScope.launch {
            val loaded = scriptRepository.getScript(scriptId) ?: return@launch
            _uiState.update {
                it.copy(
                    scriptId = loaded.id,
                    isEditing = true,
                    name = loaded.name,
                    description = loaded.description,
                    defaultBaseUrl = loaded.defaultBaseUrl.orEmpty(),
                    scriptContent = loaded.scriptContent,
                )
            }
        }
    }

    fun updateName(value: String) = _uiState.update { it.copy(name = value, validationError = null) }
    fun updateDescription(value: String) = _uiState.update { it.copy(description = value) }
    fun updateDefaultBaseUrl(value: String) = _uiState.update { it.copy(defaultBaseUrl = value) }
    fun updateScriptContent(value: String) = _uiState.update {
        it.copy(scriptContent = value, validationError = null, testReport = null)
    }

    fun updateTestApiKey(value: String) = _uiState.update { it.copy(testApiKey = value) }
    fun updateTestAccessToken(value: String) = _uiState.update { it.copy(testAccessToken = value) }
    fun updateTestUserId(value: String) = _uiState.update { it.copy(testUserId = value) }
    fun updateTestBaseUrlOverride(value: String) = _uiState.update { it.copy(testBaseUrlOverride = value) }

    fun applyTemplate(template: StarterScriptTemplate) {
        _uiState.update { current ->
            current.copy(
                name = if (current.name.isBlank()) template.name else current.name,
                description = if (current.description.isBlank()) template.description else current.description,
                defaultBaseUrl = template.defaultBaseUrl,
                scriptContent = template.scriptContent,
                validationError = null,
                testReport = null,
            )
        }
    }

    fun runSandboxTest() {
        val state = _uiState.value
        if (state.scriptContent.isBlank()) {
            _uiState.update { it.copy(validationError = ScriptValidationError.CODE_REQUIRED) }
            return
        }
        val effectiveBaseUrl = state.testBaseUrlOverride.trim().ifEmpty { state.defaultBaseUrl.trim() }
        val context = ScriptPlaceholderContext(
            apiKey = state.testApiKey.trim(),
            baseUrl = effectiveBaseUrl,
            accessToken = state.testAccessToken.trim(),
            userId = state.testUserId.trim(),
        )
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, testReport = null) }
            try {
                val report = scriptEngine.execute(
                    scriptContent = state.scriptContent,
                    context = context,
                )
                _uiState.update { it.copy(testReport = report) }
            } finally {
                _uiState.update { it.copy(isTesting = false) }
            }
        }
    }

    fun save() {
        val state = _uiState.value
        val name = state.name.trim()
        val code = state.scriptContent.trim()
        if (name.isEmpty()) {
            _uiState.update { it.copy(validationError = ScriptValidationError.NAME_REQUIRED) }
            return
        }
        if (code.isEmpty()) {
            _uiState.update { it.copy(validationError = ScriptValidationError.CODE_REQUIRED) }
            return
        }

        val script = CustomScript(
            id = state.scriptId ?: UUID.randomUUID().toString(),
            name = name,
            description = state.description.trim(),
            scriptContent = state.scriptContent,
            defaultBaseUrl = state.defaultBaseUrl.trim().takeIf { it.isNotEmpty() },
            updatedAtEpochMs = System.currentTimeMillis(),
        )

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                scriptRepository.saveScript(script)
                _uiState.update { it.copy(savedSuccessfully = true) }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }
}
