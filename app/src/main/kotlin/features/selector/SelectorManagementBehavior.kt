// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.selector

import app.AppState
import app.DefaultSingBoxUrlTestIdleTimeout
import app.DefaultSingBoxUrlTestInterval
import app.DefaultSingBoxUrlTestTolerance
import app.DefaultSingBoxUrlTestUrl
import app.OutboundGroupState
import app.SingBoxSelectorTypeSelector
import app.SingBoxSelectorTypeUrlTest
import app.SingBoxSelectorState
import app.SupportedSingBoxSelectorTypes
import app.nextAvailableSelectorId
import app.selectableManagedOutbounds
import app.selectorRegexMemberTags
import engine.singbox.SingBoxUnsigned16Max
import engine.singbox.isNonNegativeSingBoxDuration
import engine.singbox.isSingBoxDurationNotGreaterThan
import engine.singbox.singBoxDurationNanosOrNull
import java.net.URI

internal fun selectorTargetChoices(
    state: AppState,
    selectorId: Int = 0,
): List<SelectorTarget> = buildSelectorTargets(
    selectableManagedOutbounds(
        state = state,
        excludedTag = state.selectors.firstOrNull { selector -> selector.id == selectorId }?.tag.orEmpty(),
        excludedSelectorId = selectorId,
        includeGlobalSelector = false,
        // Member order determines the fallback when the selector has no explicit default.
        orderByGroup = false,
    ),
)

internal fun AppState.selectorDisplayTargets(targets: List<SelectorTarget>): List<SelectorTarget> {
    val groupOrder = outboundGroups.withIndex().associate { [index, group] -> group.id to index }
    val orderByTag = outbounds.associate { it.tag to groupOrder[it.groupId] }
    return targets.sortedWith(compareBy(SelectorTarget::kind, { orderByTag[it.tag] }))
}

internal fun selectorCardMemberCount(memberTags: Iterable<String>): Int = memberTags.count()

internal fun selectorCardMemberCount(
    state: AppState,
    selector: SingBoxSelectorState,
): Int {
    if (selector.nodeNameRegex.isNotBlank()) return state.selectorRegexMemberTags(selector).size
    val targets = selectorTargetChoices(state = state, selectorId = selector.id)
    return selectorEffectiveMemberTags(
        state = state,
        memberReferences = selector.outbounds,
        targets = targets,
    ).size
}

internal fun selectorCustomSectionIndexOffset(managedSelectorCount: Int): Int =
    if (managedSelectorCount > 0) managedSelectorCount + 2 else 1

internal fun isSelectorReorderEnabled(
    query: String,
    selectorCount: Int,
): Boolean = query.isBlank() && selectorCount > 1

internal fun selectorDefaultMemberIndex(
    members: List<String>,
    default: String,
): Int = members.indexOf(default).coerceAtLeast(0)

internal fun AppState.withSavedSelector(
    draft: SingBoxSelectorState,
): AppState {
    val normalized = validateSelectorDraft(this, draft)
    val original = selectors.firstOrNull { selector -> selector.id == normalized.id }
    val saved = if (original == null) {
        normalized.copy(id = nextAvailableSelectorId())
    } else {
        normalized
    }
    return copy(
        selectors = if (original == null) {
            selectors + saved
        } else {
            selectors.map { selector ->
                if (selector.id == saved.id) saved else selector
            }
        },
        nextSelectorId = if (original == null) {
            maxOf(nextSelectorId, saved.id + 1)
        } else {
            nextSelectorId
        },
    )
}

