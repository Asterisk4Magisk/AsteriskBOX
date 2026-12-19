// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.selector

import app.AppState
import app.ManagedOutboundChoice
import app.ManagedOutboundChoiceKind
import app.groupSelectorReference

// Declaration order is the display order in the member picker.
internal enum class SelectorTargetKind {
    Group,
    GroupSelector,
    Selector,
    UrlTest,
    Direct,
    Endpoint,
    Outbound,
    GlobalSelector,
    Unavailable,
}

internal data class SelectorTarget(
    val tag: String,
    val label: String,
    val groupName: String? = null,
    val kind: SelectorTargetKind,
) {
    val reference = if (kind == SelectorTargetKind.GroupSelector) groupSelectorReference(tag) else tag
}

internal fun buildSelectorTargets(choices: List<ManagedOutboundChoice>): List<SelectorTarget> = buildList {
    for (choice in choices) {
        val kind = when (choice.kind) {
            ManagedOutboundChoiceKind.Group -> SelectorTargetKind.Group
            ManagedOutboundChoiceKind.Selector -> SelectorTargetKind.Selector
            ManagedOutboundChoiceKind.UrlTest -> SelectorTargetKind.UrlTest
            ManagedOutboundChoiceKind.Outbound -> SelectorTargetKind.Outbound
            ManagedOutboundChoiceKind.Endpoint -> SelectorTargetKind.Endpoint
            ManagedOutboundChoiceKind.Direct -> SelectorTargetKind.Direct
            ManagedOutboundChoiceKind.GlobalSelector -> SelectorTargetKind.GlobalSelector
        }
        val target = SelectorTarget(choice.tag, choice.label, choice.groupName, kind)
        add(target)
        if (kind == SelectorTargetKind.Group) add(target.copy(kind = SelectorTargetKind.GroupSelector))
    }
}.sortedBy(SelectorTarget::kind)

internal fun selectorEffectiveMemberTags(
    state: AppState,
    memberReferences: List<String>,
    targets: List<SelectorTarget>,
): List<String> = expandSelectorMemberReferences(
    references = memberReferences,
    groups = state.selectorGroupMembersByReference(),
    availableMemberTags = targets
        .filterNot { target -> target.kind == SelectorTargetKind.Group }
        .map(SelectorTarget::tag),
)

internal fun selectorInteractiveTargetTags(
    state: AppState,
    memberReferences: List<String>,
    targetTags: List<String>,
): List<String> {
    val locked = state.selectorGroupLockedOutboundTags(memberReferences)
    return targetTags.filterNot(locked::contains)
}

internal fun updateSelectorMemberReferencesForMatches(
    state: AppState,
    memberReferences: List<String>,
    matchedTags: List<String>,
    select: Boolean,
): List<String> {
    val references = memberReferences
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
    val matches = matchedTags
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
    if (!select) {
        val locked = state.selectorGroupLockedOutboundTags(references)
        val removable = matches.filterNot(locked::contains).toSet()
        return references.filterNot(removable::contains)
    }
    val groupReferences = state.selectorGroupMembersByReference().keys
    val selectedGroups = matches.filter(groupReferences::contains)
    val updated = (references + selectedGroups).distinct()
    val locked = state.selectorGroupLockedOutboundTags(updated)
    val selectableMatches = matches.filter { target ->
        target !in groupReferences && target !in locked
    }
    return (updated + selectableMatches).distinct()
}
