// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.R
import io.github.rosemoe.sora.text.Content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ui.components.AsteriskActionButton
import ui.components.AsteriskCodeCopyButton
import ui.components.AsteriskCodePreviewDialog
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun JsonPreviewDialog(
    title: String,
    failureMessage: String,
    onDismissRequest: () -> Unit,
    showErrorDetails: Boolean = false,
    load: suspend () -> String,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var editor by remember(attempt) { mutableStateOf<SingBoxCodeEditorState?>(null) }
    var failure by remember(attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        try {
            val text = load()
            val document = withContext(Dispatchers.Default) { Content(text) }
            editor = SingBoxCodeEditorState(document, placeCursorAtEnd = false)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failure = if (showErrorDetails) error.localizedMessage.orEmpty() else ""
        }
    }
    val editorState = editor
    AsteriskCodePreviewDialog(
        title = title,
        onDismissRequest = onDismissRequest,
        searchAvailable = editorState != null,
        actions = { if (editorState != null) AsteriskCodeCopyButton(editorState::snapshotText) },
    ) { searchState, editorModifier ->
        if (editorState != null) {
            JsonCodeEditor(editorState, Modifier.fillMaxSize().then(editorModifier), searchState = searchState)
        } else if (failure != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(failureMessage)
                    if (!failure.isNullOrBlank()) {
                        Text(
                            text = failure.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    AsteriskActionButton(
                        text = stringResource(R.string.common_retry),
                        icon = Icons.Rounded.Refresh,
                        onClick = { attempt += 1 },
                    )
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}
