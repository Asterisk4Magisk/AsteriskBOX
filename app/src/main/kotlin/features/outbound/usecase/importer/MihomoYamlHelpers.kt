// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.checkedTlsFingerprint
import features.outbound.share.vlessMkcpTransport
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.isHttpHeaderName
import utils.isHttpHeaderValue
import utils.putIfNotBlank
import utils.putIfPositive
import utils.putIfTrue
import utils.putStringArrayIfNotEmpty

internal fun canonicalMihomoOutboundType(type: String): String = when (type) {
    "socks5" -> "socks"
    "ss" -> "shadowsocks"
    "hy1" -> "hysteria"
    "hy2" -> "hysteria2"
    else -> type
}

internal fun Map<*, *>.looksLikeMihomoProxy(): Boolean =
    "type" in this && "name" in this && "outbounds" !in this && "server_port" !in this && "server_ports" !in this &&
        ("realm-opts" in this || ("server" in this && ("port" in this || "ports" in this)))

internal fun Any?.rawScalarString(): String? = when (this) {
    is String, is Number, is Boolean -> toString()
    else -> null
}

internal fun Map<*, *>.requiredScalar(name: String): String =
    requireNotNull(get(name).rawScalarString()?.takeIf(String::isNotBlank)) { "Missing or empty Mihomo $name" }

internal fun Map<*, *>.hasUnsupportedSecurityLayers(): Boolean {
    // Mihomo treats these option blocks as inactive when their activation fields are empty.
    fun Map<*, *>.hasValue(vararg keys: String) = keys.any { this[it] != null && this[it] != "" }
    val shadow = map("shadow-tls-opts")
    return shadow.hasValue("password") || (shadow["version"] ?: 0).toString().toIntOrNull() != 0 ||
        map("restls-opts").hasValue("password", "version-hint", "restls-script") ||
        map("jls-opts").hasValue("username", "password") ||
        map("tlsmirror-opts").hasValue("primary-key")
}

internal val MihomoIpPreferences = setOf("dual", "ipv4-prefer", "ipv6-prefer")

private val AlwaysTlsTypes = setOf("naive", "trojan", "hysteria", "hysteria2", "tuic", "anytls", "shadowtls")

internal fun Map<*, *>.usesMihomoTls(type: String): Boolean = type in AlwaysTlsTypes || requestsTls()

internal fun Map<*, *>.mkcpTransport(): JsonObject {
    val options = map("kcp-opts").ifEmpty { map("mkcp-opts") }
    val header = options.map("header").ifEmpty { map("header") }
    fun option(vararg names: String): String =
        (options.firstValue(*names) ?: firstValue(*names)).rawScalarString().orEmpty()

    return vlessMkcpTransport(
        mtu = option("mtu"),
        tti = option("tti"),
        headerType = header.stringOrEmpty("type").ifBlank { option("headerType", "header-type", "header_type") },
        host = header.firstValue("host", "domain").rawScalarString() ?: option("host", "domain"),
        seed = option("seed"),
    )
}

internal fun Map<*, *>.tlsServerName(): String = stringOrEmpty("servername").ifBlank { stringOrEmpty("sni") }

internal fun Map<*, *>.requestsTls(): Boolean =
    bool("tls") || stringOrEmpty("security").lowercase() in setOf("tls", "reality") ||
        ("tls" !in this && stringOrEmpty("security").isBlank() && map("reality-opts").isNotEmpty())

internal fun Map<*, *>.clientFingerprint(reality: Boolean, disabledValue: String = ""): String {
    val name = stringOrEmpty("client-fingerprint")
    if (reality && name.isBlank()) return "chrome"
    if (name.equals("none", ignoreCase = true)) {
        require(!reality) { "REALITY requires a client fingerprint" }
        return disabledValue
    }
    return name.checkedTlsFingerprint()
}

