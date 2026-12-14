// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.config.SingBoxJson
import engine.singbox.plugin.decodeMieruClientConfig
import engine.singbox.plugin.decodeMieruTrafficPattern
import engine.singbox.plugin.encodeMieruClientConfig
import engine.singbox.plugin.mieruMultiplexingLevel
import features.outbound.model.validateMieruShareFields
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import utils.intOrZero
import utils.objectValue
import utils.stringOrEmpty

internal fun parseMieruClientLink(link: String): JsonObject {
    val config = decodeMieruClientConfig(link.substringAfter("://").substringBefore('#'))
    val profile = requireNotNull(config.objectValue("profile"))
    val name = profile.stringOrEmpty("profileName")
    require(name.isNotBlank() && config.stringOrEmpty("activeProfile").ifBlank { name } == name)
    require("dialer" !in profile && profile.intOrZero("handshakeMode") in 0..1)
    val user = requireNotNull(profile.objectValue("user"))
    require(user.stringOrEmpty("hashedPassword").isBlank())
    val server = requireNotNull(profile.objectValue("server"))
    val host = listOf(server.stringOrEmpty("ipAddress"), server.stringOrEmpty("domainName"))
        .single { it.isNotBlank() }
    val binding = requireNotNull(server.objectValue("binding"))
    val port = binding.intOrZero("port")
    val range = binding.stringOrEmpty("portRange")
    require((port in 1..65535 && range.isBlank()) || (port == 0 && range.isNotBlank()))
    val protocol = binding.stringOrEmpty("protocol")
    require(protocol in setOf("TCP", "UDP"))
    return buildJsonObject {
        put("type", "mieru")
        put("tag", name)
        put("server", host)
        put("server_port", if (range.isBlank()) port else mieruBindingPort(range))
        put("protocol", protocol)
        put("username", user.stringOrEmpty("name"))
        put("password", user.stringOrEmpty("password"))
        profile["mtu"]?.let { put("mtu", it) }
        profile.objectValue("multiplexing")?.stringOrEmpty("level")?.let {
            val level = mieruMuxLevel(it)
            require(level.isNotEmpty() || it.isEmpty() || it == "MULTIPLEXING_DEFAULT")
            if (level.isNotEmpty()) put("multiplexing", level)
        }
        profile.objectValue("trafficPattern")?.let { put("traffic_pattern", it.toString()) }
    }.also { it.validateMieruShareFields() }
}

internal fun mieruClientShareUrl(json: String, remarks: String): String? = runCatching {
    val source = SingBoxJson.parseToJsonElement(json) as JsonObject
    require(source.stringOrEmpty("type") == "mieru")
    source.validateMieruShareFields()
    val endpoint = source.requireShareEndpoint()
    val name = remarks.ifBlank { "default" }
    val config = buildJsonObject {
        put("activeProfile", name)
        // ClientConfig needs a local SOCKS listener. Do not copy the running plugin's listener.
        put("socks5Port", 1080)
        putJsonObject("profile") {
            put("profileName", name)
            putJsonObject("user") {
                put("name", source.stringOrEmpty("username"))
                put("password", source.stringOrEmpty("password"))
            }
            putJsonObject("server") {
                val ip = ':' in endpoint.host || endpoint.host.all { it.isDigit() || it == '.' }
                put(if (ip) "ipAddress" else "domainName", endpoint.host)
                putJsonObject("binding") {
                    put("port", endpoint.port)
                    put("protocol", source.stringOrEmpty("protocol").ifBlank { "TCP" }.uppercase())
                }
            }
            put("handshakeMode", 1)
            put("mtu", if ("mtu" in source) source.intOrZero("mtu") else 1400)
            mieruMultiplexingLevel(source.stringOrEmpty("multiplexing"))?.let { level ->
                putJsonObject("multiplexing") { put("level", level) }
            }
            source.stringOrEmpty("traffic_pattern").takeIf(String::isNotBlank)?.let {
                put("trafficPattern", requireNotNull(decodeMieruTrafficPattern(it)))
            }
        }
    }
    "mieru://" + encodeMieruClientConfig(config)
}.getOrNull()
