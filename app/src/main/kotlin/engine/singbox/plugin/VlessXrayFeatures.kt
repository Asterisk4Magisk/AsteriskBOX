// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.plugin

import engine.singbox.SingBoxTlsFingerprints
import engine.singbox.canonicalTlsFingerprint
import engine.singbox.config.encodeSingBoxJson
import engine.singbox.config.updated
import engine.singbox.echLinkValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import utils.booleanOrNull
import utils.intOrNull
import utils.putIfNotBlank
import utils.stringListValue
import utils.stringOrEmpty

/*
 * VLESS nodes may carry Xray extension fields (see the abox-plugin vless
 * README): the VLESS (Xray) plugin reads them, the built-in core does not
 * know them. A node is stored once and runs on either implementation.
 */

internal fun JsonObject.supportsVlessPluginGroupLanding(): Boolean = try {
    val tag = stringOrEmpty("tag")
    val transportExtra = (this["transport"] as? JsonObject)?.jsonObjectField("extra", tag)
    val stream = jsonObjectField("xray_stream_settings", tag)
    // The plugin's fixed dial address applies to its primary transport.
    val transportDownload = transportExtra.hasIndependentXrayDownload()
    val streamDownload = stream?.values.orEmpty().any { value -> (value as? JsonObject).hasIndependentXrayDownload() }
    val customDialer = stream.hasXrayOption("sockopt") { sockopt ->
        (sockopt as? JsonObject).hasXrayOption("dialerProxy")
    }
    !transportDownload && !streamDownload && !customDialer
} catch (_: IllegalArgumentException) {
    false
}

private fun JsonObject?.hasIndependentXrayDownload(): Boolean =
    hasXrayOption("downloadSettings") || hasXrayOption("extra") { extra ->
        (extra as? JsonObject).hasXrayOption("downloadSettings")
    }

private fun JsonObject?.hasXrayOption(
    name: String,
    matches: (JsonElement) -> Boolean = { !it.isEmptyValue() },
): Boolean = this?.entries?.any { [key, value] -> key.equals(name, ignoreCase = true) && matches(value) } == true

internal fun JsonObject.usesXdriveTransport(tag: String): Boolean {
    val override = jsonObjectField("xray_stream_settings", tag)
    // Xray gives method precedence over network when both are set.
    val network = override?.get("method")?.takeUnless { it == JsonNull }
        ?: override?.get("network")
        ?: (this["transport"] as? JsonObject)?.get("type")
    return (network as? JsonPrimitive)?.contentOrNull.equals("xdrive", ignoreCase = true)
}

private fun JsonObject.hasTransportHeader(): Boolean =
    stringOrEmpty("header_type").let { it.isNotBlank() && !it.equals("none", ignoreCase = true) }

internal fun JsonObject.normalizedVlessTransport(): JsonObject {
    if (stringOrEmpty("type") != "vless") return this
    val transport = this["transport"] as? JsonObject ?: return this
    when (transport.stringOrEmpty("type").lowercase()) {
        "raw", "tcp" -> {
            val raw = transport.takeIf { it.hasTransportHeader() }?.updated("type", JsonPrimitive("raw"))
            return updated("transport", raw)
        }
        "xdrive" -> {
            if (transport.stringOrEmpty("service") != "Google Drive") return this
            return updated("transport", transport.updated("service", JsonPrimitive("google-drive")))
        }
        "mkcp", "kcp" -> Unit
        else -> return this
    }
    val cleaned = JsonObject(transport - setOf("header_type", "seed", "host")).updated("type", JsonPrimitive("mkcp"))
    val result = updated("transport", cleaned)
    if (this["xray_finalmask"].isPresentObject() ||
        (!transport.hasTransportHeader() && transport.stringOrEmpty("seed").isBlank())
    ) return result
    return result.updated("xray_finalmask", buildJsonObject { put("udp", transport.legacyKcpMasks()) })
}

private fun JsonObject.legacyKcpMasks(): JsonArray {
    fun legacyMask(header: String = "", value: String? = null) = buildJsonObject {
        put("type", "mkcp-legacy")
        if (header.isNotBlank() || !value.isNullOrBlank()) {
            putJsonObject("settings") {
                putIfNotBlank("header", header)
                putIfNotBlank("value", value)
            }
        }
    }

    val header = stringOrEmpty("header_type").trim().lowercase().let { if (it == "wechat-video") "wechat" else it }
    return JsonArray(buildList {
        add(legacyMask(value = stringOrEmpty("seed")))
        if (header.isNotBlank() && header != "none") {
            val domain = if (header == "dns") this@legacyKcpMasks["host"].vlessListValues().firstOrNull() else null
            add(legacyMask(header, domain))
        }
    })
}

