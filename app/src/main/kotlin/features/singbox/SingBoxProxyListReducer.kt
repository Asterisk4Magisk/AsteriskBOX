// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import app.modes.SingBoxModeDirect
import app.modes.SingBoxModeRule
import app.modes.SingBoxProxyGroupLayoutExpandable
import app.modes.SingBoxProxyLayoutAuto
import app.modes.SingBoxProxyLayoutDouble
import app.AppState
import app.ManagedTagKind
import app.managedOutboundGroupLandingTag
import app.managedTagIdentityOrNull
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
import engine.singbox.runtime.SingBoxProxyNode
import engine.singbox.runtime.delayTestLeaf
import features.proxy.ProxyLocateTarget
import features.proxy.proxyNodeTarget

internal enum class SingBoxProxyContentState {
    ServiceStopped,
    Loading,
    Empty,
    Ready,
}

internal fun resolveSingBoxProxyContentState(
    serviceRunning: Boolean,
    hasProxyGroups: Boolean,
    refreshing: Boolean,
): SingBoxProxyContentState = when {
    !serviceRunning -> SingBoxProxyContentState.ServiceStopped
    hasProxyGroups -> SingBoxProxyContentState.Ready
    refreshing -> SingBoxProxyContentState.Loading
    else -> SingBoxProxyContentState.Empty
}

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
}

internal data class HomeOutbound(val group: String?, val node: String?, val testableNode: String? = null)

internal fun SingBoxProxiesState.homeOutbound(mode: Int, routeFinal: String): HomeOutbound {
    if (mode == SingBoxModeDirect) return HomeOutbound(null, APP_DIRECT_OUTBOUND)
    // Match the route compiler's fallback when the configured outbound is no longer available.
    val target = routeFinal.trim().takeIf { tag ->
        mode == SingBoxModeRule && tag.isNotEmpty() && hasRouteTarget(tag)
    } ?: APP_GLOBAL_SELECTOR
    val group = groups.firstOrNull { it.name == target }
    val node = if (group == null && target == APP_GLOBAL_SELECTOR) null else delayTestLeaf(target)
    val testable = node?.takeIf { it != APP_DIRECT_OUTBOUND && it != APP_GLOBAL_SELECTOR && it in nodeByName }
    return HomeOutbound(group?.name, node, testable)
}

private fun SingBoxProxiesState.hasRouteTarget(tag: String): Boolean {
    if (tag == APP_DIRECT_OUTBOUND || tag in nodeByName || groups.any { it.name == tag }) return true
    // A landing replaces the member in the group, but route.final can still address the original
    // outbound. Only tags actually listed by the command API support a URL test.
    val identity = managedTagIdentityOrNull(tag) ?: return false
    return identity.kind == ManagedTagKind.OUTBOUND && identity.id != null &&
        managedOutboundGroupLandingTag(identity.id) in nodeByName
}

/**
 * Follows the global selector down through nested groups to the node that
 * actually carries traffic. The runtime names nodes by their managed tag.
 */
internal fun activeSingBoxNodeTag(proxies: SingBoxProxiesState): String? {
    val groups = proxies.groups
    val root = groups.firstOrNull { group -> group.name == APP_GLOBAL_SELECTOR } ?: groups.firstOrNull()
    var name = root?.now?.takeIf { it.isNotBlank() } ?: return null
    // Nesting is shallow, so a linear lookup per level beats building a map on every snapshot;
    // the hop limit stops a selector cycle.
    repeat(groups.size) {
        val group = groups.firstOrNull { candidate -> candidate.name == name } ?: return name
        val next = group.now.takeIf { it.isNotBlank() && it != name } ?: return name
        name = next
    }
    return name
}

internal fun prioritizeGlobalSingBoxProxyGroup(
    proxies: SingBoxProxiesState,
): SingBoxProxiesState {
    val [globalSelector, remainingGroups] = proxies.groups.partition { group ->
        group.name == APP_GLOBAL_SELECTOR
    }
    return proxies.copy(groups = globalSelector + remainingGroups)
}

