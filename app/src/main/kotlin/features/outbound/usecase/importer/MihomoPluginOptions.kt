// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.plugin.decodeMieruTrafficPattern
import features.outbound.model.isMieruCredential
import features.outbound.share.mieruMuxLevel
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import utils.putIfNotBlank
import utils.putIfPositive
import utils.putIfTrue
import utils.putStringArrayIfNotEmpty

internal fun JsonObjectBuilder.putMihomoMieru(proxy: Map<*, *>): Unit = with(proxy) {
    val transport = stringOrEmpty("transport").uppercase()
    require(transport in setOf("TCP", "UDP"))
    // The plugin binds one port and deliberately uses the standard handshake.
    require(stringOrEmpty("port-range").isBlank())
    require(stringOrEmpty("handshake-mode") in setOf("", "HANDSHAKE_STANDARD"))
    put("protocol", transport)
    put("username", requiredScalar("username").also { require(it.isMieruCredential()) })
    put("password", requiredScalar("password").also { require(it.isMieruCredential()) })
    stringOrEmpty("multiplexing").takeIf(String::isNotBlank)?.let {
        put("multiplexing", mieruMuxLevel(it).also { level -> require(level.isNotBlank()) })
    }
    stringOrEmpty("traffic-pattern").takeIf(String::isNotBlank)?.let {
        put("traffic_pattern", requireNotNull(decodeMieruTrafficPattern(it)).toString())
    }
}

internal fun JsonObjectBuilder.putMihomoShadowQuic(proxy: Map<*, *>): Unit = with(proxy) {
    put("password", requiredScalar("password"))
    putIfNotBlank("username", stringOrEmpty("username"))
    putIfNotBlank("server_name", stringOrEmpty("sni"))
    putStringArrayIfNotEmpty("alpn", stringList("alpn"))
    putIfTrue("udp_over_stream", bool("udp-over-stream"))
    put("zero_rtt", bool("zero-rtt"))
    put("mtu_discovery", !bool("disable-mtu-discovery"))
    putIfPositive("keep_alive_interval", intOrZero("keep-alive-interval"))
    val congestion = stringOrEmpty("congestion-controller").lowercase()
    require(congestion in setOf("", "bbr", "cubic", "brutal"))
    putIfNotBlank("congestion_control", congestion)
    if (congestion == "brutal") {
        val up = bandwidthMbps(get("up"))
        require(up > 0)
        put("brutal_up_mbps", up)
    }
}

internal fun JsonObjectBuilder.putMihomoSudoku(proxy: Map<*, *>): Unit = with(proxy) {
    put("key", requiredScalar("key"))
    val v2 = containsKey("server-key")
    val table = when (val mode = stringOrEmpty("table-type").lowercase()) {
        "" -> if (v2) "prefer_ascii" else "prefer_entropy"
        "ascii", "prefer_ascii" -> "prefer_ascii"
        "entropy", "prefer_entropy" -> "prefer_entropy"
        "up_ascii_down_entropy", "up_entropy_down_ascii" -> mode.also { require(!v2) }
        else -> error("Invalid Sudoku table type")
    }
    put("ascii", table)
    if (containsKey("padding-rate")) {
        val rate = requiredScalar("padding-rate").toDouble()
        require(rate in 0.0..1.0)
        put("padding_rate", rate)
    }
    val mask = if ("httpmask" in proxy) {
        val options = get("httpmask") as? Map<*, *> ?: error("Invalid Sudoku httpmask")
        // An explicit empty object enables v2 HTTP, a discarded alias alone must not.
        options.takeUnless { it.size == 1 && "multiplex" in it }
    } else null
    if (v2) {
        put("server_key", requiredScalar("server-key"))
        putIfNotBlank("udp_mode", stringOrEmpty("udp-mode"))
        if (containsKey("conns")) put("conns", requiredScalar("conns").toInt())
        if (mask != null && !mask.bool("disable")) {
            require(listOf("mode", "path-root").all { mask.stringOrEmpty(it).isBlank() })
            require("host" !in mask || mask["host"] is String)
            val scheme = if (mask.bool("tls")) "https" else "http"
            val host = mask.stringOrEmpty("host").ifBlank {
                val server = requiredScalar("server").removeSurrounding("[", "]")
                val port = requiredScalar("port")
                if (':' in server) "[$server]:$port" else "$server:$port"
            }
            require('/' !in host)
            putJsonObject("httpht") {
                put("enable", true)
                put("host", "$scheme://$host")
            }
        }
        return@with
    }
    require(!containsKey("udp-mode") && !containsKey("conns"))
    putIfNotBlank("aead", stringOrEmpty("aead-method"))
    putStringArrayIfNotEmpty("custom_tables", stringList("custom-tables"))
    if (containsKey("enable-pure-downlink")) put("enable_pure_downlink", bool("enable-pure-downlink"))
    putIfNotBlank("multiplex", stringOrEmpty("multiplex"))
    if (!mask.isNullOrEmpty()) {
        putJsonObject("httpmask") {
            if ("disable" in mask) put("disable", mask.bool("disable"))
            putIfNotBlank("mode", mask.stringOrEmpty("mode"))
            putIfNotBlank("host", mask.stringOrEmpty("host"))
            putIfNotBlank("path_root", mask.stringOrEmpty("path-root"))
            if ("tls" in mask) put("tls", mask.bool("tls"))
        }
    }
}

// SIP003 treats tls as a flag and mux as an integer, not as YAML booleans.
internal fun Map<*, *>.shadowsocksPluginOptions(plugin: String): String {
    val mode = stringOrEmpty("mode")
    val host = stringOrEmpty("host").ifBlank { "bing.com" }.escapeSip003()
    if (plugin == "obfs-local") {
        require(mode in setOf("http", "tls"))
        return "obfs=$mode;obfs-host=$host"
    }
    require(mode == "websocket")
    require(map("headers").isEmpty())
    val tls = bool("tls")
    if (tls) {
        require(!bool("skip-cert-verify") && clientFingerprint(reality = false).isBlank())
        require(listOf("fingerprint", "certificate", "private-key").none { stringOrEmpty(it).isNotBlank() })
    }
    return buildList {
        add("mode=websocket")
        add("host=$host")
        stringOrEmpty("path").takeIf(String::isNotBlank)?.let { add("path=" + it.escapeSip003()) }
        if (tls) add("tls")
        if ("mux" in this@shadowsocksPluginOptions) add(if (bool("mux")) "mux=1" else "mux=0")
    }.joinToString(";")
}

private fun String.escapeSip003(): String = replace("\\", "\\\\").replace(";", "\\;")
