// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.tailscale

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.AppState
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalHomeServiceControl
import app.LocalNavigator
import app.R
import app.collectAppState
import app.navigation.Route
import features.monitoring.MonitoringRefreshButton
import features.monitoring.connections.StatusCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun TailscaleButton(state: AppState) {
    if (state.endpoints.none { it.type == "tailscale" }) return
    if (rememberTailscaleSupport(state.runMode) != true) return
    val navigator = LocalNavigator.current
    IconButton(onClick = { navigator.push(Route.Tailscale) }) {
        Icon(Icons.Rounded.Tailscale, stringResource(R.string.tailscale_title))
    }
}

@Composable
private fun rememberTailscaleSupport(runMode: Int): Boolean? {
    val services = LocalAppServices.current
    val runtime = services.singBoxRuntime
    val generation by services.proxyEngine.rootStatusWatchGeneration.collectAsState()
    val owner = LocalLifecycleOwner.current
    var supported by remember(runtime, runMode, generation) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(runtime, runMode, generation, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            supported = runtime.usesBundledCore(runMode)
        }
    }
    return supported
}

@Composable
internal fun TailscalePage(padding: PaddingValues) {
    val store = LocalAppStateStore.current
    val state by store.collectAppState()
    val control = LocalHomeServiceControl.current
    val services = LocalAppServices.current
    val runtime = services.singBoxRuntime
    val manager = remember(runtime) { runtime.tailscaleManager() }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val sessionId by manager.sessionId.collectAsState(initial = null)
    val supported = rememberTailscaleSupport(state.runMode)
    val running = supported == true && state.proxyRunning && !control.serviceOperationInProgress
    val session = sessionId.takeIf { running && lifecycle.isAtLeast(Lifecycle.State.STARTED) }
    var selected by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var statuses by remember(session, state.runMode) { mutableStateOf<List<TailscaleStatus>?>(null) }
    var failed by remember(session, refresh) { mutableStateOf(false) }
    var refreshing by remember(session, refresh) { mutableStateOf(session != null) }

    LaunchedEffect(session, state.runMode, refresh) {
        if (session == null) return@LaunchedEffect
        var failures = 0
        while (isActive) {
            try {
                manager.observe(store.state.value, session).collect {
                    failures = 0
                    refreshing = false
                    failed = false
                    statuses = it
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Control errors may contain private device information.
            }
            statuses = null
            failures++
            failed = failures >= 3
            refreshing = !failed
            delay(if (failed) 5.seconds else 750.milliseconds)
        }
    }

    val nodes = statuses.orEmpty()
    val node = nodes.firstOrNull { it.tag == selected } ?: nodes.firstOrNull()
    val connected = session != null && node?.state == "Running"
    key(session, node?.tag, connected) {
        val scope = rememberCoroutineScope()
        var switching by remember { mutableStateOf(false) }
        val busy = control.busy || switching || refreshing
        val actionFailed = stringResource(R.string.tailscale_action_failed)

        fun setExitNode(peer: TailscalePeer?) {
            if (busy || !connected) return
            val peerId = peer?.id.orEmpty()
            switching = true
            scope.launch {
                try {
                    manager.setExitNode(store.state.value, session, node.tag, peerId)
                    val confirmed = withTimeoutOrNull(10.seconds) {
                        snapshotFlow {
                            statuses?.any { it.tag == node.tag && it.exitNodeId == peerId } == true
                        }.first { it }
                    }
                    check(confirmed != null)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    services.tipNotifier.show(actionFailed)
                } finally {
                    switching = false
                }
            }
        }

        TailscaleDevices(
            padding = padding,
            node = node.takeIf { connected },
            busy = busy,
            switching = switching,
            onExit = ::setExitNode,
            ping = { peer -> manager.ping(store.state.value, requireNotNull(session), requireNotNull(node).tag, peer) },
            actions = {
                if (session != null) MonitoringRefreshButton(refreshing, enabled = !busy) { refresh++ }
                if (node != null && nodes.size > 1) {
                    TailscaleNodeMenu(nodes, node, enabled = !busy) { selected = it }
                }
            },
        ) {
            val message = when {
                supported == null || control.serviceOperationInProgress -> control.inProgressLabelRes ?: R.string.monitor_loading
                !supported -> R.string.tailscale_unsupported
                !running -> R.string.monitor_service_not_enabled
                session == null -> R.string.tailscale_stopped
                failed -> R.string.tailscale_unknown
                statuses == null -> R.string.monitor_loading
                else -> when (node?.state) {
                    null -> R.string.tailscale_missing
                    "NeedsMachineAuth" -> R.string.tailscale_approval
                    "NeedsTailnetLock" -> R.string.tailscale_lock
                    "NeedsLogin" -> R.string.tailscale_login_needed
                    "Stopped" -> R.string.tailscale_stopped
                    "NoState", "Starting" -> R.string.tailscale_connecting
                    else -> R.string.tailscale_unknown
                }
            }
            val loading = control.serviceOperationInProgress || message == R.string.monitor_loading ||
                message == R.string.tailscale_connecting
            StatusCard(stringResource(message), loading = loading)
        }
    }
}
