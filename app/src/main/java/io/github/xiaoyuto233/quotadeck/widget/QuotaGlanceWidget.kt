package io.github.xiaoyuto233.quotadeck.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.xiaoyuto233.quotadeck.MainActivity
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.data.local.prefs.WidgetPreferencesStore
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.ui.components.displayNameRes
import io.github.xiaoyuto233.quotadeck.ui.components.formatBalanceValue
import io.github.xiaoyuto233.quotadeck.ui.components.formatRelativeUpdatedTime
import io.github.xiaoyuto233.quotadeck.ui.components.formatResetCountdown
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaStatusColors
import kotlinx.coroutines.flow.first
import java.util.Locale

class QuotaGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(SMALL_SQUARE, WIDE_CARD, LARGE_CARD),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = QuotaWidgetUpdater.entryPoint(context)
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(0)
        val pinnedIds = if (appWidgetId != 0) {
            entryPoint.widgetPreferencesStore().getPinnedAccountIds(appWidgetId)
        } else {
            emptyList()
        }
        val allAccounts = entryPoint.accountRepository().observeAccountsWithQuotas().first()
        val accountsById = allAccounts.associateBy { it.account.id }
        val resolvedAccounts = if (pinnedIds.isNotEmpty()) {
            pinnedIds.mapNotNull { accountsById[it] }
                .ifEmpty { allAccounts.take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS) }
        } else {
            allAccounts.take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS)
        }

        provideContent {
            GlanceTheme {
                WidgetRoot(
                    appWidgetId = appWidgetId,
                    accounts = resolvedAccounts,
                )
            }
        }
    }

    companion object {
        private val SMALL_SQUARE = DpSize(130.dp, 110.dp)
        private val WIDE_CARD = DpSize(250.dp, 110.dp)
        private val LARGE_CARD = DpSize(250.dp, 200.dp)
    }
}

@Composable
private fun WidgetRoot(
    appWidgetId: Int,
    accounts: List<AccountWithQuotas>,
) {
    val context = LocalContext.current
    val size = LocalSize.current
    val isWide = size.width >= 220.dp
    val isTall = size.height >= 180.dp

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(GlanceTheme.colors.widgetBackground)
            .padding(12.dp),
    ) {
        // Header row: title (opens app) + manual refresh button
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = context.getString(R.string.app_name),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionStartActivity<MainActivity>()),
            )
            Box(
                modifier = GlanceModifier
                    .size(28.dp)
                    .cornerRadius(14.dp)
                    .background(GlanceTheme.colors.secondaryContainer)
                    .clickable(
                        actionRunCallback<RefreshWidgetAction>(
                            actionParametersOf(RefreshWidgetAction.PARAM_APP_WIDGET_ID to appWidgetId),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_refresh),
                    contentDescription = context.getString(R.string.widget_refresh),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer),
                    modifier = GlanceModifier.size(16.dp),
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(8.dp))

        when {
            accounts.isEmpty() -> {
                EmptyWidgetContent(context = context)
            }
            accounts.size == 1 -> {
                SingleAccountWidgetContent(
                    context = context,
                    item = accounts.first(),
                )
            }
            !isWide -> {
                // 2x2 widget with 2..4 accounts selected: compact vertical list showing ALL pinned accounts
                CompactVerticalAccountList(
                    context = context,
                    items = accounts.take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS),
                )
            }
            else -> {
                // 4x2 / 4x4 widget: 2-column x 2-row equal-weight grid
                MultiAccountWidgetGrid(
                    context = context,
                    items = accounts.take(WidgetPreferencesStore.MAX_PINNED_ACCOUNTS),
                    showDetails = isTall,
                )
            }
        }
    }
}

@Composable
private fun EmptyWidgetContent(context: Context) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = context.getString(R.string.widget_empty_subtitle),
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
            ),
            maxLines = 2,
        )
    }
}

