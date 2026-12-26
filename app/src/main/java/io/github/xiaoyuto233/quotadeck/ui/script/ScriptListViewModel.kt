package io.github.xiaoyuto233.quotadeck.ui.script

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.xiaoyuto233.quotadeck.data.repository.ScriptTransferSerializer
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import io.github.xiaoyuto233.quotadeck.engine.js.StarterScriptTemplate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class ScriptListUiState(
    val scripts: List<CustomScript> = emptyList(),
    val pendingDelete: CustomScript? = null,
)

sealed interface ScriptListEvent {
    data class Imported(val count: Int) : ScriptListEvent
    data class ImportFailed(val reason: String) : ScriptListEvent
    data class Exported(val count: Int) : ScriptListEvent
    data class ExportFailed(val reason: String) : ScriptListEvent
    data object ExportEmpty : ScriptListEvent
    data class OpenScriptEditor(val scriptId: String) : ScriptListEvent
}

@HiltViewModel
class ScriptListViewModel @Inject constructor(
    private val scriptRepository: ScriptRepository,
) : ViewModel() {

    private val pendingDelete = MutableStateFlow<CustomScript?>(null)

    private val _events = MutableSharedFlow<ScriptListEvent>()
    val events: SharedFlow<ScriptListEvent> = _events.asSharedFlow()

    val uiState: StateFlow<ScriptListUiState> = combine(
        scriptRepository.observeScripts(),
        pendingDelete,
    ) { scripts, deleteTarget ->
        ScriptListUiState(
            scripts = scripts,
            pendingDelete = deleteTarget,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ScriptListUiState(),
    )

    fun createFromTemplate(template: StarterScriptTemplate) {
        viewModelScope.launch {
            val script = CustomScript(
                id = UUID.randomUUID().toString(),
                name = template.name,
                description = template.description,
                scriptContent = template.scriptContent,
                defaultBaseUrl = template.defaultBaseUrl,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            scriptRepository.saveScript(script)
            _events.emit(ScriptListEvent.OpenScriptEditor(script.id))
        }
    }

    fun requestDelete(script: CustomScript) {
        pendingDelete.value = script
    }

    fun dismissDelete() {
        pendingDelete.value = null
    }

    fun confirmDelete() {
        val target = pendingDelete.value ?: return
        pendingDelete.value = null
        viewModelScope.launch {
            scriptRepository.deleteScript(target.id)
        }
    }

    fun buildExportPayload(): Pair<String, Int>? {
        val current = uiState.value.scripts
        if (current.isEmpty()) {
            viewModelScope.launch { _events.emit(ScriptListEvent.ExportEmpty) }
            return null
        }
        return ScriptTransferSerializer.exportScripts(current) to current.size
    }

    fun notifyExportSuccess(count: Int) {
        viewModelScope.launch { _events.emit(ScriptListEvent.Exported(count)) }
    }

    fun notifyExportFailure(reason: String) {
        viewModelScope.launch { _events.emit(ScriptListEvent.ExportFailed(reason)) }
    }

    fun importFromJson(rawJson: String) {
        viewModelScope.launch {
            val parsed = ScriptTransferSerializer.importScripts(rawJson)
            parsed.onSuccess { imported ->
                imported.forEach { scriptRepository.saveScript(it) }
                _events.emit(ScriptListEvent.Imported(imported.size))
            }.onFailure { ex ->
                _events.emit(ScriptListEvent.ImportFailed(ex.message ?: "Invalid JSON"))
            }
        }
    }
}
