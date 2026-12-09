// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import app.modes.SingBoxProxyLayoutAuto
import app.modes.SingBoxProxyLayoutDouble
import app.AppState
import app.activeNativeRoutingGroup
import app.selectedRoutingGroup
import app.managedOutboundGroupSelectorTag
import app.isManagedSingBoxTag
import engine.singbox.config.parseSingBoxJson
import engine.singbox.config.builtInPolicyGroupTags
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import utils.stringOrNull
import app.modes.SingBoxProxyLayoutMultiple
import app.modes.SingBoxProxyLayoutSingle
import app.modes.SingBoxProxySortDefault
import app.modes.SingBoxProxySortDelay
import app.modes.SingBoxProxySortName
import app.selectableManagedOutbounds
import app.outboundSelectionTag
import engine.singbox.config.APP_DIRECT_OUTBOUND
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.runtime.SingBoxProxiesState
import engine.singbox.runtime.SingBoxProxyGroup

internal enum class SingBoxProxyDelayStatus {
    NotTested,
    Testing,
    Measured,
    Failed,
}

internal fun singBoxProxyNodeGridItemKey(name: String, index: Int, delaySortEnabled: Boolean, groupName: String): String =
    if (delaySortEnabled) "delay-slot:${groupName.length}:$groupName:$index" else "node:${groupName.length}:$groupName:$name"

internal fun resolveSingBoxProxyDelayStatus(
    nodeName: String,
    delay: Int?,
    delayUpdatedAtEpochSeconds: Long?,
    testingBaselines: Map<String, Long>,
    failedNodes: Set<String>,
): SingBoxProxyDelayStatus {
    val testingBaseline = testingBaselines[nodeName]
    val hasFreshMeasuredDelay =
        delay != null &&
            delay >= 0 &&
            delayUpdatedAtEpochSeconds != null &&
            testingBaseline != null &&
            delayUpdatedAtEpochSeconds > testingBaseline
    return when {
        hasFreshMeasuredDelay -> SingBoxProxyDelayStatus.Measured
        testingBaseline != null -> SingBoxProxyDelayStatus.Testing
        nodeName in failedNodes -> SingBoxProxyDelayStatus.Failed
        delay != null && delay >= 0 -> SingBoxProxyDelayStatus.Measured
        delay != null -> SingBoxProxyDelayStatus.Failed
        else -> SingBoxProxyDelayStatus.NotTested
    }
}

/**
 * Resolves any managed tag (node, group, selector, direct) to the name the
 * user sees, so a selector that points at a group still reads as a name.
 */
internal fun managedOutboundAlias(state: AppState, tag: String?): String? {
    if (tag.isNullOrBlank()) return null
    // Direct/global carry their tag as label; callers substitute a localized
    // name for those two, so never return the raw tag here.
    if (tag == APP_DIRECT_OUTBOUND || tag == APP_GLOBAL_SELECTOR) return null
    val outboundTag = state.outboundSelectionTag(tag)
    return selectableManagedOutbounds(state)
        .firstOrNull { choice -> choice.tag == outboundTag }
        ?.label
        ?.takeIf { label -> label.isNotBlank() }
        // Imported native profiles keep their original runtime tags. Unlike a
        // managed identifier, a native tag is already the user-visible name.
        ?: tag.takeUnless(::isManagedSingBoxTag)
}

/** Rule mode has a fallback outbound, not necessarily the app's global selector. */
internal fun homeRuleFallbackTag(state: AppState): String? {
    val profile = state.activeNativeRoutingGroup()
    if (profile != null) {
        val root = runCatching { parseSingBoxJson(profile.fullRoutingConfig) }.getOrNull() ?: return null
        val route = root["route"] as? JsonObject
        return route?.stringOrNull("final")?.takeIf(String::isNotBlank)
            ?: listOf("outbounds", "endpoints").asSequence()
                .flatMap { key -> (root[key] as? JsonArray).orEmpty().asSequence() }
                .filterIsInstance<JsonObject>()
                .mapNotNull { it.stringOrNull("tag")?.takeIf(String::isNotBlank) }
                .firstOrNull()
    }
    val selected = state.selectedRoutingGroup()
    if (selected != null && !selected.fullConfigImport) {
        return managedOutboundGroupSelectorTag(selected.id, selected.name)
    }
    if (builtInPolicyGroupTags(state).isNotEmpty()) {
        return if (selected != null) "手动选择" else
            state.routeFinal.takeIf { it.isNotBlank() && it != APP_GLOBAL_SELECTOR } ?: "手动选择"
    }
    return null
}

