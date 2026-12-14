// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.plugin.vlessListValues
import engine.singbox.plugin.withoutXrayVlessExtensions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import utils.normalizeCertificateFingerprint
import utils.param
import utils.putIfNotBlank
import utils.stringOrEmpty
import utils.stringOrNull

/*
 * vless:// link options that only the VLESS (Xray) plugin can run, read the
 * way AsteriskNG's V2RayParameters.parse reads them. They are stored as Xray
 * extension fields on the sing-box vless outbound (see VlessXrayFeatures).
 */

/**
 * The transport for the link options sing-box has no equivalent for: XHTTP,
 * XDRIVE, mKCP, RAW with header camouflage, and gRPC with authority or multi mode.
 * Null for everything else, which the shared link transport handles.
 */
internal fun vlessXrayLinkTransport(query: Map<String, List<String>>): JsonObject? {
    return when (query.param("type", "network").lowercase()) {
        "xhttp", "splithttp" -> buildJsonObject {
            put("type", "xhttp")
            putIfNotBlank("path", query.param("path"))
            putIfNotBlank("host", query.param("host"))
            putIfNotBlank("mode", query.param("mode"))
            query.param("extra").takeIf(String::isNotBlank)?.let { extra ->
                put("extra", parseLinkJsonObject("extra", extra))
            }
        }

        "xdrive" -> buildJsonObject {
            put("type", "xdrive")
        }

        "kcp", "mkcp" -> buildJsonObject {
            put("type", "mkcp")
            val headerType = query.param("headerType", "header_type").canonicalKcpHeader()
            putIfNotBlank("header_type", headerType.takeUnless { it.equals("none", ignoreCase = true) })
            putIfNotBlank("host", query.param("host"))
            // NG drops a non-numeric mtu or tti.
            query.param("mtu").toIntOrNull()?.let { mtu -> put("mtu", mtu) }
            query.param("tti").toIntOrNull()?.let { tti -> put("tti", tti) }
            putIfNotBlank("seed", query.param("seed"))
        }

        "", "tcp", "raw" -> {
            val headerType = query.param("headerType", "header_type")
            if (headerType.isBlank() || headerType.equals("none", ignoreCase = true)) return null
            buildJsonObject {
                put("type", "raw")
                put("header_type", headerType)
                putIfNotBlank("host", query.param("host"))
                putIfNotBlank("path", query.param("path"))
            }
        }

        "grpc" -> {
            val authority = query.param("authority")
            val multi = query.param("mode") == "multi"
            if (authority.isBlank() && !multi) return null
            buildJsonObject {
                put("type", "grpc")
                putIfNotBlank("service_name", query.param("serviceName", "service_name", "service-name"))
                putIfNotBlank("authority", authority)
                if (multi) put("multi_mode", true)
            }
        }

        else -> null
    }
}

/**
 * Adds the Xray-only TLS options to a link's TLS object: `spx`
 * and `pqv` for REALITY. REALITY without `fp` gets `chrome`, as in NG.
 */
internal fun JsonObject.withVlessXrayTls(query: Map<String, List<String>>): JsonObject {
    val tls = toMutableMap()
    val reality = this["reality"] as? JsonObject
    if (reality == null) return this
    val realityOptions = reality.toMutableMap()
    query.param("spx").takeIf(String::isNotBlank)?.let { spider -> realityOptions["spider_x"] = JsonPrimitive(spider) }
    query.param("pqv").takeIf(String::isNotBlank)?.let { verify -> realityOptions["mldsa65_verify"] = JsonPrimitive(verify) }
    tls["reality"] = JsonObject(realityOptions)
    if (tls["utls"] == null) {
        tls["utls"] = buildJsonObject {
            put("enabled", true)
            put("fingerprint", "chrome")
        }
    }
    return JsonObject(tls)
}

