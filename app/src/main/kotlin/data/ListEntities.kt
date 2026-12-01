// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package data

import features.subscription.encodeSubscriptionRequestHeaders
import features.subscription.decodeSubscriptionRequestHeaders
import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey
import app.OutboundGroupState
import app.OutboundGroupUpdateStatus
import app.OutboundState
import app.SubscriptionInfo
import app.SingBoxEndpointState
import app.SingBoxSelectorState
import app.SingBoxSelectorTypeSelector
import app.DefaultSingBoxUrlTestIdleTimeout
import app.DefaultSingBoxUrlTestInterval
import app.DefaultSingBoxUrlTestTolerance
import app.DefaultSingBoxUrlTestUrl

@Entity(
    tableName = "outbound_groups",
    indices = [Index("position")],
)
internal data class OutboundGroupEntity(
    @PrimaryKey val id: Int,
    val position: Int,
    val name: String,
    val url: String,
    @ColumnInfo(defaultValue = "''") val aliasFilter: String,
    val userAgent: String,
    @ColumnInfo(defaultValue = "''") val detour: String,
    @ColumnInfo(defaultValue = "''") val landing: String,
    val updateInterval: String,
    val requestHeaders: String?,
    val updateViaProxy: Boolean,
    val ageSecretKey: String,
    val enabled: Boolean,
    val strictImport: Boolean,
    @ColumnInfo(defaultValue = "0") val fullConfigImport: Boolean = false,
    @ColumnInfo(defaultValue = "''") val fullRoutingConfig: String = "",
    val lastUpdateAttemptAtMillis: Long,
    val lastUpdatedAtMillis: Long,
    val lastUpdateStatus: String,
    val lastUpdateImportedCount: Int,
    val lastUpdateSkippedCount: Int,
    val lastUpdateDuplicateCount: Int,
    val consecutiveUpdateFailures: Int,
    val lastUpdateErrorSummary: String,
    val subscriptionEtag: String,
    val subscriptionLastModified: String,
    val subscriptionUploadBytes: Long,
    val subscriptionDownloadBytes: Long,
    val subscriptionTotalBytes: Long,
    val subscriptionExpireAtSeconds: Long,
) {
    fun toState(): OutboundGroupState =
        OutboundGroupState(
            id = id,
            name = name,
            url = url,
            aliasFilter = aliasFilter,
            userAgent = userAgent,
            detour = detour,
            landing = landing,
            updateInterval = updateInterval,
            requestHeaders = requestHeaders?.let(::decodeSubscriptionRequestHeaders),
            updateViaProxy = updateViaProxy,
            ageSecretKey = ageSecretKey,
            enabled = enabled,
            strictImport = strictImport,
            fullConfigImport = fullConfigImport,
            fullRoutingConfig = fullRoutingConfig,
            lastUpdateAttemptAtMillis = lastUpdateAttemptAtMillis,
            lastUpdatedAtMillis = lastUpdatedAtMillis,
            lastUpdateStatus = runCatching {
                OutboundGroupUpdateStatus.valueOf(lastUpdateStatus)
            }.getOrDefault(OutboundGroupUpdateStatus.NEVER),
            lastUpdateImportedCount = lastUpdateImportedCount,
            lastUpdateSkippedCount = lastUpdateSkippedCount,
            lastUpdateDuplicateCount = lastUpdateDuplicateCount,
            consecutiveUpdateFailures = consecutiveUpdateFailures,
            lastUpdateErrorSummary = lastUpdateErrorSummary,
            subscriptionEtag = subscriptionEtag,
            subscriptionLastModified = subscriptionLastModified,
            subscriptionInfo = SubscriptionInfo(
                uploadBytes = subscriptionUploadBytes.coerceAtLeast(0L),
                downloadBytes = subscriptionDownloadBytes.coerceAtLeast(0L),
                totalBytes = subscriptionTotalBytes.coerceAtLeast(0L),
                expireAtSeconds = subscriptionExpireAtSeconds.coerceAtLeast(0L),
            ),
        )

    companion object {
        fun from(position: Int, group: OutboundGroupState): OutboundGroupEntity =
            OutboundGroupEntity(
                id = group.id,
                position = position,
                name = group.name,
                url = group.url,
                aliasFilter = group.aliasFilter,
                userAgent = group.userAgent,
                detour = group.detour,
                landing = group.landing,
                updateInterval = group.updateInterval,
                requestHeaders = group.requestHeaders?.let(::encodeSubscriptionRequestHeaders),
                updateViaProxy = group.updateViaProxy,
                ageSecretKey = group.ageSecretKey,
                enabled = group.enabled,
                strictImport = group.strictImport,
                fullConfigImport = group.fullConfigImport,
                fullRoutingConfig = group.fullRoutingConfig,
                lastUpdateAttemptAtMillis = group.lastUpdateAttemptAtMillis,
                lastUpdatedAtMillis = group.lastUpdatedAtMillis,
                lastUpdateStatus = group.lastUpdateStatus.name,
                lastUpdateImportedCount = group.lastUpdateImportedCount,
                lastUpdateSkippedCount = group.lastUpdateSkippedCount,
                lastUpdateDuplicateCount = group.lastUpdateDuplicateCount,
                consecutiveUpdateFailures = group.consecutiveUpdateFailures,
                lastUpdateErrorSummary = group.lastUpdateErrorSummary,
                subscriptionEtag = group.subscriptionEtag,
                subscriptionLastModified = group.subscriptionLastModified,
                subscriptionUploadBytes = group.subscriptionInfo.uploadBytes,
                subscriptionDownloadBytes = group.subscriptionInfo.downloadBytes,
                subscriptionTotalBytes = group.subscriptionInfo.totalBytes,
                subscriptionExpireAtSeconds = group.subscriptionInfo.expireAtSeconds,
            )
    }
}

