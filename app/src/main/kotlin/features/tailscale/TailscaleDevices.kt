// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.tailscale

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.R
import features.monitoring.MonitoringScaffold
import features.monitoring.MonitoringStatusHeader
import features.monitoring.connections.MonitoringDetailRow
import features.monitoring.connections.MonitoringRecordList
import features.monitoring.connections.StatusCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import system.ANDROID_APP_ICON_SIZE_DP
import ui.clipboard.setPlainText
import ui.components.AsteriskFilterChip
import ui.components.AsteriskInfoChip
import ui.components.AsteriskSelectionCard
import ui.components.AsteriskTopBarControls
import ui.theme.AsteriskShapeTokens
import utils.toReadableDateTimeOrDash
import ui.icons.AsteriskIcons as Icons

private enum class DeviceFilter { All, Online, Offline }

@Composable
internal fun TailscaleDevices(
    padding: PaddingValues,
    node: TailscaleStatus?,
    busy: Boolean,
    switching: Boolean,
    onExit: (TailscalePeer?) -> Unit,
    ping: suspend (TailscalePeer) -> TailscalePing,
    actions: @Composable () -> Unit,
    status: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DeviceFilter.All) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val self = node?.self
    val peers = remember(node?.peers, self?.id) {
        node?.peers.orEmpty()
            .filterNot { it.id == self?.id }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, TailscalePeer::name).thenBy(TailscalePeer::id))
    }
    val [online, offline] = remember(peers, query) {
        val search = query.trim()
        peers.filter { it.matches(search) }.partition { it.online }
    }
    val visible = when (filter) {
        DeviceFilter.All -> remember(online, offline) { online + offline }
        DeviceFilter.Online -> online
        DeviceFilter.Offline -> offline
    }
    val selected = selectedId?.let { id -> self?.takeIf { it.id == id } ?: visible.find { it.id == id } }
    LaunchedEffect(selectedId, selected == null) {
        if (selected == null) selectedId = null
    }
    val clipboard = LocalClipboard.current
    val notifier = LocalAppServices.current.tipNotifier
    val copied = stringResource(R.string.common_copied)
    val scope = rememberCoroutineScope()
    fun copy(value: String) {
        scope.launch {
            clipboard.setPlainText(value)
            notifier.show(copied)
        }
    }
    fun resetList() {
        selectedId = null
        listState.requestScrollToItem(0)
    }
    fun toggleDetails(id: String) {
        selectedId = id.takeUnless { it == selectedId }
    }

    MonitoringScaffold(
        title = stringResource(R.string.tailscale_devices_title),
        outerPadding = padding,
        searchQuery = query.takeIf { node != null },
        onSearchQueryChange = {
            query = it
            resetList()
        },
        searchPlaceholder = stringResource(R.string.tailscale_find),
        actions = actions,
        toolbar = {
            if (node != null) {
                AsteriskTopBarControls {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DeviceFilter.entries.forEach { option ->
                            AsteriskFilterChip(
                                label = when (option) {
                                    DeviceFilter.All -> stringResource(R.string.common_all)
                                    DeviceFilter.Online -> stringResource(R.string.tailscale_online, online.size)
                                    DeviceFilter.Offline -> stringResource(R.string.tailscale_offline, offline.size)
                                },
                                selected = filter == option,
                                onClick = {
                                    filter = option
                                    resetList()
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { contentPadding ->
        MonitoringRecordList(
            state = listState,
            contentPadding = contentPadding,
            selection = selected,
            title = stringResource(
                if (self != null && selected == self) R.string.tailscale_self_info else R.string.tailscale_device_info,
            ),
            selectionKey = TailscalePeer::id,
            onDismiss = { selectedId = null },
            details = { device ->
                DeviceDetails(device, device.id == self?.id, ::copy, ping)
            },
        ) {
            if (node == null) {
                item { status() }
                return@MonitoringRecordList
            }
            if (query.isBlank()) {
                item("self") {
                    LocalDeviceHeader(node, ::copy, ::toggleDetails) {
                        ExitMenu(peers, node.exitNodeId, busy, switching, onExit)
                    }
                }
            }
            if (visible.isEmpty()) {
                item {
                    StatusCard(stringResource(if (peers.isEmpty()) R.string.tailscale_no_devices else R.string.common_no_matches))
                }
            }
            items(visible, key = { "peer-${it.id}" }) { peer ->
                DeviceCard(peer, selectedId == peer.id, node.exitNodeId == peer.id) {
                    toggleDetails(peer.id)
                }
            }
        }
    }
}

@Composable
private fun LocalDeviceHeader(
    node: TailscaleStatus,
    onCopy: (String) -> Unit,
    onDetails: (String) -> Unit,
    controls: @Composable () -> Unit,
) {
    val self = node.self
    val address = self?.address
    val details = stringResource(R.string.tailscale_self_info)
    val connected = stringResource(R.string.tailscale_connected)
    MonitoringStatusHeader(
        title = self?.name?.takeIf(String::isNotBlank) ?: node.displayName,
        value = address ?: stringResource(R.string.home_value_unavailable),
        summary = listOf(connected, node.networkName.ifBlank { node.displayName }).joinToString(" · "),
        titleActionWidth = 96.dp,
        statusRowOffset = 4.dp,
        titleAction = { modifier ->
            Row(modifier) {
                IconButton(enabled = address != null, onClick = { address?.let(onCopy) }) {
                    Icon(Icons.Rounded.ContentCopy, stringResource(R.string.monitor_copy_value), Modifier.size(20.dp))
                }
                IconButton(enabled = self != null, onClick = { self?.let { onDetails(it.id) } }) {
                    Icon(Icons.Rounded.Info, details, Modifier.size(20.dp))
                }
            }
        },
        controls = { controls() },
    )
}

@Composable
private fun DeviceCard(peer: TailscalePeer, selected: Boolean, exit: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val icon = when (peer.displayOs) {
        "Android", "iOS", "iPadOS" -> Icons.Rounded.Smartphone
        "macOS", "Windows", "ChromeOS" -> Icons.Rounded.Computer
        else -> Icons.Rounded.Devices
    }
    AsteriskSelectionCard(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
        containerColor = colors.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = AsteriskShapeTokens.SmallContainer, color = colors.surfaceContainerHighest) {
                Box(Modifier.size(ANDROID_APP_ICON_SIZE_DP.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = peer.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                peer.address?.let { address ->
                    Text(
                        text = address,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!peer.online) {
                AsteriskInfoChip(stringResource(R.string.tailscale_unreachable))
            }
            if (exit || peer.online && peer.exitNodeOption) {
                val label = stringResource(R.string.tailscale_exit_capable)
                val description = if (exit) stringResource(R.string.tailscale_active_exit) else label
                AsteriskInfoChip(
                    text = label,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = description },
                    emphasized = exit,
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.tailscale_device_info),
                modifier = Modifier.size(20.dp),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceDetails(
    peer: TailscalePeer,
    local: Boolean,
    onCopy: (String) -> Unit,
    ping: suspend (TailscalePeer) -> TailscalePing,
) {
    MonitoringDetailRow(stringResource(R.string.tailscale_host), peer.name)
    if (peer.os.isNotBlank()) MonitoringDetailRow(stringResource(R.string.tailscale_os), peer.displayOs)
    peer.ips.filter(String::isNotBlank).forEach { address ->
        AddressRow(if (':' in address) R.string.common_ipv6 else R.string.common_ipv4, address, onCopy)
    }
    if (peer.dnsName.isNotBlank()) AddressRow(R.string.tailscale_magic, peer.dnsName, onCopy)
    if (!local && !peer.online && peer.lastSeenMillis > 0) {
        MonitoringDetailRow(stringResource(R.string.tailscale_last_seen), peer.lastSeenMillis.toReadableDateTimeOrDash())
    }
    if (peer.keyExpiryMillis > 0) {
        MonitoringDetailRow(stringResource(R.string.tailscale_expires), peer.keyExpiryMillis.toReadableDateTimeOrDash())
    }
    if (!local && peer.online && peer.address != null) {
        key(peer.id, peer.address) { ConnectionDetails { ping(peer) } }
    }
}

@Composable
private fun AddressRow(label: Int, address: String, onCopy: (String) -> Unit) {
    MonitoringDetailRow(
        label = stringResource(label),
        value = address,
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.monitor_copy_value),
            role = Role.Button,
            onClick = { onCopy(address) },
        ),
    ) {
        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ConnectionDetails(ping: suspend () -> TailscalePing) {
    val result by produceState<Result<TailscalePing>?>(null) {
        value = try {
            Result.success(ping())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val measurement = result?.getOrNull()
    val path = when {
        measurement == null -> stringResource(R.string.home_value_unavailable)
        measurement.direct -> stringResource(R.string.monitor_filter_direct)
        measurement.relay.isBlank() -> stringResource(R.string.tailscale_relayed)
        else -> "${stringResource(R.string.tailscale_relayed)} · ${measurement.relay}"
    }
    val delay = when {
        measurement != null -> stringResource(R.string.monitor_milliseconds, measurement.latencyMillis)
        result == null -> stringResource(R.string.sing_box_dashboard_network_detection_checking)
        else -> stringResource(R.string.common_failed)
    }
    MonitoringDetailRow(stringResource(R.string.tailscale_connection_type), path)
    MonitoringDetailRow(stringResource(R.string.monitor_dns_detail_delay), delay)
}
