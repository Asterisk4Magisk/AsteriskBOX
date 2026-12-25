// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.SingBoxDnsRuleLogicalModeAnd
import app.SingBoxDnsRuleState
import app.SingBoxDnsRuleTypeLogical
import app.SingBoxRouteResolveOptions
import app.SingBoxRouteRuleActionReject
import app.SingBoxRouteRuleActionResolve
import app.SingBoxRouteRuleActionRoute
import app.SingBoxRouteRuleLogicalModeAnd
import app.SingBoxRouteRuleState
import app.SingBoxRouteRuleTypeLogical
import engine.network.isCidrAddress
import engine.network.isIpAddress
import engine.singbox.singBoxRuleMatcherValueError
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal val DnsConfigurationMatchFields = setOf("dns_server_address", "dns_search_domain")
internal val DnsConfigurationServerTypes =
    setOf("local", "dhcp", "resolved", "tailscale", "openvpn", "openconnect")

// State uses the same tag=value1,value2 representation as existing address map matchers.
internal fun dnsConfigurationEntryTag(entry: String): String = entry.substringBefore('=').trim()

internal fun mapDnsConfigurationTags(values: List<String>, resolve: (String) -> String): List<String> =
    values.map { entry ->
        if ('=' in entry) resolve(dnsConfigurationEntryTag(entry)) + "=" + entry.substringAfter('=')
        else entry
    }

internal fun isDnsConfigurationEntry(field: String, entry: String): Boolean {
    val separator = entry.indexOf('=')
    if (separator <= 0 || separator == entry.lastIndex) return false
    if (dnsConfigurationEntryTag(entry).isBlank()) return false
    val values = entry.substring(separator + 1).split(',').map(String::trim)
    return values.all { value ->
        when (field) {
            "dns_server_address" -> '%' !in value && (isIpAddress(value) || isCidrAddress(value))
            // The core canonicalizes search domains, including trailing dots and case.
            "dns_search_domain" -> value.isNotEmpty() && value.none { it.isWhitespace() || it in "=/" }
            else -> false
        }
    }
}

internal fun JsonObjectBuilder.putDnsConfigurationMatch(field: String, entries: List<String>) {
    if (entries.isEmpty()) return
    require(entries.all { isDnsConfigurationEntry(field, it) }) { "Invalid $field mapping" }
    val valuesByTag = linkedMapOf<String, MutableList<String>>()
    entries.forEach { entry ->
        valuesByTag.getOrPut(dnsConfigurationEntryTag(entry)) { mutableListOf() }
            .addAll(entry.substringAfter('=').split(',').map(String::trim))
    }
    putJsonObject(field) {
        valuesByTag.forEach { [tag, values] ->
            putJsonArray(tag) { values.distinct().forEach(::add) }
        }
    }
}

internal fun parseRuleAddressMap(values: List<String>): Map<String, List<String>> =
    values
        .onEach { entry ->
            require(singBoxRuleMatcherValueError("network_interface_address", entry, "invalid") == null) {
                "Invalid rule interface address matcher"
            }
        }
        .mapNotNull { entry ->
            val separator = entry.indexOf('=')
            if (separator <= 0 || separator >= entry.lastIndex) return@mapNotNull null
            val name = entry.substring(0, separator).trim()
            val addresses = entry.substring(separator + 1)
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
            if (name.isEmpty() || addresses.isEmpty()) null else name to addresses
        }
        .groupBy(Pair<String, List<String>>::first, Pair<String, List<String>>::second)
        .mapValues { [_, addressLists] -> addressLists.flatten().distinct() }

// Use at editor transitions and save boundaries so hidden values cannot return or block validation.
internal fun SingBoxDnsRuleState.withoutInactiveFields(): SingBoxDnsRuleState {
    val matchRule = if (type == SingBoxDnsRuleTypeLogical) {
        copy(matches = emptyList(), ipVersion = "", network = emptyList())
    } else {
        copy(logicalMode = SingBoxDnsRuleLogicalModeAnd, logicalRules = emptyList())
    }
    val routeOptions = action in setOf("route", "evaluate", "route-options")
    val reject = action == "reject"
    val predefined = action == "predefined"
    return matchRule.copy(
        server = server.takeIf { action == "route" || action == "evaluate" }.orEmpty(),
        disableCache = routeOptions && disableCache,
        rewriteTtl = rewriteTtl.takeIf { routeOptions }.orEmpty(),
        timeout = timeout.takeIf { routeOptions }.orEmpty(),
        clientSubnet = clientSubnet.takeIf { routeOptions }.orEmpty(),
        rejectMethod = if (reject) rejectMethod else "default",
        noDrop = reject && rejectMethod != "drop" && noDrop,
        rcode = rcode.takeIf { predefined }.orEmpty(),
        answer = if (predefined) answer else emptyList(),
        ns = if (predefined) ns else emptyList(),
        extra = if (predefined) extra else emptyList(),
    )
}

internal fun SingBoxRouteRuleState.withoutInactiveFields(): SingBoxRouteRuleState {
    val matchRule = if (type == SingBoxRouteRuleTypeLogical) {
        // Starting from defaults also clears every ordinary matcher when new fields are added.
        SingBoxRouteRuleState(
            id = id,
            remarks = remarks,
            enabled = enabled,
            type = type,
            logicalMode = logicalMode,
            logicalRules = logicalRules,
            invert = invert,
            action = action,
            outbound = outbound,
            rejectMethod = rejectMethod,
            rejectNoDrop = rejectNoDrop,
        )
    } else {
        copy(logicalMode = SingBoxRouteRuleLogicalModeAnd, logicalRules = emptyList())
    }
    return matchRule.copy(
        outbound = outbound.takeIf { action == SingBoxRouteRuleActionRoute }.orEmpty(),
        rejectMethod = if (action == SingBoxRouteRuleActionReject) rejectMethod else "default",
        rejectNoDrop = action == SingBoxRouteRuleActionReject && rejectMethod != "drop" && rejectNoDrop,
        resolveOptions = if (action == SingBoxRouteRuleActionResolve) resolveOptions else SingBoxRouteResolveOptions(),
    )
}
