// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.AppState
import app.DefaultSingBoxUrlTestUrl
import app.OutboundState
import app.SingBoxSelectorState
import app.SingBoxSelectorTypeSelector
import app.SingBoxSelectorTypeUrlTest
import app.SupportedSingBoxEndpointTypes
import app.managedOutboundGroupSelectorTag
import engine.singbox.plugin.PluginOutbounds
import engine.singbox.plugin.xrayOnlyVlessFeatures
import features.dns.dnsServerDomainResolverRequired
import features.outbound.model.SupportedSingBoxProxyOutboundTypes
import features.selector.expandSelectorMemberReferences
import features.settings.isValidConnectionTestUrl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import utils.stringOrEmpty
import java.net.URI

internal data class SingBoxOutboundCompileResult(
    val endpoints: JsonArray,
    val outbounds: JsonArray,
    val availableTags: Set<String>,
)

internal object SingBoxOutboundCompiler {
    fun compile(appState: AppState, defaultDomainResolver: String?): SingBoxOutboundCompileResult {
        // Keep client DNS and direct traffic on ipv4_only while allowing IPv6 proxy servers.
        val serverResolver = if (!appState.enableIpv6 && defaultDomainResolver != null) {
            buildJsonObject {
                put("server", defaultDomainResolver)
                put("strategy", "prefer_ipv4")
            }
        } else null

        val endpoints = compileEndpoints(appState, serverResolver)
        val endpointTags = endpoints.map { it.stringOrEmpty("tag") }
        val outbounds = compileOutbounds(appState, endpointTags, serverResolver)
        return SingBoxOutboundCompileResult(
            endpoints = JsonArray(endpoints),
            outbounds = JsonArray(outbounds),
            availableTags = outbounds.mapTo(endpointTags.toMutableSet()) { it.stringOrEmpty("tag") },
        )
    }
}

private fun JsonObject.hasDialerOption(name: String): Boolean {
    val value = this[name] ?: return false
    return value !is JsonPrimitive || !value.contentOrNull.isNullOrEmpty()
}

private fun JsonObject.withServerResolver(resolver: JsonObject?, pluginProtocols: List<String>): JsonObject {
    if (resolver == null || hasDialerOption("domain_resolver") || hasDialerOption("detour")) return this

    fun isDomain(host: String): Boolean = host.isNotBlank() && dnsServerDomainResolverRequired(host)
    fun hasDomain(list: String, field: String): Boolean =
        (this[list] as? JsonArray)?.any { it is JsonObject && isDomain(it.stringOrEmpty(field)) } == true

    val server = stringOrEmpty("server")
    val resolveLocally = when (val type = stringOrEmpty("type")) {
        "wireguard" -> hasDomain("peers", "address")
        "openvpn-client" -> isDomain(server) || hasDomain("servers", "server")
        "openconnect" -> isDomain(runCatching { URI(server).host }.getOrNull().orEmpty())
        "tailscale" -> true // The control dialer resolves domains even with no explicit control URL.
        "masque-client" -> isDomain(server)
        in SupportedSingBoxProxyOutboundTypes -> isDomain(server) &&
            PluginOutbounds.requirementFor(type, pluginProtocols) { xrayOnlyVlessFeatures().isNotEmpty() } == null
        else -> false
    }
    return if (resolveLocally) updated("domain_resolver", resolver) else this
}

