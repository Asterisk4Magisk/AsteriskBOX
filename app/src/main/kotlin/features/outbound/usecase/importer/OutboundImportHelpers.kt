// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import features.outbound.model.validateGeckoPacketSizes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.putIfNotBlank
import utils.putIfPositive

internal fun canonicalV2RayTransport(transport: String): String? =
    when (transport.lowercase()) {
        "", "tcp", "raw" -> "tcp"
        "http", "h2", "http2" -> "http"
        "ws", "websocket" -> "ws"
        "quic" -> "quic"
        "grpc" -> "grpc"
        "httpupgrade", "http-upgrade", "http_upgrade" -> "httpupgrade"
        else -> null
    }

internal val TlsCapableOutboundTypes =
    setOf(
        "http",
        "naive",
        "vmess",
        "vless",
        "trojan",
        "hysteria",
        "hysteria2",
        "shadowtls",
        "tuic",
        "anytls",
    )

internal class MissingHysteriaBandwidth : IllegalArgumentException()

internal fun List<String>.usesPortHopping(): Boolean =
    size > 1 || any { it.substringBefore(':') != it.substringAfter(':') }

internal fun JsonObjectBuilder.putServerPorts(port: Int, ranges: List<String>) {
    if (ranges.isEmpty()) {
        put("server_port", port)
    } else if (!ranges.usesPortHopping()) {
        put("server_port", ranges.single().substringBefore(':').toInt())
    } else {
        // sing-quic expects a colon in every server_ports entry, including individual ports.
        put("server_ports", JsonArray(ranges.map { range ->
            JsonPrimitive(if (':' !in range) "$range:$range" else range)
        }))
    }
}

internal fun JsonObjectBuilder.putHysteria2Obfs(type: String, password: String, min: String, max: String) {
    if (type.isBlank()) return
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

internal fun normalizePortRanges(value: String): List<String> =
    value.split(',')
        .map(String::trim)
        .filter(String::isNotBlank)
        .let { items ->
            val result = mutableListOf<String>()
            items.forEach { item ->
                val normalized = item.replace(Regex("""^(\d+)-(\d+)$"""), "$1:$2")
                val bounds = normalized.split(':')
                    .map { it.toIntOrNull() ?: return emptyList() }
                when (bounds.size) {
                    1 if bounds[0] in 1..65535 -> Unit
                    2 if bounds[0] in 1..65535 &&
                            bounds[1] in bounds[0]..65535 -> Unit

                    else -> return emptyList()
                }
                result += normalized
            }
            result
        }

internal fun canonicalShadowsocksPlugin(plugin: String): String? =
    when (plugin.lowercase()) {
        "obfs", "obfs-local", "simple-obfs" -> "obfs-local"
        "v2ray", "v2ray-plugin" -> "v2ray-plugin"
        else -> null
    }

internal fun normalizeShadowsocksPlugin(
    plugin: String,
    options: String,
): Pair<String, String>? {
    val normalizedName = canonicalShadowsocksPlugin(plugin) ?: return null
    if (normalizedName != "obfs-local") return normalizedName to options
    val normalizedOptions = options.split(';')
        .map(String::trim)
        .filter(String::isNotBlank).joinToString(";") { option ->
            val key = option.substringBefore('=')
            val value = option.substringAfter('=', "")
            when {
                key.equals("mode", ignoreCase = true) -> "obfs=$value"
                key.equals("host", ignoreCase = true) -> "obfs-host=$value"
                else -> option
            }
        }
    return normalizedName to normalizedOptions
}

internal fun bandwidthMbps(value: Any?, minimumPositive: Int = 0): Int {
    if (value is Number) return value.toInt().coerceAtLeast(0)
    val text = value?.toString()?.trim().orEmpty()
    text.toIntOrNull()?.let { return it.coerceAtLeast(0) }
    val match = Regex(
        """^(\d+(?:\.\d+)?)\s*([KMGT]?)([bB])ps$""",
        RegexOption.IGNORE_CASE,
    ).matchEntire(text) ?: return 0
    val amount = match.groupValues[1].toDoubleOrNull() ?: return 0
    if (amount == 0.0) return 0
    val prefixFactor = when (match.groupValues[2].uppercase()) {
        "K" -> 0.001
        "M" -> 1.0
        "G" -> 1_000.0
        "T" -> 1_000_000.0
        else -> 0.000001
    }
    val byteFactor = if (match.groupValues[3] == "B") 8.0 else 1.0
    return kotlin.math.round(amount * prefixFactor * byteFactor)
        .toInt()
        .coerceAtLeast(minimumPositive)
}

internal fun JsonObjectBuilder.putHysteriaBandwidth(
    name: String,
    value: Any?,
) {
    when (value) {
        is Number -> putIfPositive("${name}_mbps", value.toInt())
        null -> Unit
        else -> {
            val text = value.toString().trim()
            val numeric = text.toIntOrNull()
            if (numeric != null) {
                putIfPositive("${name}_mbps", numeric)
            } else {
                putIfNotBlank(name, text)
            }
        }
    }
}

internal fun JsonObjectBuilder.putUdpOverTcp(proxy: Map<*, *>) {
    if (!proxy.bool("udp-over-tcp")) return
    val version = proxy.intOrZero("udp-over-tcp-version")
    if (version > 0) {
        put("udp_over_tcp", buildJsonObject {
            put("enabled", true)
            put("version", version)
        })
    } else {
        put("udp_over_tcp", true)
    }
}

internal fun JsonObjectBuilder.putPacketEncoding(
    value: String,
    noneDisablesEncoding: Boolean = false,
) {
    val encoding = value.trim()
    if (!encoding.equals("none", ignoreCase = true)) {
        putIfNotBlank("packet_encoding", encoding)
    } else if (noneDisablesEncoding) {
        // A VLESS share link can use "none" to disable encapsulation. Omission enables XUDP.
        put("packet_encoding", "")
    }
}