@Entity(
    tableName = "outbounds",
    indices = [
        Index("groupId"),
        Index(value = ["groupId", "position"]),
    ],
)
internal data class OutboundEntity(
    @PrimaryKey val id: Int,
    val position: Int,
    val groupId: Int,
    val remarks: String,
    val type: String,
    val json: String,
) {
    fun toState(): OutboundState =
        OutboundState(
            id = id,
            groupId = groupId,
            remarks = remarks,
            type = type,
            json = json,
        )

    companion object {
        fun from(position: Int, outbound: OutboundState): OutboundEntity =
            OutboundEntity(
                id = outbound.id,
                position = position,
                groupId = outbound.groupId,
                remarks = outbound.remarks,
                type = outbound.type,
                json = outbound.json,
            )
    }
}

internal fun outboundEntitiesForReplacement(
    outbounds: List<OutboundState>,
): List<OutboundEntity> {
    val nextPositionByGroup = mutableMapOf<Int, Int>()
    return outbounds.map { outbound ->
        val position = nextPositionByGroup.getOrDefault(outbound.groupId, 0)
        nextPositionByGroup[outbound.groupId] = position + 1
        OutboundEntity.from(position, outbound)
    }
}

@Entity(
    tableName = "endpoints",
    indices = [Index("position")],
)
internal data class EndpointEntity(
    @PrimaryKey val id: Int,
    val position: Int,
    val remarks: String,
    val type: String,
    val json: String,
) {
    fun toState(): SingBoxEndpointState =
        SingBoxEndpointState(
            id = id,
            remarks = remarks,
            type = type,
            json = json,
        )

    companion object {
        fun from(position: Int, endpoint: SingBoxEndpointState): EndpointEntity =
            EndpointEntity(
                id = endpoint.id,
                position = position,
                remarks = endpoint.remarks,
                type = endpoint.type,
                json = endpoint.json,
            )
    }
}

@Entity(
    tableName = "selectors",
    indices = [Index("position")],
)
internal data class SelectorEntity(
    @PrimaryKey val id: Int,
    val position: Int,
    val remarks: String,
    val outbounds: List<String>,
    val defaultOutbound: String,
    val type: String = SingBoxSelectorTypeSelector,
    val url: String = DefaultSingBoxUrlTestUrl,
    val interval: String = DefaultSingBoxUrlTestInterval,
    val tolerance: Int = DefaultSingBoxUrlTestTolerance,
    val idleTimeout: String = DefaultSingBoxUrlTestIdleTimeout,
    val interruptExistConnections: Boolean,
    @ColumnInfo(defaultValue = "0") val fallbackEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "''") val fallbackMaxDelay: String = "",
    @ColumnInfo(defaultValue = "''") val nodeNameRegex: String = "",
    val matchOutboundGroupIds: List<Int>? = null,
) {
    fun toState(): SingBoxSelectorState =
        SingBoxSelectorState(
            id = id,
            remarks = remarks,
            outbounds = if (nodeNameRegex.isBlank()) outbounds else emptyList(),
            default = defaultOutbound,
            type = type,
            url = url,
            interval = interval,
            tolerance = tolerance,
            idleTimeout = idleTimeout,
            interruptExistConnections = interruptExistConnections,
            fallbackEnabled = fallbackEnabled,
            fallbackMaxDelay = fallbackMaxDelay,
            nodeNameRegex = nodeNameRegex,
            matchOutboundGroupIds = matchOutboundGroupIds.takeIf { nodeNameRegex.isNotBlank() },
        )

    companion object {
        fun from(position: Int, selector: SingBoxSelectorState): SelectorEntity =
            SelectorEntity(
                id = selector.id,
                position = position,
                remarks = selector.remarks,
                outbounds = selector.outbounds,
                defaultOutbound = selector.default,
                type = selector.type,
                url = selector.url,
                interval = selector.interval,
                tolerance = selector.tolerance,
                idleTimeout = selector.idleTimeout,
                interruptExistConnections = selector.interruptExistConnections,
                fallbackEnabled = selector.fallbackEnabled,
                fallbackMaxDelay = selector.fallbackMaxDelay,
                nodeNameRegex = selector.nodeNameRegex,
                matchOutboundGroupIds = selector.matchOutboundGroupIds,
            )
    }
}

@Entity(
    tableName = "proxy_app_list_selected_apps",
    indices = [Index("position")],
)
internal data class ProxyAppListSelectedAppEntity(
    @PrimaryKey val packageKey: String,
    val position: Int,
)
