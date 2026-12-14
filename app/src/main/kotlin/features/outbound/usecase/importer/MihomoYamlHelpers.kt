// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.isHttpHeaderName
import utils.putIfPositive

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
        stringOrEmpty("client-fingerprint").isNotBlank() ||
        stringOrEmpty("fingerprint").isNotBlank() ||
        stringOrEmpty("name-cert-verify").let { name ->
            val serverName = stringOrEmpty("servername")
                .ifBlank { stringOrEmpty("sni") }
                .ifBlank { stringOrEmpty("server") }
            name.isNotBlank() && !name.equals(serverName, ignoreCase = true)
        } ||
        stringList("alpn").isNotEmpty() ||
        map("reality-opts").isNotEmpty() ||
        stringOrEmpty("certificate").isNotBlank() ||
        stringOrEmpty("private-key").isNotBlank()
}

internal fun Map<*, *>.naiveExtraHeaders(): JsonObject? {
    val rawHeaders = firstValue("extra-headers", "extra_headers") ?: return null
    val headers = rawHeaders as? Map<*, *>
        ?: throw IllegalArgumentException("Mihomo Naive extra headers must be a mapping")
    if (headers.isEmpty()) return null
    return buildJsonObject {
        headers.forEach { (key, value) ->
            val name = key?.toString()?.trim().orEmpty()
            require(name.isHttpHeaderName()) {
                "Mihomo Naive extra header name is invalid"
            }
            when (value) {
                is Iterable<*> -> {
                    val values = value.mapNotNull { item ->
                        item?.toString()?.takeIf(String::isNotBlank)
                    }
                    require(values.isNotEmpty()) {
                        "Mihomo Naive extra header value is required"
                    }
                    put(name, JsonArray(values.map(::JsonPrimitive)))
                }
                null -> throw IllegalArgumentException(
                    "Mihomo Naive extra header value is required",
                )
                else -> put(name, value.toString())
            }
        }
    }
}

internal fun Map<*, *>.stringList(name: String): List<String> = when (val value = get(name)) {
    is Iterable<*> -> value.mapNotNull { item -> item?.toString()?.takeIf(String::isNotBlank) }
    null -> emptyList()
    else -> listOf(value.toString()).filter(String::isNotBlank)
}

internal fun Map<*, *>.headerValues(name: String): List<String> {
    val headers = map("headers")
    val value = headers.entries
        .firstOrNull { entry -> entry.key?.toString()?.equals(name, ignoreCase = true) == true }
        ?.value
    return when (value) {
        is Iterable<*> -> value.mapNotNull { item ->
            item?.toString()?.takeIf(String::isNotBlank)
        }
        null -> emptyList()
        else -> listOf(value.toString()).filter(String::isNotBlank)
    }
}

internal fun Map<*, *>.headers(excludedNames: Set<String> = emptySet()): JsonObject? {
    val headers = map("headers")
    if (headers.isEmpty()) return null
    return buildJsonObject {
        headers.forEach { (key, value) ->
            if (key == null || value == null) return@forEach
            if (excludedNames.any { name -> key.toString().equals(name, ignoreCase = true) }) {
                return@forEach
            }
            when (value) {
                is Iterable<*> -> {
                    val values = value.mapNotNull { item ->
                        item?.toString()?.takeIf(String::isNotBlank)
                    }
                    if (values.isNotEmpty()) {
                        put(key.toString(), JsonArray(values.map(::JsonPrimitive)))
                    }
                }
                else -> value.toString().takeIf(String::isNotBlank)?.let { text ->
                    put(key.toString(), text)
                }
            }
        }
    }.takeIf(JsonObject::isNotEmpty)
}

internal fun Map<*, *>.portRanges(name: String): List<String> =
    normalizePortRanges(stringList(name).joinToString(","))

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