internal fun JsonObject.xrayOnlyVlessTransportFeatures(): List<String> = buildList {
    val transport = this@xrayOnlyVlessTransportFeatures["transport"] as? JsonObject
    when (transport?.stringOrEmpty("type")?.lowercase()) {
        "xhttp" -> add("XHTTP")
        "xdrive" -> add("XDRIVE")
        "mkcp" -> add("mKCP")
        "raw", "tcp" -> if (transport.hasTransportHeader()) add("RAW header")
        "grpc" -> {
            if (transport.stringOrEmpty("authority").isNotBlank()) add("gRPC authority")
            if (transport.isTrue("multi_mode")) add("gRPC multiMode")
        }
    }
}

private const val XrayVisionUdp443 = "xtls-rprx-vision-udp443"

/** Prefer native Vision on import unless another option already requires Xray. */
internal fun JsonObject.withPreferredVlessImportFlow(): JsonObject {
    if (stringOrEmpty("type") != "vless" || stringOrEmpty("flow") != XrayVisionUdp443) return this
    val native = updated("flow", JsonPrimitive("xtls-rprx-vision"))
    return if (native.xrayOnlyVlessFeatures().isEmpty()) native else this
}

/** The Xray-only features [this] vless outbound uses; empty when the built-in core can run it. */
internal fun JsonObject.xrayOnlyVlessFeatures(): List<String> = buildList {
    addAll(xrayOnlyVlessTransportFeatures())
    if (stringOrEmpty("flow") == XrayVisionUdp443) add(XrayVisionUdp443)
    val encryption = stringOrEmpty("encryption")
    if (encryption.isNotBlank() && !encryption.equals("none", ignoreCase = true)) add("VLESS Encryption")
    val tls = (this@xrayOnlyVlessFeatures["tls"] as? JsonObject)?.takeIf { it.isTrue("enabled") }
    val utls = tls?.get("utls") as? JsonObject
    if (utls?.isTrue("enabled") == true) {
        val fingerprint = utls.stringOrEmpty("fingerprint").canonicalTlsFingerprint()
        if (fingerprint.isNotBlank() && fingerprint !in SingBoxTlsFingerprints) add("uTLS fingerprint")
    }
    val ech = tls?.get("ech") as? JsonObject
    if (ech?.isTrue("enabled") == true && ech.stringListValue("config").any { "://" in it }) add("DNS ECH")
    if (',' in tls?.stringOrEmpty("certificate_server_name").orEmpty()) add("verifyPeerCertByName")
    if (tls?.stringOrEmpty("pinned_peer_cert_sha256").orEmpty().isNotBlank()) add("pinnedPeerCertSha256")
    val reality = tls?.get("reality") as? JsonObject
    if (reality?.isTrue("enabled") == true && reality.stringOrEmpty("mldsa65_verify").isNotBlank()) add("ML-DSA-65")
    if (this@xrayOnlyVlessFeatures["xray_finalmask"].isPresentObject()) add("finalmask")
    if (this@xrayOnlyVlessFeatures["xray_stream_settings"].isPresentObject()) add("streamSettings")
}

/**
 * [this] vless outbound without the extension fields, for the built-in core.
 * `spider_x` only seeds REALITY's crawler path, so it is dropped silently.
 */
internal fun JsonObject.withoutXrayVlessExtensions(): JsonObject {
    val outbound = toMutableMap()
    outbound.remove("encryption")
    outbound.remove("xray_finalmask")
    outbound.remove("xray_stream_settings")
    (outbound["tls"] as? JsonObject)?.let { tls ->
        val stripped = tls.toMutableMap()
        stripped.remove("pinned_peer_cert_sha256")
        (tls["utls"] as? JsonObject)?.let { utls ->
            val fingerprint = utls.stringOrEmpty("fingerprint")
            val canonical = fingerprint.canonicalTlsFingerprint()
            if (canonical != fingerprint) stripped["utls"] = utls.updated("fingerprint", JsonPrimitive(canonical))
        }
        (stripped["reality"] as? JsonObject)?.let { reality ->
            stripped["reality"] = JsonObject(reality - setOf("spider_x", "mldsa65_verify"))
        }
        outbound["tls"] = JsonObject(stripped)
    }
    (outbound["transport"] as? JsonObject)?.let { transport ->
        if (transport.stringOrEmpty("type").lowercase() in setOf("raw", "tcp") && !transport.hasTransportHeader()) {
            outbound.remove("transport")
        } else {
            outbound["transport"] = JsonObject(transport - setOf("authority", "multi_mode"))
        }
    }
    return JsonObject(outbound)
}

