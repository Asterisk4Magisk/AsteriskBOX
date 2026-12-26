// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import engine.singbox.config.SingBoxDeprecatedConfigValidator
import engine.singbox.config.SingBoxJson
import engine.singbox.config.withoutObsoleteSudokuOptions
import engine.singbox.isNonNegativeSingBoxDuration
import engine.singbox.normalizeCertificateFingerprint
import engine.singbox.plugin.SudokuV2TableModes
import engine.singbox.plugin.invalidSudokuField
import engine.singbox.plugin.normalizedVlessTransport
import engine.singbox.plugin.usesXdriveTransport
import features.outbound.model.HYSTERIA2_DISABLE_CHROME_PARROT
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.encodeHysteriaPortRange
import features.outbound.model.isMieruCredential
import features.outbound.model.isMieruMtu
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal data class OutboundEditorValidationError(
    val path: String,
    val reason: OutboundEditorValidationReason,
)

internal enum class OutboundEditorValidationReason {
    REQUIRED,
    INVALID_PORT,
    INVALID_VALUE,
    REALITY_ECH_CONFLICT,
    INVALID_INTEGER,
    INVALID_REFERENCE,
    HTTP_PATH_HOST_CONFLICT,
    HTTP_VERSION_PATH_OR_HOST_CONFLICT,
    HTTP_VERSION_REQUIRES_TLS,
}

