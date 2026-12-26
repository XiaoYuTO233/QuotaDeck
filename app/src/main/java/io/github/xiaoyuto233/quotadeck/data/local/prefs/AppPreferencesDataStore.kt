package io.github.xiaoyuto233.quotadeck.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.xiaoyuto233.quotadeck.domain.model.AppLanguage
import io.github.xiaoyuto233.quotadeck.domain.model.AppSettings
import io.github.xiaoyuto233.quotadeck.domain.model.DashboardSortMode
import io.github.xiaoyuto233.quotadeck.domain.model.ThemeMode
import io.github.xiaoyuto233.quotadeck.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quotadeck_settings",
)

class AppPreferencesDataStore(
    private val context: Context,
) : SettingsRepository {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val LANGUAGE = stringPreferencesKey("language")
        val SORT_MODE = stringPreferencesKey("sort_mode")
    }

    override val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[Keys.THEME_MODE]?.let {
                runCatching { ThemeMode.valueOf(it) }.getOrNull()
            } ?: ThemeMode.SYSTEM,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            language = prefs[Keys.LANGUAGE]?.let {
                runCatching { AppLanguage.valueOf(it) }.getOrNull()
            } ?: AppLanguage.SYSTEM,
            sortMode = prefs[Keys.SORT_MODE]?.let {
                runCatching { DashboardSortMode.valueOf(it) }.getOrNull()
            } ?: DashboardSortMode.MANUAL,
        )
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    override suspend fun setLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    override suspend fun setSortMode(sortMode: DashboardSortMode) {
        context.settingsDataStore.edit { it[Keys.SORT_MODE] = sortMode.name }
    }
}
