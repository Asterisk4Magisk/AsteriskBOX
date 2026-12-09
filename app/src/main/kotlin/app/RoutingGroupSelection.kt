// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0
package app

/** Enabled groups remain available; the explicit choice controls default routing.
 * Zero retains legacy automatic selection. */
internal fun AppState.routingGroupChoices(): List<OutboundGroupState> {
    val populated = outbounds.mapTo(mutableSetOf()) { it.groupId }
    return outboundGroups.filter { it.enabled && (it.id in populated ||
        (it.fullConfigImport && it.fullRoutingConfig.isNotBlank())) }
}

internal fun AppState.selectedRoutingGroup(): OutboundGroupState? =
    routingGroupChoices().firstOrNull { it.id == activeRoutingGroupId }

internal fun AppState.activeNativeRoutingGroup(): OutboundGroupState? {
    val selected = selectedRoutingGroup()
    if (selected != null) return selected.takeIf { it.fullConfigImport && it.fullRoutingConfig.isNotBlank() }
    return outboundGroups.firstOrNull { it.enabled && it.fullConfigImport && it.fullRoutingConfig.isNotBlank() }
}

internal fun AppState.builtInRoutingSourceGroups(): List<OutboundGroupState> {
    val selected = selectedRoutingGroup()
    val choices = if (selected != null) listOf(selected) else routingGroupChoices()
    return choices.filter { it.fullConfigImport && it.fullRoutingConfig.isBlank() }
}