internal fun validateSelectorDraft(
    state: AppState,
    draft: SingBoxSelectorState,
): SingBoxSelectorState {
    val type = draft.type.trim().lowercase()
    require(type in SupportedSingBoxSelectorTypes) { "Unsupported selector type" }
    val remarks = draft.remarks.trim()
    require(remarks.isNotEmpty()) { "Selector remarks are required" }

    val pattern = draft.nodeNameRegex.trim()
    require(pattern.isEmpty() || selectorTargetRegexOrNull(pattern) != null) { "Invalid node name regex" }
    val normalized: SingBoxSelectorState
    val members: List<String>
    if (pattern.isNotEmpty()) {
        val groupIds = state.outboundGroups.mapTo(mutableSetOf(), OutboundGroupState::id)
        normalized = draft.copy(
            outbounds = emptyList(),
            nodeNameRegex = pattern,
            matchOutboundGroupIds = draft.matchOutboundGroupIds?.filter(groupIds::contains)?.distinct(),
        )
        members = state.selectorRegexMemberTags(normalized)
    } else {
        val availableTargets = selectorTargetChoices(state = state, selectorId = draft.id)
        val requestedMembers = draft.outbounds
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()
        val memberReferences = availableTargets
            .map(SelectorTarget::reference)
            .filter(requestedMembers::contains)
        require(memberReferences.size == requestedMembers.size) {
            "Selector contains an unavailable outbound"
        }
        normalized = draft.copy(outbounds = memberReferences, nodeNameRegex = "", matchOutboundGroupIds = null)
        members = selectorEffectiveMemberTags(
            state = state,
            memberReferences = memberReferences,
            targets = availableTargets,
        )
        require(members.isNotEmpty()) { "Selector requires at least one outbound" }
    }
    return when (type) {
        SingBoxSelectorTypeSelector -> {
            val default = draft.default.trim().ifBlank { members.firstOrNull().orEmpty() }
            require(default.isEmpty() || default in members) { "Selector default must be a member" }
            normalized.copy(
                type = type,
                remarks = remarks,
                default = default,
            )
        }
        SingBoxSelectorTypeUrlTest -> {
            val url = draft.url.trim().ifBlank { DefaultSingBoxUrlTestUrl }
            val interval = effectiveUrlTestDuration(draft.interval, DefaultSingBoxUrlTestInterval)
            val idleTimeout = effectiveUrlTestDuration(draft.idleTimeout, DefaultSingBoxUrlTestIdleTimeout)
            val fallbackMaxDelay = draft.fallbackMaxDelay.trim()
            require(isValidUrlTestUrl(url)) { "URLTest URL is invalid" }
            require(isValidSingBoxDuration(interval)) { "URLTest interval is invalid" }
            require(draft.fallbackEnabled || draft.tolerance in 0..SingBoxUnsigned16Max) {
                "URLTest tolerance is invalid"
            }
            require(isValidSingBoxDuration(idleTimeout)) { "URLTest idle timeout is invalid" }
            require(isSingBoxDurationNotGreaterThan(interval, idleTimeout)) {
                "URLTest interval must not exceed idle timeout"
            }
            require(!draft.fallbackEnabled || fallbackMaxDelay.isEmpty() || isValidSingBoxDuration(fallbackMaxDelay)) {
                "URLTest fallback maximum delay is invalid"
            }
            normalized.copy(
                type = type,
                remarks = remarks,
                default = "",
                url = url,
                interval = interval,
                idleTimeout = idleTimeout,
                tolerance = draft.tolerance.takeIf { it in 0..SingBoxUnsigned16Max }
                    ?: DefaultSingBoxUrlTestTolerance,
                fallbackMaxDelay = fallbackMaxDelay,
            )
        }
        else -> error("Unreachable selector type")
    }
}

internal fun isValidUrlTestUrl(value: String): Boolean {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return false
    if (uri.scheme !in setOf("http", "https")) return false
    if (!uri.host.isNullOrBlank()) return true
    val authority = uri.rawAuthority?.substringAfterLast('@') ?: return false
    if (authority.any(Char::isWhitespace)) return false
    val host = when {
        authority.startsWith('[') -> authority.substringAfter('[').substringBefore(']')
        authority.count { it == ':' } <= 1 -> authority.substringBefore(':')
        else -> ""
    }
    return host.isNotBlank()
}

internal fun isValidSingBoxDuration(value: String): Boolean =
    isNonNegativeSingBoxDuration(value)

internal fun effectiveUrlTestDuration(value: String, defaultValue: String): String =
    value.trim().takeUnless { duration ->
        duration.isEmpty() || singBoxDurationNanosOrNull(duration)?.signum() == 0
    } ?: defaultValue
