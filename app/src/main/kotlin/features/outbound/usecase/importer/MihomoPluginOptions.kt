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
    putIfNotBlank("aead", stringOrEmpty("aead-method"))
    val table = stringOrEmpty("table-type")
    require(table in setOf("", "prefer_ascii", "prefer_entropy"))
    putIfNotBlank("ascii", table)
    putStringArrayIfNotEmpty("custom_tables", stringList("custom-tables").ifEmpty { stringList("custom-table") })
    for (name in listOf("padding-min", "padding-max")) {
        if (containsKey(name)) {
            val value = requiredScalar(name).toInt()
            require(value in 0..100)
            put(name.replace('-', '_'), value)
        }
    }
    if (containsKey("enable-pure-downlink")) put("enable_pure_downlink", bool("enable-pure-downlink"))
    val mask = map("httpmask")
    val multiplex = mask.stringOrEmpty("multiplex")
        .ifBlank { stringOrEmpty("http-mask-multiplex") }.ifBlank { stringOrEmpty("multiplex") }
    putIfNotBlank("multiplex", multiplex)
    if (mask.isNotEmpty() || keys.any { it.toString().startsWith("http-mask") || it == "path-root" }) {
        putJsonObject("httpmask") {
            val disabled = if ("httpmask" in proxy) mask.bool("disable") else "http-mask" in proxy && !bool("http-mask")
            put("disable", disabled)
            putIfNotBlank("mode", mask.stringOrEmpty("mode").ifBlank { stringOrEmpty("http-mask-mode") })
            putIfNotBlank("host", mask.stringOrEmpty("host").ifBlank { stringOrEmpty("http-mask-host") })
            putIfNotBlank("path_root", mask.stringOrEmpty("path-root").ifBlank { stringOrEmpty("path-root") })
            put("tls", if ("httpmask" in proxy) mask.bool("tls") else bool("http-mask-tls"))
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
