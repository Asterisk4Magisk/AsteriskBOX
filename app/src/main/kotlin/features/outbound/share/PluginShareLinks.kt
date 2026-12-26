// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.ShareUriEndpoint
import engine.singbox.buildShareUri
import engine.singbox.config.SingBoxJson
import engine.singbox.encodeShareCredentials
import engine.singbox.plugin.decodeMieruTrafficPattern
import engine.singbox.plugin.encodeMieruTrafficPatternBase64
import engine.singbox.plugin.invalidSudokuField
import engine.singbox.plugin.mieruMultiplexingLevel
import engine.singbox.plugin.sudokuHttphtOptions
import engine.singbox.plugin.textList
import features.outbound.model.validateMieruShareFields
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import utils.booleanOrFalse
import utils.decodeUrlComponentPreservingPlus
import utils.encodeUrlComponent
import utils.intOrZero
import utils.objectValue
import utils.parseUrlQueryPairs
import utils.putStringArrayIfNotEmpty
import utils.stringListValue
import utils.stringOrEmpty
import java.net.URI
import java.net.URLDecoder
import kotlin.io.encoding.Base64

/**
 * Share links of the plugin-backed protocols. Formats follow husi:
 * `mieru://` and `mierus://` (Mieru), `sq://` or `shadowquic://` (ShadowQUIC, community
 * format of RealBikiniBottom/QuicProxy discussion 2) and `juicity://`;
 * `sudoku://` carries either version, and `tsudoku://` carries v2.
 */
internal val PluginShareLinkSchemes = setOf("mieru", "mierus", "sq", "shadowquic", "juicity", "sudoku", "tsudoku")

