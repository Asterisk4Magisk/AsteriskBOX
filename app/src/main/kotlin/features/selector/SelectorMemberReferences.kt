// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.selector

import app.AppState
import app.OutboundGroupState
import app.OutboundState
import app.groupSelectorReference
import app.managedOutboundGroupSelectorTag

internal fun AppState.selectorGroupMembersByReference(): Map<String, List<String>> = buildMap {
    val byGroup = outbounds.groupBy(OutboundState::groupId)
    outboundGroups
        .filter(OutboundGroupState::enabled)
        .forEach { group ->
            put(
                managedOutboundGroupSelectorTag(group.id, group.name),
                byGroup[group.id].orEmpty().map(OutboundState::tag).distinct(),
            )
        }
}

internal fun expandSelectorMemberReferences(
    references: Iterable<String>,
    availableMemberTags: Iterable<String>,
    groups: Map<String, List<String>>,
    landingTags: Map<String, String> = emptyMap(),
): List<String> {
    val requested = references
        .map(String::trim)
        .filterTo(mutableSetOf(), String::isNotEmpty)
    val availableMembers = availableMemberTags
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
    val available = availableMembers.toSet()
    val groupMembers = selectedGroupMembers(groups, requested)
    val independentMembers = availableMembers.asSequence().filter { member ->
        if (member in groups) groupSelectorReference(member) in requested
        else member in requested && member !in groupMembers
    }
    return (groupMembers.asSequence().map { member -> landingTags[member] ?: member } + independentMembers)
        .filter(available::contains)
        .distinct()
        .toList()
}

internal fun AppState.selectorGroupLockedOutboundTags(
    references: Iterable<String>,
): Set<String> {
    val requested = references
        .map(String::trim)
        .filterTo(mutableSetOf(), String::isNotEmpty)
    return selectedGroupMembers(selectorGroupMembersByReference(), requested)
}

private fun selectedGroupMembers(
    groups: Map<String, List<String>>,
    requested: Set<String>,
): Set<String> = buildSet {
    for ([reference, members] in groups) {
        if (reference in requested) addAll(members)
    }
}
