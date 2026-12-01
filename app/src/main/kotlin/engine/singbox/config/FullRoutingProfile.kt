// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.AppState
import app.isManagedSingBoxTag
import app.modes.RunModeVpnService
import app.modes.RunModeTun
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.stringOrNull

private fun JsonElement?.profileObjects(): List<JsonObject> {
    if (this == null) return emptyList()
    require(this is JsonArray) { "Expected a configuration array" }
    return map { it as? JsonObject ?: error("Expected a configuration object") }
}

/** Import traffic policy, not device listeners, services or experimental APIs. */
internal fun prepareFullRoutingProfile(source: JsonObject): JsonObject {
    val route = source["route"] as? JsonObject ?: error("Full routing configuration requires route")
    require(source["outbounds"] is JsonArray) { "Full routing configuration requires outbounds" }
    val targets = source["outbounds"].profileObjects() + source["endpoints"].profileObjects()
    require(targets.isNotEmpty()) { "Full routing configuration has no outbounds" }
    val tags = targets.map { target ->
        require(!target.stringOrNull("type").isNullOrBlank()) { "Missing outbound type" }
        val tag = target.stringOrNull("tag").orEmpty()
        require(tag.isNotBlank() && !isManagedSingBoxTag(tag)) { "Missing or reserved outbound tag" }
        tag
    }
    require(tags.distinct().size == tags.size) { "Duplicate outbound tag" }
    val httpClients = source["http_clients"].profileObjects()
    val defaultClient = route.stringOrNull("default_http_client").orEmpty()
    val ruleSets = route["rule_set"].profileObjects().flatMap { ruleSet ->
        val rawTag = ruleSet["tag"]
        val names = if (rawTag is JsonArray) {
            rawTag.map { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content.orEmpty() }
        } else listOf(ruleSet.stringOrNull("tag").orEmpty())
        require(names.isNotEmpty() && names.all { it.isNotBlank() && !isManagedSingBoxTag(it) }) {
            "Missing or reserved rule-set tag"
        }
        require(names.size == 1 || ruleSet.stringOrNull("type") == "remote") {
            "Multiple rule-set tags require a remote rule-set"
        }
        names.map { name ->
            JsonObject(ruleSet.toMutableMap().apply {
                put("tag", JsonPrimitive(name))
                if (names.size > 1) {
                    val url = ruleSet.stringOrNull("url").orEmpty()
                    require("{tag}" in url) { "Multiple rule-set tags require a URL placeholder" }
                    put("url", JsonPrimitive(url.replace("{tag}", name)))
                }
            })
        }
    }.map { ruleSet ->
        require(ruleSet.stringOrNull("type") != "local") {
            "Imported local rule-set paths are not supported; use remote or inline rules"
        }
        val detour = ruleSet["download_detour"]
        JsonObject(ruleSet.toMutableMap().apply {
            remove("download_detour")
            if (detour != null && "http_client" !in this) {
                put("http_client", JsonObject(mapOf("detour" to detour)))
            }
            if (ruleSet.stringOrNull("type") == "remote" && "http_client" !in this &&
                defaultClient.isBlank() && httpClients.isEmpty()) {
                val finalTag = route.stringOrNull("final")?.takeIf(String::isNotBlank) ?: tags.first()
                put("http_client", JsonObject(mapOf("detour" to JsonPrimitive(finalTag))))
            }
        })
    }
    require(ruleSets.map { it.stringOrNull("tag") }.distinct().size == ruleSets.size) {
        "Duplicate rule-set tag"
    }
    val preparedRoute = JsonObject(route.toMutableMap().apply {
        if ("rule_set" in this) put("rule_set", JsonArray(ruleSets))
        if (defaultClient.isBlank()) {
            remove("default_http_client")
            // The existing core validator requires an explicit default if a remote set has no client.
            httpClients.firstOrNull()?.stringOrNull("tag")?.let {
                put("default_http_client", JsonPrimitive(it))
            }
        }
    })
    val profile = buildJsonObject {
        put("outbounds", JsonArray(source["outbounds"].profileObjects()))
        source["endpoints"]?.let { put("endpoints", JsonArray(it.profileObjects())) }
        if (httpClients.isNotEmpty()) put("http_clients", JsonArray(httpClients))
        source["dns"]?.let { put("dns", it as? JsonObject ?: error("Invalid DNS configuration")) }
        put("route", preparedRoute)
        // Retain source inbound tags only, for mapping inbound match conditions.
        source["inbounds"]?.let { inbounds ->
            put("inbounds", JsonArray(inbounds.profileObjects().map { inbound ->
                buildJsonObject {
                    inbound.stringOrNull("type")?.let { put("type", it) }
                    inbound.stringOrNull("tag")?.let { put("tag", it) }
                }
            }))
        }
    }
    rejectProfileFileReferences(profile)
    SingBoxDeprecatedConfigValidator.validate(profile.updated("inbounds", null))
    return profile
}

private fun rejectProfileFileReferences(element: JsonElement) {
    when (element) {
        is JsonArray -> element.forEach(::rejectProfileFileReferences)
        is JsonObject -> element.forEach { (key, value) ->
            require((!key.endsWith("_path") || key == "process_path") &&
                key !in setOf("file", "files", "paths", "dhcp_lease_files")) {
                "External file references are not supported in imported routing profiles"
            }
            if (element.stringOrNull("type") == "hosts" && key == "path") {
                error("External hosts files are not supported in imported routing profiles")
            }
            rejectProfileFileReferences(value)
        }
        else -> Unit
    }
}

