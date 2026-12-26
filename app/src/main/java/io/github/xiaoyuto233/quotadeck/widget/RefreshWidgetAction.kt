package io.github.xiaoyuto233.quotadeck.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import io.github.xiaoyuto233.quotadeck.data.local.prefs.WidgetPreferencesStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope

/**
 * Manual tap-to-refresh ActionCallback for the home screen widget.
 * Must retain a public zero-argument constructor for Glance reflection instantiation.
 * Strictly triggered by explicit user taps — zero background polling.
 */
class RefreshWidgetAction : ActionCallback {

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val entryPoint = QuotaWidgetUpdater.entryPoint(context)
        val appWidgetId = parameters[PARAM_APP_WIDGET_ID]
            ?: runCatching { GlanceAppWidgetManager(context).getAppWidgetId(glanceId) }.getOrNull()

        val pinnedIds = if (appWidgetId != null && appWidgetId != 0) {
            entryPoint.widgetPreferencesStore().getPinnedAccountIds(appWidgetId)
        } else {
            emptyList()
        }

        val targetIds = if (pinnedIds.isNotEmpty()) {
            pinnedIds
        } else {
            entryPoint.accountRepository()
                .observeAccountsWithQuotas()
                .first()
                .filter { it.account.isEnabled }
                .take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS)
                .map { it.account.id }
        }

        if (targetIds.isNotEmpty()) {
            val refreshUseCase = entryPoint.refreshAccountsUseCase()
            supervisorScope {
                targetIds.map { accountId ->
                    async { refreshUseCase.refreshAccount(accountId) }
                }.awaitAll()
            }
        }

        QuotaGlanceWidget().update(context, glanceId)
    }

    companion object {
        val PARAM_APP_WIDGET_ID = ActionParameters.Key<Int>("quotadeck_app_widget_id")
    }
}
