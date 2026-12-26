package io.github.xiaoyuto233.quotadeck.domain.model

enum class QuotaType {
    BALANCE,
    WINDOW,
}

enum class FetchStatus {
    IDLE,
    SUCCESS,
    ERROR,
}

enum class DashboardSortMode {
    MANUAL,
    PLATFORM,
    RECENT_UPDATE,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ZH_CN("zh-CN"),
    EN("en"),
}

data class QuotaItem(
    val id: String,
    val planName: String,
    val type: QuotaType,
    val remaining: Double?,
    val used: Double?,
    val total: Double?,
    val unit: String,
    val extra: String? = null,
    val resetAtEpochMs: Long? = null,
    val updatedAtEpochMs: Long,
) {
    /**
     * Normalized usage ratio in 0f..1f for progress bar rendering on WINDOW items.
     */
    val usedFraction: Float?
        get() = when {
            type != QuotaType.WINDOW -> null
            used != null && total != null && total > 0.0 -> (used / total).toFloat().coerceIn(0f, 1f)
            used != null -> (used / 100.0).toFloat().coerceIn(0f, 1f)
            remaining != null && total != null && total > 0.0 ->
                ((total - remaining) / total).toFloat().coerceIn(0f, 1f)
            remaining != null -> ((100.0 - remaining) / 100.0).toFloat().coerceIn(0f, 1f)
            else -> null
        }

    /**
     * Used percentage in 0..100 for WINDOW items.
     */
    val usedPercent: Double?
        get() = usedFraction?.let { it * 100.0 }
}

data class Account(
    val id: String,
    val platformType: PlatformType,
    val alias: String,
    val customBaseUrl: String? = null,
    val customScriptId: String? = null,
    val sortOrder: Int = 0,
    val isEnabled: Boolean = true,
    val lastFetchStatus: FetchStatus = FetchStatus.IDLE,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
    val lastUpdatedAtEpochMs: Long? = null,
    val createdAtEpochMs: Long,
) {
    fun effectiveBaseUrl(): String {
        val trimmed = customBaseUrl?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed.trimEnd('/')
        return platformType.defaultBaseUrl?.trimEnd('/').orEmpty()
    }
}

data class AccountWithQuotas(
    val account: Account,
    val quotas: List<QuotaItem>,
)

data class CustomScript(
    val id: String,
    val name: String,
    val description: String,
    val scriptContent: String,
    val defaultBaseUrl: String? = null,
    val updatedAtEpochMs: Long,
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val sortMode: DashboardSortMode = DashboardSortMode.MANUAL,
)
