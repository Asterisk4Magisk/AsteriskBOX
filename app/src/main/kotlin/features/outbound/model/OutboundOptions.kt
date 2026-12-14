// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.model

import app.OutboundState
import engine.singbox.config.SingBoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import utils.intOrNull
import utils.stringOrEmpty
import utils.stringOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val XhttpModes = listOf("", "auto", "packet-up", "stream-up", "stream-one")
internal val NaiveQuicCongestionControls = listOf("", "bbr", "bbr2", "cubic", "reno")
internal val VmessEncryptionMethods = listOf("auto", "none", "zero", "aes-128-gcm", "chacha20-poly1305")

internal val SupportedSingBoxProxyOutboundTypes = linkedSetOf(
    "socks",
    "http",
    "naive",
    "shadowsocks",
    "vmess",
    "trojan",
    "hysteria",
    "vless",
    "shadowtls",
    "tuic",
    "hysteria2",
    "anytls",
    "snell",
    "ssh",
    "mieru",
    "shadowquic",
    "juicity",
    "sudoku",
)

internal data class OutboundMetadata(
    val pingHost: String? = null,
    val endpointSummary: String? = null,
)

internal fun parseOutboundMetadata(outbound: OutboundState): OutboundMetadata {
    val json = runCatching { SingBoxJson.parseToJsonElement(outbound.json) as? JsonObject }.getOrNull()
    val server = json?.stringOrNull("server") ?: return OutboundMetadata()
    val port = json.stringOrNull("server_port")
    val endpointSummary = when {
        port.isNullOrBlank() -> server
        ':' in server && !server.startsWith('[') -> "[$server]:$port"
        else -> "$server:$port"
    }
    return OutboundMetadata(
        pingHost = server.trim().removeSurrounding("[", "]").takeIf(String::isNotEmpty),
        endpointSummary = endpointSummary,
    )
}

internal fun JsonObject.asOutboundConfig(): JsonObject =
    JsonObject(mapOf("outbounds" to JsonArray(listOf(this))))

// sing-box parrots Chrome's QUIC handshake for Hysteria2 by default. That handshake
// fails against Ed25519 certificates and rejects disable_sni, certificate_pin_sha256,
// certificate_server_name and client certificates, so new nodes turn it off unless
// the source states a value.
internal fun JsonObject.withHysteria2ChromeParrotDefault(): JsonObject =
    if (stringOrNull("type") != "hysteria2" || HYSTERIA2_DISABLE_CHROME_PARROT in this) {
        this
    } else {
        JsonObject(this + (HYSTERIA2_DISABLE_CHROME_PARROT to JsonPrimitive(true)))
    }

internal const val HYSTERIA2_DISABLE_CHROME_PARROT = "disable_chrome_parrot"

internal fun encodeHysteriaPortRange(value: String): String {
    val parts = value.split(':')
    require(parts.size in 1..2) { "Invalid Hysteria2 port range" }
    val ports = parts.map { part ->
        part.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw IllegalArgumentException("Invalid Hysteria2 port")
    }
    require(ports.size == 1 || ports[1] >= ports[0]) { "Invalid Hysteria2 port range" }
    return if (ports.first() == ports.last()) ports.first().toString() else ports.joinToString("-")
}

// https://v2.hysteria.network/docs/advanced/Realms/#stun-servers
internal val Hysteria2DefaultStunServers = listOf(
    "stun.nextcloud.com:3478",
    "stun.sip.us:3478",
    "global.stun.twilio.com:3478",
)

internal fun validateGeckoPacketSizes(min: String, max: String) {
    val lower = min.ifBlank { "512" }.toInt()
    val upper = max.ifBlank { "1200" }.toInt()
    require(lower in 1..2048 && upper in lower..2048) { "Invalid Gecko packet size range" }
}

internal fun hysteria2HopSeconds(value: String): Long {
    val duration = Duration.parseOrNull(if (value.all(Char::isDigit)) "${value}s" else value)
    // sing-quic enforces the lower bound only when opening a hopping connection.
    require(
        duration != null && duration >= 5.seconds &&
            duration.inWholeSeconds <= Long.MAX_VALUE / 1_000_000_000 &&
            duration == duration.inWholeSeconds.seconds
    ) { "Invalid Hysteria2 hop interval" }
    return duration.inWholeSeconds
}

internal fun String.isMieruCredential(): Boolean = isNotBlank() && encodeToByteArray().size <= 64

internal fun Int.isMieruMtu(): Boolean = this == 0 || this in 1280..1500

internal fun JsonObject.validateMieruShareFields() {
    require(stringOrEmpty("username").isMieruCredential() && stringOrEmpty("password").isMieruCredential())
    require("mtu" !in this || intOrNull("mtu")?.isMieruMtu() == true)
    require(stringOrEmpty("protocol").uppercase() in setOf("", "TCP", "UDP"))
}
