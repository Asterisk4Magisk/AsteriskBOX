// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.config.SingBoxJson
import kotlinx.serialization.json.JsonObject
import utils.ShareUriEndpoint
import utils.booleanOrFalse
import utils.decodeBase64OrNull
import utils.echLinkValue
import utils.hasMeaningfulFieldBesides
import utils.intOrZero
import utils.normalizeCertificateFingerprint
import utils.objectValue
import utils.requireOnlyShareFields
import utils.stringListValue
import utils.stringOrEmpty

internal fun encodeOutboundShareUrl(
    json: String,
    remarks: String,
): OutboundShareUrlResult = try {
    val outbound = requireNotNull(SingBoxJson.parseToJsonElement(json) as? JsonObject) {
        "Outbound must be a JSON object"
    }
    val type = outbound.stringOrEmpty("type")
    require(type.isNotBlank()) { "Outbound type is required" }
    val url = encodeStandardOutboundShareUrl(type, outbound, remarks)
        ?: encodeV2RayOutboundShareUrl(type, outbound, remarks)
        ?: encodeQuicOutboundShareUrl(type, outbound, remarks)
        ?: encodePluginShareUrl(type, outbound, remarks)
        ?: throw IllegalArgumentException("Outbound type does not have a share encoder")
    AvailableOutboundShareUrl(url)
} catch (_: IllegalArgumentException) {
    UnavailableOutboundShareUrl
}

internal data class OutboundShareTls(
    val enabled: Boolean,
    val reality: Boolean,
    val parameters: List<Pair<String, String>>,
)

internal fun OutboundShareTls.requireOnlyShareParameters(
    protocol: String,
    vararg allowed: String,
): OutboundShareTls {
    val supported = allowed.toSet()
    val unsupported = parameters.firstOrNull { (name, _) -> name !in supported }
    require(unsupported == null) {
        "$protocol TLS option cannot be represented by its official URI: ${unsupported?.first}"
    }
    return this
}

internal fun JsonObject.requireShareEndpoint(): ShareUriEndpoint {
    val host = stringOrEmpty("server").removeSurrounding("[", "]")
    val port = intOrZero("server_port")
    require(host.isNotBlank()) { "Outbound server is required" }
    require(port in 1..65535) { "Outbound server port is invalid" }
    return ShareUriEndpoint(host, port)
}

internal fun JsonObject.requireOnlyOutboundFields(vararg allowed: String) {
    requireOnlyShareFields(*CommonShareRootFields, *allowed)
}

internal fun JsonObject.readShareTls(required: Boolean): OutboundShareTls {
    val tls = objectValue("tls")
    if (tls == null) {
        require(!required) { "TLS is required" }
        return OutboundShareTls(enabled = false, reality = false, parameters = emptyList())
    }
    val type = stringOrEmpty("type")
    val hysteria2 = type == "hysteria2"
    tls.requireOnlyShareFields(
        "enabled",
        "server_name",
        "insecure",
        "alpn",
        "utls",
        "reality",
        "ech",
        "certificate_server_name",
        *if (hysteria2) arrayOf("certificate_sha256") else emptyArray(),
        *if (type == "tuic") arrayOf("disable_sni") else emptyArray(),
        *if (type in setOf("vless", "vmess", "trojan", "http", "anytls")) arrayOf("certificate_pin_sha256") else emptyArray(),
    )
    val enabled = tls.booleanOrFalse("enabled")
    require(enabled || !tls.hasMeaningfulFieldBesides("enabled")) {
        "Disabled TLS contains connection options"
    }
    require(!required || enabled) { "TLS is required" }
    if (!enabled) return OutboundShareTls(false, false, emptyList())

    val parameters = mutableListOf<Pair<String, String>>()
    tls.stringOrEmpty("server_name").takeIf(String::isNotBlank)?.let { parameters += "sni" to it }
    if (tls.booleanOrFalse("disable_sni")) parameters += "disable_sni" to "1"
    tls.stringOrEmpty("certificate_server_name").takeIf(String::isNotBlank)?.let {
        require(type == "vless" || ',' !in it)
        parameters += "vcn" to it
    }
    tls.stringOrEmpty("certificate_pin_sha256").takeIf(String::isNotBlank)?.let {
        require(!tls.booleanOrFalse("insecure"))
        parameters += "pcs" to normalizeCertificateFingerprint(it)
    }
    if (hysteria2) {
        val pins = tls.stringListValue("certificate_sha256")
        if (pins.isNotEmpty()) {
            val digest = pins.singleOrNull()?.decodeBase64OrNull()
            require(digest != null && digest.size == 32) { "Expected one SHA-256 certificate fingerprint" }
            parameters += "pinSHA256" to digest.toHexString()
        }
    }
    if (tls.booleanOrFalse("insecure")) parameters += "insecure" to "1"
    tls.stringListValue("alpn").takeIf(List<String>::isNotEmpty)?.let { values ->
        parameters += "alpn" to values.joinToString(",")
    }

    tls.objectValue("utls")?.let { utls ->
        utls.requireOnlyShareFields("enabled", "fingerprint")
        val utlsEnabled = utls.booleanOrFalse("enabled")
        require(utlsEnabled || !utls.hasMeaningfulFieldBesides("enabled")) {
            "Disabled uTLS contains connection options"
        }
        if (utlsEnabled) {
            parameters += "fp" to utls.stringOrEmpty("fingerprint").ifBlank { "chrome" }
        }
    }

    var realityEnabled = false
    tls.objectValue("reality")?.let { reality ->
        reality.requireOnlyShareFields("enabled", "public_key", "short_id")
        realityEnabled = reality.booleanOrFalse("enabled")
        require(realityEnabled || !reality.hasMeaningfulFieldBesides("enabled")) {
            "Disabled REALITY contains connection options"
        }
        if (realityEnabled) {
            require(parameters.none { it.first == "vcn" || it.first == "pcs" })
            val publicKey = reality.stringOrEmpty("public_key")
            require(publicKey.isNotBlank()) { "REALITY public key is required" }
            parameters += "pbk" to publicKey
            reality.stringOrEmpty("short_id").takeIf(String::isNotBlank)?.let {
                parameters += "sid" to it
            }
        }
    }

    tls.objectValue("ech")?.let { ech ->
        ech.requireOnlyShareFields("enabled", "config")
        val echEnabled = ech.booleanOrFalse("enabled")
        require(echEnabled || !ech.hasMeaningfulFieldBesides("enabled")) {
            "Disabled ECH contains connection options"
        }
        if (echEnabled) {
            require(!realityEnabled) { "REALITY and ECH cannot be combined" }
            val configs = ech.stringListValue("config")
            require(configs.isNotEmpty()) { "ECH config is required" }
            parameters += "ech" to echLinkValue(configs, allowDns = type == "vless")
        }
    }
    return OutboundShareTls(enabled, realityEnabled, parameters)
}

private val CommonShareRootFields = arrayOf(
    "type",
    "server",
    "server_port",
    "tag",
    "detour",
    "bind_interface",
    "inet4_bind_address",
    "inet6_bind_address",
    "bind_address_no_port",
    "routing_mark",
    "reuse_addr",
    "connect_timeout",
    "tcp_fast_open",
    "tcp_multi_path",
    "disable_tcp_keep_alive",
    "tcp_keep_alive",
    "tcp_keep_alive_interval",
    "udp_fragment",
    "domain_resolver",
    "network_strategy",
    "network_type",
    "fallback_network_type",
    "fallback_delay",
)
