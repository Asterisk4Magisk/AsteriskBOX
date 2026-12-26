// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import engine.singbox.plugin.SudokuAeadMethods
import engine.singbox.plugin.SudokuHttpMaskModes
import engine.singbox.plugin.SudokuMultiplexModes
import engine.singbox.plugin.SudokuUdpModes
import engine.singbox.plugin.SudokuV1TableModes

internal fun mieruOutboundFields() = listOf(
    outboundField("username", "Username", required = true),
    outboundField("password", "Password", required = true),
    outboundSelect("protocol", "Mieru transport", listOf("TCP", "UDP")),
    outboundField("mtu", "MTU", OutboundFieldKind.INTEGER),
    outboundSelect("multiplexing", "Multiplexing level", listOf("", "OFF", "LOW", "MEDIUM", "HIGH")),
    outboundField("traffic_pattern", "Traffic pattern (JSON)", OutboundFieldKind.MULTILINE),
)

internal fun shadowQuicOutboundFields() = listOf(
    outboundSelect("sub_protocol", "Sub-protocol", listOf("shadowquic", "sunnyquic")),
    outboundField("username", "Username"),
    outboundField("password", "Password", required = true),
    outboundField("server_name", "Server name"),
    outboundField("alpn", "ALPN"),
    outboundField("initial_mtu", "Initial MTU", OutboundFieldKind.INTEGER),
    outboundField("min_mtu", "Min MTU", OutboundFieldKind.INTEGER),
    outboundSelect("congestion_control", "Congestion control", listOf("bbr", "cubic", "brutal")),
    // ShadowQUIC's Brutal bandwidth is the upload bandwidth.
    outboundField(
        "brutal_up_mbps",
        "Brutal upload (Mbps)",
        OutboundFieldKind.INTEGER,
        conditions = listOf(OutboundFieldCondition("congestion_control", setOf("brutal"))),
    ),
    outboundField("keep_alive_interval", "Keep-alive interval", OutboundFieldKind.INTEGER),
    outboundField("gso", "GSO", OutboundFieldKind.BOOLEAN),
    outboundField("udp_over_stream", "UDP over stream", OutboundFieldKind.BOOLEAN),
    outboundField("zero_rtt", "Zero-RTT", OutboundFieldKind.BOOLEAN),
    outboundField("mtu_discovery", "MTU discovery", OutboundFieldKind.BOOLEAN),
    outboundField("blackhole_detection", "Blackhole detection", OutboundFieldKind.BOOLEAN),
    outboundField("extra_paths", "Extra paths", OutboundFieldKind.MULTILINE),
    outboundField("max_paths", "Max paths", OutboundFieldKind.INTEGER),
    outboundField("certificates", "Certificates", OutboundFieldKind.MULTILINE),
)

internal fun juicityOutboundFields() = listOf(
    outboundField("uuid", "UUID", required = true),
    outboundField("password", "Password", required = true),
    outboundField("sni", "Server name"),
    outboundField("allow_insecure", "Allow insecure", OutboundFieldKind.BOOLEAN),
    outboundField("pin_sha256", "Pinned certificate SHA-256"),
    outboundSelect("congestion_control", "Congestion control", listOf("bbr", "cubic")),
)

// The version condition follows server_key and is never saved as a separate option.
private val SudokuV1 = listOf(OutboundFieldCondition("version", setOf("1")))
private val SudokuV2 = listOf(OutboundFieldCondition("version", setOf("2")))
private val SudokuHttpMaskEnabled = SudokuV1 + OutboundFieldCondition("httpmask.disable", setOf("", "false"))

internal fun sudokuOutboundFields() = listOf(
    outboundField("server_key", "Server public key (v2)"),
    outboundField("key", "Key", required = true),
    outboundSelect("ascii", "Table mode", SudokuV1TableModes),
    outboundField("padding_rate", "Padding rate (0–1)"),
    outboundSelect("udp_mode", "UDP relay mode", SudokuUdpModes, conditions = SudokuV2),
    outboundField("conns", "Session count", OutboundFieldKind.INTEGER, conditions = SudokuV2),
    outboundField("httpht.enable", "Enable httpht", OutboundFieldKind.BOOLEAN, conditions = SudokuV2),
    outboundField("httpht.host", "httpht URL", conditions = SudokuV2 + OutboundFieldCondition("httpht.enable")),
    outboundSelect("aead", "Encryption method", SudokuAeadMethods, conditions = SudokuV1),
    outboundField("custom_tables", "Custom tables", OutboundFieldKind.TEXT_LIST, conditions = SudokuV1),
    outboundSelect("enable_pure_downlink", "Pure downlink", listOf("", "true", "false"), conditions = SudokuV1),
    outboundSelect("multiplex", "Multiplex mode", SudokuMultiplexModes, conditions = SudokuV1),
    outboundField("httpmask.disable", "Disable HTTP mask", OutboundFieldKind.BOOLEAN, conditions = SudokuV1),
    outboundSelect("httpmask.mode", "HTTP mask mode", SudokuHttpMaskModes, conditions = SudokuHttpMaskEnabled),
    outboundField("httpmask.tls", "HTTP mask TLS", OutboundFieldKind.BOOLEAN, conditions = SudokuHttpMaskEnabled),
    outboundField("httpmask.host", "Host", conditions = SudokuHttpMaskEnabled),
    outboundField("httpmask.path_root", "Path", conditions = SudokuHttpMaskEnabled),
)
