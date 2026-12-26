// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox

import app.AppState
import app.managedReferenceRemarks
import engine.singbox.runtime.SingBoxCommandClient
import engine.singbox.runtime.SingBoxRuntimeState
import features.tailscale.TailscaleManager
import features.tailscale.TailscalePeer
import features.tailscale.TailscalePing
import features.tailscale.TailscaleStatus
import io.nekohasekai.libbox.TailscaleEndpointStatus
import io.nekohasekai.libbox.TailscalePeer as LibboxTailscalePeer
import io.nekohasekai.libbox.TailscalePingHandler
import io.nekohasekai.libbox.TailscalePingResult
import io.nekohasekai.libbox.TailscaleStatusHandler
import io.nekohasekai.libbox.TailscaleStatusUpdate
import java.io.IOException
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class SingBoxTailscaleManager(
    runtime: StateFlow<SingBoxRuntimeState>,
    private val clientForSession: (AppState, Long) -> SingBoxCommandClient,
) : TailscaleManager {
    override val sessionId: Flow<Long?> = runtime.map { current ->
        current.serviceStartedAtMillis.takeIf { current.running && it > 0L }
    }.distinctUntilChanged()

    override fun observe(state: AppState, sessionId: Long): Flow<List<TailscaleStatus>> = callbackFlow {
        val labels = state.managedReferenceRemarks()
        val client = clientForSession(state, sessionId)
        // libbox closes optional subscriptions silently when a command session ends.
        val disconnected = launch {
            this@SingBoxTailscaleManager.sessionId.first { it != sessionId }
            close(IOException("Tailscale command session ended"))
        }
        val handshake = launch {
            delay(5.seconds)
            close(IOException("Tailscale status handshake timed out"))
        }
        val subscription = client.subscribeTailscaleStatus(object : TailscaleStatusHandler {
            override fun onStatusUpdate(status: TailscaleStatusUpdate) {
                handshake.cancel()
                trySend(status.endpoints.map { it.toModel(labels) })
            }

            override fun onError(message: String) {
                close(IOException("Tailscale status subscription failed"))
            }
        })
        awaitClose {
            handshake.cancel()
            disconnected.cancel()
            subscription.use { it.goClose() }
        }
    }.conflate().flowOn(Dispatchers.IO)

    override suspend fun setExitNode(state: AppState, sessionId: Long, tag: String, peerId: String) {
        withContext(Dispatchers.IO) {
            clientForSession(state, sessionId).setTailscaleExitNode(tag, peerId)
        }
    }

    override suspend fun ping(state: AppState, sessionId: Long, tag: String, peer: TailscalePeer): TailscalePing =
        withContext(Dispatchers.IO) {
            clientForSession(state, sessionId).pingTailscale(tag, requireNotNull(peer.address))
        }
}

private fun TailscaleEndpointStatus.toModel(labels: Map<String, String>) = TailscaleStatus(
    tag = endpointTag,
    displayName = labels[endpointTag] ?: endpointTag,
    state = backendState,
    networkName = networkName.ifBlank { magicDNSSuffix },
    self = if (hasLocalPeer) localPeer.toModel() else null,
    peers = userGroups.flatMap { group -> group.peers.map { it.toModel() } },
    exitNodeId = if (hasExitNode) exitNode.stableID else "",
)

private fun LibboxTailscalePeer.toModel() = TailscalePeer(
    id = stableID,
    name = dnsName.substringBefore('.').ifBlank { hostName.ifBlank { tailscaleIPs.firstOrNull() ?: stableID } },
    dnsName = dnsName.trimEnd('.'),
    ips = tailscaleIPs,
    os = os,
    online = online && !expired,
    exitNodeOption = exitNodeOption,
    lastSeenMillis = lastSeen * 1_000L,
    keyExpiryMillis = keyExpiry * 1_000L,
)

private suspend fun SingBoxCommandClient.pingTailscale(tag: String, address: String): TailscalePing {
    val response = CompletableDeferred<TailscalePing>()
    val handler = object : TailscalePingHandler {
        override fun onError(message: String) {
            response.completeExceptionally(IOException("Tailscale ping failed"))
        }

        override fun onPingResult(result: TailscalePingResult) {
            if (result.error.isNotEmpty()) return onError(result.error)
            response.complete(
                TailscalePing(
                    latencyMillis = result.latencyMs.roundToLong(),
                    direct = result.isDirect,
                    relay = result.peerRelay.ifBlank { result.derpRegionCode },
                ),
            )
        }
    }
    // libbox sends a series of replies. Release the native stream after the first result.
    return startTailscalePing(tag, address, handler).use { session ->
        try {
            withTimeoutOrNull(10.seconds) { response.await() } ?: throw IOException("Tailscale ping timed out")
        } finally {
            session.goClose()
        }
    }
}