internal fun parsePluginShareLink(link: String): JsonObject? {
    val scheme = link.substringBefore("://").lowercase()
    if (scheme !in PluginShareLinkSchemes) return null
    if (scheme == "mieru") return parseMieruClientLink(link)
    if (scheme == "sudoku" && '@' !in link.substringBefore('#')) return parseSudokuShareLink(link)
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    val host = (uri.host ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':'))
        ?.removeSurrounding("[", "]")
        ?.takeIf(String::isNotBlank)
        ?: return null
    val queryPairs = parseUrlQueryPairs(uri.rawQuery)
    val query = queryPairs.toMap()
    // Split on ':' before decoding: ':' inside a credential is percent-encoded
    // by the encoder, so decoding first would split at the wrong place.
    val rawUserInfo = uri.rawUserInfo.orEmpty()
    val username = rawUserInfo.substringBefore(':', "").decodeUrlComponentPreservingPlus()
    val password = rawUserInfo.substringAfter(':', "").decodeUrlComponentPreservingPlus()
    val port = if (uri.port == -1) {
        443
    } else {
        require(uri.port in 1..65535) { "invalid port" }
        uri.port
    }
    val fragment = uri.rawFragment.orEmpty().decodeUrlComponentPreservingPlus()
    return when (scheme) {
        "sudoku", "tsudoku" -> {
            require(uri.port != -1 && uri.rawPath.orEmpty() in setOf("", "/"))
            parseSudokuV2Link(host, port, username, password, query, fragment)
        }

        "mierus" -> buildJsonObject {
            put("type", "mieru")
            // husi writes the name into `profile`; older links use the fragment.
            // mieru encodes its query as a form (url.Values), where '+' is a space.
            val profile = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { item -> item.substringBefore('=') == "profile" }
                ?.substringAfter('=', "")
                ?.let { value -> runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value) }
                .orEmpty()
            val tag = fragment.ifBlank { profile }
            if (tag.isNotBlank()) put("tag", tag)
            put("server", host)
            require(query["handshake-mode"].orEmpty() in setOf("", "HANDSHAKE_DEFAULT", "HANDSHAKE_STANDARD"))
            val ports = queryPairs.filter { [key, _] -> key == "port" }.map { [_, value] -> value }
            val protocols = queryPairs.filter { [key, _] -> key == "protocol" }.map { [_, value] -> value }
            require(ports.size <= 1 && protocols.size <= 1)
            val protocol = protocols.singleOrNull()?.uppercase() ?: "TCP"
            require(protocol in setOf("TCP", "UDP"))
            put("server_port", ports.singleOrNull()?.let(::mieruBindingPort) ?: port)
            put("protocol", protocol)
            put("username", username)
            put("password", password)
            query["mtu"]?.let { value -> put("mtu", value.toInt()) }
            query["multiplexing"]?.let { level -> put("multiplexing", mieruMuxLevel(level)) }
            query["traffic-pattern"]?.takeIf(String::isNotBlank)?.let { pattern ->
                put("traffic_pattern", requireNotNull(decodeMieruTrafficPattern(pattern)).toString())
            }
        }.also { it.validateMieruShareFields() }

        "sq", "shadowquic" -> buildJsonObject {
            put("type", "shadowquic")
            put("server", host)
            put("server_port", port)
            put("username", username)
            put("password", password)
            query["sni"]?.takeIf(String::isNotBlank)?.let { put("server_name", it) }
            // The format defaults udp_mode to stream and turns 0-RTT on whenever
            // zero_rtt is present, whatever its value.
            val udpMode = query["udp_mode"] ?: query["udp_mod"]
            put("udp_over_stream", udpMode == null || udpMode == "stream")
            if (query.containsKey("zero_rtt")) put("zero_rtt", true)
            // Links carry no Brutal bandwidth, so Brutal falls back to the default like copa.
            query["congestion"]?.takeIf { it != "copa" && it != "brutal" }?.let { put("congestion_control", it) }
            val mtu = query["mtu"]?.toIntOrNull() ?: 1280
            put("initial_mtu", mtu)
            put("min_mtu", mtu)
            query["alpn"]?.takeIf(String::isNotBlank)?.let { put("alpn", it) }
            val tag = fragment.ifBlank { query["tag"].orEmpty() }
            if (tag.isNotBlank()) put("tag", tag)
        }

        else -> buildJsonObject {
            require(username.isNotBlank()) { "juicity uuid is empty" }
            require(password.isNotBlank()) { "juicity password is empty" }
            put("type", "juicity")
            put("server", host)
            put("server_port", port)
            put("uuid", username)
            put("password", password)
            query["sni"]?.takeIf(String::isNotBlank)?.let { put("sni", it) }
            if (query["allow_insecure"]?.let(::parseFlag) == true) put("allow_insecure", true)
            query["pinned_certchain_sha256"]?.takeIf(String::isNotBlank)?.let { put("pin_sha256", it) }
            query["congestion_control"]?.takeIf(String::isNotBlank)?.let {
                put("congestion_control", it)
            }
            if (fragment.isNotBlank()) put("tag", fragment)
        }
    }
}

