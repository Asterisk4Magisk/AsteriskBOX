// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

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

/** HTTP mask options appear only while the mask is on. */
private val SudokuHttpMaskEnabled = listOf(OutboundFieldCondition("httpmask.disable", setOf("", "false")))

/**
 * SUDOKU-ASCII/sudoku-sing-box outbound fields. HTTP mask settings use the
 * `httpmask` object that fork recommends; its legacy flat fields still run.
 * Booleans that default to true are selects, so they can be set to false.
 */
internal fun sudokuOutboundFields() = listOf(
    outboundField("key", "Key", required = true),
    outboundSelect("aead", "Encryption method", listOf("", "chacha20-poly1305", "aes-128-gcm", "none")),
    outboundSelect("ascii", "Table mode", listOf("", "prefer_ascii", "prefer_entropy")),
    outboundField("custom_tables", "Custom tables", OutboundFieldKind.TEXT_LIST),
    outboundField("padding_min", "Minimum padding (%)", OutboundFieldKind.INTEGER),
    outboundField("padding_max", "Maximum padding (%)", OutboundFieldKind.INTEGER),
    outboundSelect("enable_pure_downlink", "Pure downlink", listOf("", "true", "false")),
    outboundSelect("multiplex", "Multiplex mode", listOf("", "off", "auto", "on")),
    outboundField("httpmask.disable", "Disable HTTP mask", OutboundFieldKind.BOOLEAN),
    outboundSelect(
        "httpmask.mode",
        "HTTP mask mode",
        listOf("", "legacy", "stream", "poll", "auto", "ws"),
        conditions = SudokuHttpMaskEnabled,
    ),
    outboundField("httpmask.tls", "HTTP mask TLS", OutboundFieldKind.BOOLEAN, conditions = SudokuHttpMaskEnabled),
    outboundField("httpmask.host", "Host", conditions = SudokuHttpMaskEnabled),
    outboundField("httpmask.path_root", "Path", conditions = SudokuHttpMaskEnabled),
)
