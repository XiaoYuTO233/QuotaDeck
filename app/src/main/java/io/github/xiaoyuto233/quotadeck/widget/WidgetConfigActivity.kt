package io.github.xiaoyuto233.quotadeck.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import dagger.hilt.android.AndroidEntryPoint
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.data.local.prefs.WidgetPreferencesStore
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.ui.components.PlatformAccentDot
import io.github.xiaoyuto233.quotadeck.ui.components.displayNameRes
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaDeckTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Configuration activity launched when placing or reconfiguring a QuotaDeck home screen widget.
 * Allows selecting 1 to 4 accounts to pin to this specific AppWidget instance.
 */
@AndroidEntryPoint
class WidgetConfigActivity : ComponentActivity() {

    @Inject
    lateinit var accountRepository: AccountRepository

    @Inject
    lateinit var widgetPreferencesStore: WidgetPreferencesStore

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Default to CANCELED in case the user backs out before confirming
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            QuotaDeckTheme {
                WidgetConfigScreen(
                    appWidgetId = appWidgetId,
                    loadAccounts = { accountRepository.observeAccountsWithQuotas().first() },
                    loadInitialSelection = { widgetPreferencesStore.getPinnedAccountIds(appWidgetId) },
                    onSaveSelection = { selectedIds ->
                        widgetPreferencesStore.setPinnedAccountIds(appWidgetId, selectedIds)
                        val manager = GlanceAppWidgetManager(this@WidgetConfigActivity)
                        runCatching {
                            val glanceId = manager.getGlanceIdBy(appWidgetId)
                            QuotaGlanceWidget().update(this@WidgetConfigActivity, glanceId)
                        }.onFailure {
                            QuotaWidgetUpdater.updateAll(this@WidgetConfigActivity)
                        }
                        val resultIntent = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        setResult(RESULT_OK, resultIntent)
                        finish()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetConfigScreen(
    appWidgetId: Int,
    loadAccounts: suspend () -> List<AccountWithQuotas>,
    loadInitialSelection: suspend () -> List<String>,
    onSaveSelection: suspend (List<String>) -> Unit,
) {
    var accounts by remember { mutableStateOf<List<AccountWithQuotas>>(emptyList()) }
    var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(appWidgetId) {
        val loadedAccounts = loadAccounts()
        val existingSelection = loadInitialSelection().filter { id ->
            loadedAccounts.any { it.account.id == id }
        }
        accounts = loadedAccounts
        selectedIds = existingSelection.ifEmpty {
            loadedAccounts.take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS).map { it.account.id }
        }
        loaded = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.widget_config_title)) },
            )
        },
        bottomBar = {
            if (loaded && accounts.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.widget_config_selected_count, selectedIds.size),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            if (!saving && selectedIds.isNotEmpty()) {
                                saving = true
                                scope.launch {
                                    onSaveSelection(selectedIds)
                                }
                            }
                        },
                        enabled = selectedIds.isNotEmpty() && !saving,
                    ) {
                        Text(stringResource(R.string.widget_config_save))
                    }
                }
            }
        },
    ) { innerPadding ->
        if (!loaded) {
            Spacer(modifier = Modifier.fillMaxSize())
        } else if (accounts.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.widget_config_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "subtitle") {
                    Text(
                        text = stringResource(R.string.widget_config_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                items(items = accounts, key = { it.account.id }) { item ->
                    val checked = item.account.id in selectedIds
                    val canToggleOn = checked || selectedIds.size < WidgetPreferencesStore.MAX_PINNED_ACCOUNTS
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (checked) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canToggleOn) {
                                selectedIds = if (checked) {
                                    selectedIds - item.account.id
                                } else {
                                    selectedIds + item.account.id
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = canToggleOn,
                                onCheckedChange = { isChecked ->
                                    selectedIds = if (isChecked) {
                                        if (selectedIds.size < WidgetPreferencesStore.MAX_PINNED_ACCOUNTS) {
                                            selectedIds + item.account.id
                                        } else {
                                            selectedIds
                                        }
                                    } else {
                                        selectedIds - item.account.id
                                    }
                                },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            PlatformAccentDot(platformType = item.account.platformType)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.account.alias,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(item.account.platformType.displayNameRes()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
