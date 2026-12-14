// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.R
import features.importing.ImportResultDetail
import features.importing.ImportStage
import features.importing.sanitizeImportMessage
import features.outbound.usecase.OutboundGroupBatchProgress
import features.outbound.usecase.OutboundGroupUpdateResult
import ui.components.AsteriskCancelButton

internal data class OutboundGroupBatchEntryPresentation(
    val groupName: String,
    val succeeded: Boolean,
    val notModified: Boolean,
    val importedCount: Int,
    val skippedCount: Int,
    val duplicateCount: Int,
    val details: List<ImportResultDetail>,
)

internal fun OutboundGroupUpdateResult.toBatchEntryPresentation(
    groupName: String,
): OutboundGroupBatchEntryPresentation = when (this) {
    is OutboundGroupUpdateResult.Success -> OutboundGroupBatchEntryPresentation(
        groupName = groupName,
        succeeded = true,
        notModified = notModified,
        importedCount = presentation?.acceptedCount ?: outboundCount,
        skippedCount = presentation?.skippedCount ?: 0,
        duplicateCount = presentation?.duplicateCount ?: 0,
        details = presentation?.details.orEmpty(),
    )
    is OutboundGroupUpdateResult.Failure -> OutboundGroupBatchEntryPresentation(
        groupName = groupName,
        succeeded = false,
        notModified = false,
        importedCount = presentation?.acceptedCount ?: 0,
        skippedCount = presentation?.skippedCount ?: 0,
        duplicateCount = presentation?.duplicateCount ?: 0,
        details = presentation?.details ?: listOf(
            ImportResultDetail(
                sourceIndex = null,
                message = sanitizeImportMessage(
                    error.message ?: "Subscription update failed",
                ),
                isError = true,
            ),
        ),
    )
}

@Composable
internal fun OutboundGroupBatchResultDialog(
    results: List<OutboundGroupBatchEntryPresentation>,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(stringResource(R.string.outbound_group_sync_all_result_title))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                results.forEach { result ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = result.groupName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                !result.succeeded -> stringResource(
                                    R.string.outbound_group_sync_all_result_failed,
                                )
                                result.notModified -> stringResource(
                                    R.string.outbound_group_sync_not_modified,
                                )
                                else -> stringResource(
                                    R.string.import_result_summary,
                                    result.importedCount,
                                    result.skippedCount,
                                    result.duplicateCount,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (result.succeeded) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        if (!result.succeeded) {
                            Text(
                                text = stringResource(
                                    R.string.import_result_summary,
                                    result.importedCount,
                                    result.skippedCount,
                                    result.duplicateCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        result.details.forEach { detail ->
                            Text(
                                text = detail.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (detail.isError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
internal fun OutboundGroupBatchProgressDialog(
    progress: OutboundGroupBatchProgress,
    cancelling: Boolean,
    onCancel: () -> Unit,
) {
    val stageText = stringResource(
        when (progress.stage) {
            ImportStage.READ,
            ImportStage.DOWNLOAD,
            -> R.string.outbound_group_sync_stage_downloading
            ImportStage.DECRYPT -> R.string.outbound_group_sync_stage_decrypting
            ImportStage.VERIFY -> R.string.outbound_group_sync_stage_verifying
            ImportStage.PARSE -> R.string.outbound_group_sync_stage_parsing
            ImportStage.VALIDATE -> R.string.outbound_group_sync_stage_validating
            ImportStage.COMMIT -> R.string.outbound_group_sync_stage_committing
        },
    )
    AlertDialog(
        onDismissRequest = {},
        icon = {
            CircularProgressIndicator(
                modifier = Modifier.size(30.dp),
                strokeWidth = 3.dp,
            )
        },
        title = {
            Text(stringResource(R.string.outbound_group_sync_all_progress_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = progress.groupName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stageText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.outbound_group_sync_all_progress,
                        progress.currentIndex,
                        progress.totalCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            AsteriskCancelButton(
                enabled = !cancelling,
                onClick = onCancel,
            )
        },
    )
}