@Composable
private fun SingleAccountWidgetContent(
    context: Context,
    item: AccountWithQuotas,
) {
    val primaryQuota = selectHeadlineQuota(item.quotas)
    val accentColor = Color(item.account.platformType.accentHex)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(14.dp)
            .background(GlanceTheme.colors.surface)
            .padding(10.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(8.dp)
                    .cornerRadius(4.dp)
                    .background(ColorProvider(accentColor)),
            ) {}
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = item.account.alias,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        Text(
            text = context.getString(item.account.platformType.displayNameRes()),
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 10.sp,
            ),
            maxLines = 1,
        )

        Spacer(modifier = GlanceModifier.height(6.dp))

        when {
            primaryQuota != null -> {
                QuotaHeadlineBlock(context = context, quota = primaryQuota, compact = false)
            }
            item.account.lastFetchStatus == FetchStatus.ERROR -> {
                Text(
                    text = item.account.lastErrorMessage?.take(42) ?: context.getString(R.string.widget_error_badge),
                    style = TextStyle(
                        color = GlanceTheme.colors.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 2,
                )
            }
            else -> {
                Text(
                    text = context.getString(R.string.widget_never_fetched),
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(4.dp))

        Text(
            text = formatRelativeUpdatedTime(context, item.account.lastUpdatedAtEpochMs),
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 10.sp,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactVerticalAccountList(
    context: Context,
    items: List<AccountWithQuotas>,
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(14.dp)
            .background(GlanceTheme.colors.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                Spacer(modifier = GlanceModifier.height(4.dp))
            }
            val primaryQuota = selectHeadlineQuota(item.quotas)
            val accentColor = Color(item.account.platformType.accentHex)
            val valueText = when {
                primaryQuota != null && primaryQuota.type == QuotaType.BALANCE ->
                    formatBalanceValue(primaryQuota.remaining, primaryQuota.unit)
                primaryQuota != null && primaryQuota.type == QuotaType.WINDOW ->
                    String.format(Locale.US, "%.0f%%", primaryQuota.usedPercent ?: 0.0)
                item.account.lastFetchStatus == FetchStatus.ERROR ->
                    context.getString(R.string.widget_error_badge)
                else -> "--"
            }
            val valueColor = when {
                primaryQuota != null && primaryQuota.type == QuotaType.WINDOW ->
                    ColorProvider(QuotaStatusColors.forUsedFraction(primaryQuota.usedFraction ?: 0f))
                item.account.lastFetchStatus == FetchStatus.ERROR ->
                    GlanceTheme.colors.error
                else -> GlanceTheme.colors.onSurface
            }

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(6.dp)
                        .cornerRadius(3.dp)
                        .background(ColorProvider(accentColor)),
                ) {}
                Spacer(modifier = GlanceModifier.width(5.dp))
                Text(
                    text = item.account.alias,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
                Spacer(modifier = GlanceModifier.width(4.dp))
                Text(
                    text = valueText,
                    style = TextStyle(
                        color = valueColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MultiAccountWidgetGrid(
    context: Context,
    items: List<AccountWithQuotas>,
    showDetails: Boolean,
) {
    val rows = items.chunked(2)
    Column(
        modifier = GlanceModifier.fillMaxSize(),
    ) {
        rows.forEachIndexed { rowIndex, rowItems ->
            if (rowIndex > 0) {
                Spacer(modifier = GlanceModifier.height(6.dp))
            }
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight(),
            ) {
                rowItems.forEachIndexed { colIndex, accountItem ->
                    if (colIndex > 0) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                    }
                    // IMPORTANT: Use defaultWeight() + fillMaxHeight() (NEVER fillMaxSize(),
                    // which would overwrite width=0dp and push the second column off-screen!)
                    CompactAccountTile(
                        context = context,
                        item = accountItem,
                        showDetails = showDetails,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .fillMaxHeight(),
                    )
                }
                if (rowItems.size == 1 && rows.size > 1) {
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Box(
                        modifier = GlanceModifier
                            .defaultWeight()
                            .fillMaxHeight(),
                    ) {}
                }
            }
        }
    }
}

@Composable
private fun CompactAccountTile(
    context: Context,
    item: AccountWithQuotas,
    showDetails: Boolean,
    modifier: GlanceModifier = GlanceModifier,
) {
    val primaryQuota = selectHeadlineQuota(item.quotas)
    val accentColor = Color(item.account.platformType.accentHex)

    Column(
        modifier = modifier
            .cornerRadius(12.dp)
            .background(GlanceTheme.colors.surface)
            .padding(horizontal = 9.dp, vertical = 7.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(7.dp)
                    .cornerRadius(4.dp)
                    .background(ColorProvider(accentColor)),
            ) {}
            Spacer(modifier = GlanceModifier.width(5.dp))
            Text(
                text = item.account.alias,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        if (showDetails) {
            Text(
                text = context.getString(item.account.platformType.displayNameRes()),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 9.sp,
                ),
                maxLines = 1,
            )
        }

        Spacer(modifier = GlanceModifier.height(4.dp))

        when {
            primaryQuota != null -> {
                QuotaHeadlineBlock(context = context, quota = primaryQuota, compact = true)
            }
            item.account.lastFetchStatus == FetchStatus.ERROR -> {
                Text(
                    text = context.getString(R.string.widget_error_badge),
                    style = TextStyle(
                        color = GlanceTheme.colors.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
            else -> {
                Text(
                    text = "--",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }
        }

        if (showDetails) {
            Spacer(modifier = GlanceModifier.height(3.dp))
            Text(
                text = formatRelativeUpdatedTime(context, item.account.lastUpdatedAtEpochMs),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 9.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun QuotaHeadlineBlock(
    context: Context,
    quota: QuotaItem,
    compact: Boolean,
) {
    when (quota.type) {
        QuotaType.BALANCE -> {
            Text(
                text = formatBalanceValue(quota.remaining, quota.unit),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = if (compact) 14.sp else 18.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            if (!compact) {
                Text(
                    text = quota.planName,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 10.sp,
                    ),
                    maxLines = 1,
                )
            }
        }

        QuotaType.WINDOW -> {
            val fraction = quota.usedFraction ?: 0f
            val usedPercent = quota.usedPercent ?: 0.0
            val statusColor = QuotaStatusColors.forUsedFraction(fraction)
            val countdown = formatResetCountdown(context, quota.resetAtEpochMs)

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = String.format(Locale.US, "%.0f%%", usedPercent),
                    style = TextStyle(
                        color = ColorProvider(statusColor),
                        fontSize = if (compact) 13.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                if (countdown != null) {
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    Text(
                        text = countdown,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 9.sp,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                }
            }
            Spacer(modifier = GlanceModifier.height(3.dp))
            LinearProgressIndicator(
                progress = fraction,
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(if (compact) 4.dp else 6.dp),
                color = ColorProvider(statusColor),
                backgroundColor = GlanceTheme.colors.surfaceVariant,
            )
        }
    }
}

/**
 * Selects the most informative headline quota item for compact widget display:
 * prefers the tightest (highest utilization) WINDOW item if any exist; otherwise the first BALANCE item.
 */
internal fun selectHeadlineQuota(quotas: List<QuotaItem>): QuotaItem? {
    if (quotas.isEmpty()) return null
    val windows = quotas.filter { it.type == QuotaType.WINDOW }
    if (windows.isNotEmpty()) {
        return windows.maxByOrNull { it.usedFraction ?: 0f }
    }
    return quotas.first()
}
