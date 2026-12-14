// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.model

import features.importing.ImportFormat

internal data class ImportedSingBoxOutbound(
    val sourceIndex: Int? = null,
    val sourceTag: String = "",
    val remarks: String,
    val type: String,
    val json: String,
)

internal enum class OutboundImportFormat(
    override val id: String,
) : ImportFormat {
    JSON("json"),
    YAML("yaml"),
    URL("url"),
}