internal fun Map<*, *>.packetEncoding(type: String): String {
    val encoding = stringOrEmpty("packet-encoding").lowercase()
    require(encoding in setOf("", "none", "packet", "packetaddr", "xudp"))
    val packet = encoding == "packet" || encoding == "packetaddr"
    return when {
        type == "vmess" && (encoding == "xudp" || bool("xudp")) -> "xudp"
        packet || bool("packet-addr") -> "packetaddr"
        else -> encoding
    }
}

internal fun Map<*, *>.stringOrEmpty(name: String): String = get(name)?.toString().orEmpty()

internal fun Map<*, *>.stringOrEmpty(parent: String, name: String): String =
    map(parent).stringOrEmpty(name)

internal fun Map<*, *>.firstValue(vararg names: String): Any? =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry ->
            entry.key?.toString()?.equals(name, ignoreCase = true) == true
        }?.value
    }

internal fun Map<*, *>.naiveYamlUdpOverTcpVersion(): Int? {
    val rawVersion = firstValue(
        "udp-over-tcp-version",
        "udp_over_tcp_version",
    ) ?: return null
    return rawVersion.toString().toIntOrNull()?.takeIf { it in 1..2 }
        ?: throw IllegalArgumentException("Mihomo Naive UDP over TCP version is invalid")
}

internal fun Map<*, *>.intOrZero(name: String): Int = when (val value = get(name)) {
    is Number -> value.toInt()
    else -> value?.toString()?.toIntOrNull() ?: 0
}

internal fun Map<*, *>.bool(name: String): Boolean = when (val value = get(name)) {
    is Boolean -> value
    is Number -> value.toInt() != 0
    else -> value?.toString()?.let { it == "1" || it.equals("true", true) } == true
}

internal fun Map<*, *>.map(name: String): Map<*, *> = get(name) as? Map<*, *> ?: emptyMap<Any?, Any?>()

internal fun Map<*, *>.hasUnsupportedNaiveTlsOptions(): Boolean {
    val tlsValue = firstValue("tls")
    val security = stringOrEmpty("security")
    return tlsValue != null && !bool("tls") ||
        security.isNotBlank() && !security.equals("tls", ignoreCase = true) ||
        bool("skip-cert-verify") ||
        bool("disable-sni") ||
        clientFingerprint(reality = false).isNotBlank() ||
        stringOrEmpty("fingerprint").isNotBlank() ||
        stringOrEmpty("name-cert-verify").let { name ->
            val serverName = tlsServerName().ifBlank { stringOrEmpty("server") }
            name.isNotBlank() && !name.equals(serverName, ignoreCase = true)
        } ||
        stringList("alpn").isNotEmpty() ||
        map("reality-opts").isNotEmpty() ||
        stringOrEmpty("certificate").isNotBlank() ||
        stringOrEmpty("private-key").isNotBlank()
}

internal fun Map<*, *>.stringList(name: String): List<String> = get(name).asStringList()

private fun Any?.asStringList(): List<String> = when (this) {
    is Iterable<*> -> mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
    else -> listOfNotNull(this?.toString()?.takeIf(String::isNotBlank))
}

internal fun Map<*, *>.headerValues(name: String): List<String> = map("headers").firstValue(name).asStringList()

internal fun Any?.checkedHeaderValue(): String =
    requireNotNull(rawScalarString()?.takeIf(String::isHttpHeaderValue)) { "Invalid Mihomo header value" }

internal fun Map<*, *>.naiveExtraHeaders(): JsonObject? {
    val headers = firstValue("extra-headers", "extra_headers") ?: return null
    require(headers is Map<*, *>) { "Mihomo Naive extra headers must be a mapping" }
    return headers.toHeaderObject(naive = true)
}

internal fun Map<*, *>.headers(excludeHost: Boolean = false): JsonObject? =
    map("headers").toHeaderObject(excludeHost = excludeHost)

