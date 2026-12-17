package com.rustyzip.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveEngine
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.ArchiveJobState
import com.rustyzip.app.core.BiometricAuthHelper
import com.rustyzip.app.core.CompressionMode
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.JniArchiveEngine
import com.rustyzip.app.core.PasswordVault
import com.rustyzip.app.core.RprPrefs
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.core.VaultEntry
import com.rustyzip.app.ui.theme.AppThemeOption
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CompressConfig(
    val archiveName: String,
    val format: String,
    val mode: CompressionMode,
    val password: String?,
    val destDir: File,
    val splitSizeBytes: Long = 0L,
    val autoSubfolderOnSplit: Boolean = true,
    val recoveryPercent: Int = -1,
    val autoVerify: Boolean = true,
    val deleteSourceAfterVerified: Boolean = false,
    val savePasswordToVault: Boolean = false,
    val stripExifMetadata: Boolean = false,
    val optimizePngLossless: Boolean = false,
    val shredSourceAfterVerified: Boolean = false
)

data class ExtractConfig(
    val destDir: File,
    val smartExtract: Boolean = true,
    val autoHeal: Boolean = true,
    val overwrite: Boolean = false
)

@Composable
private fun AdvancedDisclosureHeader(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.section_advanced),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun CompactToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun FolderPickerDialog(
    title: String,
    initialDir: File = StorageModule.storageRoot,
    confirmLabel: String = "Pilih Folder Ini",
    showOverwriteToggle: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (File) -> Unit,
    onConfirmWithOverwrite: ((File, Boolean) -> Unit)? = null
) {
    var currentDir by remember { mutableStateOf(initialDir) }
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    var showNewFolder by remember { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var overwriteExisting by remember { mutableStateOf(false) }

    LaunchedEffect(currentDir, refreshTrigger) {
        folders = StorageModule.listDirectory(currentDir).filter { it.isDirectory }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showNewFolder = true }) {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = stringResource(R.string.action_new_folder)
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (currentDir.absolutePath != StorageModule.storageRoot.absolutePath && currentDir.parentFile != null) {
                        IconButton(
                            onClick = { currentDir = currentDir.parentFile!! },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = StorageModule.relativePath(currentDir),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                if (folders.isEmpty()) {
                    Text(
                        text = "Tidak ada subfolder. Tekan ikon + untuk membuat Folder Baru.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    ) {
                        items(folders, key = { it.absolutePath }) { folder ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = folder }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (showOverwriteToggle) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { overwriteExisting = !overwriteExisting }
                            .padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = overwriteExisting,
                            onCheckedChange = { overwriteExisting = it }
                        )
                        Column {
                            Text(
                                text = "Timpa file jika nama sama",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (overwriteExisting) "File lama akan ditimpa" else "Default: Auto-Rename (contoh: file (1).rar)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (onConfirmWithOverwrite != null) {
                    onConfirmWithOverwrite(currentDir, overwriteExisting)
                } else {
                    onConfirm(currentDir)
                }
            }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )

    if (showNewFolder) {
        NewFolderDialog(
            onDismiss = { showNewFolder = false },
            onCreate = { name ->
                val created = StorageModule.createFolder(currentDir, name)
                showNewFolder = false
                if (created != null) {
                    currentDir = created
                    refreshTrigger++
                }
            }
        )
    }
}

/**
 * Clean Extract Dialog with Progressive Disclosure (`Lanjutan ▾` / `Advanced ▾`):
 * Primary view: Destination folder browser + Extract button.
 * Advanced (collapsed by default): Smart Extract (ON), Auto-Heal (ON), Overwrite (OFF).
 */
@Composable
fun ExtractOptionsDialog(
    title: String,
    initialDir: File = StorageModule.storageRoot,
    confirmLabel: String = stringResource(R.string.action_extract),
    onDismiss: () -> Unit,
    onConfirm: (ExtractConfig) -> Unit
) {
    var currentDir by remember { mutableStateOf(initialDir) }
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    var showNewFolder by remember { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    var showAdvanced by remember { mutableStateOf(false) }
    var smartExtract by remember { mutableStateOf(true) }
    var autoHeal by remember { mutableStateOf(true) }
    var overwrite by remember { mutableStateOf(false) }

    LaunchedEffect(currentDir, refreshTrigger) {
        folders = StorageModule.listDirectory(currentDir).filter { it.isDirectory }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showNewFolder = true }) {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = stringResource(R.string.action_new_folder)
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (currentDir.absolutePath != StorageModule.storageRoot.absolutePath && currentDir.parentFile != null) {
                        IconButton(
                            onClick = { currentDir = currentDir.parentFile!! },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = StorageModule.relativePath(currentDir),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                if (folders.isEmpty()) {
                    Text(
                        text = "Tidak ada subfolder. Tekan ikon + untuk membuat Folder Baru.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    ) {
                        items(folders, key = { it.absolutePath }) { folder ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = folder }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                HorizontalDivider()
                AdvancedDisclosureHeader(
                    expanded = showAdvanced,
                    onToggle = { showAdvanced = !showAdvanced }
                )
                AnimatedVisibility(visible = showAdvanced) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        CompactToggleRow(
                            title = stringResource(R.string.extract_smart_title),
                            subtitle = stringResource(R.string.extract_smart_sub),
                            checked = smartExtract,
                            onCheckedChange = { smartExtract = it }
                        )
                        CompactToggleRow(
                            title = stringResource(R.string.extract_auto_heal_title),
                            subtitle = stringResource(R.string.extract_auto_heal_sub),
                            checked = autoHeal,
                            onCheckedChange = { autoHeal = it }
                        )
                        CompactToggleRow(
                            title = stringResource(R.string.extract_overwrite_title),
                            subtitle = stringResource(R.string.extract_overwrite_sub),
                            checked = overwrite,
                            onCheckedChange = { overwrite = it }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onConfirm(
                    ExtractConfig(
                        destDir = currentDir,
                        smartExtract = smartExtract,
                        autoHeal = autoHeal,
                        overwrite = overwrite
                    )
                )
            }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )

    if (showNewFolder) {
        NewFolderDialog(
            onDismiss = { showNewFolder = false },
            onCreate = { name ->
                val created = StorageModule.createFolder(currentDir, name)
                showNewFolder = false
                if (created != null) {
                    currentDir = created
                    refreshTrigger++
                }
            }
        )
    }
}

@Composable
fun NewFolderDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_new_folder)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama folder") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text("Buat")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun RenameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_rename)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama baru") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim()) },
                enabled = name.isNotBlank() && name.trim() != currentName
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun ConfirmDeleteDialog(
    itemCount: Int,
    showShredOption: Boolean = false,
    initialShred: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit = {},
    onConfirmWithShred: ((Boolean) -> Unit)? = null
) {
    var shredPermanently by remember(showShredOption, initialShred) {
        mutableStateOf(showShredOption && initialShred)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (shredPermanently) {
                    stringResource(R.string.delete_shred_dialog_title, itemCount)
                } else {
                    stringResource(R.string.delete_dialog_title, itemCount)
                },
                color = if (shredPermanently) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (shredPermanently) {
                        stringResource(R.string.delete_shred_warning)
                    } else {
                        stringResource(R.string.delete_dialog_message)
                    }
                )
                if (showShredOption) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { shredPermanently = !shredPermanently },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = shredPermanently,
                            onCheckedChange = { shredPermanently = it }
                        )
                        Text(
                            text = stringResource(R.string.delete_shred_checkbox),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (onConfirmWithShred != null) {
                        onConfirmWithShred(shredPermanently)
                    } else {
                        onConfirm()
                    }
                },
                colors = if (shredPermanently) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(
                    stringResource(
                        if (shredPermanently) R.string.action_shred else R.string.action_delete
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun PasswordDialog(
    title: String = "Masukkan Password Arsip",
    suggestedLabel: String = "Arsip",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var saveToVault by remember { mutableStateOf(false) }
    var unlockedEntries by remember { mutableStateOf<List<VaultEntry>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lock, contentDescription = null) },
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.action_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                AssistChip(
                    onClick = {
                        BiometricAuthHelper.authenticateOrFallback(
                            context = context,
                            title = context.getString(R.string.vault_biometric_title),
                            subtitle = context.getString(R.string.vault_biometric_subtitle),
                            onAuthenticated = {
                                val entries = PasswordVault.listEntries(context)
                                if (entries.isEmpty()) {
                                    Toast.makeText(context, context.getString(R.string.vault_empty), Toast.LENGTH_SHORT).show()
                                } else {
                                    unlockedEntries = entries
                                }
                            },
                            onError = { err ->
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Fingerprint, null, Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.vault_autofill)) }
                )

                val entries = unlockedEntries
                if (!entries.isNullOrEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 140.dp)
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        password = entry.password
                                        unlockedEntries = null
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (password.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { saveToVault = !saveToVault }
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = saveToVault, onCheckedChange = { saveToVault = it })
                        Text(
                            text = stringResource(R.string.compress_save_password_vault),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (saveToVault && password.isNotEmpty()) {
                    PasswordVault.saveEntry(context, suggestedLabel, password)
                }
                onConfirm(password)
            }) { Text(stringResource(R.string.action_open)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun ProgressDialog(
    title: String,
    current: Long,
    total: Long,
    currentFile: String,
    onCancel: (() -> Unit)? = null,
    onBackground: (() -> Unit)? = null
) {
    val percent = if (total > 0L) ((current * 100L) / total).coerceIn(0L, 100L).toInt() else -1
    AlertDialog(
        onDismissRequest = { onBackground?.invoke() },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (percent >= 0) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (total > 0) {
                    LinearProgressIndicator(
                        progress = { (current.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "$current / $total",
                        style = MaterialTheme.typography.labelMedium
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = currentFile.ifEmpty { "Memproses..." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        confirmButton = {
            if (onBackground != null) {
                Button(onClick = onBackground) {
                    Text(stringResource(R.string.action_run_background))
                }
            } else if (onCancel != null) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
        dismissButton = {
            if (onBackground != null && onCancel != null) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}

@Composable
fun MiniProgressBanner(
    job: ArchiveJobState.Running,
    onRestore: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onRestore)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val header = if (job.percent >= 0) "${job.title} • ${job.percent}%" else job.title
                    Text(
                        text = header,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = job.currentFile.ifEmpty { "Memproses di latar belakang..." },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_cancel),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            if (job.total > 0L) {
                LinearProgressIndicator(
                    progress = { (job.current.toFloat() / job.total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun JobResultSummaryDialog(
    result: ArchiveJobState.Completed,
    onOpen: () -> Unit,
    onShare: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val savedPercent = remember(result.originalSize, result.outputSize, result.isCompress) {
        if (result.isCompress && result.originalSize > 0L && result.outputSize > 0L) {
            val saved = ((result.originalSize - result.outputSize) * 100L) / result.originalSize
            saved.coerceIn(-999L, 99L)
        } else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(result.title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = result.message,
                    style = MaterialTheme.typography.bodyMedium
                )
                result.extraNote?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (result.originalSize > 0L && result.outputSize > 0L) {
                    val ratioText = buildString {
                        append("${Formatters.formatSize(result.originalSize)} → ${Formatters.formatSize(result.outputSize)}")
                        if (savedPercent != null && savedPercent > 0) {
                            append(" • Hemat $savedPercent%")
                        }
                    }
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = ratioText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                if (result.dedupSavedBytes > 0L) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                R.string.result_dedup_saved,
                                Formatters.formatSize(result.dedupSavedBytes)
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                if (onShare != null) {
                    OutlinedButton(
                        onClick = onShare,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_share))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onOpen) {
                Text(stringResource(R.string.action_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressBottomSheet(
    itemCount: Int,
    defaultName: String,
    defaultDestDir: File,
    onDismiss: () -> Unit,
    onStartCompress: (CompressConfig) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        CompressSheetContent(
            itemCount = itemCount,
            defaultName = defaultName,
            defaultDestDir = defaultDestDir,
            onDismiss = onDismiss,
            onStartCompress = onStartCompress
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompressSheetContent(
    itemCount: Int,
    defaultName: String,
    defaultDestDir: File,
    onDismiss: () -> Unit,
    onStartCompress: (CompressConfig) -> Unit
) {
    val context = LocalContext.current
    var archiveName by remember { mutableStateOf(defaultName) }
    var selectedFormat by remember { mutableStateOf("zip") }
    var selectedMode by remember { mutableStateOf(CompressionMode.FAST_SMART) }
    var password by remember { mutableStateOf("") }
    var savePasswordToVault by remember { mutableStateOf(false) }
    var destDir by remember { mutableStateOf(defaultDestDir) }
    var showFolderPicker by remember { mutableStateOf(false) }

    // Progressive disclosure: collapsed by default!
    var showAdvanced by remember { mutableStateOf(false) }

    // Split Volume options
    var splitPresetBytes by remember { mutableLongStateOf(0L) } // 0 = No Split, -2 = Custom
    var customSplitMbText by remember { mutableStateOf("100") }
    var autoSubfolderOnSplit by remember { mutableStateOf(true) }

    // Recovery & Verification defaults from RprPrefs
    var recoveryPercent by remember { mutableIntStateOf(RprPrefs.getDefaultRecoveryPercent(context)) }
    var autoVerify by remember { mutableStateOf(RprPrefs.getDefaultAutoVerify(context)) }
    var deleteSourceAfterVerified by remember { mutableStateOf(false) }
    var stripExifMetadata by remember { mutableStateOf(false) }
    var optimizePngLossless by remember { mutableStateOf(false) }
    var shredSourceAfterVerified by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.FolderZip,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = "Kompres $itemCount Item",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "100% Lossless • RustyZip Engine",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        OutlinedTextField(
            value = archiveName,
            onValueChange = { archiveName = it },
            label = { Text("Nama Arsip") },
            suffix = { Text(".$selectedFormat") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Quick naming preset chips (+ Date, + Time)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = {
                    val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    if (!archiveName.contains(dateStamp)) {
                        archiveName = "${archiveName.trim()}_$dateStamp"
                    }
                },
                label = { Text(stringResource(R.string.preset_add_date)) }
            )
            AssistChip(
                onClick = {
                    val timeStamp = SimpleDateFormat("HHmm", Locale.US).format(Date())
                    if (!archiveName.endsWith("_$timeStamp")) {
                        archiveName = "${archiveName.trim()}_$timeStamp"
                    }
                },
                label = { Text(stringResource(R.string.preset_add_time)) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Text("Format Arsip", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "zip" to "ZIP",
                "7z" to "7Z",
                "tar.gz" to "TAR.GZ",
                "tar.zst" to "TAR.ZST",
                "rzx" to "RZX"
            ).forEach { (fmt, label) ->
                FilterChip(
                    selected = selectedFormat == fmt,
                    onClick = {
                        selectedFormat = fmt
                        selectedMode = when (fmt) {
                            "7z" -> CompressionMode.MAX
                            "zip" -> CompressionMode.FAST_SMART
                            else -> CompressionMode.BALANCED
                        }
                    },
                    label = { Text(label) }
                )
            }
        }
        if (selectedFormat == "rzx") {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.compress_rzx_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(12.dp))
        Text("Folder Tujuan", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        OutlinedCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showFolderPicker = true }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = StorageModule.relativePath(destDir),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Ubah",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Progressive Disclosure: Collapsible Advanced Section
        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        AdvancedDisclosureHeader(
            expanded = showAdvanced,
            onToggle = { showAdvanced = !showAdvanced }
        )

        AnimatedVisibility(visible = showAdvanced) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Compression Mode
                Text("Mode Kompresi", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                CompressionMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedMode = mode }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode }
                        )
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(mode.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 2. Password AES-256 / XChaCha20 + Save to Vault
                if (selectedFormat == "zip" || selectedFormat == "7z" || selectedFormat == "rzx") {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = {
                            Text(
                                stringResource(
                                    if (selectedFormat == "rzx") R.string.compress_password_xchacha_optional
                                    else R.string.compress_password_aes_optional
                                )
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (password.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { savePasswordToVault = !savePasswordToVault },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = savePasswordToVault,
                                onCheckedChange = { savePasswordToVault = it }
                            )
                            Text(
                                text = stringResource(R.string.compress_save_password_vault),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                // 3. Split Volume
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.compress_split_title), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                val splitOptions = listOf(
                    0L to stringResource(R.string.compress_split_none),
                    25L * 1024L * 1024L to "25 MB",
                    100L * 1024L * 1024L to "100 MB",
                    500L * 1024L * 1024L to "500 MB",
                    2048L * 1024L * 1024L to "2 GB",
                    -2L to stringResource(R.string.compress_split_custom)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    splitOptions.forEach { (bytes, label) ->
                        FilterChip(
                            selected = splitPresetBytes == bytes,
                            onClick = { splitPresetBytes = bytes },
                            label = { Text(label) }
                        )
                    }
                }
                if (splitPresetBytes == -2L) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = customSplitMbText,
                        onValueChange = { s -> customSplitMbText = s.filter { it.isDigit() } },
                        label = { Text(stringResource(R.string.compress_split_custom_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (splitPresetBytes != 0L) {
                    CompactToggleRow(
                        title = stringResource(R.string.compress_split_subfolder),
                        subtitle = stringResource(R.string.compress_split_subfolder_sub),
                        checked = autoSubfolderOnSplit,
                        onCheckedChange = { autoSubfolderOnSplit = it }
                    )
                }

                // 4. Recovery Protection (Reed-Solomon)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.compress_recovery_title), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                val recOptions = listOf(
                    -1 to stringResource(R.string.compress_recovery_auto),
                    0 to stringResource(R.string.compress_recovery_off),
                    5 to "5%",
                    10 to "10%"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    recOptions.forEach { (pct, label) ->
                        FilterChip(
                            selected = recoveryPercent == pct,
                            onClick = { recoveryPercent = pct },
                            label = { Text(label) }
                        )
                    }
                }

                // 5. Privacy Media & Lossless PNG Optimization
                Spacer(Modifier.height(8.dp))
                CompactToggleRow(
                    title = stringResource(R.string.compress_strip_exif),
                    subtitle = stringResource(R.string.compress_strip_exif_sub),
                    checked = stripExifMetadata,
                    onCheckedChange = { stripExifMetadata = it }
                )
                CompactToggleRow(
                    title = stringResource(R.string.compress_optimize_png),
                    subtitle = stringResource(R.string.compress_optimize_png_sub),
                    checked = optimizePngLossless,
                    onCheckedChange = { optimizePngLossless = it }
                )

                // 6. Auto-Verify & Delete Source After Verified
                Spacer(Modifier.height(4.dp))
                CompactToggleRow(
                    title = stringResource(R.string.compress_auto_verify),
                    subtitle = stringResource(R.string.compress_auto_verify_sub),
                    checked = autoVerify,
                    onCheckedChange = { enabled ->
                        autoVerify = enabled
                        if (!enabled) {
                            deleteSourceAfterVerified = false
                            shredSourceAfterVerified = false
                        }
                    }
                )
                CompactToggleRow(
                    title = stringResource(R.string.compress_delete_source),
                    subtitle = stringResource(R.string.compress_delete_source_sub),
                    checked = deleteSourceAfterVerified,
                    onCheckedChange = { enabled ->
                        deleteSourceAfterVerified = enabled
                        if (enabled) autoVerify = true else shredSourceAfterVerified = false
                    }
                )
                AnimatedVisibility(visible = deleteSourceAfterVerified) {
                    CompactToggleRow(
                        title = stringResource(R.string.compress_shred_source),
                        subtitle = stringResource(R.string.compress_shred_source_sub),
                        checked = shredSourceAfterVerified,
                        onCheckedChange = { shredSourceAfterVerified = it }
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = {
                    val cleanName = archiveName.trim().ifEmpty { "Arsip" }
                    val resolvedSplitBytes = when (splitPresetBytes) {
                        0L -> 0L
                        -2L -> (customSplitMbText.toLongOrNull() ?: 0L).coerceAtLeast(1L) * 1024L * 1024L
                        else -> splitPresetBytes
                    }
                    if (savePasswordToVault && password.isNotEmpty()) {
                        PasswordVault.saveEntry(context, cleanName, password)
                    }
                    onStartCompress(
                        CompressConfig(
                            archiveName = cleanName,
                            format = selectedFormat,
                            mode = selectedMode,
                            password = password.ifEmpty { null },
                            destDir = destDir,
                            splitSizeBytes = resolvedSplitBytes,
                            autoSubfolderOnSplit = autoSubfolderOnSplit,
                            recoveryPercent = recoveryPercent,
                            autoVerify = autoVerify,
                            deleteSourceAfterVerified = deleteSourceAfterVerified,
                            savePasswordToVault = savePasswordToVault,
                            stripExifMetadata = stripExifMetadata,
                            optimizePngLossless = optimizePngLossless,
                            shredSourceAfterVerified = deleteSourceAfterVerified && shredSourceAfterVerified
                        )
                    )
                },
                enabled = archiveName.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.action_compress))
            }
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            title = "Pilih Folder Tujuan",
            initialDir = destDir,
            onDismiss = { showFolderPicker = false },
            onConfirm = { picked ->
                destDir = picked
                showFolderPicker = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    cacheSizeBytes: Long,
    defaultDestDir: File,
    currentTheme: AppThemeOption,
    onSelectTheme: (AppThemeOption) -> Unit,
    onClearCache: () -> Unit,
    onChangeDefaultDir: () -> Unit,
    onOpenPasswordVault: () -> Unit = {},
    onOpenDuplicateFinder: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    var showAdvanced by remember { mutableStateOf(false) }
    var defaultRecovery by remember { mutableIntStateOf(RprPrefs.getDefaultRecoveryPercent(context)) }
    var defaultAutoVerify by remember { mutableStateOf(RprPrefs.getDefaultAutoVerify(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Theme Picker (5 Themes)
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.settings_theme_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.settings_theme_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppThemeOption.entries.forEach { option ->
                                val selected = option == currentTheme
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectTheme(option) },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(CircleShape)
                                                .background(option.swatchColor)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                                    shape = CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = androidx.compose.ui.graphics.Color.White,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    },
                                    label = { Text(stringResource(option.labelRes)) }
                                )
                            }
                        }
                    }
                }

                // Cache Card
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_cache_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_cache_used, Formatters.formatSize(cacheSizeBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onClearCache,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.settings_clear_cache))
                        }
                    }
                }

                // Default Output Dir Card
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onChangeDefaultDir() }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_output_dir_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = StorageModule.relativePath(defaultDestDir),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.settings_output_dir_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Progressive Disclosure: Collapsible Advanced Settings
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        AdvancedDisclosureHeader(
                            expanded = showAdvanced,
                            onToggle = { showAdvanced = !showAdvanced }
                        )
                        AnimatedVisibility(visible = showAdvanced) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.compress_recovery_title),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(
                                        -1 to stringResource(R.string.compress_recovery_auto),
                                        0 to stringResource(R.string.compress_recovery_off),
                                        5 to "5%",
                                        10 to "10%"
                                    ).forEach { (pct, label) ->
                                        FilterChip(
                                            selected = defaultRecovery == pct,
                                            onClick = {
                                                defaultRecovery = pct
                                                RprPrefs.setDefaultRecoveryPercent(context, pct)
                                            },
                                            label = { Text(label) }
                                        )
                                    }
                                }

                                CompactToggleRow(
                                    title = stringResource(R.string.compress_auto_verify),
                                    subtitle = stringResource(R.string.compress_auto_verify_sub),
                                    checked = defaultAutoVerify,
                                    onCheckedChange = {
                                        defaultAutoVerify = it
                                        RprPrefs.setDefaultAutoVerify(context, it)
                                    }
                                )

                                HorizontalDivider()

                                OutlinedButton(
                                    onClick = onOpenPasswordVault,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Fingerprint, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.settings_vault_button))
                                }

                                OutlinedButton(
                                    onClick = onOpenDuplicateFinder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.FileCopy, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.settings_duplicates_button))
                                }
                            }
                        }
                    }
                }

                // About App Card
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.about_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "RustyZip",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.about_version, versionName),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.about_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.about_license_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/MorteVoces/RustyZip")
                                    )
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.about_github_button))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
fun PasswordVaultDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(PasswordVault.listEntries(context)) }
    var newLabel by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Key, contentDescription = null) },
        title = { Text(stringResource(R.string.vault_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newLabel,
                    onValueChange = { newLabel = it },
                    label = { Text(stringResource(R.string.vault_add_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text(stringResource(R.string.action_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (newPassword.isNotEmpty()) {
                            entries = PasswordVault.saveEntry(context, newLabel.ifBlank { "Arsip" }, newPassword)
                            newLabel = ""
                            newPassword = ""
                        }
                    },
                    enabled = newPassword.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.vault_add_button))
                }

                HorizontalDivider()

                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.vault_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "•".repeat(entry.password.length.coerceIn(6, 14)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText(entry.label, entry.password))
                                        Toast.makeText(context, context.getString(R.string.preview_copied), Toast.LENGTH_SHORT).show()
                                    }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.preview_copy_text), modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = {
                                        entries = PasswordVault.deleteEntry(context, entry.id)
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
fun DuplicateArchivesDialog(
    archives: List<File>,
    engine: ArchiveEngine = JniArchiveEngine,
    onDeleteDuplicates: (List<File>) -> Unit,
    onDismiss: () -> Unit
) {
    var isScanning by remember { mutableStateOf(true) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var duplicateGroups by remember { mutableStateOf<List<List<File>>>(emptyList()) }
    var selectedToDelete by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(archives) {
        isScanning = true
        scannedCount = 0
        val byHash = linkedMapOf<String, MutableList<File>>()
        // Pre-filter by size so we only hash files that share a size with at least one other archive!
        val candidates = archives.filter { it.exists() && it.isFile && it.length() > 0L }
            .groupBy { it.length() }
            .values
            .filter { it.size >= 2 }
            .flatten()

        candidates.forEachIndexed { idx, file ->
            scannedCount = idx + 1
            val res = engine.hashFile(file.absolutePath)
            val hash = res.hash
            if (res.ok && !hash.isNullOrBlank()) {
                byHash.getOrPut(hash) { mutableListOf() }.add(file)
            }
        }
        val groups = byHash.values
            .filter { it.size >= 2 }
            .map { group -> group.sortedBy { it.lastModified() } }
        duplicateGroups = groups
        // Pre-select all copies except the first (oldest) in each group
        selectedToDelete = groups.flatMap { it.drop(1) }.map { it.absolutePath }.toSet()
        isScanning = false
    }

    val selectedFiles = remember(duplicateGroups, selectedToDelete) {
        duplicateGroups.flatten().filter { it.absolutePath in selectedToDelete }
    }
    val reclaimBytes = remember(selectedFiles) { selectedFiles.sumOf { it.length() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.FileCopy, contentDescription = null) },
        title = { Text(stringResource(R.string.duplicates_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                when {
                    isScanning -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.duplicates_scanning, scannedCount, archives.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    duplicateGroups.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.duplicates_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                    else -> {
                        Text(
                            text = stringResource(
                                R.string.duplicates_summary,
                                selectedFiles.size,
                                Formatters.formatSize(reclaimBytes)
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            duplicateGroups.forEachIndexed { gIdx, group ->
                                item(key = "dup_group_$gIdx") {
                                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Text(
                                                text = "Grup #${gIdx + 1} • ${Formatters.formatSize(group.first().length())} (${group.size} file)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            group.forEach { file ->
                                                val checked = file.absolutePath in selectedToDelete
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            selectedToDelete = if (checked) {
                                                                selectedToDelete - file.absolutePath
                                                            } else {
                                                                selectedToDelete + file.absolutePath
                                                            }
                                                        }
                                                        .padding(vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Checkbox(
                                                        checked = checked,
                                                        onCheckedChange = { isChecked ->
                                                            selectedToDelete = if (isChecked) {
                                                                selectedToDelete + file.absolutePath
                                                            } else {
                                                                selectedToDelete - file.absolutePath
                                                            }
                                                        }
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = file.name,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        file.parentFile?.let { p ->
                                                            Text(
                                                                text = StorageModule.relativePath(p),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!isScanning && selectedFiles.isNotEmpty()) {
                Button(onClick = { onDeleteDuplicates(selectedFiles) }) {
                    Text(stringResource(R.string.duplicates_delete_selected, Formatters.formatSize(reclaimBytes)))
                }
            } else {
                Button(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        },
        dismissButton = {
            if (!isScanning && selectedFiles.isNotEmpty()) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    )
}

@Composable
fun FileDetailsDialog(
    file: File,
    onDismiss: () -> Unit
) {
    val isDir = file.isDirectory
    val parentPath = remember(file.absolutePath) {
        StorageModule.relativePath(file.parentFile ?: StorageModule.storageRoot)
    }
    val sizeText = remember(file.absolutePath, file.length()) {
        if (isDir) {
            val count = file.list()?.size ?: 0
            "$count"
        } else {
            Formatters.formatSize(file.length())
        }
    }
    val typeText = remember(file.name, isDir) {
        when {
            isDir -> null
            ArchiveFormat.isArchiveFile(file.name) -> ArchiveFormat.extensionLabel(file.name)
            file.extension.isNotBlank() -> file.extension.uppercase(Locale.ROOT)
            else -> null
        }
    }
    val displayType = when {
        isDir -> stringResource(R.string.details_type_folder)
        typeText != null -> typeText
        else -> stringResource(R.string.details_type_file)
    }
    val displaySize = if (isDir) {
        stringResource(R.string.details_items_count, sizeText.toIntOrNull() ?: 0)
    } else {
        sizeText
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(stringResource(R.string.details_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DetailRow(label = stringResource(R.string.details_name), value = file.name)
                DetailRow(label = stringResource(R.string.details_type), value = displayType)
                DetailRow(label = stringResource(R.string.details_size), value = displaySize)
                DetailRow(
                    label = stringResource(R.string.details_modified),
                    value = Formatters.formatDate(file.lastModified())
                )
                DetailRow(label = stringResource(R.string.details_path), value = parentPath)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

data class BatchPackDraft(
    val id: Int,
    val name: String,
    val files: List<File>
)

data class BatchCompressConfig(
    val packs: List<BatchPackDraft>,
    val format: String,
    val mode: CompressionMode,
    val password: String?,
    val destDir: File,
    val splitSizeBytes: Long = 0L,
    val autoSubfolderOnSplit: Boolean = true,
    val recoveryPercent: Int = -1,
    val autoVerify: Boolean = true,
    val deleteSourceAfterVerified: Boolean = false,
    val savePasswordToVault: Boolean = false,
    val stripExifMetadata: Boolean = false,
    val optimizePngLossless: Boolean = false,
    val shredSourceAfterVerified: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatchCompressConfirmSheet(
    initialPacks: List<BatchPackDraft>,
    defaultDestDir: File,
    onDismiss: () -> Unit,
    onStartBatchCompress: (BatchCompressConfig) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current

    var packs by remember(initialPacks) { mutableStateOf(initialPacks.filter { it.files.isNotEmpty() }) }
    var selectedFormat by remember { mutableStateOf("zip") }
    var selectedMode by remember { mutableStateOf(CompressionMode.FAST_SMART) }
    var password by remember { mutableStateOf("") }
    var savePasswordToVault by remember { mutableStateOf(false) }
    var destDir by remember { mutableStateOf(defaultDestDir) }
    var showFolderPicker by remember { mutableStateOf(false) }

    var showAdvanced by remember { mutableStateOf(false) }
    var splitPresetBytes by remember { mutableLongStateOf(0L) }
    var customSplitMbText by remember { mutableStateOf("100") }
    var autoSubfolderOnSplit by remember { mutableStateOf(true) }
    var recoveryPercent by remember { mutableIntStateOf(RprPrefs.getDefaultRecoveryPercent(context)) }
    var autoVerify by remember { mutableStateOf(RprPrefs.getDefaultAutoVerify(context)) }
    var deleteSourceAfterVerified by remember { mutableStateOf(false) }
    var stripExifMetadata by remember { mutableStateOf(false) }
    var optimizePngLossless by remember { mutableStateOf(false) }
    var shredSourceAfterVerified by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.FolderZip,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = stringResource(R.string.multizip_sheet_title, packs.size),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "100% Lossless • RustyZip Engine",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Editable pack list
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                packs.forEachIndexed { idx, pack ->
                    val packBytes = remember(pack.files) {
                        pack.files.sumOf { f -> if (f.isFile) f.length() else 0L }
                    }
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = pack.name,
                                    onValueChange = { updatedName ->
                                        packs = packs.map {
                                            if (it.id == pack.id) it.copy(name = updatedName) else it
                                        }
                                    },
                                    label = { Text(stringResource(R.string.multizip_pack_label, idx + 1)) },
                                    suffix = { Text(".$selectedFormat") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(4.dp))
                                IconButton(
                                    onClick = {
                                        packs = packs.filterNot { it.id == pack.id }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.multizip_remove_pack),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    R.string.multizip_pack_summary,
                                    pack.files.size,
                                    Formatters.formatSize(packBytes)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Format Arsip", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "zip" to "ZIP",
                    "7z" to "7Z",
                    "tar.gz" to "TAR.GZ",
                    "tar.zst" to "TAR.ZST",
                    "rzx" to "RZX"
                ).forEach { (fmt, label) ->
                    FilterChip(
                        selected = selectedFormat == fmt,
                        onClick = {
                            selectedFormat = fmt
                            selectedMode = when (fmt) {
                                "7z" -> CompressionMode.MAX
                                "zip" -> CompressionMode.FAST_SMART
                                else -> CompressionMode.BALANCED
                            }
                        },
                        label = { Text(label) }
                    )
                }
            }
            if (selectedFormat == "rzx") {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.compress_rzx_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(12.dp))
            Text("Folder Tujuan", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showFolderPicker = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = StorageModule.relativePath(destDir),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Ubah",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            AdvancedDisclosureHeader(
                expanded = showAdvanced,
                onToggle = { showAdvanced = !showAdvanced }
            )

            AnimatedVisibility(visible = showAdvanced) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Mode Kompresi", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    CompressionMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedMode = mode }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedMode == mode,
                                onClick = { selectedMode = mode }
                            )
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(mode.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (selectedFormat == "zip" || selectedFormat == "7z" || selectedFormat == "rzx") {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = {
                                Text(
                                    stringResource(
                                        if (selectedFormat == "rzx") R.string.compress_password_xchacha_optional
                                        else R.string.compress_password_aes_optional
                                    )
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (password.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { savePasswordToVault = !savePasswordToVault },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = savePasswordToVault,
                                    onCheckedChange = { savePasswordToVault = it }
                                )
                                Text(
                                    text = stringResource(R.string.compress_save_password_vault),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.compress_split_title), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    val splitOptions = listOf(
                        0L to stringResource(R.string.compress_split_none),
                        25L * 1024L * 1024L to "25 MB",
                        100L * 1024L * 1024L to "100 MB",
                        500L * 1024L * 1024L to "500 MB",
                        2048L * 1024L * 1024L to "2 GB",
                        -2L to stringResource(R.string.compress_split_custom)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        splitOptions.forEach { (bytes, label) ->
                            FilterChip(
                                selected = splitPresetBytes == bytes,
                                onClick = { splitPresetBytes = bytes },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (splitPresetBytes == -2L) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = customSplitMbText,
                            onValueChange = { s -> customSplitMbText = s.filter { it.isDigit() } },
                            label = { Text(stringResource(R.string.compress_split_custom_label)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (splitPresetBytes != 0L) {
                        CompactToggleRow(
                            title = stringResource(R.string.compress_split_subfolder),
                            subtitle = stringResource(R.string.compress_split_subfolder_sub),
                            checked = autoSubfolderOnSplit,
                            onCheckedChange = { autoSubfolderOnSplit = it }
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.compress_recovery_title), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    val recOptions = listOf(
                        -1 to stringResource(R.string.compress_recovery_auto),
                        0 to stringResource(R.string.compress_recovery_off),
                        5 to "5%",
                        10 to "10%"
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        recOptions.forEach { (pct, label) ->
                            FilterChip(
                                selected = recoveryPercent == pct,
                                onClick = { recoveryPercent = pct },
                                label = { Text(label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    CompactToggleRow(
                        title = stringResource(R.string.compress_strip_exif),
                        subtitle = stringResource(R.string.compress_strip_exif_sub),
                        checked = stripExifMetadata,
                        onCheckedChange = { stripExifMetadata = it }
                    )
                    CompactToggleRow(
                        title = stringResource(R.string.compress_optimize_png),
                        subtitle = stringResource(R.string.compress_optimize_png_sub),
                        checked = optimizePngLossless,
                        onCheckedChange = { optimizePngLossless = it }
                    )

                    Spacer(Modifier.height(4.dp))
                    CompactToggleRow(
                        title = stringResource(R.string.compress_auto_verify),
                        subtitle = stringResource(R.string.compress_auto_verify_sub),
                        checked = autoVerify,
                        onCheckedChange = { enabled ->
                            autoVerify = enabled
                            if (!enabled) {
                                deleteSourceAfterVerified = false
                                shredSourceAfterVerified = false
                            }
                        }
                    )
                    CompactToggleRow(
                        title = stringResource(R.string.compress_delete_source),
                        subtitle = stringResource(R.string.compress_delete_source_sub),
                        checked = deleteSourceAfterVerified,
                        onCheckedChange = { enabled ->
                            deleteSourceAfterVerified = enabled
                            if (enabled) autoVerify = true else shredSourceAfterVerified = false
                        }
                    )
                    AnimatedVisibility(visible = deleteSourceAfterVerified) {
                        CompactToggleRow(
                            title = stringResource(R.string.compress_shred_source),
                            subtitle = stringResource(R.string.compress_shred_source_sub),
                            checked = shredSourceAfterVerified,
                            onCheckedChange = { shredSourceAfterVerified = it }
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    enabled = packs.isNotEmpty(),
                    onClick = {
                        val resolvedSplitBytes = when (splitPresetBytes) {
                            0L -> 0L
                            -2L -> (customSplitMbText.toLongOrNull() ?: 0L).coerceAtLeast(1L) * 1024L * 1024L
                            else -> splitPresetBytes
                        }
                        if (savePasswordToVault && password.isNotEmpty()) {
                            PasswordVault.saveEntry(
                                context,
                                packs.firstOrNull()?.name?.trim()?.ifEmpty { "Batch" } ?: "Batch",
                                password
                            )
                        }
                        onStartBatchCompress(
                            BatchCompressConfig(
                                packs = packs.mapIndexed { idx, p ->
                                    p.copy(name = p.name.trim().ifEmpty { "Paket_${idx + 1}" })
                                },
                                format = selectedFormat,
                                mode = selectedMode,
                                password = password.ifEmpty { null },
                                destDir = destDir,
                                splitSizeBytes = resolvedSplitBytes,
                                autoSubfolderOnSplit = autoSubfolderOnSplit,
                                recoveryPercent = recoveryPercent,
                                autoVerify = autoVerify,
                                deleteSourceAfterVerified = deleteSourceAfterVerified,
                                savePasswordToVault = savePasswordToVault,
                                stripExifMetadata = stripExifMetadata,
                                optimizePngLossless = optimizePngLossless,
                                shredSourceAfterVerified = deleteSourceAfterVerified && shredSourceAfterVerified
                            )
                        )
                    },
                    modifier = Modifier.weight(1.3f)
                ) {
                    Text(stringResource(R.string.multizip_start))
                }
            }
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            title = "Pilih Folder Tujuan",
            initialDir = destDir,
            confirmLabel = "Pilih Folder Ini",
            onDismiss = { showFolderPicker = false },
            onConfirm = { picked ->
                destDir = picked
                showFolderPicker = false
            }
        )
    }
}

data class ConvertArchiveConfig(
    val targetFormat: String,
    val mode: CompressionMode,
    val srcPassword: String? = null,
    val dstPassword: String? = null,
    val recoveryPercent: Int = 5,
    val deleteSourceAfterVerify: Boolean = false
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertArchiveDialog(
    archiveFile: File,
    onDismiss: () -> Unit,
    onConfirm: (ConvertArchiveConfig) -> Unit
) {
    val sourceExt = remember(archiveFile.name) {
        ArchiveFormat.extensionLabel(archiveFile.name).lowercase(Locale.ROOT)
    }
    var targetFormat by remember(archiveFile.absolutePath) {
        mutableStateOf(if (sourceExt == "rzx") "zip" else "rzx")
    }
    var mode by remember { mutableStateOf(CompressionMode.FAST_SMART) }
    var dstPassword by remember { mutableStateOf("") }
    var srcPassword by remember { mutableStateOf("") }
    var showSrcPassword by remember { mutableStateOf(false) }
    var recoveryPercent by remember(targetFormat) {
        mutableIntStateOf(if (targetFormat == "rzx") 5 else 0)
    }
    var deleteSourceAfterVerify by remember { mutableStateOf(false) }

    val formats = remember {
        listOf(
            "rzx" to "RZX",
            "zip" to "ZIP",
            "7z" to "7Z",
            "tar.zst" to "TAR.ZST"
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
        title = {
            Column {
                Text(
                    text = stringResource(R.string.convert_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = archiveFile.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.convert_target_format),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    formats.forEach { (id, label) ->
                        FilterChip(
                            selected = targetFormat == id,
                            onClick = { targetFormat = id },
                            label = { Text(label) }
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.convert_compression_mode),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompressionMode.entries.forEach { option ->
                        FilterChip(
                            selected = mode == option,
                            onClick = { mode = option },
                            label = { Text(option.label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = dstPassword,
                    onValueChange = { dstPassword = it },
                    label = { Text(stringResource(R.string.convert_password_optional)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                TextButton(
                    onClick = { showSrcPassword = !showSrcPassword },
                    modifier = Modifier.padding(0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.convert_src_password_toggle),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                AnimatedVisibility(visible = showSrcPassword) {
                    OutlinedTextField(
                        value = srcPassword,
                        onValueChange = { srcPassword = it },
                        label = { Text(stringResource(R.string.convert_src_password_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = stringResource(R.string.compress_recovery_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0, 3, 5, 10).forEach { pct ->
                        FilterChip(
                            selected = recoveryPercent == pct,
                            onClick = { recoveryPercent = pct },
                            label = {
                                Text(
                                    if (pct == 0) stringResource(R.string.compress_recovery_off)
                                    else "$pct%"
                                )
                            }
                        )
                    }
                }

                CompactToggleRow(
                    title = stringResource(R.string.compress_delete_source),
                    subtitle = stringResource(R.string.compress_delete_source_sub),
                    checked = deleteSourceAfterVerify,
                    onCheckedChange = { deleteSourceAfterVerify = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        ConvertArchiveConfig(
                            targetFormat = targetFormat,
                            mode = mode,
                            srcPassword = srcPassword.ifEmpty { null },
                            dstPassword = dstPassword.ifEmpty { null },
                            recoveryPercent = recoveryPercent,
                            deleteSourceAfterVerify = deleteSourceAfterVerify
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.convert_start_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
