// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.AppState
import app.SingBoxRouteNetworkStrategies
import app.SingBoxRouteRuleActionReject
import app.SingBoxRouteRuleActionResolve
import app.SingBoxRouteRuleLogicalModeOr
import app.SingBoxRouteRuleState
import app.SingBoxRouteRuleTypeLogical
import app.modes.RunModeVpnService
import app.sanitizedRouteNetworkTypes
import engine.singbox.isNonNegativeSingBoxDuration
import engine.singbox.sanitizedSnifferProtocols
import engine.singbox.sanitizedSnifferTimeout
import features.resources.SingBoxRuleSetFileFormat
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import utils.putIfNotBlank

internal data class SingBoxManagedRuleSet(
    val tag: String,
    val path: String,
    val format: SingBoxRuleSetFileFormat,
    val remote: Remote?,
) {
    data class Remote(
        val url: String,
        val updateInterval: String,
        val detour: String?,
    )
}

internal object SingBoxRouteCompiler {
    fun compile(
        appState: AppState,
        runMode: Int,
        managedRuleSets: List<SingBoxManagedRuleSet>,
        availableOutboundTags: Set<String>,
        dnsEnabled: Boolean,
        defaultDomainResolver: String?,
    ): JsonObject {
        val vpn = runMode == RunModeVpnService
        val finalOutbound = resolveRouteFinal(appState, availableOutboundTags)
        val networkStrategy = appState.routeDefaultNetworkStrategy
            .trim()
            .lowercase()
            .takeIf(SingBoxRouteNetworkStrategies::contains)
            .orEmpty()
        val networkTypes = appState.routeDefaultNetworkTypes.sanitizedRouteNetworkTypes()
        val fallbackNetworkTypes =
            appState.routeDefaultFallbackNetworkTypes.sanitizedRouteNetworkTypes()
        val fallbackDelay = appState.routeDefaultFallbackDelay.trim()
        val managedRules = appState.routeRules
            .filter { it.enabled && !it.hasLegacyRouteModeMatcher() }
            // A named server is absent when local DNS is off. Never substitute another resolver.
            .filterNot { rule ->
                !dnsEnabled && rule.action == SingBoxRouteRuleActionResolve && rule.resolveOptions.server.isNotBlank()
            }
            .map(::compileManagedRouteRule)
        val injectedRules = buildList {
            if (appState.enableSniffer) {
                add(
                    buildJsonObject {
                        put("action", "sniff")
                        putJsonArray("sniffer") {
                            appState.snifferProtocols.sanitizedSnifferProtocols().forEach(::add)
                        }
                        put("timeout", appState.snifferTimeout.sanitizedSnifferTimeout())
                    },
                )
            }
            if (dnsEnabled) {
                add(
                    buildJsonObject {
                        put("port", 53)
                        put("action", "hijack-dns")
                    },
                )
            }
            add(
                buildJsonObject {
                    put("clash_mode", "Global")
                    put("action", "route")
                    put("outbound", APP_GLOBAL_SELECTOR)
                },
            )
            add(
                buildJsonObject {
                    put("clash_mode", "Direct")
                    put("action", "route")
                    put("outbound", APP_DIRECT_OUTBOUND)
                },
            )
        }
        return JsonObject(
            buildMap {
                if (managedRuleSets.isNotEmpty()) {
                    put("rule_set", JsonArray(managedRuleSets.map(::compileRuleSet)))
                }
                put("rules", JsonArray(injectedRules + managedRules))
                put("final", JsonPrimitive(finalOutbound))
                if (defaultDomainResolver != null) {
                    put("default_domain_resolver", JsonPrimitive(defaultDomainResolver))
                }
                if (vpn || appState.routeAutoDetectInterface) {
                    put("auto_detect_interface", JsonPrimitive(true))
                    if (!vpn && appState.routeOverrideAndroidVpn) {
                        put("override_android_vpn", JsonPrimitive(true))
                    }
                    if (networkStrategy.isNotEmpty()) {
                        put("default_network_strategy", JsonPrimitive(networkStrategy))
                    }
                    if (networkTypes.isNotEmpty()) {
                        put("default_network_type", JsonArray(networkTypes.map(::JsonPrimitive)))
                    }
                    if (networkStrategy == "fallback") {
                        if (fallbackNetworkTypes.isNotEmpty()) {
                            put(
                                "default_fallback_network_type",
                                JsonArray(fallbackNetworkTypes.map(::JsonPrimitive)),
                            )
                        }
                        if (
                            fallbackDelay.isNotEmpty() &&
                            isNonNegativeSingBoxDuration(fallbackDelay)
                        ) {
                            put("default_fallback_delay", JsonPrimitive(fallbackDelay))
                        }
                    }
                }
                if (appState.routeFindProcess) {
                    put("find_process", JsonPrimitive(true))
                }
            },
        )
    }
}

private fun compileRuleSet(ruleSet: SingBoxManagedRuleSet): JsonObject =
    buildJsonObject {
        val remote = ruleSet.remote
        put("type", if (remote == null) "local" else "remote")
        put("tag", ruleSet.tag)
        put("format", ruleSet.format.configValue)
        if (remote == null) {
            put("path", ruleSet.path)
        } else {
            put("url", remote.url)
            put("initial_path", ruleSet.path)
            putJsonObject("http_client") {
                remote.detour?.let { put("detour", it) }
            }
            put("update_interval", remote.updateInterval)
        }
    }

private fun resolveRouteFinal(
    appState: AppState,
    availableOutboundTags: Set<String>,
): String = appState.routeFinal
    .trim()
    .takeIf(availableOutboundTags::contains)
    ?: APP_GLOBAL_SELECTOR

