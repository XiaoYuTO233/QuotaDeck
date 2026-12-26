package io.github.xiaoyuto233.quotadeck.data.local.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.AccountWithQuotas
import io.github.xiaoyuto233.quotadeck.domain.model.FetchStatus
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val platformType: String,
    val alias: String,
    val customBaseUrl: String?,
    val customScriptId: String?,
    val sortOrder: Int,
    val isEnabled: Boolean,
    val lastFetchStatus: String,
    val lastErrorCode: String?,
    val lastErrorMessage: String?,
    val lastUpdatedAtEpochMs: Long?,
    val createdAtEpochMs: Long,
) {
    fun toDomain(): Account = Account(
        id = id,
        platformType = runCatching { PlatformType.valueOf(platformType) }.getOrDefault(PlatformType.CUSTOM_SCRIPT),
        alias = alias,
        customBaseUrl = customBaseUrl,
        customScriptId = customScriptId,
        sortOrder = sortOrder,
        isEnabled = isEnabled,
        lastFetchStatus = runCatching { FetchStatus.valueOf(lastFetchStatus) }.getOrDefault(FetchStatus.IDLE),
        lastErrorCode = lastErrorCode,
        lastErrorMessage = lastErrorMessage,
        lastUpdatedAtEpochMs = lastUpdatedAtEpochMs,
        createdAtEpochMs = createdAtEpochMs,
    )

    companion object {
        fun fromDomain(account: Account): AccountEntity = AccountEntity(
            id = account.id,
            platformType = account.platformType.name,
            alias = account.alias,
            customBaseUrl = account.customBaseUrl?.takeIf { it.isNotBlank() },
            customScriptId = account.customScriptId,
            sortOrder = account.sortOrder,
            isEnabled = account.isEnabled,
            lastFetchStatus = account.lastFetchStatus.name,
            lastErrorCode = account.lastErrorCode,
            lastErrorMessage = account.lastErrorMessage,
            lastUpdatedAtEpochMs = account.lastUpdatedAtEpochMs,
            createdAtEpochMs = account.createdAtEpochMs,
        )
    }
}

@Entity(
    tableName = "quota_items",
    primaryKeys = ["accountId", "itemKey"],
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId"])],
)
data class QuotaItemEntity(
    val accountId: String,
    val itemKey: String,
    val planName: String,
    val type: String,
    val remaining: Double?,
    val used: Double?,
    val total: Double?,
    val unit: String,
    val extra: String?,
    val resetAtEpochMs: Long?,
    val updatedAtEpochMs: Long,
    val displayOrder: Int,
) {
    fun toDomain(): QuotaItem = QuotaItem(
        id = itemKey,
        planName = planName,
        type = runCatching { QuotaType.valueOf(type) }.getOrDefault(QuotaType.BALANCE),
        remaining = remaining,
        used = used,
        total = total,
        unit = unit,
        extra = extra,
        resetAtEpochMs = resetAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    companion object {
        fun fromDomain(accountId: String, item: QuotaItem, order: Int): QuotaItemEntity =
            QuotaItemEntity(
                accountId = accountId,
                itemKey = item.id,
                planName = item.planName,
                type = item.type.name,
                remaining = item.remaining,
                used = item.used,
                total = item.total,
                unit = item.unit,
                extra = item.extra,
                resetAtEpochMs = item.resetAtEpochMs,
                updatedAtEpochMs = item.updatedAtEpochMs,
                displayOrder = order,
            )
    }
}

@Entity(tableName = "custom_scripts")
data class CustomScriptEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val scriptContent: String,
    val defaultBaseUrl: String?,
    val updatedAtEpochMs: Long,
)

data class AccountWithQuotaEntities(
    @Embedded val account: AccountEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "accountId",
    )
    val quotas: List<QuotaItemEntity>,
) {
    fun toDomain(): AccountWithQuotas = AccountWithQuotas(
        account = account.toDomain(),
        quotas = quotas.sortedBy { it.displayOrder }.map { it.toDomain() },
    )
}
