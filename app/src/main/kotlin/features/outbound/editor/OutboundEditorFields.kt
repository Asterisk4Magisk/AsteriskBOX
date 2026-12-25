// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.R
import engine.singbox.plugin.xrayOnlyVlessTransportFeatures
import features.settings.SettingsDropdownRow
import features.settings.SettingsSectionCard
import features.settings.SettingsSectionTitle
import features.settings.SettingsSwitchRow
import ui.components.AsteriskFilterChip
import ui.components.AsteriskNoWrapTextField
import ui.components.singBoxOptionLabel
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun EditorSectionCard(
    title: String,
    description: String,
    endsWithTextField: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionTitle(title)
        SettingsSectionCard(bottomPadding = 0.dp) {
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            content()
            // Text fields have less space below their outline than preference rows have below their icon.
            Spacer(Modifier.height(if (endsWithTextField) 10.dp else 4.dp))
        }
    }
}

@Composable
internal fun OutboundEditorField(
    field: OutboundFieldSpec,
    document: OutboundEditorDocument,
    error: OutboundEditorValidationError?,
    referenceOptions: List<OutboundReferenceOption>,
    onDocumentChange: (OutboundEditorDocument) -> Unit,
) {
    val errorText = error?.localizedMessage(field)
    when (field.kind) {
        OutboundFieldKind.BOOLEAN -> {
            val lockedEnabled = field.path == "tls.enabled" &&
                document.type in MandatoryTlsOutboundTypes
            SettingsSwitchRow(
                title = field.localizedLabel(),
                icon = field.editorIcon(),
                checked = document.boolean(field.path),
                enabled = !lockedEnabled,
                summary = if (lockedEnabled) {
                    stringResource(R.string.outbound_editor_tls_required)
                } else {
                    errorText.orEmpty()
                },
                onCheckedChange = { enabled ->
                    onDocumentChange(document.setBoolean(field.path, enabled))
                },
            )
        }
        OutboundFieldKind.SELECT -> OutboundSelectField(field, document, errorText, onDocumentChange)
        OutboundFieldKind.MULTI_SELECT ->
            OutboundMultiSelectField(field, document, errorText, onDocumentChange)
        OutboundFieldKind.REFERENCE -> OutboundReferenceField(
            field = field,
            document = document,
            options = referenceOptions,
            error = errorText,
            onDocumentChange = onDocumentChange,
        )
        OutboundFieldKind.KEY_VALUE -> OutboundKeyValueField(field, document, onDocumentChange)
        // Certificates, keys and lists are line-oriented, so their lines scroll instead of wrapping.
        OutboundFieldKind.MULTILINE, OutboundFieldKind.TEXT_LIST -> AsteriskNoWrapTextField(
            value = document.text(field.path),
            onValueChange = { value -> onDocumentChange(document.setText(field.path, value)) },
            label = { Text(field.localizedLabel()) },
            supportingText = when {
                errorText != null -> ({ Text(errorText) })
                field.kind == OutboundFieldKind.TEXT_LIST ->
                    ({ Text(stringResource(R.string.outbound_editor_list_hint)) })
                else -> null
            },
            isError = error != null,
            minLines = if (field.kind == OutboundFieldKind.MULTILINE) 3 else 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        else -> OutlinedTextField(
            value = document.text(field.path),
            onValueChange = { value -> onDocumentChange(document.setText(field.path, value)) },
            label = { Text(field.localizedLabel()) },
            placeholder = if (field.path == "connection_rotation_interval") {
                { Text(stringResource(R.string.outbound_editor_example, "15m")) }
            } else {
                null
            },
            supportingText = when {
                errorText != null -> ({ Text(errorText) })
                field.path == "stream_receive_window" || field.path == "connection_receive_window" ->
                    ({ Text(stringResource(R.string.outbound_editor_receive_window_hint)) })
                else -> null
            },
            isError = error != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (field.kind == OutboundFieldKind.INTEGER) {
                    KeyboardType.Number
                } else {
                    KeyboardType.Text
                },
            ),
            shape = AsteriskShapeTokens.InnerContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun OutboundKeyValueField(
    field: OutboundFieldSpec,
    document: OutboundEditorDocument,
    onDocumentChange: (OutboundEditorDocument) -> Unit,
) {
    val transport = if (field.path == "transport.headers") document.text("transport.type") else null
    var entries by remember(field.path, transport) { mutableStateOf(document.entries(field.path)) }

    fun update(updated: List<Pair<String, String>>) {
        entries = updated
        onDocumentChange(document.setEntries(field.path, updated))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .animateContentSize(animationSpec = AsteriskMotion.contentSize()),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        shape = AsteriskShapeTokens.InnerContainer,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(field.localizedLabel(), style = MaterialTheme.typography.labelLarge)
            if (entries.isEmpty()) {
                Text(
                    stringResource(R.string.outbound_editor_key_value_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            entries.forEachIndexed { index, [key, value] ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { newKey ->
                            update(entries.toMutableList().also { it[index] = newKey to value })
                        },
                        label = { Text(stringResource(R.string.outbound_editor_key)) },
                        singleLine = true,
                        shape = AsteriskShapeTokens.InnerContainer,
                        modifier = Modifier.weight(0.42f),
                    )
                    OutlinedTextField(
                        value = value,
                        onValueChange = { newValue ->
                            update(entries.toMutableList().also { it[index] = key to newValue })
                        },
                        label = { Text(stringResource(R.string.outbound_editor_value)) },
                        singleLine = true,
                        shape = AsteriskShapeTokens.InnerContainer,
                        modifier = Modifier.weight(0.58f),
                    )
                    IconButton(
                        onClick = {
                            update(entries.toMutableList().also { it.removeAt(index) })
                        },
                    ) {
                        Icon(Icons.Rounded.Delete, stringResource(R.string.common_delete))
                    }
                }
            }
            TextButton(
                onClick = { entries = entries + ("" to "") },
                modifier = Modifier.align(Alignment.End),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.common_add))
            }
        }
    }
}

@Composable
private fun OutboundSelectField(
    field: OutboundFieldSpec,
    document: OutboundEditorDocument,
    error: String?,
    onDocumentChange: (OutboundEditorDocument) -> Unit,
) {
    val isHttpVersion = field.labelRes == R.string.outbound_field_http_version
    val current = document.text(field.path).let { if (isHttpVersion && it == "0") "" else it }
    val options = document.selectOptions(field)
    val values = if (current in options) options else listOf(current) + options
    val defaultLabel = stringResource(
        when {
            isHttpVersion -> R.string.outbound_editor_http_version_auto
            field.path == "tls.fragment" -> R.string.outbound_tls_fragment_off
            else -> R.string.common_default
        },
    )
    SettingsDropdownRow(
        title = field.localizedLabel(),
        icon = field.editorIcon(),
        items = values.map { option ->
            option.takeIf(String::isNotBlank)?.let { field.localizedOptionLabel(it) } ?: defaultLabel
        },
        selectedIndex = values.indexOf(current).coerceAtLeast(0),
        summary = error ?: if (field.path == "tls.fragment" && current == "disorder") {
            stringResource(R.string.outbound_tls_fragment_disorder_summary)
        } else {
            ""
        },
        onSelectedIndexChange = { index ->
            onDocumentChange(document.setText(field.path, values[index]))
        },
    )
}

@Composable
private fun OutboundMultiSelectField(
    field: OutboundFieldSpec,
    document: OutboundEditorDocument,
    error: String?,
    onDocumentChange: (OutboundEditorDocument) -> Unit,
) {
    val selected = document.text(field.path)
        .lineSequence()
        .map(String::trim)
        .filter(String::isNotBlank)
        .toCollection(linkedSetOf())
    val options = field.options + selected.filterNot(field.options::contains)
    val unavailable = stringResource(R.string.common_unavailable)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .animateContentSize(animationSpec = AsteriskMotion.contentSize()),
    ) {
        Text(
            text = field.localizedLabel(),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val isSelected = option in selected
                AsteriskFilterChip(
                    selected = isSelected,
                    onClick = {
                        val updated = if (isSelected) selected - option else selected + option
                        val ordered = field.options.filter(updated::contains) +
                            updated.filterNot(field.options::contains)
                        onDocumentChange(document.setText(field.path, ordered.joinToString("\n")))
                    },
                    label = if (option in field.options) {
                        field.localizedOptionLabel(option)
                    } else {
                        singBoxOptionLabel(unavailable, option)
                    },
                )
            }
        }
        error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun OutboundReferenceField(
    field: OutboundFieldSpec,
    document: OutboundEditorDocument,
    options: List<OutboundReferenceOption>,
    error: String?,
    onDocumentChange: (OutboundEditorDocument) -> Unit,
) {
    val current = document.text(field.path).trim()
    val available = options
        .filter { option -> option.value.isNotBlank() }
        .distinctBy(OutboundReferenceOption::value)
    val values = listOf("") + available.map(OutboundReferenceOption::value) +
        listOfNotNull(current.takeIf { value ->
            value.isNotBlank() && available.none { option -> option.value == value }
        })
    val notSpecified = stringResource(R.string.common_not_specified)
    val unavailable = stringResource(R.string.common_unavailable)
    val labels = available.associate { option -> option.value to option.label }
    SettingsDropdownRow(
        title = field.localizedLabel(),
        icon = field.editorIcon(),
        items = values.map { option ->
            if (option.isBlank()) notSpecified else labels[option] ?: unavailable
        },
        selectedIndex = values.indexOf(current).coerceAtLeast(0),
        summary = error.orEmpty(),
        onSelectedIndexChange = { index ->
            onDocumentChange(document.setText(field.path, values[index]))
        },
    )
}

private fun OutboundFieldSpec.editorIcon(): ImageVector = when {
    path == "server" -> Icons.Rounded.Dns
    path == "server_port" || path.endsWith("_port") -> Icons.Rounded.SettingsEthernet
    path.contains("password") ||
        path.endsWith("psk") ||
        path.contains("private_key") ||
        path in setOf("auth", "auth_str") -> Icons.Rounded.Lock
    path.contains("certificate") -> Icons.Rounded.VpnLock
    path.endsWith("server_name") -> Icons.Rounded.Language
    path.contains("insecure") -> Icons.Rounded.Warning
    path.contains("upload") || path.startsWith("up_") -> Icons.Rounded.Upload
    path.contains("download") || path.startsWith("down_") -> Icons.Rounded.Download
    path.contains("bandwidth") || path.contains("congestion") -> Icons.Rounded.Speed
    path.contains("timeout") ||
        path.contains("interval") ||
        path.contains("delay") ||
        path.contains("keep_alive") ||
        path.contains("heartbeat") -> Icons.Rounded.Timer
    path == "detour" -> Icons.AutoMirrored.Rounded.AltRoute
    path.startsWith("transport.") ||
        path.contains("headers") ||
        path.endsWith("path") ||
        path.endsWith("host") -> Icons.Rounded.Http
    path.startsWith("multiplex.") -> Icons.Rounded.Hub
    path.contains("network") ||
        path.contains("interface") ||
        path.contains("address") -> Icons.Rounded.Public
    path.contains("fingerprint") ||
        path.contains("public_key") ||
        path.contains("short_id") ||
        path.contains("uuid") -> Icons.Rounded.Policy
    path.startsWith("tls.") -> Icons.Rounded.Security
    path.contains("version") ||
        path.contains("method") ||
        path.contains("mode") ||
        path.contains("flow") -> Icons.Rounded.DataObject
    kind in setOf(OutboundFieldKind.TEXT_LIST, OutboundFieldKind.MULTI_SELECT) ->
        Icons.Rounded.ViewAgenda
    kind == OutboundFieldKind.INTEGER -> Icons.Rounded.DataUsage
    else -> Icons.Rounded.Tune
}

@Composable
private fun OutboundFieldSpec.localizedOptionLabel(option: String): String {
    if (labelRes == R.string.outbound_field_http_version) {
        return when (option) {
            "1" -> "HTTP/1.1"
            "2", "3" -> "HTTP/$option"
            else -> option
        }
    }
    val labelRes = if (path == "tls.fragment") {
        when (option) {
            "segment" -> R.string.outbound_tls_fragment_segment
            "disorder" -> R.string.outbound_tls_fragment_disorder
            "record" -> R.string.outbound_tls_fragment_record
            else -> null
        }
    } else if (path in setOf("network_type", "fallback_network_type")) {
        when (option) {
            "wifi" -> R.string.routing_network_type_wifi
            "cellular" -> R.string.routing_network_type_cellular
            "ethernet" -> R.string.routing_network_type_ethernet
            else -> R.string.routing_network_type_other
        }
    } else {
        null
    }
    return labelRes?.let { resource ->
        singBoxOptionLabel(stringResource(resource), option)
    } ?: option
}

@Composable
internal fun OutboundEditorSection.localizedTitle(httpVersion: Int?): String = when (this) {
    OutboundEditorSection.SERVER -> stringResource(R.string.outbound_editor_section_server)
    OutboundEditorSection.PROTOCOL -> stringResource(R.string.outbound_editor_section_protocol)
    OutboundEditorSection.HTTP_VERSION_OPTIONS ->
        if (httpVersion == 3) stringResource(R.string.outbound_editor_section_quic) else "HTTP/2"
    OutboundEditorSection.TLS -> stringResource(R.string.outbound_editor_section_tls)
    OutboundEditorSection.TRANSPORT -> stringResource(R.string.outbound_editor_section_transport)
    OutboundEditorSection.MULTIPLEX -> stringResource(R.string.outbound_editor_section_multiplex)
    OutboundEditorSection.QUIC -> stringResource(R.string.outbound_editor_section_quic)
    OutboundEditorSection.DIAL -> stringResource(R.string.outbound_editor_section_dial)
}

internal fun OutboundEditorSection.summaryRes(document: OutboundEditorDocument, httpVersion: Int?): Int = when (this) {
    OutboundEditorSection.SERVER -> R.string.outbound_editor_section_server_summary
    OutboundEditorSection.PROTOCOL -> R.string.outbound_editor_section_protocol_summary
    OutboundEditorSection.HTTP_VERSION_OPTIONS -> if (httpVersion == 3) {
        R.string.outbound_editor_section_quic_summary
    } else {
        R.string.outbound_editor_section_http2_summary
    }
    OutboundEditorSection.TLS -> R.string.outbound_editor_section_tls_summary
    OutboundEditorSection.TRANSPORT -> when {
        document.type != "vless" -> R.string.outbound_editor_section_transport_summary
        document.usesXdrive -> R.string.outbound_editor_section_xdrive_summary
        document.value.xrayOnlyVlessTransportFeatures().isNotEmpty() ->
            R.string.outbound_editor_section_transport_plugin_summary
        else -> R.string.outbound_editor_section_transport_summary
    }
    OutboundEditorSection.MULTIPLEX -> R.string.outbound_editor_section_multiplex_summary
    OutboundEditorSection.QUIC -> R.string.outbound_editor_section_quic_summary
    OutboundEditorSection.DIAL -> R.string.outbound_editor_section_dial_summary
}

@Composable
private fun OutboundFieldSpec.localizedLabel(): String {
    return stringResource(labelRes)
}

@Composable
private fun OutboundEditorValidationError.localizedMessage(field: OutboundFieldSpec): String =
    when (reason) {
        OutboundEditorValidationReason.REQUIRED -> stringResource(
            R.string.outbound_editor_field_required,
            field.localizedLabel(),
        )
        OutboundEditorValidationReason.INVALID_VALUE ->
            stringResource(R.string.outbound_editor_field_invalid, field.localizedLabel())
        OutboundEditorValidationReason.REALITY_ECH_CONFLICT ->
            stringResource(R.string.outbound_editor_reality_ech_conflict)
        OutboundEditorValidationReason.INVALID_PORT ->
            stringResource(R.string.outbound_editor_port_invalid)
        OutboundEditorValidationReason.INVALID_INTEGER -> stringResource(
            R.string.outbound_editor_integer_invalid,
            field.localizedLabel(),
        )
        OutboundEditorValidationReason.INVALID_REFERENCE -> stringResource(
            R.string.outbound_editor_reference_unavailable,
            field.localizedLabel(),
        )
        OutboundEditorValidationReason.HTTP_PATH_HOST_CONFLICT ->
            stringResource(R.string.outbound_editor_http_path_host_conflict)
        OutboundEditorValidationReason.HTTP_VERSION_PATH_OR_HOST_CONFLICT ->
            stringResource(R.string.outbound_editor_http_version_path_or_host_conflict)
        OutboundEditorValidationReason.HTTP_VERSION_REQUIRES_TLS ->
            stringResource(R.string.outbound_editor_http_version_requires_tls)
    }
