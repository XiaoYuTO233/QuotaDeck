package io.github.xiaoyuto233.quotadeck.di

import android.content.Context
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.xiaoyuto233.quotadeck.data.local.db.AccountDao
import io.github.xiaoyuto233.quotadeck.data.local.db.CustomScriptDao
import io.github.xiaoyuto233.quotadeck.data.local.db.QuotaDeckDatabase
import io.github.xiaoyuto233.quotadeck.data.local.db.QuotaItemDao
import io.github.xiaoyuto233.quotadeck.data.local.prefs.AppPreferencesDataStore
import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialVault
import io.github.xiaoyuto233.quotadeck.data.network.OkHttpClientFactory
import io.github.xiaoyuto233.quotadeck.data.repository.AccountRepositoryImpl
import io.github.xiaoyuto233.quotadeck.data.repository.ScriptRepositoryImpl
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderRegistry
import io.github.xiaoyuto233.quotadeck.domain.provider.QuotaProvider
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import io.github.xiaoyuto233.quotadeck.domain.repository.SettingsRepository
import io.github.xiaoyuto233.quotadeck.engine.js.CustomScriptProvider
import io.github.xiaoyuto233.quotadeck.engine.js.JsScriptEvaluator
import io.github.xiaoyuto233.quotadeck.engine.js.QuickJsEvaluatorImpl
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AliyunBailianProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AntigravityProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.CodexProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.DeepSeekProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.OpenCodeGoProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.OpenCodeZenProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.SiliconFlowProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.VolcengineArkProvider
import io.github.xiaoyuto233.quotadeck.engine.webview.AndroidWebViewSessionManager
import io.github.xiaoyuto233.quotadeck.engine.webview.HiddenWebViewExecutor
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CoreModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClientFactory.create()

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): QuotaDeckDatabase =
        Room.databaseBuilder(
            context,
            QuotaDeckDatabase::class.java,
            "quotadeck.db",
        ).build()

    @Provides
    fun provideAccountDao(db: QuotaDeckDatabase): AccountDao = db.accountDao()

    @Provides
    fun provideQuotaItemDao(db: QuotaDeckDatabase): QuotaItemDao = db.quotaItemDao()

    @Provides
    fun provideCustomScriptDao(db: QuotaDeckDatabase): CustomScriptDao = db.customScriptDao()

    @Provides
    @Singleton
    fun provideCredentialVault(
        @ApplicationContext context: Context,
        json: Json,
    ): CredentialVault = CredentialVault.createAndroidVault(context, json)

    @Provides
    @Singleton
    fun provideSettingsRepository(@ApplicationContext context: Context): SettingsRepository =
        AppPreferencesDataStore(context)

    @Provides
    @Singleton
    fun provideProviderRegistry(
        providers: Set<@JvmSuppressWildcards QuotaProvider>,
    ): ProviderRegistry = object : ProviderRegistry {
        private val byPlatform: Map<PlatformType, QuotaProvider> =
            providers.associateBy { it.supportedPlatform }

        override fun get(platformType: PlatformType): QuotaProvider? = byPlatform[platformType]
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {

    @Binds
    @Singleton
    abstract fun bindAccountRepository(impl: AccountRepositoryImpl): AccountRepository

    @Binds
    @Singleton
    abstract fun bindScriptRepository(impl: ScriptRepositoryImpl): ScriptRepository

    @Binds
    @Singleton
    abstract fun bindJsScriptEvaluator(impl: QuickJsEvaluatorImpl): JsScriptEvaluator

    @Binds
    @Singleton
    abstract fun bindHiddenWebViewExecutor(impl: AndroidWebViewSessionManager): HiddenWebViewExecutor

    @Binds
    @IntoSet
    abstract fun bindDeepSeekProvider(impl: DeepSeekProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindOpenCodeGoProvider(impl: OpenCodeGoProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindOpenCodeZenProvider(impl: OpenCodeZenProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindAntigravityProvider(impl: AntigravityProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindCodexProvider(impl: CodexProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindSiliconFlowProvider(impl: SiliconFlowProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindAliyunBailianProvider(impl: AliyunBailianProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindVolcengineArkProvider(impl: VolcengineArkProvider): QuotaProvider

    @Binds
    @IntoSet
    abstract fun bindCustomScriptProvider(impl: CustomScriptProvider): QuotaProvider
}