internal fun encodePluginShareUrl(type: String, outbound: JsonObject, remarks: String): String? {
    val server = outbound.stringOrEmpty("server").removeSurrounding("[", "]")
    if (server.isBlank()) return null
    val port = outbound.intOrZero("server_port").takeIf { it > 0 } ?: 443
    val hostPart = if (server.contains(':')) "[$server]" else server
    return when (type) {
        // Official mieru simple link: port and protocol are query parameters,
        // enum values use their protobuf names (mieru pkg/appctl/url.go). The
        // port is repeated in the authority, which mieru ignores, for husi and
        // older AsteriskBOX builds that only read it there.
        "mieru" -> buildString {
            outbound.validateMieruShareFields()
            append("mierus://")
            append(outbound.stringOrEmpty("username").encodeUrlComponent())
            append(':')
            append(outbound.stringOrEmpty("password").encodeUrlComponent())
            append('@')
            append(hostPart)
            append(':')
            append(port)
            val params = buildList {
                if ("mtu" in outbound) add("mtu" to outbound.intOrZero("mtu").toString())
                mieruMultiplexingLevel(outbound.stringOrEmpty("multiplexing"))?.let { level ->
                    add("multiplexing" to level)
                }
                add("port" to port.toString())
                add("profile" to remarks.ifBlank { "default" })
                add("protocol" to outbound.stringOrEmpty("protocol").ifBlank { "TCP" }.uppercase())
                outbound.stringOrEmpty("traffic_pattern").takeIf(String::isNotBlank)?.let { raw ->
                    add("traffic-pattern" to requireNotNull(encodeMieruTrafficPatternBase64(raw)))
                }
            }
            appendQuery(params)
        }

        "shadowquic" -> {
            if (outbound.stringOrEmpty("sub_protocol").equals("sunnyquic", ignoreCase = true)) {
                return null
            }
            buildString {
                append("sq://")
                append(outbound.stringOrEmpty("username").encodeUrlComponent())
                append(':')
                append(outbound.stringOrEmpty("password").encodeUrlComponent())
                append('@')
                append(hostPart)
                append(':')
                append(port)
                val mtu = outbound.intOrZero("initial_mtu").takeIf { it > 0 } ?: 1280
                val params = buildList {
                    add("sni" to outbound.stringOrEmpty("server_name").ifBlank { server })
                    add(
                        "udp_mode" to if (outbound.booleanOrFalse("udp_over_stream")) {
                            "stream"
                        } else {
                            "datagram"
                        },
                    )
                    if (outbound.booleanOrFalse("zero_rtt")) add("zero_rtt" to "true")
                    outbound.stringOrEmpty("congestion_control")
                        .takeIf { it.isNotBlank() && it != "brutal" }
                        ?.let { add("congestion" to it) }
                    add("mtu" to mtu.toString())
                    textList(outbound, "alpn").takeIf { it.isNotEmpty() }?.let { alpns ->
                        add("alpn" to alpns.joinToString(","))
                    }
                }
                appendQuery(params)
                if (remarks.isNotBlank()) append('#').append(remarks.encodeUrlComponent())
            }
        }

        "juicity" -> buildString {
            append("juicity://")
            append(outbound.stringOrEmpty("uuid").encodeUrlComponent())
            append(':')
            append(outbound.stringOrEmpty("password").encodeUrlComponent())
            append('@')
            append(hostPart)
            append(':')
            append(port)
            val params = buildList {
                outbound.stringOrEmpty("sni").takeIf(String::isNotBlank)?.let { add("sni" to it) }
                if (outbound.booleanOrFalse("allow_insecure")) add("allow_insecure" to "1")
                outbound.stringOrEmpty("pin_sha256").takeIf(String::isNotBlank)?.let {
                    add("pinned_certchain_sha256" to it)
                }
                outbound.stringOrEmpty("congestion_control").takeIf(String::isNotBlank)?.let {
                    add("congestion_control" to it)
                }
            }
            appendQuery(params)
            if (remarks.isNotBlank()) append('#').append(remarks.encodeUrlComponent())
        }

        "sudoku" -> when {
            outbound.invalidSudokuField() != null -> null
            "server_key" in outbound -> encodeSudokuV2Link(outbound, ShareUriEndpoint(server, port), remarks)
            else -> encodeSudokuShareLink(outbound, server, port, remarks)
        }

        else -> null
    }
}

private fun StringBuilder.appendQuery(params: List<Pair<String, String>>) {
    if (params.isEmpty()) return
    append('?')
    append(params.joinToString("&") { [key, value] -> "$key=${value.encodeUrlComponent()}" })
}

internal fun mieruBindingPort(value: String): Int {
    val parts = value.split('-')
    require(parts.size <= 2 && parts.first() == parts.last())
    return parts.first().trim().toInt().also { require(it in 1..65535) }
}

