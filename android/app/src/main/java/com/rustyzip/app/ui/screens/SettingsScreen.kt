package com.rustyzip.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.AppUpdater
import com.rustyzip.app.core.CompanionAppUpdate
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.RprPrefs
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.core.UpdateCheckResult
import com.rustyzip.app.ui.components.ChangelogDialog
import com.rustyzip.app.ui.components.UnifiedUpdateDialog
import com.rustyzip.app.ui.theme.AppThemeOption
import com.rustyzip.app.ui.theme.SurfaceMode
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File

private data class UnifiedUpdateState(
    val appResult: Result<UpdateCheckResult>,
    val addonUpdates: List<CompanionAppUpdate>
) {
    val totalUpdatesAvailable: Int
        get() = (if (appResult.getOrNull() is UpdateCheckResult.UpdateAvailable) 1 else 0) +
            addonUpdates.count { it.hasUpdate }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    cacheSizeBytes: Long,
    defaultDestDir: File,
    currentTheme: AppThemeOption,
    currentSurfaceMode: SurfaceMode,
    onSelectTheme: (AppThemeOption) -> Unit,
    onSelectSurfaceMode: (SurfaceMode) -> Unit,
    onClearCache: () -> Unit,
    onChangeDefaultDir: () -> Unit,
    onOpenPasswordVault: () -> Unit,
    onOpenDuplicateFinder: () -> Unit,
    onOpenAppBackup: () -> Unit,
    onInstallUpdateApk: (File) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.6.0"
        }.getOrDefault("2.6.0")
    }
    val defaultDestRelPath = remember(defaultDestDir.absolutePath) {
        StorageModule.relativePath(defaultDestDir)
    }

    var defaultRecovery by remember { mutableIntStateOf(RprPrefs.getDefaultRecoveryPercent(context)) }
    var defaultAutoVerify by remember { mutableStateOf(RprPrefs.getDefaultAutoVerify(context)) }

    // All 5 categories start collapsed by default
    var expandedAppearance by remember { mutableStateOf(false) }
    var expandedCompression by remember { mutableStateOf(false) }
    var expandedTools by remember { mutableStateOf(false) }
    var expandedUpdates by remember { mutableStateOf(false) }
    var expandedAbout by remember { mutableStateOf(false) }

    var showChangelog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var unifiedCheck by remember { mutableStateOf<UnifiedUpdateState?>(null) }
    var showUnifiedUpdateDialog by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)

    val appearanceSummary = "${stringResource(currentSurfaceMode.labelRes)} · ${stringResource(currentTheme.labelRes)}"
    val compressionSummary = "$defaultDestRelPath · ${Formatters.formatSize(cacheSizeBytes)}"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Appearance (Surface Mode + 8 Curated Accent Themes)
            item(key = "section_appearance") {
                CollapsibleSettingsCategory(
                    icon = Icons.Default.Palette,
                    title = stringResource(R.string.settings_section_appearance),
                    summary = appearanceSummary,
                    expanded = expandedAppearance,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expandedAppearance = !expandedAppearance
                    }
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Surface Mode selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Contrast,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.settings_surface_mode_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                val modes = SurfaceMode.entries
                                modes.forEachIndexed { index, mode ->
                                    SegmentedButton(
                                        selected = mode == currentSurfaceMode,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectSurfaceMode(mode)
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(index, modes.size)
                                    ) {
                                        Text(
                                            text = stringResource(mode.labelRes),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        // 8 Curated Accent Themes
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.settings_theme_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.settings_theme_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AppThemeOption.entries.forEach { option ->
                                    val selected = option == currentTheme
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectTheme(option)
                                        },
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
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = Color.White,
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
                }
            }

            // 2. Compression & Storage
            item(key = "section_compression") {
                CollapsibleSettingsCategory(
                    icon = Icons.Default.FolderZip,
                    title = stringResource(R.string.settings_section_compression),
                    summary = compressionSummary,
                    expanded = expandedCompression,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expandedCompression = !expandedCompression
                    }
                ) {
                    Column {
                        // Default Output Folder
                        SettingsActionRow(
                            icon = Icons.Default.Folder,
                            title = stringResource(R.string.settings_output_dir_title),
                            subtitle = defaultDestRelPath,
                            subtitleColor = MaterialTheme.colorScheme.primary,
                            onClick = onChangeDefaultDir
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        // Default Recovery Record Selector
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.compress_recovery_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            defaultRecovery = pct
                                            RprPrefs.setDefaultRecoveryPercent(context, pct)
                                        },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        // Auto-Verify Switch
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val next = !defaultAutoVerify
                                    defaultAutoVerify = next
                                    RprPrefs.setDefaultAutoVerify(context, next)
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.compress_auto_verify),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(R.string.compress_auto_verify_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = defaultAutoVerify,
                                onCheckedChange = { enabled ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    defaultAutoVerify = enabled
                                    RprPrefs.setDefaultAutoVerify(context, enabled)
                                }
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        // Preview Cache Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CleaningServices,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_cache_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(
                                        R.string.settings_cache_used,
                                        Formatters.formatSize(cacheSizeBytes)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onClearCache,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(stringResource(R.string.settings_clear_cache))
                            }
                        }
                    }
                }
            }

            // 3. Tools & Security
            item(key = "section_tools") {
                CollapsibleSettingsCategory(
                    icon = Icons.Default.Build,
                    title = stringResource(R.string.settings_section_tools),
                    summary = stringResource(R.string.settings_summary_tools),
                    expanded = expandedTools,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expandedTools = !expandedTools
                    }
                ) {
                    Column {
                        SettingsActionRow(
                            icon = Icons.Default.Fingerprint,
                            title = stringResource(R.string.settings_vault_button),
                            subtitle = stringResource(R.string.settings_vault_sub),
                            onClick = onOpenPasswordVault
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsActionRow(
                            icon = Icons.Default.FileCopy,
                            title = stringResource(R.string.settings_duplicates_button),
                            subtitle = stringResource(R.string.settings_duplicates_sub),
                            onClick = onOpenDuplicateFinder
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsActionRow(
                            icon = Icons.Default.Android,
                            title = stringResource(R.string.settings_app_backup_button),
                            subtitle = stringResource(R.string.settings_app_backup_sub),
                            onClick = onOpenAppBackup
                        )
                    }
                }
            }

            // 4. Updates & Changelog
            item(key = "section_updates") {
                CollapsibleSettingsCategory(
                    icon = Icons.Default.SystemUpdate,
                    title = stringResource(R.string.settings_section_updates),
                    summary = "v$versionName",
                    expanded = expandedUpdates,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expandedUpdates = !expandedUpdates
                    }
                ) {
                    Column {
                        val lastCheck = unifiedCheck
                        SettingsActionRow(
                            icon = Icons.Default.SystemUpdate,
                            title = stringResource(R.string.settings_check_updates),
                            subtitle = when {
                                isCheckingUpdate -> stringResource(R.string.update_checking)
                                lastCheck != null && lastCheck.totalUpdatesAvailable > 0 ->
                                    stringResource(R.string.update_summary_available_count, lastCheck.totalUpdatesAvailable)
                                lastCheck != null && lastCheck.appResult.isSuccess && lastCheck.addonUpdates.none { it.error != null } ->
                                    stringResource(R.string.update_summary_all_current, versionName)
                                else -> stringResource(R.string.settings_check_updates_sub, versionName)
                            },
                            trailing = if (isCheckingUpdate) {
                                {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            } else null,
                            onClick = {
                                if (isCheckingUpdate) return@SettingsActionRow
                                isCheckingUpdate = true
                                scope.launch {
                                    val state = coroutineScope {
                                        val appDeferred = async { AppUpdater.checkLatestRelease(versionName) }
                                        val addonsDeferred = async {
                                            AppUpdater.checkInstalledAddonUpdates(context, force = true)
                                        }
                                        UnifiedUpdateState(
                                            appResult = appDeferred.await(),
                                            addonUpdates = addonsDeferred.await()
                                        )
                                    }
                                    isCheckingUpdate = false
                                    unifiedCheck = state
                                    showUnifiedUpdateDialog = true
                                }
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsActionRow(
                            icon = Icons.Default.History,
                            title = stringResource(R.string.settings_changelog),
                            subtitle = stringResource(R.string.settings_changelog_sub),
                            onClick = { showChangelog = true }
                        )
                    }
                }
            }

            // 5. About RustyZip
            item(key = "section_about") {
                CollapsibleSettingsCategory(
                    icon = Icons.Default.Info,
                    title = stringResource(R.string.settings_section_about),
                    summary = "v$versionName",
                    expanded = expandedAbout,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expandedAbout = !expandedAbout
                    }
                ) {
                    Column {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.about_version, "v$versionName"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.about_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.about_license_notice),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsActionRow(
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            title = stringResource(R.string.about_github_button),
                            subtitle = "github.com/MorteVoces/RustyZip",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://github.com/MorteVoces/RustyZip")
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showChangelog) {
        ChangelogDialog(onDismiss = { showChangelog = false })
    }

    val latestUnified = unifiedCheck
    if (showUnifiedUpdateDialog && latestUnified != null) {
        UnifiedUpdateDialog(
            currentVersion = versionName,
            appCheckResult = latestUnified.appResult,
            addonUpdates = latestUnified.addonUpdates,
            onInstallApk = { apkFile ->
                showUnifiedUpdateDialog = false
                onInstallUpdateApk(apkFile)
            },
            onDismiss = { showUnifiedUpdateDialog = false }
        )
    }
}

@Composable
private fun CollapsibleSettingsCategory(
    icon: ImageVector,
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "settings_chevron"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(chevronRotation)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
