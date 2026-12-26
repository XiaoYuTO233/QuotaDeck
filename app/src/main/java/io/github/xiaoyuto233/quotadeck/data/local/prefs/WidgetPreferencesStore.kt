package io.github.xiaoyuto233.quotadeck.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

private val Context.widgetPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quotadeck_widget_prefs",
)

/**
 * Stores per-widget pinned account IDs (1–4 accounts per AppWidget instance).
 * Contains only local UUIDs — zero credentials.
 */
@Singleton
class WidgetPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun getPinnedAccountIds(appWidgetId: Int): List<String> {
        val prefs = context.widgetPrefsDataStore.data.first()
        val raw = prefs[keyFor(appWidgetId)].orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_PINNED_ACCOUNTS)
    }

    suspend fun setPinnedAccountIds(appWidgetId: Int, accountIds: List<String>) {
        val sanitized = accountIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_PINNED_ACCOUNTS)
        context.widgetPrefsDataStore.edit { prefs ->
            prefs[keyFor(appWidgetId)] = sanitized.joinToString(",")
        }
    }

    suspend fun clearWidget(appWidgetId: Int) {
        context.widgetPrefsDataStore.edit { prefs ->
            prefs.remove(keyFor(appWidgetId))
        }
    }

    private fun keyFor(appWidgetId: Int) = stringPreferencesKey("pinned_accounts_$appWidgetId")

    companion object {
        const val MAX_PINNED_ACCOUNTS = 4
    }
}