private fun parseFlag(value: String): Boolean =
    value.isNotEmpty() && value != "0" && !value.equals("false", ignoreCase = true)

/** Editor value for a link's multiplexing level; mieru calls the middle level MIDDLE. */
internal fun mieruMuxLevel(value: String): String = when (mieruMultiplexingLevel(value)) {
    "MULTIPLEXING_OFF" -> "OFF"
    "MULTIPLEXING_LOW" -> "LOW"
    "MULTIPLEXING_MIDDLE" -> "MEDIUM"
    "MULTIPLEXING_HIGH" -> "HIGH"
    else -> ""
}

/**
 * `sudoku://` + unpadded base64url of a JSON payload with short keys, as
 * written by SUDOKU-ASCII/sudoku (`internal/config/shortlink.go`). Missing
 * AEAD and table mode default to `none` and entropy. The format has no
 * padding rate. A `#fragment` supplies the name when `n` is missing.
 */
private fun parseSudokuShareLink(link: String): JsonObject {
    val body = link.substringAfter("://")
    val encoded = body.substringBefore('#')
    val payload = runCatching {
        SingBoxJson.parseToJsonElement(SudokuLinkBase64.decode(encoded).decodeToString()) as JsonObject
    }.getOrElse { throw IllegalArgumentException("invalid sudoku link payload") }
    val tag = payload.stringOrEmpty("n").ifBlank { body.substringAfter('#', "").decodeUrlComponentPreservingPlus() }
    val host = payload.stringOrEmpty("h").removeSurrounding("[", "]")
    val port = payload.intOrZero("p")
    val key = payload.stringOrEmpty("k")
    require(host.isNotBlank() && port in 1..65535 && key.isNotBlank()) { "sudoku link misses host, port or key" }
    return buildJsonObject {
        put("type", "sudoku")
        if (tag.isNotBlank()) put("tag", tag)
        put("server", host)
        put("server_port", port)
        put("key", key)
        put("aead", payload.stringOrEmpty("e").ifBlank { "none" })
        put(
            "ascii",
            when (val ascii = payload.stringOrEmpty("a").trim().lowercase()) {
                "ascii", "prefer_ascii" -> "prefer_ascii"
                "", "entropy", "prefer_entropy" -> "prefer_entropy"
                else -> ascii
            },
        )
        val tables = payload.stringListValue("ts").ifEmpty { payload.stringListValue("t") }
        putStringArrayIfNotEmpty("custom_tables", tables)
        if (payload.booleanOrFalse("x")) put("enable_pure_downlink", false)
        payload.stringOrEmpty("hx").takeIf(String::isNotBlank)?.let { mode -> put("multiplex", mode.lowercase()) }
        val mask = buildJsonObject {
            if (payload.booleanOrFalse("hd")) put("disable", true)
            payload.stringOrEmpty("hm").takeIf(String::isNotBlank)?.let { mode -> put("mode", mode) }
            if (payload.booleanOrFalse("ht")) put("tls", true)
            payload.stringOrEmpty("hh").takeIf(String::isNotBlank)?.let { maskHost -> put("host", maskHost) }
            payload.stringOrEmpty("hy").takeIf(String::isNotBlank)?.let { root -> put("path_root", root) }
        }
        if (mask.isNotEmpty()) put("httpmask", mask)
    }
}