private val VlessPluginUnsupportedTlsFields = listOf(
    "certificate",
    "certificate_path",
    "certificate_sha256",
    "certificate_public_key_sha256",
    "client_certificate",
    "client_certificate_path",
    "client_key",
    "client_key_path",
)

/** Options the plugin cannot honour fail the compile instead of failing in the plugin. */
internal fun JsonObject.requireSupportedByVlessPlugin(tag: String) {
    require(!((this["multiplex"] as? JsonObject)?.isTrue("enabled") ?: false)) {
        "VLESS plugin outbound $tag does not support sing-box multiplex"
    }
    if (usesXdriveTransport(tag)) {
        val encryption = stringOrEmpty("encryption").trim()
        require(encryption.isNotEmpty() && !encryption.equals("none", ignoreCase = true)) {
            "XDRIVE outbound $tag requires VLESS Encryption"
        }
    }
    val tls = (this["tls"] as? JsonObject)?.takeIf { it.isTrue("enabled") }
    require((tls?.get("reality") as? JsonObject)?.isTrue("enabled") != true ||
        (tls["ech"] as? JsonObject)?.isTrue("enabled") != true
    ) { "VLESS plugin outbound $tag cannot combine REALITY and ECH" }
    require(!(tls?.isTrue("insecure") ?: false)) {
        "VLESS plugin outbound $tag does not support insecure TLS; pin the certificate instead"
    }
    // Xray pins the whole certificate (pinned_peer_cert_sha256), not its public
    // key, and the plugin reads no CA or client certificate: dropping any of
    // them would silently weaken or change certificate checks.
    VlessPluginUnsupportedTlsFields.firstOrNull { name -> !tls?.get(name).isEmptyValue() }?.let { name ->
        throw IllegalArgumentException("VLESS plugin outbound $tag does not support tls.$name")
    }
    val transportType = (this["transport"] as? JsonObject)?.stringOrEmpty("type")?.lowercase().orEmpty()
    require(transportType != "http" && transportType != "quic") {
        "VLESS plugin outbound $tag uses the $transportType transport, which Xray does not support; use XHTTP"
    }
}

/**
 * VLESS plugin config: the listener and dial target around the vless outbound.
 * Only fields the plugin reads are copied, with editor strings coerced to JSON
 * types and JSON-text fields parsed into objects.
 */
internal fun buildVlessConfig(
    outbound: JsonObject,
    tag: String,
    socksPort: Int,
    mappingAddress: String,
    mappingUsesSocks: Boolean,
    protectPath: String,
): String {
    val uuid = outbound.stringOrEmpty("uuid")
    require(uuid.isNotBlank()) { "VLESS outbound $tag needs a uuid" }
    val normalized = outbound.normalizedVlessTransport()
    val vless = buildJsonObject {
        put("type", "vless")
        put("tag", tag)
        put("server", outbound.stringOrEmpty("server"))
        put("server_port", outbound.intOrNull("server_port") ?: 0)
        put("uuid", uuid)
        if (!outbound.usesXdriveTransport(tag)) copyString(outbound, "flow")
        copyString(outbound, "encryption")
        copyString(outbound, "packet_encoding")
        (outbound["tls"] as? JsonObject)?.takeIf { it.isTrue("enabled") }?.let { tls ->
            putJsonObject("tls") {
                put("enabled", tls.isTrue("enabled"))
                copyString(tls, "server_name")
                copyList(tls, "alpn")
                copyString(tls, "certificate_server_name")
                val pins = tls.stringOrEmpty("pinned_peer_cert_sha256").ifBlank { tls.stringOrEmpty("certificate_pin_sha256") }
                if (pins.isNotBlank()) put("pinned_peer_cert_sha256", pins)
                (tls["utls"] as? JsonObject)?.let { utls ->
                    putJsonObject("utls") {
                        put("enabled", utls.isTrue("enabled"))
                        putIfNotBlank("fingerprint", utls.stringOrEmpty("fingerprint").canonicalTlsFingerprint())
                    }
                }
                (tls["ech"] as? JsonObject)?.let { ech ->
                    putJsonObject("ech") {
                        put("enabled", ech.isTrue("enabled"))
                        val configs = ech.stringListValue("config")
                        if (ech.isTrue("enabled") && configs.isNotEmpty()) {
                            put("config", JsonArray(listOf(JsonPrimitive(echLinkValue(configs, allowDns = true)))))
                        }
                    }
                }
                (tls["reality"] as? JsonObject)?.let { reality ->
                    putJsonObject("reality") {
                        put("enabled", reality.isTrue("enabled"))
                        listOf("public_key", "short_id", "spider_x", "mldsa65_verify")
                            .forEach { name -> copyString(reality, name) }
                    }
                }
            }
        }
        val transport = normalized["transport"] as? JsonObject
        if (transport != null) {
            putJsonObject("transport") {
                val type = transport.stringOrEmpty("type")
                val usesXdrive = type.equals("xdrive", ignoreCase = true)
                put("type", if (usesXdrive) "xdrive" else type)
                listOf("path", "service_name", "authority", "mode", "early_data_header_name", "header_type")
                    .forEach { name -> copyString(transport, name) }
                copyList(transport, "host")
                (transport["headers"] as? JsonObject)?.let { headers -> put("headers", headers) }
                if (transport.isTrue("multi_mode")) put("multi_mode", true)
                listOf("max_early_data", "mtu", "tti").forEach { name -> copyInt(transport, name, tag) }
                transport.jsonObjectField("extra", tag)?.let { extra -> put("extra", extra) }
                if (usesXdrive) {
                    copyString(transport, "service")
                    copyString(transport, "remote_folder")
                    val secrets = transport["secrets"].vlessXdriveSecrets()
                    if (secrets.isNotEmpty()) {
                        putJsonArray("secrets") { secrets.forEach { value -> add(value) } }
                    }
                }
            }
        }
        val mask = normalized.jsonObjectField("xray_finalmask", tag)
        // An empty UDP list disables the implicit XOR mask in older VLESS plugins.
        if (transport?.stringOrEmpty("type") == "mkcp" && mask?.get("udp") == null) {
            put("xray_finalmask", (mask ?: JsonObject(emptyMap())).updated("udp", JsonArray(emptyList())))
        } else if (mask != null) {
            put("xray_finalmask", mask)
        }
        outbound.jsonObjectField("xray_stream_settings", tag)?.let { stream -> put("xray_stream_settings", stream) }
    }
    return encodeSingBoxJson(
        buildJsonObject {
            put("listen", "$PluginSocksHost:$socksPort")
            if (mappingAddress.isNotBlank()) put(if (mappingUsesSocks) "dial_proxy" else "dial", mappingAddress)
            if (protectPath.isNotBlank()) put("protect_path", protectPath)
            put("log_level", "warn")
            put("outbound", vless)
        },
    )
}

