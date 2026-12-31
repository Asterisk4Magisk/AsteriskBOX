// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.importing

import engine.singbox.config.SingBoxJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import utils.hasNonBlankString

internal fun ignoredSectionMutations(
    element: JsonElement,
    section: String,
): List<ImportMutation> {
    if (element !is JsonObject || section !in element) return emptyList()
    return List(element.size - 1) {
        ImportMutation(message = "Ignored a top-level sing-box section")
    }
}

internal fun removedManagedReferenceMutations(
    sourceJson: String,
    storedJson: String,
    sourceIndex: Int?,
    detourMessage: String,
    resolverMessage: String,
): List<ImportMutation> {
    val source = SingBoxJson.parseToJsonElement(sourceJson) as? JsonObject ?: return emptyList()
    val stored = SingBoxJson.parseToJsonElement(storedJson) as? JsonObject ?: return emptyList()
    return buildList {
        if (source.hasNonBlankString("detour") && !stored.hasNonBlankString("detour")) {
            add(ImportMutation(sourceIndex, detourMessage))
        }
        if (source.hasNonBlankString("domain_resolver") && !stored.hasNonBlankString("domain_resolver")) {
            add(ImportMutation(sourceIndex, resolverMessage))
        }
    }
}
