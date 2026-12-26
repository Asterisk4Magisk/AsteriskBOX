// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.ShareUriEndpoint
import engine.singbox.buildShareUri
import engine.singbox.encodeShareComponent
import engine.singbox.isMeaningfulShareValue
import engine.singbox.requireOnlyShareFields
import features.outbound.model.VmessEncryptionMethods
import engine.singbox.config.SingBoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import utils.booleanOrFalse
import utils.decodeUrlComponentPreservingPlus
import utils.encodeBase64
import utils.intOrZero
import utils.objectValue
import utils.stringListValue
import utils.stringOrEmpty
import utils.stringOrNull
import java.net.IDN

internal fun encodeV2RayOutboundShareUrl(
    type: String,
    outbound: JsonObject,
    remarks: String,
): String? = when (type) {
    "vless" -> outbound.encodeVlessShareUrl(remarks)
    "trojan" -> outbound.encodeTrojanShareUrl(remarks)
    "vmess" -> outbound.encodeVmessShareUrl(remarks)
    else -> null
}

private fun JsonObject.encodeVlessShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "uuid",
        "flow",
        "network",
        "packet_encoding",
        "tls",
        "transport",
        "multiplex",
        "encryption",
        "xray_finalmask",
    )
    require(stringOrEmpty("network").isBlank()) { "VLESS network cannot be shared" }
    require(!get("multiplex").isMeaningfulShareValue()) { "VLESS multiplex cannot be shared" }
    val uuid = stringOrEmpty("uuid")
    require(uuid.isNotBlank()) { "VLESS UUID is required" }
    // Xray extension fields use NG's link parameters; the rest is shared as before.
    val xray = vlessXrayShareParameters()
    val transportParameters = xray.transportParameters ?: xray.shareable.readV2RayShareTransport().parameters
    val tls = xray.shareable.readShareTls(required = false)
    val parameters = buildList {
        add("encryption" to stringOrEmpty("encryption").ifBlank { "none" })
        if (("type" to "xdrive") !in transportParameters) {
            stringOrEmpty("flow").takeIf(String::isNotBlank)?.let { add("flow" to it) }
        }
        val packetEncoding = stringOrNull("packet_encoding")?.ifEmpty { "none" }
        if (!packetEncoding.isNullOrBlank()) add("packetEncoding" to packetEncoding)
        addAll(transportParameters)
        xray.finalmask?.let { add("fm" to it) }
        addAll(tls.securityParameters())
        if (tls.enabled) addAll(xray.tlsParameters)
    }
    return buildShareUri(
        scheme = "vless",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareComponent(uuid),
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeTrojanShareUrl(remarks: String): String {
    requireOnlyOutboundFields("password", "network", "tls", "transport", "multiplex")
    require(stringOrEmpty("network").isBlank()) { "Trojan network cannot be shared" }
    require(!get("multiplex").isMeaningfulShareValue()) { "Trojan multiplex cannot be shared" }
    val password = stringOrEmpty("password")
    require(password.isNotBlank()) { "Trojan password is required" }
    val transport = readV2RayShareTransport()
    val tls = readShareTls(required = false)
    return buildShareUri(
        scheme = "trojan",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareComponent(password),
        parameters = transport.parameters + tls.securityParameters().ifEmpty { listOf("security" to "none") },
        remarks = remarks,
    )
}

private fun JsonObject.encodeVmessShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "uuid",
        "security",
        "alter_id",
        "global_padding",
        "authenticated_length",
        "network",
        "packet_encoding",
        "tls",
        "transport",
        "multiplex",
    )
    require(!booleanOrFalse("global_padding")) { "VMess global padding cannot be shared" }
    require(!booleanOrFalse("authenticated_length")) { "VMess authenticated length cannot be shared" }
    require(stringOrEmpty("network").isBlank()) { "VMess network cannot be shared" }
    require(!get("multiplex").isMeaningfulShareValue()) { "VMess multiplex cannot be shared" }
    val uuid = stringOrEmpty("uuid")
    require(uuid.isNotBlank()) { "VMess UUID is required" }
    val alterId = requireVmessAlterId()
    return if (alterId == 0) {
        encodeVmessAeadShareUrl(uuid, remarks)
    } else {
        require(stringOrEmpty("packet_encoding").isBlank()) { "Legacy VMess links cannot represent packet encoding" }
        encodeLegacyVmessShareUrl(uuid, alterId, remarks)
    }
}

