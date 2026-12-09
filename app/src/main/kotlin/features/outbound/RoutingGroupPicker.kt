// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0
package features.outbound

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.AppState
import app.R
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalUpdateAppState
import app.activeNativeRoutingGroup
import app.routingGroupChoices
import app.selectedRoutingGroup
import engine.proxy.ProxyServiceResult
import features.home.HomeServiceOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The enabled switch controls availability; this picker controls routing priority.
 * Applying a running configuration is an explicit action, not a hidden restart. */
@Composable
internal fun RoutingGroupPicker(appState: AppState, showApplyAction: Boolean) {
    val groups = remember(appState.outboundGroups, appState.outbounds) { appState.routingGroupChoices() }
    if (groups.isEmpty()) return
    val services = LocalAppServices.current
    val stateStore = LocalAppStateStore.current
    val updateAppState = LocalUpdateAppState.current
    val serviceOperation = services.homeServiceOperationState
    val serviceBusy = serviceOperation.operation != HomeServiceOperation.Idle || serviceOperation.modeOperationInProgress
    var expanded by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    val current = appState.selectedRoutingGroup() ?: appState.activeNativeRoutingGroup()
    val label = current?.name ?: stringResource(R.string.outbound_routing_group_auto)
    val selectFailed = stringResource(R.string.sing_box_proxies_select_failed)
    val applyFailed = stringResource(R.string.outbound_group_config_apply_failed)
    val applied = stringResource(R.string.outbound_group_config_applied)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            TextButton(
                onClick = { expanded = true },
                enabled = !selecting && !serviceBusy,
            ) {
                Text(
                    stringResource(R.string.outbound_routing_group_picker, label) + " ▾",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
                modifier = Modifier.widthIn(min = 200.dp, max = 320.dp)) {
                groups.forEach { group ->
                    DropdownMenuItem(
                        text = { Text((if (group.id == current?.id) "✓  " else "") + group.name) },
                        onClick = {
                            expanded = false
                            selecting = true
                            services.appScope.launch(Dispatchers.Main.immediate) {
                                try {
                                    when (val result = services.outboundRepository.selectRoutingGroup(group.id)) {
                                        is OutboundCommandResult.GroupSaved -> Unit
                                        is OutboundCommandResult.Invalid -> services.tipNotifier.showError(result.error, selectFailed)
                                        is OutboundCommandResult.PersistenceFailed -> services.tipNotifier.showError(result.error, selectFailed)
                                        else -> services.tipNotifier.show(selectFailed)
                                    }
                                } finally {
                                    selecting = false
                                }
                            }
                        },
                    )
                }
            }
        }
        if (showApplyAction && appState.proxyRunning && appState.pendingConfigRestart) {
            TextButton(
                enabled = !serviceBusy && !selecting,
                onClick = {
                    if (serviceOperation.operation != HomeServiceOperation.Idle || serviceOperation.modeOperationInProgress) return@TextButton
                    val snapshot = stateStore.state.value
                    serviceOperation.operation = HomeServiceOperation.Applying
                    services.appScope.launch(Dispatchers.Main.immediate) {
                        try {
                            when (val result = services.proxyServiceUseCase.applyConfiguration(
                                snapshot, services.singBoxRuntime::reloadVpnConfiguration,
                            )) {
                                is ProxyServiceResult.Success -> {
                                    updateAppState { state ->
                                        state.copy(
                                            proxyRunning = result.proxyRunning,
                                            localProxyPort = result.appState?.localProxyPort ?: state.localProxyPort,
                                            singBoxControlPort = result.appState?.singBoxControlPort ?: state.singBoxControlPort,
                                            pendingConfigRestart = state.activeRoutingGroupId != snapshot.activeRoutingGroupId,
                                        )
                                    }
                                    if (result.proxyRunning) services.tipNotifier.show(applied)
                                }
                                is ProxyServiceResult.Failed -> {
                                    services.proxyServiceUseCase.isRunning(snapshot)?.let { running ->
                                        updateAppState { state -> state.copy(proxyRunning = running) }
                                    }
                                    services.tipNotifier.showError(result.error, applyFailed)
                                }
                            }
                        } finally {
                            serviceOperation.operation = HomeServiceOperation.Idle
                        }
                    }
                },
            ) { Text(stringResource(R.string.outbound_group_config_apply_action)) }
        }
    }
}
