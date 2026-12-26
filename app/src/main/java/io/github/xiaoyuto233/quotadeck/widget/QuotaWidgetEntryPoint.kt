package io.github.xiaoyuto233.quotadeck.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.xiaoyuto233.quotadeck.data.local.prefs.WidgetPreferencesStore
import io.github.xiaoyuto233.quotadeck.domain.repository.AccountRepository
import io.github.xiaoyuto233.quotadeck.domain.usecase.RefreshAccountsUseCase

@EntryPoint
@InstallIn(SingletonComponent::class)
interface QuotaWidgetEntryPoint {
    fun accountRepository(): AccountRepository
    fun refreshAccountsUseCase(): RefreshAccountsUseCase
    fun widgetPreferencesStore(): WidgetPreferencesStore
}

object QuotaWidgetUpdater {
    fun entryPoint(context: Context): QuotaWidgetEntryPoint =
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            QuotaWidgetEntryPoint::class.java,
        )

    suspend fun updateAll(context: Context) {
        runCatching {
            QuotaGlanceWidget().updateAll(context.applicationContext)
        }
    }
}
