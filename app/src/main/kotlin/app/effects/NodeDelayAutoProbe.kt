// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package app.effects

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.AppState
import data.AndroidAppStateStore
import engine.singbox.runtime.SingBoxRuntimeRepository
import engine.singbox.runtime.SingBoxRuntimeState
import features.singbox.homeOutbound
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Probes the first testable active node on home entry and resume. Home visibility only gates
 * new probes; an already started probe finishes across navigation and selector changes.
 * Group batches and foreground lifecycle still may cancel it.
 */
@Composable
internal fun NodeDelayAutoProbe(
    stateStore: AndroidAppStateStore,
    singBoxRuntime: SingBoxRuntimeRepository,
    homeVisible: Boolean,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestHomeVisible = rememberUpdatedState(homeVisible)
    LaunchedEffect(lifecycleOwner, stateStore, singBoxRuntime) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { latestHomeVisible.value }.collect { visible ->
                if (!visible) return@collect
                val revision = singBoxRuntime.state.value.proxySelectionRevision
                val tag = singBoxRuntime.state.awaitResumeProbeNode(revision) {
                    stateStore.state.value
                } ?: return@collect
                if (!latestHomeVisible.value) return@collect
                singBoxRuntime.probeProxyDelay(stateStore.state.value, tag, SystemClock.elapsedRealtime())
            }
        }
    }
}

internal suspend fun StateFlow<SingBoxRuntimeState>.awaitResumeProbeNode(
    selectionRevision: Long,
    appState: () -> AppState,
): String? {
    val runtime = first {
        it.proxySelectionRevision != selectionRevision || it.activeProbeNode(appState()) != null
    }
    return if (runtime.proxySelectionRevision != selectionRevision) null else runtime.activeProbeNode(appState())
}

internal fun SingBoxRuntimeState.activeProbeNode(appState: AppState): String? {
    if (!running || !appState.proxyRunning) return null
    return proxies.homeOutbound(appState.singBoxMode, appState.routeFinal).testableNode
}