private fun JsonObject.encodeVmessAeadShareUrl(
    uuid: String,
    remarks: String,
): String {
    // sing-vmess treats zero and none identically. AEAD links name it none.
    val encryption = when (val security = stringOrEmpty("security").ifBlank { "auto" }) {
        "zero" -> "none"
        else -> security
    }
    require(encryption in VmessEncryptionMethods) {
        "Unsupported VMess AEAD encryption"
    }
    requireVmessAeadTransportRepresentable()
    val transport = readV2RayShareTransport()
    val tls = readShareTls(required = false)
        .requireOnlyShareParameters(
            "VMessAEAD",
            "pcs",
            "vcn",
            "insecure",
            "sni",
            "alpn",
            "fp",
            "pbk",
            "sid",
            "ech",
        )
    require(tls.parameters.count { [name, _] -> name == "ech" } <= 1) {
        "VMessAEAD URL supports at most one ECH config"
    }
    return buildShareUri(
        scheme = "vmess",
        endpoint = requireShareEndpoint().toVmessAeadEndpoint(),
        encodedUserInfo = encodeShareComponent(uuid),
        parameters = buildList {
            add("encryption" to encryption)
            stringOrEmpty("packet_encoding").takeIf(String::isNotBlank)?.let { encoding ->
                require(encoding == "xudp" || encoding == "packetaddr") { "Unsupported VMess packet encoding" }
                add("packetEncoding" to encoding)
            }
            addAll(transport.parameters)
            addAll(tls.securityParameters())
        },
        remarks = remarks,
    )
}

private fun JsonObject.requireVmessAeadTransportRepresentable() {
    val transport = objectValue("transport") ?: return
    when (transport.stringOrEmpty("type").lowercase()) {
        "quic" -> throw IllegalArgumentException(
            "VMessAEAD URL does not support sing-box QUIC transport",
        )
        "http" -> require(transport.stringOrEmpty("method").isBlank()) {
            "VMessAEAD URL cannot represent HTTP method"
        }
        "ws" -> {
            val earlyData = transport.intOrZero("max_early_data")
            val earlyDataHeader = transport.stringOrEmpty("early_data_header_name")
            require(earlyData >= 0) { "WebSocket early data cannot be negative" }
            if (earlyDataHeader.isNotBlank()) {
                require(earlyData > 0) {
                    "WebSocket early data header requires early data"
                }
                require(earlyDataHeader.equals(WebSocketEarlyDataHeader, ignoreCase = true)) {
                    "VMessAEAD URL cannot represent this WebSocket early data header"
                }
            }
        }
    }
}

private fun ShareUriEndpoint.toVmessAeadEndpoint(): ShareUriEndpoint {
    if (host.all { character -> character.code <= 0x7f }) return this
    val asciiHost = IDN.toASCII(host)
    require(asciiHost.isNotBlank()) { "VMessAEAD IDN server is invalid" }
    return copy(host = asciiHost)
}

private fun JsonObject.encodeLegacyVmessShareUrl(
    uuid: String,
    alterId: Int,
    remarks: String,
): String {
    val endpoint = requireShareEndpoint()
    requireLegacyVmessTransportRepresentable()
    val transport = readV2RayShareTransport()
    val tls = readShareTls(required = false)
    val tlsParameters = tls.parameters.toMap()
    val payload = buildJsonObject {
        put("v", "2")
        put("ps", remarks)
        put("add", endpoint.host)
        put("port", endpoint.port.toString())
        put("id", uuid)
        put("aid", alterId.toString())
        put("scy", stringOrEmpty("security").ifBlank { "auto" })
        put("net", transport.type)
        put("type", transport.legacyHeaderType)
        put("host", transport.legacyHost)
        transport.parameters.firstOrNull { it.first == "headers" }?.let { put("headers", it.second) }
        put("path", transport.legacyPath)
        put("tls", when {
            tls.reality -> "reality"
            tls.enabled -> "tls"
            else -> ""
        })
        put("sni", tlsParameters["sni"].orEmpty())
        put("alpn", tlsParameters["alpn"].orEmpty())
        put("fp", tlsParameters["fp"].orEmpty())
        put("pbk", tlsParameters["pbk"].orEmpty())
        put("sid", tlsParameters["sid"].orEmpty())
        for (key in listOf("pcs", "vcn", "ech")) tlsParameters[key]?.let { put(key, it) }
        put("insecure", tlsParameters["insecure"].orEmpty())
    }
    val encoded = SingBoxJson.encodeToString(JsonElement.serializer(), payload).encodeBase64()
    return buildString {
        append("vmess://")
        append(encoded)
        remarks.takeIf(String::isNotBlank)?.let {
            append('#')
            append(encodeShareComponent(it))
        }
    }
}