/**
 * Follows the global selector down through nested groups to the node that
 * actually carries traffic. The runtime names nodes by their managed tag.
 */
internal fun activeSingBoxNodeTag(
    proxies: SingBoxProxiesState,
    preferredRootTag: String? = null,
): String? {
    val groups = proxies.groups
    val preferred = preferredRootTag?.takeIf(String::isNotBlank)
    val preferredGroup = groups.firstOrNull { it.name == preferred }
    if (preferred != null && preferredGroup == null &&
        (preferred in proxies.nodeByName || proxies.nodes.any { it.name == preferred })) {
        return preferred
    }
    val root = preferredGroup ?: groups.firstOrNull { it.name == APP_GLOBAL_SELECTOR } ?: groups.firstOrNull()
    var name = root?.now?.takeIf(String::isNotBlank) ?: return null
    // Follow nested selectors and URLTest groups using the running core snapshot.
    val visited = mutableSetOf(root.name)
    while (visited.add(name)) {
        val group = groups.firstOrNull { it.name == name } ?: return name
        name = group.now.takeIf(String::isNotBlank) ?: return null
    }
    return null
}

internal fun prioritizeGlobalSingBoxProxyGroup(
    proxies: SingBoxProxiesState,
): SingBoxProxiesState {
    val (globalSelector, remainingGroups) = proxies.groups.partition { group ->
        group.name == APP_GLOBAL_SELECTOR
    }
    return proxies.copy(groups = globalSelector + remainingGroups)
}

internal fun reduceSingBoxProxyNodeNames(
    group: SingBoxProxyGroup?,
    proxies: SingBoxProxiesState,
    query: String,
    sort: Int,
    displayNames: Map<String, String> = emptyMap(),
    testingBaselines: Map<String, Long> = emptyMap(),
    failedNodes: Set<String> = emptySet(),
    protocolTypes: Map<String, String> = emptyMap(),
): List<String> {
    val keyword = query.trim()
    return group?.all
        ?.filter { nodeName ->
            val node = proxies.node(nodeName)
            val protocolType = protocolTypes[nodeName] ?: node.type
            val displayType = protocolType.displaySingBoxProtocolName()
            keyword.isEmpty() ||
                node.name.contains(keyword, ignoreCase = true) ||
                displayNames[nodeName]?.contains(keyword, ignoreCase = true) == true ||
                protocolType.contains(keyword, ignoreCase = true) ||
                displayType.contains(keyword, ignoreCase = true)
        }
        ?.sortSingBoxProxyNodeNames(
            proxies = proxies,
            sort = resolveSingBoxProxySort(sort),
            displayNames = displayNames,
            testingBaselines = testingBaselines,
            failedNodes = failedNodes,
        )
        .orEmpty()
}

internal data class SingBoxProxyGroupSection(
    val group: SingBoxProxyGroup,
    val nodes: List<String>,
)

internal fun reduceSingBoxProxyGroupSections(
    proxies: SingBoxProxiesState,
    query: String,
    sort: Int,
    displayNamesForGroup: (SingBoxProxyGroup) -> Map<String, String>,
    testingBaselines: Map<String, Long>,
    failedNodes: Set<String>,
    protocolTypes: Map<String, String> = emptyMap(),
): List<SingBoxProxyGroupSection> {
    val keyword = query.trim()
    return proxies.groups.mapNotNull { group ->
        val matchesGroup = group.displayName.contains(keyword, ignoreCase = true) ||
            group.name.contains(keyword, ignoreCase = true)
        val nodes = reduceSingBoxProxyNodeNames(
            group = group,
            proxies = proxies,
            query = if (matchesGroup) "" else keyword,
            sort = sort,
            displayNames = displayNamesForGroup(group),
            testingBaselines = testingBaselines,
            failedNodes = failedNodes,
            protocolTypes = protocolTypes,
        )
        if (matchesGroup || nodes.isNotEmpty()) SingBoxProxyGroupSection(group, nodes) else null
    }
}

