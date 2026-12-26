// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.tailscale

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.R
import features.monitoring.MonitoringMenuGroupHeader
import features.monitoring.MonitoringStatusMenu
import features.monitoring.connections.StatusCard
import ui.components.AsteriskDropdownMenuItem
import ui.components.AsteriskListRow
import ui.components.AsteriskModalBottomSheet
import ui.components.AsteriskOverflowMenuButton
import ui.components.AsteriskSearchField
import ui.components.sheetBottomInsetPadding

@Composable
internal fun TailscaleNodeMenu(
    nodes: List<TailscaleStatus>,
    selected: TailscaleStatus,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val title = stringResource(R.string.tailscale_current)
    Box {
        AsteriskOverflowMenuButton(
            onClick = { expanded = true },
            contentDescription = "$title · ${selected.displayName}",
            enabled = enabled,
        )
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            MonitoringMenuGroupHeader(title)
            nodes.forEach { node ->
                AsteriskDropdownMenuItem(
                    text = node.displayName,
                    selected = node.tag == selected.tag,
                    onClick = {
                        expanded = false
                        onSelect(node.tag)
                    },
                )
            }
        }
    }
}

@Composable
internal fun ExitMenu(
    peers: List<TailscalePeer>,
    selected: String,
    busy: Boolean,
    switching: Boolean,
    onExit: (TailscalePeer?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    val candidates = remember(peers, selected) { peers.filter { it.exitNodeOption || it.id == selected } }
    val current = candidates.find { it.id == selected }
    val title = stringResource(R.string.tailscale_exit)
    val none = stringResource(R.string.tailscale_no_exit)
    val value = when {
        switching -> stringResource(R.string.tailscale_switching)
        selected.isBlank() -> none
        current == null || !current.online || !current.exitNodeOption -> stringResource(R.string.common_unavailable)
        else -> current.name
    }
    fun select(peer: TailscalePeer?) {
        expanded = false
        showPicker = false
        // An unresolved exit can still be configured even when the core reports no current peer.
        if (!busy && (peer == null || peer.id != selected)) onExit(peer)
    }

    // Keep the searchable picker for networks with too many exits for a short menu.
    MonitoringStatusMenu(
        label = value,
        expanded = expanded,
        onExpandedChange = { open ->
            if (open && candidates.size >= 8) showPicker = !busy else expanded = open && !busy
        },
    ) {
        MonitoringMenuGroupHeader(title)
        AsteriskDropdownMenuItem(text = none, selected = selected.isBlank(), onClick = { select(null) })
        candidates.forEach { peer ->
            AsteriskDropdownMenuItem(
                text = if (peer.online) peer.name else "${peer.name} · ${stringResource(R.string.tailscale_unreachable)}",
                selected = selected == peer.id,
                enabled = peer.online && peer.exitNodeOption,
                onClick = { select(peer) },
            )
        }
        if (candidates.isEmpty()) MonitoringMenuGroupHeader(stringResource(R.string.tailscale_no_candidates))
    }
    ExitPicker(showPicker, candidates, selected, onDismiss = { showPicker = false }, onSelect = ::select)
}

@Composable
private fun ExitPicker(
    show: Boolean,
    candidates: List<TailscalePeer>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (TailscalePeer?) -> Unit,
) {
    AsteriskModalBottomSheet(
        show = show,
        title = stringResource(R.string.tailscale_exit),
        onDismissRequest = onDismiss,
    ) {
        var query by remember { mutableStateOf("") }
        val matches = candidates.filter { it.matches(query.trim()) }
        LazyColumn(Modifier.fillMaxWidth().sheetBottomInsetPadding().padding(horizontal = 16.dp)) {
            item { AsteriskSearchField(query, { query = it }, stringResource(R.string.tailscale_find)) }
            item { Choice(stringResource(R.string.tailscale_no_exit), null, selected.isBlank()) { onSelect(null) } }
            items(matches, key = TailscalePeer::id) { peer ->
                Choice(
                    title = peer.name,
                    summary = if (peer.online) peer.address else stringResource(R.string.tailscale_unreachable),
                    selected = selected == peer.id,
                    enabled = peer.online && peer.exitNodeOption,
                ) { onSelect(peer) }
            }
            if (matches.isEmpty()) item { StatusCard(stringResource(R.string.common_no_matches)) }
        }
    }
}

@Composable
private fun Choice(title: String, summary: String?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    AsteriskListRow(
        title = title,
        summary = summary,
        role = Role.RadioButton,
        enabled = enabled,
        selected = selected,
        onClick = onClick,
    ) {
        RadioButton(selected = selected, enabled = enabled, onClick = null)
    }
}
