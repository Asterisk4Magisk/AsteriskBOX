// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.endpoint

import engine.singbox.ShareUriEndpoint
import engine.singbox.buildShareUri
import engine.singbox.config.SingBoxJson
import engine.singbox.encodeShareComponent
import engine.singbox.requireOnlyShareFields
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import utils.booleanOrFalse
import utils.intOrZero
import utils.stringListValue
import utils.stringOrEmpty

internal fun wireGuardShareUrl(json: String, remarks: String): String? = runCatching {
    val source = SingBoxJson.parseToJsonElement(json) as JsonObject
    require(source.stringOrEmpty("type") == "wireguard" && !source.booleanOrFalse("system"))
    source.requireOnlyShareFields(
        "type", "tag", "system", "address", "private_key", "listen_port", "mtu", "workers", "peers",
    )
    val peer = (source["peers"] as JsonArray).single() as JsonObject
    peer.requireOnlyShareFields(
        "address", "port", "public_key", "pre_shared_key", "allowed_ips", "persistent_keepalive_interval", "reserved",
    )
    val parameters = buildList {
        add("address" to source.stringListValue("address").joinToString(","))
        add("publickey" to normalizedWireGuardKey(peer.stringOrEmpty("public_key"), "WireGuard peer public key"))
        val routes = peer.stringListValue("allowed_ips")
        require(routes.isNotEmpty())
        add("allowedips" to routes.joinToString(","))
        peer.stringOrEmpty("pre_shared_key").takeIf(String::isNotBlank)?.let {
            add("presharedkey" to normalizedWireGuardKey(it, "WireGuard pre-shared key"))
        }
        peer.stringListValue("reserved").takeIf { it.isNotEmpty() }?.let { add("reserved" to it.joinToString(",")) }
        peer.stringOrEmpty("persistent_keepalive_interval").takeIf(String::isNotBlank)?.let { add("keepalive" to it) }
        for (key in listOf("mtu", "workers", "listen_port")) {
            source.stringOrEmpty(key).takeIf(String::isNotBlank)?.let { add(key.replace("_", "") to it) }
        }
    }
    val url = buildShareUri(
        scheme = "wireguard",
        endpoint = ShareUriEndpoint(peer.stringOrEmpty("address"), peer.intOrZero("port")),
        encodedUserInfo = encodeShareComponent(
            normalizedWireGuardKey(source.stringOrEmpty("private_key"), "WireGuard private key"),
        ),
        parameters = parameters,
        remarks = remarks,
    )
    require(WireGuardEndpointParser.parseUrlOutcomeOrNull(url)?.outcome?.accepted?.size == 1)
    url
}.getOrNull()
