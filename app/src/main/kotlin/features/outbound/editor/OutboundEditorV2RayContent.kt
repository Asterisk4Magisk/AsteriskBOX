// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import features.outbound.model.VmessEncryptionMethods

private fun packetEncodingField() = outboundSelect("packet_encoding", "Packet encoding", listOf("", "packetaddr", "xudp"))

internal fun vmessOutboundFields() = listOf(
    outboundField("uuid", "UUID", required = true),
    outboundSelect(
        "security",
        "Security",
        VmessEncryptionMethods,
    ),
    outboundField("alter_id", "Alter ID", OutboundFieldKind.INTEGER),
    outboundField("global_padding", "Global padding", OutboundFieldKind.BOOLEAN),
    outboundField("authenticated_length", "Authenticated length", OutboundFieldKind.BOOLEAN),
    outboundNetworkField(),
    packetEncodingField(),
)

internal fun trojanOutboundFields() = listOf(
    outboundField("password", "Password", required = true),
    outboundNetworkField(),
)

internal fun vlessOutboundFields() = listOf(
    outboundField("uuid", "UUID", required = true),
    outboundSelect("flow", "Flow", listOf("", "xtls-rprx-vision", "xtls-rprx-vision-udp443")),
    outboundNetworkField(),
    packetEncodingField(),
    // Read by the VLESS (Xray) plugin only.
    outboundField("encryption", "VLESS Encryption"),
    outboundField("xray_finalmask", "Xray finalmask (JSON)", OutboundFieldKind.MULTILINE),
    outboundField("xray_stream_settings", "Xray stream settings (JSON)", OutboundFieldKind.MULTILINE),
)