internal data class OutboundEditorDocument(
    val value: JsonObject,
    private val transportDrafts: Map<String, JsonObject> = emptyMap(),
) {
    val type: String
        get() = text("type")

    fun text(path: String): String {
        val element = element(path) ?: if (path == "tls.pinned_peer_cert_sha256" && type == "vless") {
            element("tls.certificate_pin_sha256") ?: return ""
        } else return ""
        return when (element) {
            is JsonArray -> element.joinToString("\n") { item ->
                (item as? JsonPrimitive)?.contentOrNull ?: item.toString()
            }
            is JsonObject -> SingBoxJson.encodeToString(JsonElement.serializer(), element)
            is JsonPrimitive -> element.contentOrNull.orEmpty()
        }
    }

    fun boolean(path: String): Boolean =
        (element(path) as? JsonPrimitive)?.booleanOrNull == true

    fun entries(path: String): List<Pair<String, String>> =
        (element(path) as? JsonObject)
            ?.map { [key, value] ->
                key to ((value as? JsonPrimitive)?.contentOrNull ?: value.toString())
            }
            .orEmpty()

    private val usesRealm: Boolean get() = type == "hysteria2" && value["realm"] is JsonObject
    private val usesSudokuV2: Boolean get() = type == "sudoku" && text("server_key").isNotBlank()

    // A stream override can select XDRIVE even when the transport field is empty.
    val usesXdrive = type == "vless" && runCatching { value.usesXdriveTransport(text("tag")) }.getOrDefault(false)

    private val usesQuic: Boolean
        get() = when (type) {
            "hysteria", "hysteria2", "tuic" -> true
            "http" -> effectiveHttpVersion() == 3
            else -> text("transport.type") == "quic"
        }

    fun isVisible(field: OutboundFieldSpec): Boolean {
        if (usesXdrive) {
            if (field.path == "flow") return false
            // Keep incompatible switches visible until the user turns them off.
            if (field.path == "tls.reality.enabled" && !boolean(field.path)) return false
            if (field.path == "multiplex.enabled" && !boolean(field.path)) return false
        }
        if ((field.path == "tls.fragment" || field.path == "tls.fragment_fallback_delay") && usesQuic) {
            return false
        }
        if (usesRealm && field.path in setOf("server", "server_port", "server_ports", "hop_interval", "hop_interval_max")) {
            return false
        }
        if (field.path in setOf("transport.host", "transport.path") && text("transport.type") == "raw") {
            return text("transport.header_type") == "http"
        }
        return field.conditions.all { condition ->
            val value = when {
                condition.path == "version" && type == "http" -> effectiveHttpVersion().toString()
                condition.path == "version" && type == "sudoku" -> if (usesSudokuV2) "2" else "1"
                else -> text(condition.path)
            }
            value in condition.values
        }
    }

    fun effectiveHttpVersion(): Int = text("version").toIntOrNull()?.takeUnless { it == 0 }
        ?: if (hasHttpPath || hasHttpHostHeader) 1 else 2

    private val hasHttpPath: Boolean get() = text("path").isNotEmpty()

    private val hasHttpHostHeader: Boolean
        get() = (value["headers"] as? JsonObject)?.any { [name, entry] ->
            val first = if (entry is JsonArray) entry.firstOrNull() else entry
            name.equals("Host", ignoreCase = true) && !(first as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()
        } == true

    fun selectOptions(field: OutboundFieldSpec): List<String> {
        if (usesSudokuV2 && field.path == "ascii") return SudokuV2TableModes
        if (type != "snell") return field.options
        val version = text("version").toIntOrNull() ?: return field.options
        return when {
            field.path == "network" && version < 3 -> field.options - "udp"
            field.path == "obfs_mode" && version > 3 -> field.options - "tls"
            else -> field.options
        }
    }

    private fun inactiveOptionPaths(): List<String> {
        val fields = when (type) {
            "http" -> OutboundEditorRegistry.schema(type).sections
                .first { it.section == OutboundEditorSection.HTTP_VERSION_OPTIONS }.fields
            "sudoku" -> return if (usesSudokuV2) {
                listOf("aead", "custom_tables", "enable_pure_downlink", "multiplex", "httpmask")
            } else {
                listOf("udp_mode", "conns", "httpht")
            }
            "snell" -> OutboundEditorRegistry.schema(type).fields.filter { field ->
                field.conditions.any { it.path == "version" }
            }
            else -> return emptyList()
        }
        return fields.filterNot(::isVisible).map(OutboundFieldSpec::path)
    }

    fun configurationForExport(): JsonObject {
        val inactivePaths = inactiveOptionPaths()
        var result = if (inactivePaths.isEmpty()) value else JsonObject(value - inactivePaths)
        // Keep partial decimals such as "0." intact while the user is typing.
        if (type == "sudoku") {
            text("padding_rate").trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let { rate ->
                result = result.setPath("padding_rate", JsonPrimitive(rate))
            }
        }
        val tls = result["tls"] as? JsonObject
        if (tls != null) {
            result = when {
                !boolean("tls.enabled") -> result.setPath("tls", null)
                usesQuic -> result.setPath(
                    "tls",
                    JsonObject(tls - "fragment" - "record_fragment" - "fragment_fallback_delay"),
                )
                text("tls.fragment") != "segment" && "fragment_fallback_delay" in tls ->
                    result.setPath("tls.fragment_fallback_delay", null)
                else -> result
            }
        }
        return result.withoutObsoleteSudokuOptions().normalizedVlessTransport()
    }

    fun setText(path: String, text: String): OutboundEditorDocument {
        if (path == "transport.type") return selectTransport(text.trim())
        val field = runCatching {
            OutboundEditorRegistry.schema(type).fields.firstOrNull { it.path == path }
        }.getOrNull()
        val kind = field?.kind
        val normalized = text.trim()
        val element = when {
            normalized.isEmpty() -> null
            kind == OutboundFieldKind.INTEGER -> normalized.toLongOrNull()?.let(::JsonPrimitive)
                ?: JsonPrimitive(normalized)
            kind == OutboundFieldKind.SELECT &&
                field.options.filter(String::isNotBlank).all { it.toIntOrNull() != null } ->
                normalized.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(normalized)
            kind in setOf(OutboundFieldKind.TEXT_LIST, OutboundFieldKind.MULTI_SELECT) -> JsonArray(
                text.lineSequence()
                    .flatMap { line -> line.split(',').asSequence() }
                    .map(String::trim)
                    .filter(String::isNotBlank)
                    .map(::JsonPrimitive)
                    .toList(),
            )
            path == "connection_rotation_interval" -> JsonPrimitive(normalized)
            else -> JsonPrimitive(text)
        }
        if (path == "tls.fragment") {
            return copy(value = value.setPath("tls.record_fragment", null).setPath(path, element))
        }
        if (type == "vless" && path == "tls.pinned_peer_cert_sha256") {
            // A single pin is native. Only multiple pins need the Xray extension.
            val single = ',' !in normalized
            val updated = value.setPath("tls.certificate_pin_sha256", element.takeIf { single })
                .setPath(path, element.takeUnless { single })
            return copy(value = updated)
        }
        return copy(value = value.setPath(path, element))
    }

    // Keep each transport's fields in its own draft. Only the selected one is serialized.
    private fun selectTransport(next: String): OutboundEditorDocument {
        val current = text("transport.type")
        if (current == next) return this
        val draft = JsonObject(value.filterKeys { it == "transport" || it == "xray_finalmask" })
        val drafts = transportDrafts + (current to draft)
        val selected = drafts[next] ?: buildJsonObject {
            if (next.isNotEmpty()) put("transport", buildJsonObject { put("type", next) })
        }
        return copy(value = JsonObject(value - draft.keys + selected), transportDrafts = drafts)
    }

    fun setBoolean(path: String, enabled: Boolean): OutboundEditorDocument =
        copy(value = value.setPath(path, if (enabled) JsonPrimitive(true) else null))

    fun setEntries(path: String, entries: List<Pair<String, String>>): OutboundEditorDocument {
        val values = entries
            .map { [key, value] -> key.trim() to value.trim() }
            .filter { [key, _] -> key.isNotBlank() }
            .associate { [key, value] -> key to JsonPrimitive(value) }
        return copy(value = value.setPath(path, JsonObject(values).takeIf { it.isNotEmpty() }))
    }

    fun validate(): List<OutboundEditorValidationError> {
        val schema = OutboundEditorRegistry.schema(type)
        val hopping = type in setOf("hysteria", "hysteria2") && text("server_ports").isNotBlank()
        val errors = buildList {
            schema.fields.filter { it.required && isVisible(it) }.forEach { field ->
                if (field.path == "server_port" && hopping) return@forEach
                if (field.path == "password" && usesRealm) return@forEach
                if (text(field.path).isBlank()) {
                    add(OutboundEditorValidationError(field.path, OutboundEditorValidationReason.REQUIRED))
                }
            }
            val port = text("server_port").toIntOrNull()
            if (usesRealm) {
                if (text("server").isNotBlank() || (port ?: 0) != 0 || hopping ||
                    text("realm.server_url").isBlank() || text("realm.realm_id").isBlank()
                ) {
                    add(OutboundEditorValidationError("server", OutboundEditorValidationReason.INVALID_VALUE))
                }
            } else if ((!hopping || text("server_port").isNotBlank()) && port !in 1..65535) {
                add(
                    OutboundEditorValidationError(
                        "server_port",
                        OutboundEditorValidationReason.INVALID_PORT,
                    ),
                )
            }
            schema.fields.filter { it.kind == OutboundFieldKind.INTEGER && isVisible(it) }.forEach { field ->
                val value = text(field.path)
                if (value.isNotBlank() && value.toLongOrNull() == null) {
                    add(
                        OutboundEditorValidationError(
                            field.path,
                            OutboundEditorValidationReason.INVALID_INTEGER,
                        ),
                    )
                }
            }
            if (hopping && text("server_ports").lines().any { range ->
                    ':' !in range || runCatching { encodeHysteriaPortRange(range) }.isFailure
                }
            ) {
                add(OutboundEditorValidationError("server_ports", OutboundEditorValidationReason.INVALID_PORT))
            }
            if (boolean("tls.enabled") && !usesQuic && element("tls.record_fragment") != null) {
                add(OutboundEditorValidationError("tls.fragment", OutboundEditorValidationReason.INVALID_VALUE))
            }
            if (boolean("tls.enabled") && boolean("tls.reality.enabled") && boolean("tls.ech.enabled")) {
                add(OutboundEditorValidationError("tls.ech.enabled", OutboundEditorValidationReason.REALITY_ECH_CONFLICT))
            }
            if (usesXdrive) {
                val encryption = text("encryption").trim()
                if (encryption.isEmpty() || encryption.equals("none", ignoreCase = true)) {
                    add(OutboundEditorValidationError("encryption", OutboundEditorValidationReason.REQUIRED))
                }
                if (boolean("tls.enabled") && boolean("tls.reality.enabled")) {
                    add(OutboundEditorValidationError("tls.reality.enabled", OutboundEditorValidationReason.INVALID_VALUE))
                }
                if (boolean("multiplex.enabled")) {
                    add(OutboundEditorValidationError("multiplex.enabled", OutboundEditorValidationReason.INVALID_VALUE))
                }
            }
            if (type == "vless" && boolean("tls.enabled")) {
                val pins = text("tls.pinned_peer_cert_sha256")
                if (pins.isNotBlank() && (boolean("tls.insecure") || boolean("tls.reality.enabled") ||
                        runCatching { pins.split(',').forEach(::normalizeCertificateFingerprint) }.isFailure)
                ) {
                    add(OutboundEditorValidationError("tls.pinned_peer_cert_sha256", OutboundEditorValidationReason.INVALID_VALUE))
                }
            }
            if (type == "snell") {
                schema.fields.filter { it.path in setOf("network", "obfs_mode") && isVisible(it) }.forEach { field ->
                    if (text(field.path) !in selectOptions(field)) {
                        add(OutboundEditorValidationError(field.path, OutboundEditorValidationReason.INVALID_VALUE))
                    }
                }
            }
            if (type == "mieru") {
                if (text("mtu").isNotBlank() && text("mtu").toIntOrNull()?.isMieruMtu() != true) {
                    add(OutboundEditorValidationError("mtu", OutboundEditorValidationReason.INVALID_VALUE))
                }
                for (field in listOf("username", "password")) {
                    if (!text(field).isMieruCredential()) {
                        add(OutboundEditorValidationError(field, OutboundEditorValidationReason.INVALID_VALUE))
                    }
                }
            }
            if (type == "sudoku") {
                configurationForExport().invalidSudokuField()?.let { path ->
                    add(OutboundEditorValidationError(path, OutboundEditorValidationReason.INVALID_VALUE))
                }
            }
            if (type == "http") addAll(validateHttpOptions())
            schema.fields.firstOrNull { it.path == "connection_rotation_interval" && isVisible(it) }?.let { field ->
                val interval = text(field.path)
                if (interval.isNotBlank() && !isNonNegativeSingBoxDuration(interval)) {
                    add(OutboundEditorValidationError(field.path, OutboundEditorValidationReason.INVALID_VALUE))
                }
            }
        }
        if (errors.isEmpty()) {
            val root = buildJsonObject { put("outbounds", JsonArray(listOf(configurationForExport()))) }
            SingBoxDeprecatedConfigValidator.validate(root)
        }
        return errors.distinctBy(OutboundEditorValidationError::path)
    }

    private fun validateHttpOptions(): List<OutboundEditorValidationError> = buildList {
        val hasPath = hasHttpPath
        val hasHost = hasHttpHostHeader
        val version = effectiveHttpVersion()
        if (hasPath && hasHost) {
            add(OutboundEditorValidationError("path", OutboundEditorValidationReason.HTTP_PATH_HOST_CONFLICT))
        }
        if (version >= 2 && (hasPath || hasHost)) {
            add(OutboundEditorValidationError("version", OutboundEditorValidationReason.HTTP_VERSION_PATH_OR_HOST_CONFLICT))
        }
        if (!boolean("tls.enabled") && (version == 3 || version == 2 && boolean("disable_version_fallback"))) {
            add(OutboundEditorValidationError("tls.enabled", OutboundEditorValidationReason.HTTP_VERSION_REQUIRES_TLS))
        }
    }

    fun validateReferences(
        referenceOptions: Map<String, List<String>>,
    ): List<OutboundEditorValidationError> {
        val schema = OutboundEditorRegistry.schema(type)
        return schema.fields
            .filter { field -> field.kind == OutboundFieldKind.REFERENCE }
            .mapNotNull { field ->
                val value = text(field.path).trim()
                if (value.isBlank() || value in referenceOptions[field.path].orEmpty()) {
                    null
                } else {
                    OutboundEditorValidationError(
                        path = field.path,
                        reason = OutboundEditorValidationReason.INVALID_REFERENCE,
                    )
                }
            }
    }

    fun toImported(remarks: String): ImportedSingBoxOutbound {
        val errors = validate()
        require(errors.isEmpty()) { "Invalid outbound field: ${errors.first().path}" }
        val tag = text("tag").trim()
        require(tag.isNotBlank()) { "Tag is required" }
        return ImportedSingBoxOutbound(
            sourceTag = tag,
            remarks = remarks.trim(),
            type = type,
            json = SingBoxJson.encodeToString(JsonElement.serializer(), configurationForExport()),
        )
    }

    private fun element(path: String): JsonElement? {
        var current: JsonElement = value
        path.split('.').forEach { part ->
            current = (current as? JsonObject)?.get(part) ?: return null
        }
        return current
    }

    companion object {
        fun create(type: String, tag: String): OutboundEditorDocument {
            OutboundEditorRegistry.schema(type)
            var document = OutboundEditorDocument(
                buildJsonObject {
                    put("type", type)
                    put("tag", tag)
                },
            )
            when (type) {
                "socks" -> document = document.setText("version", "5")
                "shadowsocks" -> document = document.setText("method", "aes-128-gcm")
                "vmess" -> document = document.setText("security", "auto")
                "shadowtls" -> document = document.setText("version", "3")
                "tuic" -> {
                    document = document
                        .setText("congestion_control", "bbr")
                        .setText("udp_relay_mode", "native")
                }
                "hysteria2" -> document = document.setBoolean(HYSTERIA2_DISABLE_CHROME_PARROT, true)
                "snell" -> document = document.setText("version", "4")
            }
            if (type in MandatoryTlsOutboundTypes) {
                document = document.setBoolean("tls.enabled", true)
            }
            return document
        }
    }
}

private fun JsonObject.setPath(path: String, replacement: JsonElement?): JsonObject {
    fun update(current: JsonObject, parts: List<String>): JsonObject {
        val key = parts.first()
        val values = current.toMutableMap()
        if (parts.size == 1) {
            if (replacement == null || replacement is JsonArray && replacement.isEmpty()) {
                values.remove(key)
            } else {
                values[key] = replacement
            }
        } else {
            val child = current[key] as? JsonObject ?: JsonObject(emptyMap())
            val updatedChild = update(child, parts.drop(1))
            if (updatedChild.isEmpty()) values.remove(key) else values[key] = updatedChild
        }
        return JsonObject(values)
    }
    return update(this, path.split('.'))
}