private fun JsonObject.requireVmessAlterId(): Int {
    val value = get("alter_id") ?: return 0
    val primitive = value as? JsonPrimitive
        ?: throw IllegalArgumentException("VMess alter ID must be an integer")
    val alterId = primitive.intOrNull
        ?: primitive.contentOrNull?.toIntOrNull()
        ?: throw IllegalArgumentException("VMess alter ID must be an integer")
    require(alterId >= 0) { "VMess alter ID cannot be negative" }
    return alterId
}

private data class V2RayShareTransport(
    // Legacy VMess JSON uses tcp/ws in net. The parameters carry the modern link names.
    val type: String,
    val parameters: List<Pair<String, String>>,
    val legacyHeaderType: String = "none",
    val legacyHost: String = "",
    val legacyPath: String = "",
)

private val RawShareTransport = V2RayShareTransport(type = "tcp", parameters = listOf("type" to "raw"))

private fun JsonObject.readV2RayShareTransport(): V2RayShareTransport {
    val transport = objectValue("transport") ?: return RawShareTransport
    val type = transport.stringOrEmpty("type").lowercase()
    if (type.isBlank() || type == "tcp" || type == "raw") {
        transport.requireOnlyShareFields("type")
        return RawShareTransport
    }
    return when (type) {
        "http" -> {
            transport.requireOnlyShareFields("type", "host", "path", "method")
            val hosts = transport.stringListValue("host")
            val path = transport.stringOrEmpty("path")
            val method = transport.stringOrEmpty("method")
            V2RayShareTransport(
                type = "http",
                parameters = buildList {
                    add("type" to "http")
                    if (hosts.isNotEmpty()) add("host" to hosts.joinToString(","))
                    path.takeIf(String::isNotBlank)?.let { add("path" to it) }
                    method.takeIf(String::isNotBlank)?.let { add("method" to it) }
                },
                legacyHost = hosts.joinToString(","),
                legacyPath = path,
            )
        }
        "ws" -> {
            transport.requireOnlyShareFields("type", "path", "headers", "max_early_data", "early_data_header_name")
            val host = transport.singleWebSocketHost()
            val path = transport.stringOrEmpty("path")
            val earlyData = transport.intOrZero("max_early_data")
            val earlyDataHeader = transport.stringOrEmpty("early_data_header_name")
            // An empty header selects sing-box's path suffix mode, which has different wire semantics.
            val usePathQuery = stringOrEmpty("type") == "vless" && earlyData > 0 &&
                earlyDataHeader.equals(WebSocketEarlyDataHeader, ignoreCase = true)
            V2RayShareTransport(
                type = "ws",
                parameters = buildList {
                    add("type" to "websocket")
                    transport.extraLinkHeaders()?.let { add("headers" to it) }
                    val sharePath = if (usePathQuery) path.withWebSocketEarlyData(earlyData) else path
                    sharePath.takeIf(String::isNotBlank)?.let { add("path" to it) }
                    host.takeIf(String::isNotBlank)?.let { add("host" to it) }
                    if (!usePathQuery) {
                        earlyData.takeIf { it > 0 }?.let { add("ed" to it.toString()) }
                        earlyDataHeader.takeIf(String::isNotBlank)?.let { add("eh" to it) }
                    }
                },
                legacyHost = host,
                legacyPath = path,
            )
        }
        "quic" -> {
            transport.requireOnlyShareFields("type")
            V2RayShareTransport(type = "quic", parameters = listOf("type" to "quic"), legacyHeaderType = "")
        }
        "grpc" -> {
            transport.requireOnlyShareFields("type", "service_name")
            val serviceName = transport.stringOrEmpty("service_name")
            V2RayShareTransport(
                type = "grpc",
                parameters = buildList {
                    add("type" to "grpc")
                    serviceName.takeIf(String::isNotBlank)?.let { add("serviceName" to it) }
                },
                legacyPath = serviceName,
            )
        }
        "httpupgrade" -> {
            transport.requireOnlyShareFields("type", "host", "path", "headers")
            val host = transport.stringOrEmpty("host")
            val path = transport.stringOrEmpty("path")
            V2RayShareTransport(
                type = "httpupgrade",
                parameters = buildList {
                    add("type" to "httpupgrade")
                    transport.extraLinkHeaders()?.let { add("headers" to it) }
                    host.takeIf(String::isNotBlank)?.let { add("host" to it) }
                    path.takeIf(String::isNotBlank)?.let { add("path" to it) }
                },
                legacyHost = host,
                legacyPath = path,
            )
        }
        else -> throw IllegalArgumentException("Unsupported V2Ray transport")
    }
}

