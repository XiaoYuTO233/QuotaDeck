package io.github.xiaoyuto233.quotadeck.ui.components

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.ui.theme.QuotaStatusColors
import java.util.Locale
import kotlin.math.max

@StringRes
fun PlatformType.displayNameRes(): Int = when (this) {
    PlatformType.DEEPSEEK -> R.string.platform_deepseek
    PlatformType.OPENCODE_GO -> R.string.platform_opencode_go
    PlatformType.OPENCODE_ZEN -> R.string.platform_opencode_zen
    PlatformType.ANTIGRAVITY -> R.string.platform_antigravity
    PlatformType.CODEX -> R.string.platform_codex
    PlatformType.SILICONFLOW -> R.string.platform_siliconflow
    PlatformType.ALIYUN_BAILIAN -> R.string.platform_aliyun_bailian
    PlatformType.VOLCENGINE_ARK -> R.string.platform_volcengine_ark
    PlatformType.CUSTOM_SCRIPT -> R.string.platform_custom_script
}

fun formatBalanceValue(amount: Double?, unit: String): String {
    if (amount == null) return "--"
    val formatted = String.format(Locale.US, "%,.2f", amount)
    return when (unit.uppercase(Locale.US)) {
        "CNY", "RMB" -> "¥$formatted"
        "USD" -> "$$formatted"
        else -> "$formatted $unit"
    }
}

fun formatRelativeUpdatedTime(context: Context, updatedAtEpochMs: Long?, nowEpochMs: Long = System.currentTimeMillis()): String {
    if (updatedAtEpochMs == null || updatedAtEpochMs <= 0L) {
        return context.getString(R.string.dashboard_never_fetched)
    }
    val diffMinutes = max(0L, (nowEpochMs - updatedAtEpochMs) / 60_000L)
    return when {
        diffMinutes < 1L -> context.getString(R.string.dashboard_updated_just_now)
        diffMinutes < 60L -> context.getString(R.string.dashboard_updated_minutes_ago, diffMinutes)
        diffMinutes < 24 * 60L -> context.getString(R.string.dashboard_updated_hours_ago, diffMinutes / 60L)
        else -> context.getString(R.string.dashboard_updated_days_ago, diffMinutes / (24 * 60L))
    }
}

fun formatResetCountdown(context: Context, resetAtEpochMs: Long?, nowEpochMs: Long = System.currentTimeMillis()): String? {
    if (resetAtEpochMs == null || resetAtEpochMs <= 0L) return null
    val remainingMs = resetAtEpochMs - nowEpochMs
    if (remainingMs <= 60_000L) {
        return context.getString(R.string.dashboard_reset_soon)
    }
    val totalMinutes = remainingMs / 60_000L
    val days = totalMinutes / (24 * 60L)
    val hours = (totalMinutes % (24 * 60L)) / 60L
    val mins = totalMinutes % 60L
    return when {
        days > 0L -> context.getString(R.string.dashboard_reset_in_days_hours, days, hours)
        hours > 0L -> context.getString(R.string.dashboard_reset_in_hours_mins, hours, mins)
        else -> context.getString(R.string.dashboard_reset_in_mins, mins)
    }
}

@Composable
fun PlatformAccentDot(
    platformType: PlatformType,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(Color(platformType.accentHex)),
    )
}

@Composable
fun QuotaItemRow(
    item: QuotaItem,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    when (item.type) {
        QuotaType.BALANCE -> {
            Column(modifier = modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = item.planName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatBalanceValue(item.remaining, item.unit),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (!item.extra.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.extra,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        QuotaType.WINDOW -> {
            val fraction = item.usedFraction ?: 0f
            val usedPercent = item.usedPercent ?: 0.0
            val barColor = QuotaStatusColors.forUsedFraction(fraction)
            val countdown = formatResetCountdown(context, item.resetAtEpochMs)

            Column(modifier = modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.planName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (countdown != null) {
                            Text(
                                text = countdown,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.dashboard_used_percent, usedPercent),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = barColor,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                if (!item.extra.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = item.extra,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
