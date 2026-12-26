package io.github.xiaoyuto233.quotadeck.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.DashboardSortMode
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.SiliconFlowProvider
import io.github.xiaoyuto233.quotadeck.ui.components.PlatformAccentDot
import io.github.xiaoyuto233.quotadeck.ui.components.QuotaItemRow
import io.github.xiaoyuto233.quotadeck.ui.components.displayNameRes
import io.github.xiaoyuto233.quotadeck.ui.components.formatRelativeUpdatedTime
import io.github.xiaoyuto233.quotadeck.ui.webview.WebViewSessionActivity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onAddAccount: () -> Unit,
    onEditAccount: (String) -> Unit,
    onOpenScripts: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var sortMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val msg = when (event) {
                DashboardEvent.RefreshAllSuccess ->
                    context.getString(R.string.dashboard_refresh_done)
                is DashboardEvent.RefreshAllPartialFailure ->
                    context.getString(R.string.dashboard_refresh_partial_error, event.failedCount)
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    if (uiState.accounts.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.refreshAll() },
                            enabled = !uiState.isRefreshingAll,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.action_refresh_all),
                            )
                        }
                        Box {
                            IconButton(onClick = { sortMenuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = stringResource(R.string.dashboard_sort_manual),
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                SortMenuItem(
                                    label = stringResource(R.string.dashboard_sort_manual),
                                    selected = uiState.sortMode == DashboardSortMode.MANUAL,
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setSortMode(DashboardSortMode.MANUAL)
                                    },
                                )
                                SortMenuItem(
                                    label = stringResource(R.string.dashboard_sort_platform),
                                    selected = uiState.sortMode == DashboardSortMode.PLATFORM,
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setSortMode(DashboardSortMode.PLATFORM)
                                    },
                                )
                                SortMenuItem(
                                    label = stringResource(R.string.dashboard_sort_recent),
                                    selected = uiState.sortMode == DashboardSortMode.RECENT_UPDATE,
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setSortMode(DashboardSortMode.RECENT_UPDATE)
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onOpenScripts) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = stringResource(R.string.action_scripts),
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddAccount) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.action_add_account),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshingAll,
            onRefresh = { viewModel.refreshAll() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.accounts.isEmpty() && uiState.selectedFilter == null) {
                EmptyDashboardState(onAddAccount = onAddAccount)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 88.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (uiState.availableFilters.size > 1) {
                        item(key = "filter_bar") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                item(key = "filter_all") {
                                    FilterChip(
                                        selected = uiState.selectedFilter == null,
                                        onClick = { viewModel.selectFilter(null) },
                                        label = { Text(stringResource(R.string.dashboard_filter_all)) },
                                    )
                                }
                                items(
                                    items = uiState.availableFilters,
                                    key = { it.name },
                                ) { platform ->
                                    FilterChip(
                                        selected = uiState.selectedFilter == platform,
                                        onClick = { viewModel.selectFilter(platform) },
                                        leadingIcon = { PlatformAccentDot(platformType = platform) },
                                        label = { Text(stringResource(platform.displayNameRes())) },
                                    )
                                }
                            }
                        }
                    }

                    val canManualReorder = uiState.sortMode == DashboardSortMode.MANUAL &&
                        uiState.selectedFilter == null &&
                        uiState.accounts.size > 1

                    itemsIndexed(
                        items = uiState.accounts,
                        key = { _, item -> item.account.id },
                    ) { index, item ->
                        QuotaAccountCard(
                            item = item,
                            isRefreshing = item.account.id in uiState.refreshingAccountIds ||
                                uiState.isRefreshingAll,
                            canMoveUp = canManualReorder && index > 0,
                            canMoveDown = canManualReorder && index < uiState.accounts.lastIndex,
                            onRefresh = { viewModel.refreshSingle(item.account.id) },
                            onEdit = { onEditAccount(item.account.id) },
                            onDelete = { viewModel.requestDelete(item) },
                            onMoveUp = { viewModel.moveAccount(item.account.id, -1) },
                            onMoveDown = { viewModel.moveAccount(item.account.id, 1) },
                        )
                    }
                }
            }
        }
    }

    val deleteTarget = uiState.pendingDeleteAccount
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissDelete() },
            title = { Text(stringResource(R.string.dashboard_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dashboard_delete_confirm_body,
                        deleteTarget.account.alias,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmDelete() }) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissDelete() }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SortMenuItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun QuotaAccountCard(
    item: AccountWithQuotas,
    isRefreshing: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlatformAccentDot(platformType = item.account.platformType)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.account.alias,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(item.account.platformType.displayNameRes()),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.action_refresh_card),
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = null,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_edit)) },
                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        if (canMoveUp) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_move_up)) },
                                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onMoveUp()
                                },
                            )
                        }
                        if (canMoveDown) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_move_down)) },
                                leadingIcon = { Icon(Icons.Rounded.ArrowDownward, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onMoveDown()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }

            if (item.account.lastFetchStatus == FetchStatus.ERROR &&
                !item.account.lastErrorMessage.isNullOrBlank()
            ) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = item.account.lastErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))

            if (item.quotas.isEmpty()) {
                Text(
                    text = stringResource(R.string.dashboard_never_fetched),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item.quotas.forEach { quota ->
                        QuotaItemRow(item = quota)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatRelativeUpdatedTime(context, item.account.lastUpdatedAtEpochMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val consoleTarget = when (item.account.platformType) {
                    PlatformType.SILICONFLOW ->
                        SiliconFlowProvider.CONSOLE_LOGIN_URL to
                            SiliconFlowProvider.CAPTURE_ORIGINS
                    PlatformType.ALIYUN_BAILIAN ->
                        io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AliyunBailianProvider.CONSOLE_BILLING_URL to
                            io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AliyunBailianProvider.CAPTURE_ORIGINS
                    PlatformType.VOLCENGINE_ARK ->
                        io.github.xiaoyuto233.quotadeck.engine.nativeprovider.VolcengineArkProvider.CONSOLE_FINANCE_URL to
                            io.github.xiaoyuto233.quotadeck.engine.nativeprovider.VolcengineArkProvider.CAPTURE_ORIGINS
                    else -> null
                }
                if (consoleTarget != null) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                WebViewSessionActivity.createConsoleFallbackIntent(
                                    context = context,
                                    accountId = item.account.id,
                                    url = consoleTarget.first,
                                    title = item.account.alias,
                                    origins = consoleTarget.second,
                                ),
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_open_console),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDashboardState(
    onAddAccount: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.dashboard_empty_title),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.dashboard_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onAddAccount) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.action_add_account))
        }
    }
}