private fun encodeSudokuShareLink(outbound: JsonObject, server: String, port: Int, remarks: String): String? {
    // The v1 link cannot carry a nonzero padding rate. Keep JSON sharing available.
    if ("padding_rate" in outbound && outbound.stringOrEmpty("padding_rate").toDouble() != 0.0) return null
    val mask = outbound.objectValue("httpmask")
    val multiplex = outbound.stringOrEmpty("multiplex").lowercase()
    val pureDownlink = outbound.stringOrEmpty("enable_pure_downlink").toBooleanStrictOrNull() ?: true
    val tables = textList(outbound, "custom_tables")
    val payload = buildJsonObject {
        if (remarks.isNotBlank()) put("n", remarks)
        put("h", server)
        put("p", port)
        put("k", outbound.stringOrEmpty("key"))
        put(
            "a",
            when (val ascii = outbound.stringOrEmpty("ascii").trim().lowercase()) {
                "ascii", "prefer_ascii" -> "ascii"
                "", "entropy", "prefer_entropy" -> "entropy"
                else -> ascii
            },
        )
        put("e", outbound.stringOrEmpty("aead").ifBlank { "chacha20-poly1305" })
        put("m", 1080)
        if (!pureDownlink) put("x", true)
        if (tables.size == 1) put("t", tables.single()) else putStringArrayIfNotEmpty("ts", tables)
        if (mask != null) {
            if (mask.booleanOrFalse("disable")) put("hd", true)
            mask.stringOrEmpty("mode").lowercase().takeIf { it.isNotBlank() && it != "legacy" }?.let { put("hm", it) }
            if (mask.booleanOrFalse("tls")) put("ht", true)
            mask.stringOrEmpty("host").takeIf(String::isNotBlank)?.let { put("hh", it) }
            mask.stringOrEmpty("path_root").takeIf(String::isNotBlank)?.let { put("hy", it) }
        }
        multiplex.takeIf { it.isNotBlank() && it != "off" }?.let { put("hx", it) }
    }
    return "sudoku://" + SudokuLinkBase64.encode(payload.toString().encodeToByteArray())
}

// The official v2 URI puts the server public key and the user's private key
// in userinfo. Routing, DNS and local listeners belong to BOX.
private fun parseSudokuV2Link(
    server: String,
    port: Int,
    serverKey: String,
    privateKey: String,
    query: Map<String, String>,
    tag: String,
): JsonObject = buildJsonObject {
    require("expose" !in query) { "Sudoku reverse proxy is unsupported" }
    put("type", "sudoku")
    if (tag.isNotBlank()) put("tag", tag)
    put("server", server)
    put("server_port", port)
    put("server_key", serverKey)
    put("key", privateKey)
    query["udp"]?.let { put("udp_mode", it) }
    query["conns"]?.let { put("conns", it.toInt()) }
    query["padding-rate"]?.let { put("padding_rate", it.toDouble()) }
    query["low-entropy"]?.let { put("ascii", if (it.toBooleanStrict()) "prefer_entropy" else "prefer_ascii") }
    query["httpht"]?.let { raw ->
        put("httpht", sudokuHttphtOptions(SingBoxJson.parseToJsonElement(raw).jsonObject))
    }
}.also { require(it.invalidSudokuField() == null) { "Invalid Sudoku v2 link" } }

private fun encodeSudokuV2Link(outbound: JsonObject, endpoint: ShareUriEndpoint, remarks: String): String = buildShareUri(
    scheme = "sudoku",
    endpoint = endpoint,
    encodedUserInfo = encodeShareCredentials(outbound.stringOrEmpty("server_key"), outbound.stringOrEmpty("key")),
    parameters = buildList {
        outbound.stringOrEmpty("udp_mode").takeIf(String::isNotBlank)?.let { add("udp" to it) }
        if ("conns" in outbound) add("conns" to outbound.stringOrEmpty("conns"))
        if ("padding_rate" in outbound) add("padding-rate" to outbound.stringOrEmpty("padding_rate"))
        if (outbound.stringOrEmpty("ascii").trim().lowercase() in setOf("prefer_entropy", "entropy")) {
            add("low-entropy" to "true")
        }
        outbound.objectValue("httpht")?.takeIf { it.booleanOrFalse("enable") }?.let { http ->
            add("httpht" to sudokuHttphtOptions(http).toString())
        }
    },
    remarks = remarks,
)

private val SudokuLinkBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
