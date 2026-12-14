// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import utils.booleanOrFalse
import utils.buildShareUri
import utils.echBase64
import utils.encodeShareComponent
import utils.encodeShareCredentials
import utils.encodeUrlSafeBase64NoPadding
import utils.intOrZero
import utils.isMeaningfulShareValue
import utils.objectValue
import utils.requireOnlyShareFields
import utils.stringListValue
import utils.stringOrEmpty

internal fun encodeStandardOutboundShareUrl(
    type: String,
    outbound: JsonObject,
    remarks: String,
): String? = when (type) {
    "http" -> outbound.encodeHttpShareUrl(remarks)
    "socks" -> outbound.encodeSocksShareUrl(remarks)
    "naive" -> outbound.encodeNaiveShareUrl(remarks)
    "shadowsocks" -> outbound.encodeShadowsocksShareUrl(remarks)
    "anytls" -> outbound.encodeAnyTlsShareUrl(remarks)
    "shadowtls" -> outbound.encodeShadowTlsShareUrl(remarks)
    "snell" -> outbound.encodeSnellShareUrl(remarks)
    "ssh" -> outbound.encodeSshShareUrl(remarks)
    else -> null
}

private fun JsonObject.encodeHttpShareUrl(remarks: String): String {
    requireOnlyOutboundFields("username", "password", "path", "headers", "tls")
    require(!get("headers").isMeaningfulShareValue()) { "HTTP headers cannot be shared" }
    val tls = readShareTls(required = false)
        .requireOnlyShareParameters("HTTP", "sni", "insecure", "fp", "alpn", "ech", "pcs", "vcn")
    val endpoint = requireShareEndpoint()
    return buildShareUri(
        scheme = if (tls.enabled) "https" else "http",
        endpoint = endpoint,
        encodedUserInfo = encodeShareCredentials(stringOrEmpty("username"), stringOrEmpty("password")),
        path = stringOrEmpty("path"),
        parameters = if (tls.enabled && stringOrEmpty("username").isBlank()) {
            tls.parameters + ("security" to "tls")
        } else tls.parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeSocksShareUrl(remarks: String): String {
    requireOnlyOutboundFields("version", "username", "password", "network", "udp_over_tcp")
    require(stringOrEmpty("network").isBlank()) { "SOCKS network cannot be shared" }
    require(!get("udp_over_tcp").isMeaningfulShareValue()) { "SOCKS UDP over TCP cannot be shared" }
    val scheme = when (stringOrEmpty("version").ifBlank { "5" }) {
        "4" -> "socks4"
        "4a" -> "socks4a"
        "5" -> "socks5"
        else -> throw IllegalArgumentException("Unsupported SOCKS version")
    }
    return buildShareUri(
        scheme = scheme,
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareCredentials(stringOrEmpty("username"), stringOrEmpty("password")),
        remarks = remarks,
    )
}

private fun JsonObject.encodeNaiveShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "username",
        "password",
        "insecure_concurrency",
        "extra_headers",
        "udp_over_tcp",
        "quic",
        "quic_congestion_control",
        "tls",
    )
    val tls = readNaiveShareTls()
    val quic = booleanOrFalse("quic")
    val congestionControl = stringOrEmpty("quic_congestion_control")
    require(quic || congestionControl.isBlank()) { "Naive QUIC options require QUIC" }
    val parameters = mutableListOf<Pair<String, String>>()
    intOrZero("insecure_concurrency").takeIf { it > 0 }?.let {
        parameters += "insecure-concurrency" to it.toString()
    }
    objectValue("extra_headers")?.let { headers ->
        val lines = headers.map { (name, value) ->
            val text = (value as? JsonPrimitive)?.contentOrNull
            require(name.isNotBlank() && !text.isNullOrBlank()) { "Invalid Naive extra header" }
            "$name: $text"
        }
        if (lines.isNotEmpty()) parameters += "extra-headers" to lines.joinToString("\n")
    }
    objectValue("udp_over_tcp")?.let { udpOverTcp ->
        udpOverTcp.requireOnlyShareFields("enabled", "version")
        val enabled = udpOverTcp.booleanOrFalse("enabled")
        val version = udpOverTcp.intOrZero("version")
        require(enabled || version == 0) { "Naive UDP over TCP version requires UDP over TCP" }
        if (enabled) {
            parameters += "udp-over-tcp" to "1"
            version.takeIf { it > 0 }?.let { parameters += "udp-over-tcp-version" to it.toString() }
        }
    }
    congestionControl.takeIf(String::isNotBlank)?.let {
        require(it in setOf("bbr", "bbr2", "cubic", "reno")) {
            "Unsupported Naive QUIC congestion control"
        }
        parameters += "quic-congestion-control" to it
    }
    parameters += tls
    return buildShareUri(
        scheme = if (quic) "naive+quic" else "naive+https",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareCredentials(stringOrEmpty("username"), stringOrEmpty("password")),
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.readNaiveShareTls(): List<Pair<String, String>> {
    val tls = requireNotNull(objectValue("tls")) { "Naive TLS is required" }
    tls.requireOnlyShareFields("enabled", "server_name", "ech")
    require(tls.booleanOrFalse("enabled")) { "Naive TLS is required" }
    return buildList {
        tls.stringOrEmpty("server_name").takeIf(String::isNotBlank)?.let { add("sni" to it) }
        tls.objectValue("ech")?.let { ech ->
            ech.requireOnlyShareFields("enabled", "config")
            val enabled = ech.booleanOrFalse("enabled")
            val configs = ech.stringListValue("config")
            require(enabled || configs.isEmpty()) { "Disabled ECH contains connection options" }
            if (enabled) {
                require(configs.isNotEmpty()) { "ECH config is required" }
                add("ech" to echBase64(configs))
            }
        }
    }
}

private fun JsonObject.encodeShadowsocksShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "method",
        "password",
        "plugin",
        "plugin_opts",
        "network",
        "udp_over_tcp",
        "multiplex",
    )
    require(stringOrEmpty("network").isBlank()) { "Shadowsocks network cannot be shared" }
    val udpSettings = objectValue("udp_over_tcp")
    udpSettings?.requireOnlyShareFields("enabled", "version")
    val uot = udpSettings?.booleanOrFalse("enabled") ?: booleanOrFalse("udp_over_tcp")
    val version = udpSettings?.intOrZero("version") ?: 0
    require(version == 0 || uot && version in 1..2)
    require(!get("multiplex").isMeaningfulShareValue()) { "Shadowsocks multiplex cannot be shared" }
    val method = stringOrEmpty("method")
    val password = stringOrEmpty("password")
    require(method.isNotBlank() && password.isNotBlank()) { "Shadowsocks credentials are required" }
    val userInfo = if (method.startsWith("2022-")) {
        encodeShareComponent(method) + ":" + encodeShareComponent(password)
    } else {
        "$method:$password".encodeUrlSafeBase64NoPadding()
    }
    val plugin = stringOrEmpty("plugin")
    require(plugin.isBlank() || plugin in setOf("obfs-local", "v2ray-plugin")) {
        "Unsupported Shadowsocks plugin"
    }
    val parameters = buildList {
        if (plugin.isNotBlank()) {
            val options = stringOrEmpty("plugin_opts")
            add("plugin" to if (options.isBlank()) plugin else "$plugin;$options")
        }
        if (uot) add("uot" to "1")
        if (version > 0) add("udp-over-tcp-version" to version.toString())
    }
    return buildShareUri(
        scheme = "ss",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = userInfo,
        path = if (plugin.isBlank()) "" else "/",
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeAnyTlsShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "password",
        "idle_session_check_interval",
        "idle_session_timeout",
        "min_idle_session",
        "client_metadata",
        "tls",
    )
    val password = stringOrEmpty("password")
    require(password.isNotBlank()) { "AnyTLS password is required" }
    listOf(
        "idle_session_check_interval",
        "idle_session_timeout",
        "min_idle_session",
    ).forEach { field ->
        require(!get(field).isMeaningfulShareValue()) {
            "AnyTLS session option cannot be shared: $field"
        }
    }
    val tls = readShareTls(required = true)
        .requireOnlyShareParameters("AnyTLS", "sni", "insecure", "fp", "alpn", "ech", "pcs", "vcn")
    val parameters = buildList {
        stringOrEmpty("client_metadata").takeIf(String::isNotBlank)?.let {
            add("client-metadata" to it)
        }
        addAll(tls.parameters)
    }
    return buildShareUri(
        scheme = "anytls",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareComponent(password),
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeShadowTlsShareUrl(remarks: String): String {
    requireOnlyOutboundFields("version", "password", "tls")
    val version = intOrZero("version")
    require(version in 1..3) { "Unsupported ShadowTLS version" }
    val password = stringOrEmpty("password")
    require(version == 1 || password.isNotBlank()) { "ShadowTLS password is required" }
    val tls = readShareTls(required = true)
        .requireOnlyShareParameters("ShadowTLS", "sni", "insecure", "fp")
    return buildShareUri(
        scheme = "shadowtls",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = password.takeIf(String::isNotBlank)?.let(::encodeShareComponent),
        parameters = listOf("version" to version.toString()) + tls.parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeSnellShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "version",
        "psk",
        "userkey",
        "reuse",
        "network",
        "obfs_mode",
        "obfs_host",
        "mode",
    )
    require(intOrZero("version") in 4..5) { "Only Snell 4 and 5 have a supported share URL" }
    require(stringOrEmpty("userkey").isBlank()) { "Snell user key cannot be shared" }
    require(!booleanOrFalse("reuse")) { "Snell reuse cannot be shared" }
    require(stringOrEmpty("network").isBlank()) { "Snell network cannot be shared" }
    require(stringOrEmpty("mode").isBlank()) { "Snell shaping mode cannot be shared" }
    val psk = stringOrEmpty("psk")
    require(psk.isNotBlank()) { "Snell PSK is required" }
    val obfsMode = stringOrEmpty("obfs_mode")
    require(obfsMode.isBlank() || obfsMode in setOf("none", "http")) { "Unsupported Snell obfuscation" }
    val parameters = buildList {
        add("version" to intOrZero("version").toString())
        obfsMode.takeIf { it.isNotBlank() && it != "none" }?.let { add("obfs" to it) }
        stringOrEmpty("obfs_host").takeIf(String::isNotBlank)?.let { add("obfs-host" to it) }
    }
    return buildShareUri(
        scheme = "snell",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareComponent(psk),
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeSshShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "user",
        "password",
        "private_key",
        "private_key_path",
        "private_key_passphrase",
        "host_key",
        "host_key_algorithms",
        "client_version",
        "cipher",
        "mac",
        "kex_algorithm",
    )
    listOf(
        "private_key",
        "private_key_path",
        "private_key_passphrase",
        "host_key",
        "host_key_algorithms",
        "client_version",
        "cipher",
        "mac",
        "kex_algorithm",
    ).forEach { field ->
        require(!get(field).isMeaningfulShareValue()) { "SSH field cannot be shared: $field" }
    }
    return buildShareUri(
        scheme = "ssh",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareCredentials(stringOrEmpty("user"), stringOrEmpty("password")),
        remarks = remarks,
    )
}