internal fun applyFullRoutingProfile(
    generated: JsonObject,
    stored: JsonObject,
    state: AppState,
    runMode: Int,
): JsonObject {
    val profile = prepareFullRoutingProfile(stored)
    val nativeOutbounds = profile["outbounds"].profileObjects()
    val nativeEndpoints = profile["endpoints"].profileObjects()
    val nativeTags = (nativeOutbounds + nativeEndpoints).mapNotNull { it.stringOrNull("tag") }
    val baseOutbounds = generated["outbounds"].profileObjects()
    val baseEndpoints = generated["endpoints"].profileObjects()
    require((baseOutbounds + baseEndpoints).none { it.stringOrNull("tag") in nativeTags }) {
        "Imported outbound tag conflicts with an existing outbound"
    }
    val nativeRoute = profile["route"] as JsonObject
    val nativeDns = profile["dns"] as? JsonObject
    val baseRoute = generated["route"] as JsonObject
    val nativeFinal = nativeRoute.stringOrNull("final")?.takeIf(String::isNotBlank)
        ?: nativeTags.first()
    require(nativeFinal in nativeTags) { "Imported final outbound is missing" }
    val outbounds = baseOutbounds.map { outbound ->
        if (outbound.stringOrNull("tag") != APP_GLOBAL_SELECTOR) outbound else {
            val members = (listOf(nativeFinal) + nativeTags + (outbound["outbounds"] as? JsonArray)
                .orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }).distinct()
            JsonObject(outbound.toMutableMap().apply {
                put("outbounds", JsonArray(members.map(::JsonPrimitive)))
                put("default", JsonPrimitive(state.selectorSelections[APP_GLOBAL_SELECTOR]?.takeIf(members::contains) ?: nativeFinal))
            })
        }
    } + nativeOutbounds.map { outbound ->
        if (outbound.stringOrNull("type") != "selector") outbound else {
            val members = (outbound["outbounds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            val selected = outbound.stringOrNull("tag")?.let { state.selectorSelections[it] }?.takeIf(members::contains)
            if (selected == null) outbound else outbound.updated("default", JsonPrimitive(selected))
        }
    }
    val inboundMapping = profile["inbounds"].profileObjects().mapNotNull { inbound ->
        val tag = inbound.stringOrNull("tag") ?: return@mapNotNull null
        val managed = when (inbound.stringOrNull("type")) {
            "mixed", "http", "socks" -> APP_LOCAL_INBOUND
            else -> when (runMode) {
                RunModeVpnService -> if (state.enableVpnHevTun) APP_LOCAL_INBOUND else APP_TUN_INBOUND
                RunModeTun -> APP_TUN_INBOUND
                else -> APP_ROOT_INBOUND
            }
        }
        tag to managed
    }.toMap()
    fun mapInboundMatches(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonArray(element.map(::mapInboundMatches))
        is JsonObject -> JsonObject(element.mapValues { (key, value) ->
            if (key == "inbound") {
                fun mapped(item: JsonElement): JsonElement {
                    val tag = (item as? JsonPrimitive)?.content ?: return item
                    return JsonPrimitive(inboundMapping[tag] ?: tag)
                }
                if (value is JsonArray) JsonArray(value.map(::mapped)) else mapped(value)
            } else mapInboundMatches(value)
        })
        else -> element
    }
    val dns = nativeDns?.let { mapInboundMatches(it) as JsonObject } ?: generated["dns"]
    val nativeRules = nativeRoute["rules"].profileObjects().map { mapInboundMatches(it) as JsonObject }
    val modeRules = baseRoute["rules"].profileObjects().filter {
        it.stringOrNull("clash_mode") in setOf("Global", "Direct")
    }
    val initialRules = SingBoxSniffCompiler.compile(state).toMutableList()
    if (dns != null) initialRules += buildJsonObject {
        put("port", 53)
        put("action", "hijack-dns")
    }
    val nativeSets = nativeRoute["rule_set"].profileObjects()
    val nativeSetTags = nativeSets.mapNotNull { it.stringOrNull("tag") }.toSet()
    val allSets = nativeSets + baseRoute["rule_set"].profileObjects().filterNot { it.stringOrNull("tag") in nativeSetTags }
    val route = JsonObject(baseRoute.toMutableMap().apply {
        if (nativeDns != null) remove("default_domain_resolver")
        putAll(nativeRoute)
        // App owns device-specific interface and network strategy.
        for (key in listOf("auto_detect_interface", "override_android_vpn", "default_interface",
            "default_mark", "default_network_strategy", "default_network_type",
            "default_fallback_network_type", "default_fallback_delay", "find_process")) {
            remove(key)
            baseRoute[key]?.let { put(key, it) }
        }
        put("rules", JsonArray(initialRules + modeRules + nativeRules))
        put("final", JsonPrimitive(nativeFinal))
        if (allSets.isNotEmpty()) put("rule_set", JsonArray(allSets)) else remove("rule_set")
    })
    val previousExperimental = generated["experimental"] as? JsonObject
    val cache = (previousExperimental?.get("cache_file") as? JsonObject).orEmpty().toMutableMap()
    cache["enabled"] = JsonPrimitive(true)
    if (nativeDns?.get("servers").profileObjects().any { it.stringOrNull("type") == "fakeip" }) {
        cache["store_fakeip"] = JsonPrimitive(true)
    }
    val result = generated.updated("outbounds", JsonArray(outbounds))
        .updated("endpoints", JsonArray(baseEndpoints + nativeEndpoints))
        .updated("http_clients", profile["http_clients"])
        .updated("dns", dns)
        .updated("route", route)
        .updated("experimental", JsonObject(mapOf("cache_file" to JsonObject(cache))))
    SingBoxDeprecatedConfigValidator.validate(result)
    return result
}