private fun compileOutbounds(
    appState: AppState,
    endpointTags: List<String>,
    serverResolver: JsonObject?,
): List<JsonObject> {
    val enabledGroups = appState.outboundGroups
        .filter { group -> group.enabled }
    val enabledGroupIds = enabledGroups.mapTo(mutableSetOf()) { group -> group.id }
    val groupDetours = enabledGroups.associate { group -> group.id to group.detour }
    val managedOutbounds = appState.outbounds
        .asSequence()
        .filter { outbound -> outbound.groupId in enabledGroupIds }
        .mapNotNull { outbound ->
            runCatching { parseSingBoxJson(outbound.json) }
                .getOrNull()
                ?.takeIf { parsed -> outbound.shouldRetainRawGroupedOutbound(parsed) }
                ?.let { parsed ->
                    outbound.groupId to JsonObject(
                        buildMap {
                            putAll(parsed.withCompatibleOutboundConfig())
                            put("type", JsonPrimitive(outbound.type))
                            put("tag", JsonPrimitive(outbound.tag))
                            outbound.inheritedGroupDetour(groupDetours[outbound.groupId].orEmpty(), parsed)
                                ?.let { detour -> put("detour", JsonPrimitive(detour)) }
                        },
                    )
                }
        }
        .distinctBy { [_, outbound] ->
            (outbound["tag"] as? JsonPrimitive)?.contentOrNull
        }
        .toList()
    val managedOutboundsByTag = managedOutbounds.associate { [_, outbound] ->
        outbound.stringOrEmpty("tag") to outbound
    }
    // Keep the originals for landing copies, which resolve through their detour.
    val outbounds = managedOutbounds.mapTo(mutableListOf()) { [_, outbound] ->
        outbound.withServerResolver(serverResolver, appState.pluginProtocols)
    }
    val outboundCandidates = outbounds.mapNotNull { outbound ->
        val tag = (outbound["tag"] as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        val type = (outbound["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        tag to type
    }
    val outboundCandidateTags = outboundCandidates.map { [tag, _] -> tag }
    val candidateTags = (outboundCandidateTags + endpointTags).distinct()
    val candidateSelectorTags = outboundCandidates
        .filter { [_, type] -> type == SingBoxSelectorTypeSelector }
        .map { [tag, _] -> tag }
    val candidateUrlTestTags = outboundCandidates
        .filter { [_, type] -> type == SingBoxSelectorTypeUrlTest }
        .map { [tag, _] -> tag }
    val groupedCandidateTags = (candidateSelectorTags + candidateUrlTestTags).toSet()
    val ordinaryCandidateTags = candidateTags.filterNot(groupedCandidateTags::contains)
    outbounds += buildJsonObject {
        put("type", "direct")
        put("tag", APP_DIRECT_OUTBOUND)
    }
    val membersByGroup = managedOutbounds.groupBy(
        keySelector = { [groupId, _] -> groupId },
        valueTransform = { [_, outbound] -> outbound.stringOrEmpty("tag") },
    )
    val managedGroupMembers = mutableMapOf<String, List<String>>()
    val landingTags = mutableMapOf<String, String>()
    val managedOutboundIds = appState.outbounds.associate { outbound -> outbound.tag to outbound.id }
    val landingTargets by lazy { appState.groupLandingTargets(managedOutboundsByTag) }
    enabledGroups.forEach { group ->
        val members = membersByGroup[group.id].orEmpty()
        if (members.isNotEmpty()) {
            val groupTag = managedOutboundGroupSelectorTag(group.id, group.name)
            val landingTag = group.landing.trim()
            val effectiveMembers = if (landingTag.isEmpty()) members else {
                val landing = requireNotNull(landingTargets[landingTag]) {
                    "Landing proxy for outbound group '${group.name}' is unavailable or unsupported"
                }
                members.map { member ->
                    appState.appendGroupLanding(landing, member, managedOutboundIds.getValue(member), outbounds).also { tag ->
                        if (tag != member) landingTags[member] = tag
                    }
                }
            }
            outbounds += buildSelectorOutbound(
                tag = groupTag,
                members = effectiveMembers,
                default = appState.selectorDefault(
                    selectorTag = groupTag,
                    members = effectiveMembers,
                    fallback = effectiveMembers.first(),
                    landingTags = landingTags,
                ),
                interruptExistConnections = true,
            )
            managedGroupMembers[groupTag] = members
        }
    }
    val managedGroupTags = managedGroupMembers.keys.toList()
    val managedSelectors = appState.selectors
        .distinctBy { selector -> selector.id }
        .filter { selector ->
            selector.type == SingBoxSelectorTypeSelector ||
                selector.type == SingBoxSelectorTypeUrlTest
        }
    val baseAvailableCustomMembers = (
        managedGroupTags +
            candidateSelectorTags +
            candidateUrlTestTags +
            APP_DIRECT_OUTBOUND +
            APP_GLOBAL_SELECTOR +
            ordinaryCandidateTags +
            landingTags.values
        ).distinct()
    val emittableManagedSelectorTags = mutableSetOf<String>()
    while (
        managedSelectors
            .filterNot { selector -> selector.tag in emittableManagedSelectorTags }
            .any { selector ->
                val availableMembers = baseAvailableCustomMembers +
                    emittableManagedSelectorTags
                val canEmit = expandSelectorMemberReferences(
                    references = selector.outbounds,
                    availableMemberTags = availableMembers,
                    groups = managedGroupMembers,
                    landingTags = landingTags,
                ).any { member -> member != selector.tag }
                if (canEmit) emittableManagedSelectorTags += selector.tag
                canEmit
            }
    ) {
        // Resolve selectors from concrete members outward until no more are emit-able.
    }
    val emittableSelectors = managedSelectors.filter { it.tag in emittableManagedSelectorTags }
    val globalSelectorMembers = (
        listOf(APP_DIRECT_OUTBOUND) +
            managedGroupTags +
            emittableSelectors.map(SingBoxSelectorState::tag) +
            endpointTags
        ).distinct()
    // Keep the existing type order inside custom selectors, where it can determine failover priority.
    val [customSelectors, customUrlTests] = emittableSelectors.partition { it.type == SingBoxSelectorTypeSelector }
    val availableCustomMembers = (
        managedGroupTags +
            customSelectors.map(SingBoxSelectorState::tag) +
            candidateSelectorTags +
            customUrlTests.map(SingBoxSelectorState::tag) +
            candidateUrlTestTags +
            APP_DIRECT_OUTBOUND +
            APP_GLOBAL_SELECTOR +
            ordinaryCandidateTags +
            landingTags.values
        ).distinct()
    emittableSelectors.forEach { selector ->
        val members = expandSelectorMemberReferences(
            references = selector.outbounds,
            availableMemberTags = availableCustomMembers,
            groups = managedGroupMembers,
            landingTags = landingTags,
        ).filter { member -> member != selector.tag }
        if (members.isNotEmpty()) {
            when (selector.type) {
                SingBoxSelectorTypeSelector -> {
                    outbounds += buildSelectorOutbound(
                        tag = selector.tag,
                        members = members,
                        default = appState.selectorDefault(
                            selectorTag = selector.tag,
                            members = members,
                            fallback = selector.default.trim()
                                .availableSelectorMember(members, landingTags) ?: members.first(),
                            landingTags = landingTags,
                        ),
                        interruptExistConnections = selector.interruptExistConnections,
                    )
                }
                SingBoxSelectorTypeUrlTest -> {
                    outbounds += buildUrlTestOutbound(
                        selector = selector,
                        members = members,
                        appState = appState,
                    )
                }
            }
        }
    }
    outbounds += buildSelectorOutbound(
        tag = APP_GLOBAL_SELECTOR,
        members = globalSelectorMembers,
        default = appState.selectorDefault(
            selectorTag = APP_GLOBAL_SELECTOR,
            members = globalSelectorMembers,
            fallback = globalSelectorMembers.first(),
        ),
        interruptExistConnections = true,
    )
    return outbounds
}

private fun OutboundState.shouldRetainRawGroupedOutbound(parsed: JsonObject): Boolean {
    if (
        type != SingBoxSelectorTypeSelector &&
        type != SingBoxSelectorTypeUrlTest
    ) {
        return true
    }
    // Malformed shapes stay on the existing compiler/validation path. Only cleanup's [] is silent.
    val members = parsed["outbounds"] as? JsonArray ?: return true
    return members.isNotEmpty()
}

private fun AppState.selectorDefault(
    selectorTag: String,
    members: List<String>,
    fallback: String,
    landingTags: Map<String, String> = emptyMap(),
): String = selectorSelections[selectorTag]
    ?.availableSelectorMember(members, landingTags)
    ?: fallback

private fun String.availableSelectorMember(members: List<String>, landingTags: Map<String, String>): String? =
    takeIf(members::contains) ?: landingTags[this]?.takeIf(members::contains)

internal fun buildSelectorOutbound(
    tag: String,
    members: List<String>,
    default: String,
    interruptExistConnections: Boolean,
): JsonObject = buildJsonObject {
    put("type", "selector")
    put("tag", tag)
    putJsonArray("outbounds") {
        members.forEach(::add)
    }
    put("default", default)
    put("interrupt_exist_connections", interruptExistConnections)
}

internal fun buildUrlTestOutbound(
    selector: SingBoxSelectorState,
    members: List<String>,
    appState: AppState,
): JsonObject = buildJsonObject {
    put("type", SingBoxSelectorTypeUrlTest)
    put("tag", selector.tag)
    putJsonArray("outbounds") {
        members.forEach(::add)
    }
    // A blank per-group URL falls back to the global connection-test URL
    // when that one is a valid HTTP(S) URL, else to the built-in default.
    val effectiveUrl = selector.url.trim()
        .takeIf(String::isNotEmpty)
        ?: appState.connectionTestUrl.trim().takeIf(::isValidConnectionTestUrl)
        ?: DefaultSingBoxUrlTestUrl
    put("url", effectiveUrl)
    put("interval", selector.interval.trim())
    if (!selector.fallbackEnabled) {
        put("tolerance", selector.tolerance)
    }
    put("idle_timeout", selector.idleTimeout.trim())
    put("interrupt_exist_connections", selector.interruptExistConnections)
    if (selector.fallbackEnabled) {
        putJsonObject("fallback") {
            put("enabled", true)
            selector.fallbackMaxDelay.trim().takeIf(String::isNotEmpty)?.let { maxDelay ->
                put("max_delay", maxDelay)
            }
        }
    }
}

private fun compileEndpoints(appState: AppState, serverResolver: JsonObject?): List<JsonObject> =
    appState.endpoints
        .asSequence()
        .filter { endpoint -> endpoint.type in SupportedSingBoxEndpointTypes }
        .mapNotNull { endpoint ->
            runCatching { parseSingBoxJson(endpoint.json) }
                .getOrNull()
                ?.let { parsed ->
                    JsonObject(
                        buildMap {
                            putAll(parsed)
                            put("type", JsonPrimitive(endpoint.type))
                            put("tag", JsonPrimitive(endpoint.tag))
                        },
                    ).withServerResolver(serverResolver, appState.pluginProtocols)
                }
        }
        .distinctBy { endpoint ->
            (endpoint["tag"] as? JsonPrimitive)?.contentOrNull
        }
        .toList()
