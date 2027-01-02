package com.rustyzip.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.ShareLinkSession
import com.rustyzip.app.core.ShareLinkState

private const val HOUR_SECS = 3600L
private const val MIN_PASSWORD_CHARS = 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareLinkDialog() {
    val flow by ShareLinkSession.flow.collectAsState()
    val current = flow?.takeUnless { it.hidden } ?: return
    val request = current.request
    val state = current.state
    val context = LocalContext.current
    var lifetimeSecs by rememberSaveable { mutableLongStateOf(24 * HOUR_SECS) }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        // A stray tap must not lose the link or the running upload.
        onDismissRequest = { if (state is ShareLinkState.Options) ShareLinkSession.close() },
        icon = { Icon(Icons.Default.Link, contentDescription = null) },
        title = {
            Text(
                stringResource(
                    if (state is ShareLinkState.Ready) R.string.share_link_ready
                    else R.string.action_share_link
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = request.names.joinToString(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                when (state) {
                    is ShareLinkState.Options -> {
                        Text(
                            text = stringResource(
                                if (request.phonePaths.isNotEmpty()) R.string.share_link_note_phone
                                else R.string.share_link_note_pc,
                                request.pc.deviceName
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.share_link_expires),
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                HOUR_SECS to R.string.share_link_1_hour,
                                24 * HOUR_SECS to R.string.share_link_24_hours,
                                7 * 24 * HOUR_SECS to R.string.share_link_7_days
                            ).forEach { (secs, label) ->
                                FilterChip(
                                    selected = lifetimeSecs == secs,
                                    onClick = { lifetimeSecs = secs },
                                    label = { Text(stringResource(label)) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.share_link_password)) },
                            supportingText = { Text(stringResource(R.string.share_link_password_hint)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        state.error?.let {
                            SelectionContainer {
                                Text(text = it, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    is ShareLinkState.Uploading -> {
                        Text(stringResource(R.string.share_link_uploading, request.pc.deviceName))
                        if (state.total > 0L) {
                            LinearProgressIndicator(
                                progress = { (state.current.toFloat() / state.total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    ShareLinkState.Creating -> {
                        Text(stringResource(R.string.share_link_creating))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is ShareLinkState.Ready -> {
                        SelectionContainer {
                            Text(text = state.url, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            text = stringResource(R.string.share_link_ready_note, request.pc.deviceName),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(onClick = { copyLink(context, state.url) }) {
                            Text(stringResource(R.string.share_link_copy))
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (state) {
                is ShareLinkState.Options -> {
                    val trimmed = password.trim()
                    Button(
                        enabled = trimmed.isEmpty() || trimmed.length >= MIN_PASSWORD_CHARS,
                        onClick = {
                            ShareLinkSession.create(context, lifetimeSecs, trimmed.ifEmpty { null })
                        }
                    ) { Text(stringResource(R.string.share_link_create)) }
                }
                is ShareLinkState.Uploading, ShareLinkState.Creating -> {
                    TextButton(onClick = ShareLinkSession::hide) {
                        Text(stringResource(R.string.share_link_hide))
                    }
                }
                is ShareLinkState.Ready -> {
                    Button(onClick = { sendLink(context, state.url) }) {
                        Text(stringResource(R.string.share_link_send))
                    }
                }
            }
        },
        dismissButton = {
            when (state) {
                is ShareLinkState.Options -> TextButton(onClick = ShareLinkSession::close) {
                    Text(stringResource(R.string.action_cancel))
                }
                is ShareLinkState.Uploading -> TextButton(onClick = ShareLinkSession::cancelUpload) {
                    Text(stringResource(R.string.action_cancel))
                }
                ShareLinkState.Creating -> Unit
                is ShareLinkState.Ready -> TextButton(onClick = ShareLinkSession::close) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    )
}

private fun copyLink(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(url, url))
    Toast.makeText(context, context.getString(R.string.preview_copied), Toast.LENGTH_SHORT).show()
}

private fun sendLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(intent, null))
}
