// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.tailscale

import app.AppState
import kotlinx.coroutines.flow.Flow

internal data class TailscalePeer(
    val id: String,
    val name: String,
    val dnsName: String = "",
    val ips: List<String> = emptyList(),
    val os: String = "",
    val online: Boolean = false,
    val exitNodeOption: Boolean = false,
    val lastSeenMillis: Long = 0,
    val keyExpiryMillis: Long = 0,
) {
    val address: String?
        get() = ips.firstOrNull { it.isNotBlank() && ':' !in it } ?: ips.firstOrNull { it.isNotBlank() }

    val displayOs: String
        get() = when (os.lowercase()) {
            "android" -> "Android"
            "ios" -> "iOS"
            "ipados" -> "iPadOS"
            "macos", "darwin" -> "macOS"
            "windows" -> "Windows"
            "linux" -> "Linux"
            "chromeos" -> "ChromeOS"
            else -> os
        }

    fun matches(query: String): Boolean =
        query.isBlank() || name.contains(query, true) || dnsName.contains(query, true) ||
            displayOs.contains(query, true) || ips.any { it.contains(query, true) }
}

internal data class TailscaleStatus(
    val tag: String,
    val state: String,
    val networkName: String = "",
    val self: TailscalePeer? = null,
    val peers: List<TailscalePeer> = emptyList(),
    val exitNodeId: String = "",
    val displayName: String = tag,
) {
    override fun toString() = "TailscaleStatus(state=$state)"
}

internal data class TailscalePing(
    val latencyMillis: Long,
    val direct: Boolean,
    val relay: String = "",
)

internal interface TailscaleManager {
    val sessionId: Flow<Long?>
    fun observe(state: AppState, sessionId: Long): Flow<List<TailscaleStatus>>
    suspend fun setExitNode(state: AppState, sessionId: Long, tag: String, peerId: String)
    suspend fun ping(state: AppState, sessionId: Long, tag: String, peer: TailscalePeer): TailscalePing
}