private fun JsonObjectBuilder.copyString(source: JsonObject, name: String) {
    source.stringOrEmpty(name).takeIf(String::isNotBlank)?.let { value -> put(name, value) }
}

private fun JsonObjectBuilder.copyInt(source: JsonObject, name: String, tag: String) {
    if (source[name] == null || source.stringOrEmpty(name).isBlank()) return
    val value = source.intOrNull(name) ?: error("VLESS outbound $tag has an invalid $name")
    put(name, value)
}

/** A list option: a JSON array (imported config) or a comma/space separated string (editor). */
internal fun JsonElement?.vlessListValues(): List<String> = when (this) {
    is JsonArray -> mapNotNull { item -> (item as? JsonPrimitive)?.contentOrNull }
    is JsonPrimitive -> contentOrNull.orEmpty().split(',', ' ', '\n', '\r', '\t')
    else -> emptyList()
}.map(String::trim).filter(String::isNotEmpty)

private fun JsonElement?.vlessXdriveSecrets(): List<String> = when (this) {
    is JsonPrimitive -> contentOrNull.orEmpty().split(',', '\n', '\r').map(String::trim).filter(String::isNotEmpty)
    else -> vlessListValues()
}

private fun JsonObjectBuilder.copyList(source: JsonObject, name: String) {
    val values = source[name].vlessListValues()
    if (values.isNotEmpty()) putJsonArray(name) { values.forEach { value -> add(value) } }
}

/** A PEM-like option kept whole: a string, or an array of its lines. */
/** An object option the editor may store as JSON text; null when unset. */
private fun JsonObject.jsonObjectField(name: String, tag: String): JsonObject? = when (val element = this[name]) {
    null -> null
    is JsonObject -> element.takeIf { it.isNotEmpty() }
    is JsonPrimitive -> element.contentOrNull?.takeIf(String::isNotBlank)?.let { text ->
        runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: throw IllegalArgumentException("VLESS outbound $tag: $name must be a JSON object")
    }?.takeIf { it.isNotEmpty() }
    else -> throw IllegalArgumentException("VLESS outbound $tag: $name must be a JSON object")
}

private fun JsonElement?.isPresentObject(): Boolean = when (this) {
    null -> false
    is JsonObject -> isNotEmpty()
    is JsonPrimitive -> contentOrNull.orEmpty().trim().let { text -> text.isNotEmpty() && text != "{}" }
    else -> true
}

private fun JsonObject.isTrue(name: String): Boolean = booleanOrNull(name) ?: false