/** The link's `fm` finalmask object, or null when absent. */
internal fun vlessXrayFinalmask(query: Map<String, List<String>>): JsonObject? =
    query.param("fm").takeIf(String::isNotBlank)?.let { mask -> parseLinkJsonObject("fm", mask) }

/**
 * Splits a link's `headers` JSON the way NG's httpTransportHeaders does: the
 * first non-blank `Host` entry (any case) becomes the host, the rest stay
 * headers. Null parts are absent.
 */
private fun parseVlessHeadersParameter(value: String): Pair<String?, JsonObject?> {
    val headers = parseLinkJsonObject("headers", value).normalizedLinkHeaders()
    var host: String? = null
    val rest = buildJsonObject {
        headers.forEach { (name, element) ->
            if (name.equals("Host", ignoreCase = true)) {
                if (host.isNullOrBlank()) host = element.headerString()
            } else {
                put(name, element)
            }
        }
    }
    return host to rest.takeIf { it.isNotEmpty() }
}

/**
 * Applies a link's `headers` JSON to a ws or httpupgrade transport: an
 * explicit `host` wins over the Host header, and the other headers are kept.
 */
internal fun JsonObject.withVlessLinkHeaders(query: Map<String, List<String>>): JsonObject {
    val value = query.param("headers").takeIf(String::isNotBlank) ?: return this
    val type = stringOrNull("type")
    if (type != "ws" && type != "httpupgrade") return this
    val (headerHost, headers) = parseVlessHeadersParameter(value)
    val transport = toMutableMap()
    val explicitHost = query.param("host").takeIf(String::isNotBlank)
    val host = explicitHost ?: headerHost
    if (type == "ws") {
        transport["headers"] = buildJsonObject {
            host?.let { put("Host", it) }
            headers?.forEach { (name, element) -> put(name, element) }
        }.takeIf { it.isNotEmpty() } ?: return this
    } else {
        host?.let { transport["host"] = JsonPrimitive(it) }
        headers?.let { transport["headers"] = it }
    }
    return JsonObject(transport)
}

private fun parseLinkJsonObject(name: String, value: String): JsonObject =
    runCatching { Json.parseToJsonElement(value) }.getOrNull() as? JsonObject
        ?: throw IllegalArgumentException("VLESS link parameter $name must be a JSON object")

internal fun JsonObject.normalizedLinkHeaders(): JsonObject = JsonObject(mapValues { (name, value) ->
    val items = if (value is JsonArray) value else listOf(value)
    require(name.isNotBlank() && items.isNotEmpty() && items.all { it is JsonPrimitive && it.isString }) {
        "Invalid transport header"
    }
    require(!name.equals("Host", true) || items.size == 1) { "Only one Host header is supported" }
    items.singleOrNull() ?: value
})

