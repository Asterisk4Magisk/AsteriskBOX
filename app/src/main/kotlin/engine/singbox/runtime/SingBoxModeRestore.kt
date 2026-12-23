// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.runtime

import app.AppState
import engine.singbox.singBoxControlConfig
import engine.singbox.singBoxModeName
import io.nekohasekai.libbox.StatusMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

/** ROOT startup also runs without a dashboard/runtime repository (for example, from a tile). */
internal suspend fun restoreRootSingBoxMode(appState: AppState) = withContext(Dispatchers.IO) {
    val client = SingBoxCommandClient(
        target = SingBoxCommandTarget(local = false, control = appState.singBoxControlConfig()),
        listener = object : SingBoxCommandListener {
            override fun onConnected() = Unit
            override fun onDisconnected(message: String) = Unit
            override fun onStatus(status: StatusMessage) = Unit
            override fun onProxies(proxies: SingBoxProxiesState) = Unit
            override fun onConnections(connections: SingBoxConnectionsState) = Unit
        },
    )
    try {
        // The TUN interface can precede the API by several hundred milliseconds.
        // Retry more often during the first second, keeping the original total delay budget.
        var waited = 0L
        while (true) {
            try {
                client.connect(modeOnly = true)
                break
            } catch (error: Exception) {
                if (error is CancellationException || waited >= 14_500L) throw error
                val retryDelay = when {
                    waited < 100L -> 50L
                    waited < 1_000L -> 100L
                    else -> 500L
                }
                delay(retryDelay.milliseconds)
                waited += retryDelay
            }
        }
        client.setMode(appState.singBoxModeName())
    } finally {
        client.disconnect()
    }
}
