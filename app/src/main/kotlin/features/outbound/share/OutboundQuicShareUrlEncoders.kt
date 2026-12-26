// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.share

import engine.singbox.ShareUriEndpoint
import engine.singbox.buildShareUri
import engine.singbox.encodeShareComponent
import engine.singbox.isMeaningfulShareValue
import engine.singbox.requireOnlyShareFields
import features.outbound.model.HYSTERIA2_DISABLE_CHROME_PARROT
import features.outbound.model.Hysteria2DefaultStunServers
import features.outbound.model.encodeHysteriaPortRange
import features.outbound.model.hysteria2HopSeconds
import features.outbound.model.validateGeckoPacketSizes
import kotlinx.serialization.json.JsonObject
import utils.booleanOrFalse
import utils.intOrZero
import utils.objectValue
import utils.stringListValue
import utils.stringOrEmpty
import java.net.URI

internal fun encodeQuicOutboundShareUrl(
    type: String,
    outbound: JsonObject,
    remarks: String,
): String? = when (type) {
    "hysteria" -> outbound.encodeHysteriaShareUrl(remarks)
    "hysteria2" -> outbound.encodeHysteria2ShareUrl(remarks)
    "tuic" -> outbound.encodeTuicShareUrl(remarks)
    else -> null
}

private fun JsonObject.encodeHysteriaShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "server_ports",
        "hop_interval",
        "up_mbps",
        "down_mbps",
        "obfs",
        "auth",
        "auth_str",
        "network",
        "tls",
        "congestion_control",
        "max_idle_timeout",
        "keep_alive_period",
    )
    val ports = stringListValue("server_ports").map(::encodeHysteriaPortRange)
    val endpoint = if (ports.isEmpty()) requireShareEndpoint() else {
        val host = stringOrEmpty("server").removeSurrounding("[", "]")
        require(host.isNotBlank())
        ShareUriEndpoint(host, ports.first().substringBefore('-').toInt())
    }
    require(!get("auth").isMeaningfulShareValue()) { "Hysteria binary auth cannot be shared" }
    require(stringOrEmpty("network").let { it.isBlank() || it == "udp" }) {
        "Hysteria network cannot be shared"
    }
    requireQuicTuningEmpty()
    val upMbps = intOrZero("up_mbps")
    val downMbps = intOrZero("down_mbps")
    require(upMbps > 0 && downMbps > 0) {
        "Hysteria upload and download bandwidth are required"
    }
    val alpn = objectValue("tls")?.stringListValue("alpn").orEmpty()
    require(alpn.size <= 1) { "Hysteria URI supports at most one ALPN value" }
    val tls = readShareTls(required = true)
        .requireOnlyShareParameters("Hysteria", "sni", "insecure", "fp", "alpn")
    val parameters = buildList {
        add("protocol" to "udp")
        if (ports.isNotEmpty()) add("mport" to ports.joinToString(","))
        stringOrEmpty("hop_interval").takeIf(String::isNotBlank)?.let {
            add("mportHopInt" to hysteria2HopSeconds(it).toString())
        }
        stringOrEmpty("auth_str").takeIf(String::isNotBlank)?.let { add("auth" to it) }
        tls.parameterValue("sni").takeIf(String::isNotBlank)?.let { add("peer" to it) }
        tls.parameterValue("insecure").takeIf(String::isNotBlank)?.let { add("insecure" to it) }
        tls.parameterValue("fp").takeIf(String::isNotBlank)?.let { add("fp" to it) }
        add("upmbps" to upMbps.toString())
        add("downmbps" to downMbps.toString())
        alpn.singleOrNull()?.let { add("alpn" to it) }
        stringOrEmpty("obfs").takeIf(String::isNotBlank)?.let {
            add("obfs" to "xplus")
            add("obfsParam" to it)
        }
    }
    return buildShareUri(
        scheme = "hysteria",
        endpoint = endpoint,
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeHysteria2ShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "realm",
        "server_ports",
        "hop_interval",
        "hop_interval_max",
        "up_mbps",
        "down_mbps",
        "obfs",
        "password",
        "network",
        "tls",
        "congestion_control",
        "max_idle_timeout",
        "keep_alive_period",
        HYSTERIA2_DISABLE_CHROME_PARROT,
    )
    // Bandwidth is local to each client. Keep it in JSON only, as required by the Hysteria URI spec.
    require(stringOrEmpty("network").isBlank()) { "Hysteria2 network cannot be shared" }
    requireQuicTuningEmpty()
    val password = stringOrEmpty("password")
    val parameters = mutableListOf<Pair<String, String>>()
    objectValue("obfs")?.let { obfs ->
        val obfsType = obfs.stringOrEmpty("type")
        if (obfsType == "gecko") {
            obfs.requireOnlyShareFields("type", "password", "min_packet_size", "max_packet_size")
        } else {
            obfs.requireOnlyShareFields("type", "password")
        }
        val obfsPassword = obfs.stringOrEmpty("password")
        require(obfsType.isBlank() || obfsType in setOf("salamander", "gecko")) {
            "Unsupported Hysteria2 obfuscation"
        }
        require(obfsType.isBlank() == obfsPassword.isBlank()) {
            "Hysteria2 obfuscation type and password must be provided together"
        }
        if (obfsType.isNotBlank()) {
            parameters += "obfs" to obfsType
            parameters += "obfs-password" to obfsPassword
            if (obfsType == "gecko") {
                val min = obfs.stringOrEmpty("min_packet_size").takeUnless { it == "0" }.orEmpty()
                val max = obfs.stringOrEmpty("max_packet_size").takeUnless { it == "0" }.orEmpty()
                validateGeckoPacketSizes(min, max)
                if (min.isNotBlank()) parameters += "minPacketSize" to min
                if (max.isNotBlank()) parameters += "maxPacketSize" to max
            }
        }
    }
    val tls = readShareTls(required = true)
        .requireOnlyShareParameters("Hysteria2", "sni", "insecure", "fp", "pinSHA256", "ech", "vcn", "alpn")
    parameters += tls.parameters
    // Always explicit: an absent value means disabled on import, but enabled in the core.
    parameters += HYSTERIA2_DISABLE_CHROME_PARROT to
        booleanOrFalse(HYSTERIA2_DISABLE_CHROME_PARROT).toString()
    val serverPorts = stringListValue("server_ports")
    val interval = stringOrEmpty("hop_interval")
    val maximum = stringOrEmpty("hop_interval_max")
    if (serverPorts.isNotEmpty() && (interval.isNotBlank() || maximum.isNotBlank())) {
        val min = hysteria2HopSeconds(interval)
        if (maximum.isBlank()) {
            parameters += "mportHopInt" to min.toString()
        } else {
            val max = hysteria2HopSeconds(maximum)
            require(max >= min) { "Invalid hop interval range" }
            parameters += "hop-interval" to "$min-$max"
        }
    }
    objectValue("realm")?.let { realm ->
        require(stringOrEmpty("server").isBlank() && intOrZero("server_port") == 0 &&
            serverPorts.isEmpty()
        ) { "Realm conflicts with a server or port hopping" }
        if (password.isNotBlank()) parameters += "auth" to password
        return realm.encodeHysteria2RealmUrl(parameters, remarks)
    }
    val encodedServerPorts = serverPorts.map(::encodeHysteriaPortRange)
    val endpoint = if (encodedServerPorts.isEmpty()) {
        requireShareEndpoint()
    } else {
        val host = stringOrEmpty("server").removeSurrounding("[", "]")
        require(host.isNotBlank()) { "Hysteria2 server is required" }
        val declaredPort = intOrZero("server_port")
        require(declaredPort == 0 || declaredPort in 1..65535) {
            "Hysteria2 server port is invalid"
        }
        val firstPort = encodedServerPorts.first().substringBefore('-').toInt()
        ShareUriEndpoint(host, declaredPort.takeIf { it > 0 } ?: firstPort)
    }
    val authorityPort = if (encodedServerPorts.isEmpty()) {
        endpoint.port.toString()
    } else {
        encodedServerPorts.joinToString(",")
    }
    return buildShareUri(
        scheme = "hysteria2",
        endpoint = endpoint,
        encodedUserInfo = encodeShareComponent(password),
        authorityPort = authorityPort,
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.encodeHysteria2RealmUrl(
    parameters: List<Pair<String, String>>,
    remarks: String,
): String {
    requireOnlyShareFields("server_url", "realm_id", "token", "stun_servers")
    val server = URI.create(stringOrEmpty("server_url"))
    require(!server.host.isNullOrBlank() && (server.port == -1 || server.port in 1..65535) &&
        server.rawUserInfo == null && server.rawPath in setOf("", "/") &&
        server.rawQuery == null && server.rawFragment == null
    ) { "Unsupported Realm rendezvous URL" }
    val scheme = when (server.scheme.orEmpty().lowercase()) {
        "https" -> "hysteria2+realm"
        "http" -> "hysteria2+realm+http"
        else -> throw IllegalArgumentException("Unsupported Realm rendezvous scheme")
    }
    val id = stringOrEmpty("realm_id")
    require(id.isNotBlank()) { "Realm name is required" }
    val servers = stringListValue("stun_servers")
    val stun = if (servers == Hysteria2DefaultStunServers) emptyList() else servers.map { "stun" to it }
    return buildShareUri(
        scheme = scheme,
        endpoint = ShareUriEndpoint(server.host.removeSurrounding("[", "]"), server.port),
        authorityPort = server.port.takeIf { it > 0 }?.toString().orEmpty(),
        encodedUserInfo = encodeShareComponent(stringOrEmpty("token")),
        path = "/$id",
        parameters = parameters + stun,
        remarks = remarks,
    )
}

private fun JsonObject.encodeTuicShareUrl(remarks: String): String {
    requireOnlyOutboundFields(
        "uuid",
        "password",
        "congestion_control",
        "udp_relay_mode",
        "udp_over_stream",
        "zero_rtt_handshake",
        "heartbeat",
        "network",
        "tls",
        "max_idle_timeout",
        "keep_alive_period",
    )
    require(!booleanOrFalse("udp_over_stream")) { "TUIC UDP over stream cannot be shared" }
    require(stringOrEmpty("heartbeat").isBlank()) { "TUIC heartbeat cannot be shared" }
    require(stringOrEmpty("network").isBlank()) { "TUIC network cannot be shared" }
    require(stringOrEmpty("max_idle_timeout").isBlank()) { "TUIC max idle timeout cannot be shared" }
    require(stringOrEmpty("keep_alive_period").isBlank()) { "TUIC keep-alive period cannot be shared" }
    val uuid = stringOrEmpty("uuid")
    val password = stringOrEmpty("password")
    require(java.util.UUID.fromString(uuid).toString().equals(uuid, true) && password.isNotBlank()) {
        "TUIC v5 UUID and password are required"
    }
    val tls = readShareTls(required = true)
        .requireOnlyShareParameters("TUIC", "sni", "insecure", "fp", "alpn", "disable_sni", "ech", "vcn")
    val parameters = buildList {
        stringOrEmpty("congestion_control").takeIf(String::isNotBlank)?.let {
            add("congestion_control" to it)
        }
        stringOrEmpty("udp_relay_mode").takeIf(String::isNotBlank)?.let {
            add("udp_relay_mode" to it)
        }
        if (booleanOrFalse("zero_rtt_handshake")) add("allow_insecure_0rtt" to "1")
        addAll(tls.parameters.map { [name, value] ->
            if (name == "insecure") "allow_insecure" to value else name to value
        })
    }
    return buildShareUri(
        scheme = "tuic",
        endpoint = requireShareEndpoint(),
        encodedUserInfo = encodeShareComponent(uuid) + ":" + encodeShareComponent(password),
        parameters = parameters,
        remarks = remarks,
    )
}

private fun JsonObject.requireQuicTuningEmpty() {
    require(stringOrEmpty("congestion_control").isBlank()) {
        "QUIC congestion control cannot be shared"
    }
    require(stringOrEmpty("max_idle_timeout").isBlank()) { "QUIC max idle timeout cannot be shared" }
    require(stringOrEmpty("keep_alive_period").isBlank()) { "QUIC keep-alive period cannot be shared" }
}

private fun OutboundShareTls.parameterValue(name: String): String =
    parameters.firstOrNull { [parameterName, _] -> parameterName == name }?.second.orEmpty()