internal fun resolveSingBoxProxyLayout(layout: Int, isWideScreen: Boolean): Int {
    return when (layout) {
        SingBoxProxyLayoutSingle, SingBoxProxyLayoutDouble, SingBoxProxyLayoutMultiple -> layout
        SingBoxProxyLayoutAuto -> if (isWideScreen) SingBoxProxyLayoutMultiple else SingBoxProxyLayoutDouble
        else -> if (isWideScreen) SingBoxProxyLayoutMultiple else SingBoxProxyLayoutDouble
    }
}

internal fun resolveSingBoxProxyColumns(layout: Int): Int {
    return when (layout) {
        SingBoxProxyLayoutSingle -> 1
        SingBoxProxyLayoutMultiple -> 3
        else -> 2
    }
}

internal fun resolveSingBoxProxySort(sort: Int): Int {
    return when (sort) {
        SingBoxProxySortName, SingBoxProxySortDelay -> sort
        else -> SingBoxProxySortDefault
    }
}

internal fun isSingBoxProxyNodeCurrent(
    group: SingBoxProxyGroup,
    nodeName: String,
    pendingSelections: Map<String, String>,
): Boolean {
    return (pendingSelections[group.name] ?: group.now) == nodeName
}

internal data class SingBoxProxySelectionBehavior(
    val canSelect: Boolean,
    val cardEnabled: Boolean,
)

internal fun resolveSingBoxProxySelectionBehavior(
    group: SingBoxProxyGroup,
    runtimeAvailable: Boolean,
): SingBoxProxySelectionBehavior {
    return when (group.type.normalizedSingBoxGroupType()) {
        "select", "selector", "fallback" -> SingBoxProxySelectionBehavior(
            canSelect = true,
            cardEnabled = runtimeAvailable,
        )
        "urltest" -> SingBoxProxySelectionBehavior(
            canSelect = false,
            cardEnabled = true,
        )
        else -> SingBoxProxySelectionBehavior(
            canSelect = false,
            cardEnabled = false,
        )
    }
}

internal fun isSingBoxProxyGroupSelectable(group: SingBoxProxyGroup): Boolean {
    return resolveSingBoxProxySelectionBehavior(
        group = group,
        runtimeAvailable = true,
    ).canSelect
}

internal fun isSingBoxProxySelectionPersistent(group: SingBoxProxyGroup): Boolean {
    return when (group.type.normalizedSingBoxGroupType()) {
        "select", "selector" -> true
        else -> false
    }
}

private fun List<String>.sortSingBoxProxyNodeNames(
    proxies: SingBoxProxiesState,
    sort: Int,
    displayNames: Map<String, String>,
    testingBaselines: Map<String, Long>,
    failedNodes: Set<String>,
): List<String> {
    return when (sort) {
        SingBoxProxySortName -> sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { nodeName ->
                displayNames[nodeName] ?: proxies.node(nodeName).name
            },
        )
        SingBoxProxySortDelay -> sortedWith(
            compareBy<String> { nodeName ->
                val node = proxies.node(nodeName)
                // Command snapshots retain old delays while a new test is running.
                // Sort by the same effective result that the node card displays.
                when (resolveSingBoxProxyDelayStatus(
                    nodeName = nodeName,
                    delay = node.delay,
                    delayUpdatedAtEpochSeconds = node.delayUpdatedAtEpochSeconds,
                    testingBaselines = testingBaselines,
                    failedNodes = failedNodes,
                )) {
                    SingBoxProxyDelayStatus.Measured -> node.delay.toSingBoxProxyDelaySortValue()
                    SingBoxProxyDelayStatus.Testing -> {
                        if (node.delay != null && node.delay >= 0) {
                            node.delay.toSingBoxProxyDelaySortValue()
                        } else {
                            Int.MAX_VALUE
                        }
                    }
                    SingBoxProxyDelayStatus.Failed -> Int.MAX_VALUE - 1
                    SingBoxProxyDelayStatus.NotTested -> Int.MAX_VALUE
                }
            }.thenBy(String.CASE_INSENSITIVE_ORDER) { nodeName ->
                displayNames[nodeName] ?: proxies.node(nodeName).name
            },
        )
        else -> this
    }
}

private fun Int?.toSingBoxProxyDelaySortValue(): Int {
    return when {
        this == null -> Int.MAX_VALUE
        this < 0 -> Int.MAX_VALUE - 1
        else -> this
    }
}

private fun String.normalizedSingBoxGroupType(): String {
    return trim().lowercase().replace("-", "").replace("_", "").replace(" ", "")
}