private fun JsonObject.requireLegacyVmessTransportRepresentable() {
    val transport = objectValue("transport") ?: return
    when (transport.stringOrEmpty("type").lowercase()) {
        "http" -> require(transport.stringOrEmpty("method").isBlank()) {
            "VMess legacy URL cannot represent HTTP method"
        }
        "ws" -> require(
            transport.intOrZero("max_early_data") == 0 &&
                transport.stringOrEmpty("early_data_header_name").isBlank(),
        ) { "VMess legacy URL cannot represent WebSocket early data" }
    }
}

private fun OutboundShareTls.securityParameters(): List<Pair<String, String>> {
    if (!enabled) return emptyList()
    return listOf("security" to if (reality) "reality" else "tls") + parameters
}

private fun JsonObject.extraLinkHeaders(): String? {
    val headers = objectValue("headers")?.normalizedLinkHeaders() ?: run {
        require(!get("headers").isMeaningfulShareValue())
        return null
    }
    val extra = JsonObject(headers.filterKeys { !it.equals("Host", true) })
    if (stringOrEmpty("type") == "httpupgrade") require(extra.size == headers.size)
    return extra.takeIf { it.isNotEmpty() }?.toString()
}

private fun JsonObject.singleWebSocketHost(): String {
    val headers = objectValue("headers") ?: return ""
    val meaningful = headers.entries.filter { [name, value] ->
        name.equals("Host", ignoreCase = true) && value.isMeaningfulShareValue()
    }
    if (meaningful.isEmpty()) return ""
    require(meaningful.size == 1) { "WebSocket URL supports exactly one Host header" }
    val value = meaningful.single().value
    val hosts = when (value) {
        is JsonPrimitive -> {
            require(value.isString && !value.contentOrNull.isNullOrBlank()) {
                "WebSocket Host header is invalid"
            }
            listOf(value.content)
        }
        is JsonArray -> value.map { item ->
            val host = item as? JsonPrimitive
            require(host?.isString == true && !host.contentOrNull.isNullOrBlank()) {
                "WebSocket Host header is invalid"
            }
            host.content
        }
        else -> throw IllegalArgumentException("WebSocket Host header is invalid")
    }
    require(hosts.size == 1) { "WebSocket URL supports exactly one Host header value" }
    return hosts.single()
}

private fun String.withWebSocketEarlyData(size: Int): String {
    val path = substringBefore('#')
    val base = path.substringBefore('?').ifBlank { "/" }
    val query = path.substringAfter('?', "").split('&').filterNot {
        it.isEmpty() || it.substringBefore('=').decodeUrlComponentPreservingPlus() == "ed"
    }
    return "$base?${(query + "ed=$size").joinToString("&")}${substring(path.length)}"
}

private const val WebSocketEarlyDataHeader = "Sec-WebSocket-Protocol"