// The command API identifies members by tag. Display labels can collide across subscriptions.
internal fun resolveJumpTargetProxyGroup(
    tag: String,
    visibleGroupsByName: Map<String, SingBoxProxyGroup>,
): SingBoxProxyGroup? = visibleGroupsByName[tag]?.takeUnless { it.hidden }

private fun SingBoxProxyGroup.matchesQuery(keyword: String): Boolean =
    displayName.contains(keyword, ignoreCase = true) || name.contains(keyword, ignoreCase = true)

private fun matchesSingBoxProxyNodeQuery(
    node: SingBoxProxyNode,
    keyword: String,
    displayNames: Map<String, String>,
    protocolTypes: Map<String, String>,
): Boolean {
    val protocol = protocolTypes[node.name] ?: node.type
    return node.name.contains(keyword, ignoreCase = true) ||
        displayNames[node.name]?.contains(keyword, ignoreCase = true) == true ||
        protocol.contains(keyword, ignoreCase = true) ||
        protocol.displaySingBoxProtocolName().contains(keyword, ignoreCase = true)
}

internal fun shouldClearSearchForProxyGroupJump(
    groupLayout: Int,
    query: String,
    targetGroup: SingBoxProxyGroup,
    targetNodeName: String?,
    visibleProxies: SingBoxProxiesState,
    displayNames: Map<String, String>,
    protocolTypes: Map<String, String>,
): Boolean {
    val keyword = query.trim()
    if (keyword.isEmpty()) return false
    val expandable = groupLayout == SingBoxProxyGroupLayoutExpandable
    if (expandable && targetGroup.matchesQuery(keyword)) return false
    if (targetGroup.all.isEmpty()) return expandable
    val hasSelection = targetNodeName != null && targetNodeName in targetGroup.all
    return targetGroup.all.none { member ->
        (!hasSelection || member == targetNodeName) &&
            matchesSingBoxProxyNodeQuery(visibleProxies.node(member), keyword, displayNames, protocolTypes)
    }
}

internal fun resolveExpandableProxyLocateTarget(
    sections: List<SingBoxProxyGroupSection>,
    targetGroupName: String,
    currentNodeName: String?,
    columns: Int,
    isExpanded: (SingBoxProxyGroup) -> Boolean,
): ProxyLocateTarget? {
    var itemIndex = 0
    for ([group, nodes] in sections) {
        if (group.name == targetGroupName) {
            val nodeIndex = currentNodeName
                ?.takeIf(String::isNotBlank)
                ?.let { name -> nodes.indexOf(name) }
                ?: -1
            return if (nodeIndex >= 0 && isExpanded(group)) {
                proxyNodeTarget(itemIndex + 1, nodeIndex, columns, nodes[nodeIndex])
            } else {
                ProxyLocateTarget(itemIndex, itemIndex, null)
            }
        }
        itemIndex += 1 + if (isExpanded(group)) nodes.size.coerceAtLeast(1) else 0
    }
    return null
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
    sortProxies: SingBoxProxiesState = proxies,
): List<String> {
    val keyword = query.trim()
    val members = group?.all ?: return emptyList()
    val filtered = if (keyword.isEmpty()) members else members.filter { name ->
        matchesSingBoxProxyNodeQuery(proxies.node(name), keyword, displayNames, protocolTypes)
    }
    return filtered.sortSingBoxProxyNodeNames(
        proxies = sortProxies,
        sort = resolveSingBoxProxySort(sort),
        displayNames = displayNames,
        testingBaselines = testingBaselines,
        failedNodes = failedNodes,
    )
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
    sortProxies: SingBoxProxiesState = proxies,
): List<SingBoxProxyGroupSection> {
    val keyword = query.trim()
    return proxies.groups.mapNotNull { group ->
        val matchesGroup = group.matchesQuery(keyword)
        val nodes = reduceSingBoxProxyNodeNames(
            group = group,
            sortProxies = sortProxies,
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
