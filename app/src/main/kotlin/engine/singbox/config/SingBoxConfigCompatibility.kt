// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.AppState
import app.SingBoxRouteRuleState
import app.SingBoxRouteRuleTypeLogical
import app.withReplacedManagedTag
import engine.network.DefaultFakeIpIpv4Pool
import engine.network.withoutIpv6FakeIpPool
import engine.singbox.DefaultSingBoxDnsServers
import features.dns.ManagedFakeIpDnsTag
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import utils.stringOrEmpty

// Retire each conversion once supported profiles, backups and imports no longer supply its old format.
internal fun JsonObject.withCompatibleOutboundConfig(): JsonObject =
    normalizedOutboundOptions().withoutLegacyPacketEncoding()

internal fun JsonObject.normalizedOutboundOptions(): JsonObject =
    normalizedOutboundTlsFragment().normalizedNaiveReceiveWindow().withoutObsoleteSudokuOptions()

private val ObsoleteSudokuFields = setOf(
    "padding_min", "padding_max", "custom_table", "disable_http_mask", "path_root", "private_key",
)

internal fun JsonObject.withoutObsoleteSudokuOptions(): JsonObject {
    if (stringOrEmpty("type") != "sudoku") return this
    val current = JsonObject(filterKeys { it !in ObsoleteSudokuFields && !it.startsWith("http_mask_") })
    val mask = current["httpmask"] as? JsonObject ?: return current
    if ("multiplex" !in mask) return current
    return current.updated("httpmask", JsonObject(mask - "multiplex").takeIf { it.isNotEmpty() })
}

private fun JsonObject.normalizedNaiveReceiveWindow(): JsonObject {
    val legacy = this["quic_session_receive_window"] ?: return this
    if (stringOrEmpty("type") != "naive") return this
    val current = updated("quic_session_receive_window", null)
    // Match sing-box: only QUIC used this alias, and an explicit connection window wins.
    val connectionWindow = this["connection_receive_window"]
    return if (this["quic"] == JsonPrimitive(true) && (connectionWindow == null || connectionWindow == JsonNull)) {
        current.updated("connection_receive_window", legacy)
    } else {
        current
    }
}

/**
 * sing-box 1.15.0-beta.2 replaced two TLS booleans with a single fragment method.
 * OpenVPN's top-level "fragment" is an unrelated integer.
 */
private fun JsonObject.normalizedOutboundTlsFragment(): JsonObject {
    val tls = this["tls"] as? JsonObject ?: return this
    val fragment = tls["fragment"]
    val recordFragment = tls["record_fragment"]
    if (fragment == null && recordFragment == null) return this
    val fragmentMethod = when (fragment) {
        JsonPrimitive(true) -> JsonPrimitive("segment")
        JsonPrimitive(false), JsonPrimitive("") -> null
        else -> fragment
    }
    val normalized = when (recordFragment) {
        null, JsonPrimitive(false) -> fragmentMethod
        JsonPrimitive(true) -> {
            // Prefer TLS record splitting when both legacy booleans were enabled.
            require(fragmentMethod == null || fragment == JsonPrimitive(true)) {
                "fragment and record_fragment are mutually exclusive"
            }
            JsonPrimitive("record")
        }
        else -> throw IllegalArgumentException("record_fragment must be a boolean")
    }
    if (recordFragment == null && normalized === fragment) return this
    return updated("tls", tls.updated("record_fragment", null).updated("fragment", normalized))
}

// Older imports stored "none". Since AsteriskBOX 1.2.2 an explicit "" disables VLESS encapsulation.
private fun JsonObject.withoutLegacyPacketEncoding(): JsonObject =
    if (stringOrEmpty("packet_encoding").trim().equals("none", ignoreCase = true)) {
        updated("packet_encoding", null)
    } else {
        this
    }

/** AsteriskBOX 1.1.20 moved FakeIP from the DNS server list to a dedicated IPv4 setting. */
internal fun AppState.withIpv4FakeIpSettings(): AppState {
    val legacyServers = dnsServers.filter { it.type == "fakeip" }
    if (legacyServers.isEmpty()) {
        val pool = dnsFakeIpRange.withoutIpv6FakeIpPool()
        return if (pool == dnsFakeIpRange) this else copy(dnsFakeIpRange = pool)
    }
    val legacy = legacyServers.first()
    val pool = if (legacyServers.any { it.inet6Range.isNotBlank() || ':' in it.inet4Range }) {
        DefaultFakeIpIpv4Pool
    } else {
        // An empty old field used this default, independently of the new-install default.
        legacy.inet4Range.ifBlank { "198.18.0.1/16" }
    }
    var updated = this
    legacyServers.forEach { server ->
        updated = updated.withReplacedManagedTag(server.tag, ManagedFakeIpDnsTag)
    }
    val realServers = updated.dnsServers.filterNot { it.type == "fakeip" }.ifEmpty {
        // Avoid reusing an ID that an existing legacy reference may still contain.
        DefaultSingBoxDnsServers.mapIndexed { index, server ->
            server.copy(id = nextDnsServerId + index)
        }
    }
    val defaultServer = realServers.first().tag
    return updated.copy(
        enableFakeIp = true,
        dnsFakeIpRange = pool,
        dnsServers = realServers,
        nextDnsServerId = maxOf(nextDnsServerId, realServers.maxOf { it.id } + 1),
        dnsFinal = updated.dnsFinal.takeUnless { it == ManagedFakeIpDnsTag } ?: defaultServer,
        routeDefaultDomainResolver = updated.routeDefaultDomainResolver
            .takeUnless { it == ManagedFakeIpDnsTag } ?: defaultServer,
    )
}

/** Before AsteriskBOX 1.1.11, user rules could match the app-managed clash_mode. */
internal fun SingBoxRouteRuleState.hasLegacyRouteModeMatcher(): Boolean =
    if (type == SingBoxRouteRuleTypeLogical) {
        logicalRules.any { it.enabled && it.hasLegacyRouteModeMatcher() }
    } else {
        clashMode.isNotBlank()
    }

// Check the original children before clearing matchers so a rule cannot silently match more traffic.
internal fun SingBoxRouteRuleState.withoutLegacyRouteModeMatcher(): SingBoxRouteRuleState {
    val keepEnabled = enabled && !hasLegacyRouteModeMatcher()
    if (keepEnabled == enabled && clashMode.isEmpty()) return this
    return copy(enabled = keepEnabled, clashMode = "")
}
