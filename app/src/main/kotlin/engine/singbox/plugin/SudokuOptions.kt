// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.plugin

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.booleanOrNull
import utils.intOrNull
import utils.objectValue
import utils.stringOrEmpty
import java.net.URI
import kotlin.io.encoding.Base64

internal val SudokuAeadMethods = listOf("", "chacha20-poly1305", "aes-128-gcm", "none")
internal val SudokuMultiplexModes = listOf("", "off", "auto", "on")
internal val SudokuHttpMaskModes = listOf("", "legacy", "stream", "poll", "auto", "ws")
internal val SudokuUdpModes = listOf("on", "off", "force")
internal val SudokuV2TableModes = listOf("", "prefer_ascii", "prefer_entropy")
internal val SudokuV1TableModes = SudokuV2TableModes + listOf("up_ascii_down_entropy", "up_entropy_down_ascii")

private val SudokuKeyBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

// Both versions use type "sudoku". As in Mihomo, the server public key selects v2.
internal fun JsonObject.invalidSudokuField(): String? {
    val key = stringOrEmpty("key")
    if (key.isBlank()) return "key"
    if ("padding_rate" in this) {
        val rate = stringOrEmpty("padding_rate").toDoubleOrNull() ?: return "padding_rate"
        if (rate !in 0.0..1.0) return "padding_rate"
    }
    val v2 = "server_key" in this
    val modes = if (v2) SudokuV2TableModes else SudokuV1TableModes
    val table = optionalString("ascii")?.trim()?.lowercase()
    if (table !in modes && table != "ascii" && table != "entropy") return "ascii"
    if (!v2) return invalidSudokuV1Field()

    if (!stringOrEmpty("server_key").isSudokuKey()) return "server_key"
    if (!key.isSudokuKey()) return "key"
    val udp = optionalString("udp_mode")
    if (udp != "" && udp !in SudokuUdpModes) return "udp_mode"
    if ("conns" in this && intOrNull("conns") !in 1..256) return "conns"
    if ("httpht" !in this) return null
    val http = objectValue("httpht") ?: return "httpht.enable"
    val enabled = http.booleanOrNull("enable")
    if ("enable" in http && enabled == null) return "httpht.enable"
    val host = http.optionalString("host") ?: return "httpht.host"
    if (enabled == true && !host.isSudokuHttphtUrl(requireHttps = udp == "force")) return "httpht.host"
    return null
}

private fun JsonObject.invalidSudokuV1Field(): String? {
    if ("udp_mode" in this || "conns" in this || "httpht" in this) return "server_key"
    if (optionalString("aead") !in SudokuAeadMethods) return "aead"
    if (optionalString("multiplex")?.trim()?.lowercase() !in SudokuMultiplexModes) return "multiplex"
    if ("httpmask" !in this) return null
    val mask = objectValue("httpmask") ?: return "httpmask.disable"
    if (mask.optionalString("mode")?.trim()?.lowercase() !in SudokuHttpMaskModes) return "httpmask.mode"
    return null
}

// An absent option uses its default. A value of the wrong JSON type must not select that default.
private fun JsonObject.optionalString(name: String): String? {
    val value = this[name] ?: return ""
    return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
}

private fun String.isSudokuKey(): Boolean =
    length == 43 && runCatching { SudokuKeyBase64.decode(this).size == 32 }.getOrDefault(false)

private fun String.isSudokuHttphtUrl(requireHttps: Boolean): Boolean {
    if (isEmpty()) return !requireHttps
    val url = runCatching { URI(this) }.getOrNull() ?: return false
    if (url.scheme != "https" && (requireHttps || url.scheme != "http")) return false
    return !url.host.isNullOrBlank() && url.rawUserInfo == null && url.rawQuery == null && url.rawFragment == null
}

// Share links and the plugin accept only these two options.
internal fun sudokuHttphtOptions(http: JsonObject): JsonObject = buildJsonObject {
    if ("enable" in http) put("enable", requireNotNull(http.booleanOrNull("enable")))
    http["host"]?.let { put("host", it) }
}