private fun JsonElement.headerString(): String? =
    (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

/**
 * The share-link form of a vless outbound's Xray extension fields, with
 * NG's parameter names (V2RayParameters.get). [shareable] is the outbound
 * left for the shared encoder; [transportParameters] replaces the shared
 * transport parameters when non-null. `xray_stream_settings` has no link
 * form, so the vless encoder refuses an outbound that sets it.
 */
internal data class VlessXrayShareParameters(
    val shareable: JsonObject,
    val transportParameters: List<Pair<String, String>>?,
    val finalmask: String?,
    val tlsParameters: List<Pair<String, String>>,
)

internal fun JsonObject.vlessXrayShareParameters(): VlessXrayShareParameters {
    val transport = this["transport"] as? JsonObject
    val transportParameters = transport?.vlessXrayTransportShareParameters()
    var shareable = withoutXrayVlessExtensions()
    if (transportParameters != null) shareable = JsonObject(shareable - "transport")
    val tls = this["tls"] as? JsonObject
    val reality = tls?.get("reality") as? JsonObject
    val pins = tls?.text("pinned_peer_cert_sha256").orEmpty()
    if (pins.isNotBlank()) {
        require(tls != null && tls.isTrueText("enabled") && !tls.isTrueText("insecure") &&
            reality?.isTrueText("enabled") != true)
        // The plugin gives its own pin field precedence over a stale native value.
        val nativeTls = shareable["tls"] as JsonObject
        shareable = JsonObject(shareable + ("tls" to JsonObject(nativeTls - "certificate_pin_sha256")))
    }
    val tlsParameters = buildList {
        if (reality != null && reality.isTrueText("enabled")) {
            reality.text("mldsa65_verify").takeIf(String::isNotBlank)?.let { add("pqv" to it) }
            reality.text("spider_x").takeIf(String::isNotBlank)?.let { add("spx" to it) }
        } else if (pins.isNotBlank()) {
            add("pcs" to pins.split(',').joinToString(",", transform = ::normalizeCertificateFingerprint))
        }
    }
    return VlessXrayShareParameters(
        shareable = shareable,
        transportParameters = transportParameters,
        finalmask = this["xray_finalmask"].compactJsonObjectText(),
        tlsParameters = tlsParameters,
    )
}

/** Parameters for the transports the shared encoder cannot write; null for the rest. */
private fun JsonObject.vlessXrayTransportShareParameters(): List<Pair<String, String>>? {
    val transport = this
    fun MutableList<Pair<String, String>>.addText(name: String, field: String) {
        transport.text(field).takeIf(String::isNotBlank)?.let { add(name to it) }
    }
    // Hosts are read as the plugin config reads them. XHTTP and mKCP links
    // carry one host, RAW's HTTP header a comma-separated list.
    fun MutableList<Pair<String, String>>.addHosts(single: Boolean) {
        val hosts = transport["host"].vlessListValues()
        require(!single || hosts.size <= 1) { "Several ${transport.text("type")} hosts cannot be shared" }
        if (hosts.isNotEmpty()) add("host" to hosts.joinToString(","))
    }
    return when (text("type").lowercase()) {
        "xhttp" -> buildList {
            add("type" to "xhttp")
            addText("path", "path")
            addHosts(single = true)
            addText("mode", "mode")
            transport["extra"].compactJsonObjectText()?.let { add("extra" to it) }
        }

        "xdrive" -> listOf("type" to "xdrive")

        "mkcp" -> buildList {
            add("type" to "mkcp")
            transport.text("header_type").takeIf(String::isNotBlank)?.let { add("headerType" to it.canonicalKcpHeader()) }
            addHosts(single = true)
            addText("mtu", "mtu")
            addText("tti", "tti")
            addText("seed", "seed")
        }

        "raw" -> buildList {
            add("type" to "raw")
            addText("headerType", "header_type")
            addHosts(single = false)
            addText("path", "path")
        }

        "grpc" -> {
            val multi = isTrueText("multi_mode")
            if (text("authority").isBlank() && !multi) return null
            buildList {
                add("type" to "grpc")
                if (multi) add("mode" to "multi")
                addText("authority", "authority")
                addText("serviceName", "service_name")
            }
        }

        else -> null
    }
}

private fun String.canonicalKcpHeader(): String =
    if (equals("wechat-video", ignoreCase = true)) "wechat" else this

private fun JsonObject.text(name: String): String = stringOrEmpty(name).trim()

private fun JsonObject.isTrueText(name: String): Boolean = text(name).equals("true", ignoreCase = true)

/** An object option (an object, or editor JSON text) in compact form; null when unset. */
private fun JsonElement?.compactJsonObjectText(): String? = when (this) {
    is JsonObject -> takeIf { it.isNotEmpty() }?.toString()
    is JsonPrimitive -> contentOrNull?.takeIf(String::isNotBlank)?.let { text ->
        (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject)
            ?.takeIf { it.isNotEmpty() }
            ?.toString()
            ?: throw IllegalArgumentException("VLESS option must be a JSON object")
    }
    else -> null
}