private fun compileManagedRouteRule(rule: SingBoxRouteRuleState): JsonObject {
    require(!rule.hasLegacyRouteModeMatcher()) { "Rule mode is managed by the application" }
    return JsonObject(
        compileManagedRouteMatch(rule) + compileManagedRouteAction(rule),
    )
}

private fun compileManagedRouteAction(rule: SingBoxRouteRuleState): JsonObject =
    buildJsonObject {
        if (rule.action == SingBoxRouteRuleActionReject) {
            val method = rule.rejectMethod.takeIf { it in RouteRejectMethods } ?: "default"
            put("action", SingBoxRouteRuleActionReject)
            put("method", method)
            if (rule.rejectNoDrop && method != "drop") put("no_drop", true)
        } else if (rule.action == SingBoxRouteRuleActionResolve) {
            val options = rule.resolveOptions
            put("action", SingBoxRouteRuleActionResolve)
            putIfNotBlank("server", options.server.trim())
            putIfNotBlank("strategy", options.strategy.trim())
            if (options.routeOnly) put("route_only", true)
            if (options.disableCache) put("disable_cache", true)
            putIfNotBlank("timeout", options.timeout.trim())
        } else {
            put("action", "route")
            put("outbound", rule.outbound.trim().ifBlank { APP_GLOBAL_SELECTOR })
        }
    }

private fun compileManagedRouteMatch(rule: SingBoxRouteRuleState): JsonObject =
    buildJsonObject {
        if (rule.type == SingBoxRouteRuleTypeLogical) {
            put("type", SingBoxRouteRuleTypeLogical)
            put(
                "mode",
                if (rule.logicalMode == SingBoxRouteRuleLogicalModeOr) {
                    SingBoxRouteRuleLogicalModeOr
                } else {
                    "and"
                },
            )
            putJsonArray("rules") {
                rule.logicalRules
                    .filter(SingBoxRouteRuleState::enabled)
                    .forEach { child -> add(compileManagedRouteMatch(child)) }
            }
            if (rule.invert) put("invert", true)
            return@buildJsonObject
        }
        putStringArray("inbound", rule.inbound)
        putStringArray("process_name", rule.processName)
        putStringArray("process_path", rule.processPath)
        putStringArray("process_path_regex", rule.processPathRegex)
        putStringArray("user", rule.user)
        if (rule.userId.isNotEmpty()) {
            putJsonArray("user_id") {
                rule.userId.map { requireNotNull(it.trim().toIntOrNull()) { "Invalid user_id" } }.distinct().forEach(::add)
            }
        }

        putStringArray("auth_user", rule.authUser)
        putStringArray("client", rule.client)
        putStringArray("package_name_regex", rule.packageNameRegex)
        if (rule.networkInterfaceAddress.isNotEmpty()) {
            require(rule.networkInterfaceAddress.all {
                engine.singbox.singBoxRuleMatcherValueError("network_interface_address", it, "invalid") == null
            }) { "Invalid network_interface_address" }
            putJsonObject("network_interface_address") {
                parseRuleAddressMap(rule.networkInterfaceAddress).forEach { [name, addresses] ->
                    putJsonArray(name) { addresses.forEach(::add) }
                }
            }
        }
        putStringArray("source_mac_address", rule.sourceMacAddress)
        putStringArray("source_hostname", rule.sourceHostname)
        putStringArray("preferred_by", rule.preferredBy)
        if (rule.networkIsExpensive) put("network_is_expensive", true)

        if (rule.ipVersion == 4 || rule.ipVersion == 6) {
            put("ip_version", rule.ipVersion)
        }
        putStringArray("network", rule.network)
        putStringArray("protocol", rule.protocol)
        putStringArray("domain", rule.domain)
        putStringArray("domain_suffix", rule.domainSuffix)
        putStringArray("domain_keyword", rule.domainKeyword)
        putStringArray("domain_regex", rule.domainRegex)
        putStringArray("source_ip_cidr", rule.sourceIpCidr)
        putStringArray("ip_cidr", rule.ipCidr)
        putPortArray("source_port", rule.sourcePort)
        putStringArray("source_port_range", rule.sourcePortRange)
        putPortArray("port", rule.port)
        putStringArray("port_range", rule.portRange)
        putStringArray("package_name", rule.packageName)
        putStringArray("network_type", rule.networkType)
        putStringArray("wifi_ssid", rule.wifiSsid)
        putStringArray("wifi_bssid", rule.wifiBssid)
        putDnsConfigurationMatch("dns_server_address", rule.dnsServerAddress)
        putDnsConfigurationMatch("dns_search_domain", rule.dnsSearchDomain)
        putStringArray("rule_set", rule.ruleSet)
        if (rule.sourceIpIsPrivate) put("source_ip_is_private", true)
        if (rule.ipIsPrivate) put("ip_is_private", true)
        if (rule.invert) put("invert", true)
    }

private fun JsonObjectBuilder.putStringArray(
    name: String,
    values: List<String>,
) {
    val normalized = values.map(String::trim).filter(String::isNotEmpty).distinct()
    if (normalized.isEmpty()) return
    putJsonArray(name) {
        normalized.forEach(::add)
    }
}

private fun JsonObjectBuilder.putPortArray(
    name: String,
    values: List<String>,
) {
    val ports = values
        .mapNotNull { value -> value.trim().toIntOrNull()?.takeIf { it in 0..65_535 } }
        .distinct()
    if (ports.isEmpty()) return
    putJsonArray(name) {
        ports.forEach(::add)
    }
}

private val RouteRejectMethods = setOf("default", "drop", "reply")
