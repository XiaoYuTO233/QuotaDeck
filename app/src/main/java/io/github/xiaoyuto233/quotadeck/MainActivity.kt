package io.github.xiaoyuto233.quotadeck

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.github.xiaoyuto233.quotadeck.domain.model.AppLanguage
import io.github.xiaoyuto233.quotadeck.domain.model.AppSettings
import io.github.xiaoyuto233.quotadeck.domain.model.ThemeMode
import io.github.xiaoyuto233.quotadeck.domain.repository.SettingsRepository
import io.github.xiaoyuto233.quotadeck.ui.navigation.QuotaDeckNavHost
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaDeckTheme
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val configVersion = mutableIntStateOf(0)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configVersion.intValue += 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            val currentConfig = LocalConfiguration.current
            val version = configVersion.intValue

            val (localizedConfig, localizedContext) = remember(settings.language, currentConfig, version) {
                buildLocalizedContext(
                    activity = this@MainActivity,
                    baseConfig = currentConfig,
                    language = settings.language,
                )
            }

            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
                LocalContext provides localizedContext,
            ) {
                QuotaDeckTheme(
                    darkTheme = darkTheme,
                    dynamicColor = settings.dynamicColor,
                ) {
                    QuotaDeckNavHost()
                }
            }
        }
    }

    private fun buildLocalizedContext(
        activity: Context,
        baseConfig: Configuration,
        language: AppLanguage,
    ): Pair<Configuration, Context> {
        val targetConfig = Configuration(baseConfig).apply {
            if (language == AppLanguage.SYSTEM) {
                val systemLocales = Resources.getSystem().configuration.locales
                setLocales(systemLocales)
                if (!systemLocales.isEmpty) {
                    setLayoutDirection(systemLocales[0])
                }
            } else {
                val locale = Locale.forLanguageTag(language.tag)
                setLocales(LocaleList(locale))
                setLayoutDirection(locale)
            }
        }
        val configContext = activity.createConfigurationContext(targetConfig)
        val wrapped = object : ContextWrapper(activity) {
            override fun getResources(): Resources = configContext.resources
        }
        return targetConfig to wrapped
    }
}