private fun Map<*, *>.toHeaderObject(excludeHost: Boolean = false, naive: Boolean = false): JsonObject? {
    if (isEmpty()) return null
    return buildJsonObject {
        this@toHeaderObject.forEach { [key, value] ->
            val name = if (naive) key?.toString()?.trim() else key
            require(name is String && name.isHttpHeaderName()) { "Invalid Mihomo header name" }
            val skip = excludeHost && name.equals("Host", ignoreCase = true)
            if (value is Iterable<*>) {
                val values = value.map { it.checkedHeaderValue() }.filter(String::isNotBlank)
                require(!naive || values.isNotEmpty()) { "Mihomo Naive extra header value is required" }
                if (!skip) putStringArrayIfNotEmpty(name, values)
            } else {
                val text = value.checkedHeaderValue()
                if (!skip && (naive || text.isNotBlank())) put(name, text)
            }
        }
    }.takeIf(JsonObject::isNotEmpty)
}

internal fun JsonObjectBuilder.putMihomoSnell(proxy: Map<*, *>): Unit = with(proxy) {
    // Mihomo defaults to v1. sing-box needs an explicit version.
    val version = get("version")?.toString()?.toInt()?.takeUnless { it == 0 } ?: 1
    val psk = requiredScalar("psk")
    val userKey = stringOrEmpty("userkey")
    val mode = stringOrEmpty("mode")
    val obfs = stringOrEmpty("obfs-opts", "mode").lowercase()
    require(version in 1..6 && (version >= 3 || !bool("udp")))
    require(version >= 4 || !bool("reuse"))
    require(version == 6 || (userKey.isBlank() && mode.isBlank()))
    require(userKey.encodeToByteArray().size <= 255)
    put("version", version)
    put("psk", psk)
    putIfTrue("reuse", bool("reuse"))
    if (containsKey("udp") && !bool("udp")) put("network", "tcp")
    if (version == 6) {
        require(psk.encodeToByteArray().size in 12..255 && obfs in setOf("", "none"))
        require(mode in setOf("", "default", "unshaped", "unsafe-raw"))
        putIfNotBlank("userkey", userKey)
        putIfNotBlank("mode", mode)
    } else {
        require(obfs in setOf("", "none", "http") || version <= 3 && obfs == "tls")
        putIfNotBlank("obfs_mode", obfs)
        putIfNotBlank("obfs_host", stringOrEmpty("obfs-opts", "host"))
    }
}

internal fun Map<*, *>.hopIntervals(name: String): Pair<String, String> {
    val value = get(name)?.toString()?.trim().orEmpty()
    if (value.isBlank()) return "" to ""
    val range = Regex("""^(\d+(?:\.\d+)?)s?-(\d+(?:\.\d+)?)s?$""")
        .matchEntire(value)
    return if (range != null) {
        "${range.groupValues[1]}s" to "${range.groupValues[2]}s"
    } else {
        value.asSecondsDuration() to ""
    }
}

internal fun Map<*, *>.secondsDuration(name: String): String =
    get(name)?.toString()?.trim().orEmpty().asSecondsDuration()

internal fun Map<*, *>.millisecondsDuration(name: String): String {
    val value = get(name)?.toString()?.trim().orEmpty()
    if (value.isBlank()) return ""
    if (value.any(Char::isLetter)) return value
    val milliseconds = value.toLongOrNull() ?: return ""
    return if (milliseconds % 1_000L == 0L) {
        "${milliseconds / 1_000L}s"
    } else {
        "${milliseconds}ms"
    }
}

private fun String.asSecondsDuration(): String {
    if (isBlank()) return ""
    return if (any(Char::isLetter)) this else "${this}s"
}

internal fun JsonObjectBuilder.putModernQuicFields(proxy: Map<*, *>) {
    val streamWindow = proxy.intOrZero("max-stream-receive-window")
        .takeIf { it > 0 }
        ?: proxy.intOrZero("recv-window-conn")
    val connectionWindow = proxy.intOrZero("max-connection-receive-window")
        .takeIf { it > 0 }
        ?: proxy.intOrZero("recv-window")
    putIfPositive("stream_receive_window", streamWindow)
    putIfPositive("connection_receive_window", connectionWindow)
    if (proxy.bool("disable-mtu-discovery") || proxy.bool("disable_mtu_discovery")) {
        put("disable_path_mtu_discovery", true)
    }
}
