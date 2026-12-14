// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import features.outbound.model.validateGeckoPacketSizes
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.decodePaddedBase64StringOrNull
import utils.decodeUrlComponentPreservingPlus
import utils.param
import utils.parseUrlQueryPairs
import utils.putIfPositive
import java.net.IDN
import java.net.URI

// Xray-style WS paths carry early data in the query; sing-box needs explicit fields.
// Keep unrelated query components byte-for-byte (including order and escaping).
internal fun extractWebSocketPathEarlyData(path: String): Pair<String, Int> {
    val fragmentIndex = path.indexOf('#').takeIf { it >= 0 } ?: path.length
    val queryIndex = path.indexOf('?').takeIf { it in 0 until fragmentIndex }
        ?: return path to 0
    val parts = path.substring(queryIndex + 1, fragmentIndex).split('&')
    val earlyDataPart = parts.firstOrNull { decodeComponent(it.substringBefore('=')) == "ed" }
        ?: return path to 0
    val earlyData = decodeComponent(earlyDataPart.substringAfter('=', "")).toIntOrNull()
        ?: return path to 0
    val remaining = parts.filterNot { decodeComponent(it.substringBefore('=')) == "ed" }
    val cleanPath = path.substring(0, queryIndex) +
        (if (remaining.isEmpty()) "" else "?" + remaining.joinToString("&")) +
        path.substring(fragmentIndex)
    return cleanPath to earlyData
}

internal fun parseQuery(rawQuery: String?): Map<String, List<String>> =
    parseUrlQueryPairs(rawQuery, ::decodeComponent)
        .filter { it.first.isNotBlank() }
        .groupBy({ it.first }, { it.second })

internal data class PortHoppingLink(
    val normalizedLink: String,
    val serverPorts: List<String>,
)

internal fun parsePortHoppingAuthority(link: String, scheme: String): PortHoppingLink? {
    if (scheme !in setOf("hysteria2", "hy2", "hysteria", "hy1")) return null
    val authorityStart = link.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return null
    val authorityEnd = sequenceOf(
        link.indexOf('/', authorityStart),
        link.indexOf('?', authorityStart),
        link.indexOf('#', authorityStart),
    ).filter { it >= 0 }.minOrNull() ?: link.length
    val authority = link.substring(authorityStart, authorityEnd)
    val userInfo = authority.substringBeforeLast('@', "")
    val endpoint = authority.substringAfterLast('@')
    val separator = if (endpoint.startsWith('[')) {
        val hostEnd = endpoint.indexOf(']')
        require(hostEnd > 0) { "Invalid Hysteria2 IPv6 address" }
        when {
            hostEnd == endpoint.lastIndex -> -1
            endpoint[hostEnd + 1] == ':' -> hostEnd + 1
            else -> error("Invalid Hysteria2 endpoint")
        }
    } else {
        require(endpoint.count { it == ':' } <= 1) { "Hysteria2 IPv6 addresses must use brackets" }
        endpoint.indexOf(':')
    }
    if (separator < 0) return null
    val host = endpoint.substring(0, separator)
    val portList = endpoint.substring(separator + 1)
    val serverPorts = normalizeHysteria2Ports(portList)
    require(serverPorts.isNotEmpty()) { "Invalid Hysteria2 port hopping range" }
    if (',' !in portList && '-' !in portList) return null
    val firstPort = serverPorts.firstOrNull()
        ?.substringBefore(':')
        ?.toIntOrNull()
        ?.takeIf { it in 1..65535 }
        ?: return null
    val normalizedAuthority = buildString {
        if (userInfo.isNotBlank()) append(userInfo).append('@')
        append(host).append(':').append(firstPort)
    }
    return PortHoppingLink(
        normalizedLink = link.replaceRange(authorityStart, authorityEnd, normalizedAuthority),
        serverPorts = serverPorts,
    )
}

internal fun normalizeHysteria2Ports(value: String): List<String> {
    if (value.isBlank()) return emptyList()
    val items = value.split(',').map(String::trim)
    val portOrRange = Regex("[0-9]{1,5}(?:-[0-9]{1,5})?")
    if (items.any { !it.matches(portOrRange) }) return emptyList()
    return normalizePortRanges(items.joinToString(","))
}

internal fun splitUserInfo(
    rawUserInfo: String?,
    decodeBase64Credentials: Boolean,
): Pair<String, String> {
    val raw = rawUserInfo.orEmpty()
    if (':' in raw) {
        return decodeComponent(raw.substringBefore(':')) to
            decodeComponent(raw.substringAfter(':', ""))
    }
    val decoded = if (decodeBase64Credentials) {
        decodeComponent(raw).decodePaddedBase64StringOrNull()?.takeIf { ':' in it }
    } else {
        null
    }
    return if (decoded != null) {
        decoded.substringBefore(':') to decoded.substringAfter(':', "")
    } else {
        decodeComponent(raw) to ""
    }
}

internal val VmessUrlCiphers = setOf("auto", "zero", "aes-128-gcm", "chacha20-poly1305")

