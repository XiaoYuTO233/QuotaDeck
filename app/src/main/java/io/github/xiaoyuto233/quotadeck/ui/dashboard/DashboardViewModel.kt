package io.github.xiaoyuto233.quotadeck.ui.dashboard

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.DashboardSortMode
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.repository.SettingsRepository
import io.github.xiaoyuto233.quotadeck.domain.usecase.RefreshAccountsUseCase
import io.github.xiaoyuto233.quotadeck.widget.QuotaWidgetUpdater
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardUiState(
    val accounts: List<AccountWithQuotas> = emptyList(),
    val availableFilters: List<PlatformType> = emptyList(),
    val selectedFilter: PlatformType? = null,
    val sortMode: DashboardSortMode = DashboardSortMode.MANUAL,
    val isRefreshingAll: Boolean = false,
    val refreshingAccountIds: Set<String> = emptySet(),
    val pendingDeleteAccount: AccountWithQuotas? = null,
)

sealed interface DashboardEvent {
    data object RefreshAllSuccess : DashboardEvent
    data class RefreshAllPartialFailure(val failedCount: Int) : DashboardEvent
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val accountRepository: AccountRepository,
    private val settingsRepository: SettingsRepository,
    private val refreshAccountsUseCase: RefreshAccountsUseCase,
) : ViewModel() {

    private val selectedFilter = MutableStateFlow<PlatformType?>(null)
    private val isRefreshingAll = MutableStateFlow(false)
    private val refreshingAccountIds = MutableStateFlow<Set<String>>(emptySet())
    private val pendingDelete = MutableStateFlow<AccountWithQuotas?>(null)

    private val _events = MutableSharedFlow<DashboardEvent>()
    val events: SharedFlow<DashboardEvent> = _events.asSharedFlow()

    val uiState: StateFlow<DashboardUiState> = combine(
        accountRepository.observeAccountsWithQuotas(),
        settingsRepository.settings,
        selectedFilter,
        isRefreshingAll,
        refreshingAccountIds,
        pendingDelete,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allAccounts = values[0] as List<AccountWithQuotas>
        val settings = values[1] as io.github.xiaoyuto233.quotadeck.domain.model.AppSettings
        val filter = values[2] as PlatformType?
        val refreshingAll = values[3] as Boolean
        @Suppress("UNCHECKED_CAST")
        val refreshingIds = values[4] as Set<String>
        val deleteTarget = values[5] as AccountWithQuotas?

        val presentPlatforms = allAccounts.map { it.account.platformType }.distinct()
        val effectiveFilter = if (filter != null && filter in presentPlatforms) filter else null
        val filtered = if (effectiveFilter == null) {
            allAccounts
        } else {
            allAccounts.filter { it.account.platformType == effectiveFilter }
        }
        val sorted = when (settings.sortMode) {
            DashboardSortMode.MANUAL -> filtered.sortedWith(
                compareBy<AccountWithQuotas> { it.account.sortOrder }
                    .thenBy { it.account.createdAtEpochMs },
            )
            DashboardSortMode.PLATFORM -> filtered.sortedWith(
                compareBy<AccountWithQuotas> { it.account.platformType.ordinal }
                    .thenBy { it.account.alias.lowercase() },
            )
            DashboardSortMode.RECENT_UPDATE -> filtered.sortedByDescending {
                it.account.lastUpdatedAtEpochMs ?: 0L
            }
        }

        DashboardUiState(
            accounts = sorted,
            availableFilters = presentPlatforms,
            selectedFilter = effectiveFilter,
            sortMode = settings.sortMode,
            isRefreshingAll = refreshingAll,
            refreshingAccountIds = refreshingIds,
            pendingDeleteAccount = deleteTarget,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(),
    )

    fun selectFilter(platform: PlatformType?) {
        selectedFilter.value = platform
    }

    fun setSortMode(sortMode: DashboardSortMode) {
        viewModelScope.launch {
            settingsRepository.setSortMode(sortMode)
        }
    }

    fun refreshAll() {
        if (isRefreshingAll.value) return
        viewModelScope.launch {
            isRefreshingAll.value = true
            try {
                val outcomes = refreshAccountsUseCase.refreshAll()
                QuotaWidgetUpdater.updateAll(appContext)
                val failedCount = outcomes.count { it.result is ProviderFetchResult.Failure }
                if (outcomes.isNotEmpty()) {
                    if (failedCount == 0) {
                        _events.emit(DashboardEvent.RefreshAllSuccess)
                    } else {
                        _events.emit(DashboardEvent.RefreshAllPartialFailure(failedCount))
                    }
                }
            } finally {
                isRefreshingAll.value = false
            }
        }
    }

    fun refreshSingle(accountId: String) {
        if (accountId in refreshingAccountIds.value) return
        viewModelScope.launch {
            refreshingAccountIds.update { it + accountId }
            try {
                refreshAccountsUseCase.refreshAccount(accountId)
                QuotaWidgetUpdater.updateAll(appContext)
            } finally {
                refreshingAccountIds.update { it - accountId }
            }
        }
    }

    fun moveAccount(accountId: String, direction: Int) {
        val current = uiState.value.accounts.map { it.account.id }.toMutableList()
        val index = current.indexOf(accountId)
        val targetIndex = index + direction
        if (index == -1 || targetIndex !in current.indices) return
        val item = current.removeAt(index)
        current.add(targetIndex, item)
        viewModelScope.launch {
            accountRepository.updateSortOrders(current)
        }
    }

    fun requestDelete(item: AccountWithQuotas) {
        pendingDelete.value = item
    }

    fun dismissDelete() {
        pendingDelete.value = null
    }

    fun confirmDelete() {
        val target = pendingDelete.value ?: return
        pendingDelete.value = null
        viewModelScope.launch {
            accountRepository.deleteAccount(target.account.id)
            QuotaWidgetUpdater.updateAll(appContext)
        }
    }
}
