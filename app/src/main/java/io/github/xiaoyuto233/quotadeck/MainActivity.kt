package io.github.xiaoyuto233.quotadeck

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.github.xiaoyuto233.quotadeck.domain.model.AppSettings
import io.github.xiaoyuto233.quotadeck.domain.model.ThemeMode
import io.github.xiaoyuto233.quotadeck.domain.repository.SettingsRepository
import io.github.xiaoyuto233.quotadeck.ui.navigation.QuotaDeckNavHost
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaDeckTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            QuotaDeckTheme(
                darkTheme = darkTheme,
                dynamicColor = settings.dynamicColor,
            ) {
                QuotaDeckNavHost()
            }
        }
    }
}