internal fun parseProxyUri(link: String): URI {
    val uri = URI(link)
    val authority = requireNotNull(uri.rawAuthority)
    require(!authority.endsWith(':')) { "Empty proxy port" }
    if (uri.host != null) return uri
    // java.net.URI drops both userInfo and port for registry-based authorities.
    val host = authority.substringAfterLast('@').substringBefore(':')
    require(host.any { it.code > 127 }) { "Invalid proxy authority" }
    val asciiHost = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
    val start = link.indexOf("://") + 3 + authority.lastIndexOf('@') + 1
    return URI(link.replaceRange(start, start + host.length, asciiHost)).parseServerAuthority()
}

internal fun extractBracketAwareHost(authority: String?): String? {
    val endpoint = authority?.substringAfterLast('@') ?: return null
    return if (endpoint.startsWith('[')) endpoint.substringAfter('[').substringBefore(']')
    else endpoint.substringBeforeLast(':', endpoint)
}

internal fun defaultPort(scheme: String): Int = when (scheme) {
    "http" -> 80
    "socks", "socks4", "socks4a", "socks5", "socks5h" -> 1080
    "anytls", "tuic", "https", "hysteria2", "hy2", "naive", "naive+https", "naive+quic" -> 443
    "ssh" -> 22
    else -> -1
}

internal fun decodeComponent(value: String?): String {
    if (value.isNullOrBlank()) return ""
    return value.decodeUrlComponentPreservingPlus()
}

internal fun Map<String, List<String>>.values(vararg names: String): List<String> =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry -> entry.key.equals(name, ignoreCase = true) }
            ?.value
            ?.filter(String::isNotBlank)
            ?.takeIf(List<String>::isNotEmpty)
    }.orEmpty()

internal fun Map<String, List<String>>.allValues(vararg names: String): List<String> =
    entries
        .filter { entry -> names.any { name -> entry.key.equals(name, ignoreCase = true) } }
        .flatMap { entry -> entry.value }

internal fun Map<String, List<String>>.naiveBoolean(
    label: String,
    vararg names: String,
): Boolean? {
    val values = allValues(*names)
    if (values.isEmpty()) return null
    val parsed = values.map { value ->
        when {
            value == "1" || value.equals("true", ignoreCase = true) -> true
            value == "0" || value.equals("false", ignoreCase = true) -> false
            else -> throw IllegalArgumentException("Naive URL $label is invalid")
        }
    }
    require(parsed.distinct().size == 1) {
        "Naive URL $label has conflicting values"
    }
    return parsed.first()
}

internal fun Map<String, List<String>>.naiveUdpOverTcpVersion(): Int? {
    val values = allValues("udp-over-tcp-version", "udp_over_tcp_version")
    if (values.isEmpty()) return null
    require(values.size == 1) {
        "Naive URL UDP over TCP version must be specified once"
    }
    return values.single().toIntOrNull()?.takeIf { it in 1..2 }
        ?: throw IllegalArgumentException("Naive URL UDP over TCP version is invalid")
}

internal fun Map<String, List<String>>.intOrZero(vararg names: String): Int =
    param(*names).filter(Char::isDigit).toIntOrNull() ?: 0

internal fun Map<String, List<String>>.bool(vararg names: String): Boolean =
    param(*names).let { it == "1" || it.equals("true", true) }

internal fun JsonObjectBuilder.putHysteria2LinkOptions(query: Map<String, List<String>>) {
    val password = query.param("obfs-password", "obfs_password")
    val min = query.param("minPacketSize", "obfs-min-packet-size")
    val max = query.param("maxPacketSize", "obfs-max-packet-size")
    val obfs = query.param("obfs").trim().lowercase()
    // NG and v2rayNG also encode Gecko as Salamander with packet sizes.
    val type = when {
        (obfs.isEmpty() || obfs == "salamander") && (min.isNotBlank() || max.isNotBlank()) -> "gecko"
        obfs.isNotEmpty() -> obfs
        password.isNotBlank() -> "salamander"
        else -> "none"
    }
    if (type != "none") {
        require(type == "salamander" || type == "gecko") { "Unsupported Hysteria2 obfuscation" }
        require(password.isNotBlank()) { "Missing Hysteria2 obfuscation password" }
        put("obfs", buildJsonObject {
            put("type", type)
            put("password", password)
            if (type == "gecko") {
                validateGeckoPacketSizes(min, max)
                if (min.isNotBlank()) put("min_packet_size", min.toInt())
                if (max.isNotBlank()) put("max_packet_size", max.toInt())
            }
        })
    }
    putIfPositive("up_mbps", bandwidthMbps(query.param("upmbps", "up"), minimumPositive = 1))
    putIfPositive("down_mbps", bandwidthMbps(query.param("downmbps", "down"), minimumPositive = 1))
    // Only an explicit link value is copied; an absent one gets the import default.
    if (query.param("disable_chrome_parrot").isNotBlank()) {
        put("disable_chrome_parrot", query.bool("disable_chrome_parrot"))
    }
}
