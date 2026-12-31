// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase

import app.AppState
import app.OutboundState
import app.managedOutboundGroupSelectorTag
import app.managedOutboundTag
import app.withRemovedManagedOutboundTags
import engine.singbox.config.APP_DIRECT_OUTBOUND
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.config.SingBoxJson
import engine.singbox.config.normalizedOutboundOptions
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportOutcome
import features.importing.removedManagedReferenceMutations
import features.outbound.model.ImportedSingBoxOutbound
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun outboundJsonWithoutManagedIdentity(json: String): String {
    // A parser exception may contain the original configuration.
    val outbound = runCatching { SingBoxJson.parseToJsonElement(json) }.getOrNull() as? JsonObject
        ?: throw IllegalArgumentException("Stored outbound is not a JSON object")
    return SingBoxJson.encodeToString(
        JsonElement.serializer(),
        JsonObject(outbound.normalizedOutboundOptions() - "tag"),
    )
}

private fun AppState.withImportedOutbounds(
    groupId: Int,
    imported: List<ImportedSingBoxOutbound>,
    replaceGroup: Boolean,
): AppState {
    if (imported.isEmpty() && !replaceGroup) return this

    val previousGroup = outbounds.filter { outbound -> replaceGroup && outbound.groupId == groupId }
    val reusableIds = if (replaceGroup) {
        matchImportedOutbounds(previousGroup, imported)
    } else {
        emptyMap()
    }
    val usedIds = outbounds.mapTo(mutableSetOf()) { outbound -> outbound.id }
    var candidate = nextOutboundId.coerceAtLeast(1)
    val assigned = imported.mapIndexed { importedIndex, item ->
        val reusable = reusableIds[importedIndex]
        val id = reusable ?: run {
            while (candidate in usedIds) candidate += 1
            candidate.also { candidate += 1 }
        }
        usedIds += id
        id to item
    }
    val sourceTags = buildMap {
        assigned.forEach { [id, item] ->
            item.sourceTag
                .takeIf(String::isNotBlank)
                ?.let { sourceTag ->
                    putIfAbsent(sourceTag, managedOutboundTag(id, item.remarks))
                }
        }
    }
    val retainedOutbounds = outbounds.filterNot { outbound ->
        replaceGroup && outbound.groupId == groupId
    }
    val enabledGroupIds = outboundGroups
        .filter { group -> group.enabled }
        .mapTo(mutableSetOf()) { group -> group.id }
    val detourTags = buildSet {
        add(APP_DIRECT_OUTBOUND)
        add(APP_GLOBAL_SELECTOR)
        addAll(
            retainedOutbounds
                .filter { outbound -> outbound.groupId in enabledGroupIds }
                .map(OutboundState::tag),
        )
        addAll(endpoints.map { endpoint -> endpoint.tag })
        addAll(
            selectors
                .filter { selector -> selector.outbounds.isNotEmpty() || selector.nodeNameRegex.isNotBlank() }
                .map { selector -> selector.tag },
        )
        addAll(
            outboundGroups
                .filter { group ->
                    group.id in enabledGroupIds &&
                        (
                            group.id == groupId ||
                                retainedOutbounds.any { outbound -> outbound.groupId == group.id }
                            )
                }
                .map { group -> managedOutboundGroupSelectorTag(group.id, group.name) },
        )
        addAll(assigned.map { [id, item] -> managedOutboundTag(id, item.remarks) })
    }
    val dnsResolverTags = dnsServers.mapTo(mutableSetOf()) { server -> server.tag }
    val additions = assigned.map { [id, item] ->
        val source = SingBoxJson.parseToJsonElement(item.json) as? JsonObject
            ?: throw IllegalArgumentException("Imported outbound is not a JSON object")
        val normalized = source.toMutableMap().apply {
            put("tag", JsonPrimitive(managedOutboundTag(id, item.remarks)))
            val detour = (get("detour") as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (detour.isNotBlank()) {
                val replacement = sourceTags[detour] ?: detour.takeIf(detourTags::contains)
                if (replacement == null) {
                    remove("detour")
                } else {
                    put("detour", JsonPrimitive(replacement))
                }
            }
            val domainResolver =
                (get("domain_resolver") as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (domainResolver.isNotBlank() && domainResolver !in dnsResolverTags) {
                remove("domain_resolver")
            }
        }
        OutboundState(
            id = id,
            groupId = groupId,
            remarks = item.remarks.trim(),
            type = item.type,
            json = SingBoxJson.encodeToString(
                JsonElement.serializer(),
                JsonObject(normalized),
            ),
        )
    }
    val updated = copy(
        outbounds = retainedOutbounds + additions,
        nextOutboundId = candidate,
    )
    val retainedIds = additions.mapTo(mutableSetOf(), OutboundState::id)
    val removedTags = previousGroup
        .filterNot { outbound -> outbound.id in retainedIds }
        .mapTo(mutableSetOf(), OutboundState::tag)
    return updated.withRemovedManagedOutboundTags(removedTags)
}

internal data class OutboundImportPlan(
    val state: AppState,
    val outcome: ImportOutcome<ImportedSingBoxOutbound>,
    val committed: Boolean,
)

internal fun AppState.planOutboundImport(
    groupId: Int,
    parsed: ImportOutcome<ImportedSingBoxOutbound>,
    replaceGroup: Boolean,
    strict: Boolean,
    allowEmpty: Boolean = false,
): OutboundImportPlan {
    require(outboundGroups.any { group -> group.id == groupId }) {
        "Outbound group does not exist: $groupId"
    }
    if (replaceGroup && strict && parsed.skippedCount > 0) {
        return OutboundImportPlan(
            state = this,
            outcome = parsed.copy(
                issues = parsed.issues + ImportIssue(
                    reason = ImportIssueReason.STRICT_MODE_REJECTED,
                    message =
                        "Strict import rejected invalid entries; the previous subscription was preserved",
                ),
            ),
            committed = false,
        )
    }
    if (parsed.accepted.isEmpty() && !(replaceGroup && allowEmpty)) {
        val needsNoSupportedIssue =
            parsed.skippedCount > 0 &&
                parsed.issues.none { issue ->
                    issue.reason == ImportIssueReason.NO_SUPPORTED_ITEMS
                }
        return OutboundImportPlan(
            state = this,
            outcome = if (needsNoSupportedIssue) {
                parsed.copy(
                    issues = parsed.issues + ImportIssue(
                        reason = ImportIssueReason.NO_SUPPORTED_ITEMS,
                        message = "No supported outbound candidates were accepted",
                    ),
                )
            } else {
                parsed
            },
            committed = false,
        )
    }

    // Keep duplicates. Storage assigns each occurrence its own ID and managed tag.
    val appliedState = withImportedOutbounds(
        groupId = groupId,
        imported = parsed.accepted,
        replaceGroup = replaceGroup,
    )
    val storedAdditions = appliedState.outbounds.takeLast(parsed.accepted.size)
    val referenceMutations = parsed.accepted.zip(storedAdditions)
        .flatMap { [source, stored] ->
            removedManagedReferenceMutations(
                sourceJson = source.json,
                storedJson = stored.json,
                sourceIndex = source.sourceIndex,
                detourMessage = "Removed an unresolved outbound detour",
                resolverMessage = "Removed an unresolved domain resolver",
            )
        }
    return OutboundImportPlan(
        state = appliedState,
        outcome = parsed.copy(mutations = parsed.mutations + referenceMutations),
        committed = true,
    )
}
