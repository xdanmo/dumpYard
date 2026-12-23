package io.github.xdanmo.dumpyard.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.xdanmo.dumpyard.BuildConfig
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.ui.common.AdaptiveContentBox
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
import io.github.xdanmo.dumpyard.ui.common.GroupedCard
import io.github.xdanmo.dumpyard.ui.common.GroupedRow
import io.github.xdanmo.dumpyard.ui.common.KeyStatusBanner
import io.github.xdanmo.dumpyard.ui.common.PlatformToggle
import io.github.xdanmo.dumpyard.ui.common.SectionLabel
import io.github.xdanmo.dumpyard.ui.common.SquareTileButton
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgPage
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.MonoFont
import io.github.xdanmo.dumpyard.ui.theme.Negative
import io.github.xdanmo.dumpyard.ui.theme.OnAccent
import io.github.xdanmo.dumpyard.ui.theme.Positive
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onReplaceKey: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val maskedKey by viewModel.maskedKey.collectAsState()
    val savedModel by viewModel.savedModelName.collectAsState()
    val wifiOnly by viewModel.wifiOnlyDownloads.collectAsState()
    val batterySaverAware by viewModel.batterySaverAware.collectAsState()
    val autoUpdateDownloader by viewModel.autoUpdateDownloader.collectAsState()
    val askContextLimit by viewModel.askContextLimit.collectAsState()
    val ytdlpVersion by viewModel.ytdlpVersion.collectAsState()
    val lastUpdateCheckMs by viewModel.lastYtdlpUpdateCheckMs.collectAsState()
    val hasCookies by viewModel.hasCookies.collectAsState()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    var expandKeyControls by remember { mutableStateOf(false) }
    var expandModelPicker by remember { mutableStateOf(false) }
    var expandEngineControls by remember { mutableStateOf(false) }
    var expandCookiesControls by remember { mutableStateOf(false) }
    var expandLibraryManager by remember { mutableStateOf(false) }
    var expandBackupControls by remember { mutableStateOf(false) }
    var expandDiagnostics by remember { mutableStateOf(false) }
    var editingTagTarget by remember { mutableStateOf<String?>(null) }
    var tagTargetInput by remember { mutableStateOf("") }
    var diagnosticsCopied by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importBackup(uri)
        }
    }

    LaunchedEffect(state.lastSnapshotPath) {
        if (state.lastSnapshotPath != null) {
            val result = snackbarHostState.showSnackbar(
                message = "Previous library saved",
                actionLabel = "Restore",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreLastSnapshot()
            } else {
                viewModel.dismissSnapshotPrompt()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (ytdlpVersion == null) viewModel.refreshDownloaderVersion()
        viewModel.refreshTags()
        viewModel.refreshDiagnostics()
    }

    val compactKeyMask = maskedKey?.let { tail ->
        val visible = tail.takeLast(4).replace("•", "")
        if (visible.isEmpty()) "••••" else "••••$visible"
    } ?: "Not set"

    AdaptiveContentBox(
        modifier = Modifier
            .fillMaxSize()
            .background(BgPage),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SquareTileButton(onClick = onBack, contentDescription = "Back") {
                    AppIcon(kind = AppIconKind.Back, tint = TextPrimary)
                }
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Gemini")
                GroupedCard {
                    GroupedRow(
                        label = "API key",
                        supportingText = if (maskedKey != null) "Stored in Android Keystore" else "No key stored",
                        onClick = { expandKeyControls = !expandKeyControls },
                        trailing = {
                            Text(
                                text = compactKeyMask,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (maskedKey != null) Positive else TextMuted,
                            )
                        },
                    )
                    AnimatedVisibility(visible = expandKeyControls) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = viewModel::testSavedKey,
                                        enabled = maskedKey != null && !state.isTestingSavedKey,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        if (state.isTestingSavedKey) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 1.5.dp,
                                                color = TextPrimary,
                                            )
                                        } else {
                                            Text(
                                                text = "Test key",
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                        }
                                    }
                                    Surface(
                                        onClick = onReplaceKey,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Accent,
                                        contentColor = OnAccent,
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        ) {
                                            Text(
                                                text = "Replace key",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = OnAccent,
                                            )
                                        }
                                    }
                                }
                                state.savedKeyStatus?.let { KeyStatusBanner(status = it) }
                            }
                        }
                    }

                    GroupedRow(
                        label = "Model",
                        showDivider = true,
                        onClick = {
                            expandModelPicker = !expandModelPicker
                            if (expandModelPicker) viewModel.resetModelDraft()
                        },
                        trailing = {
                            Text(
                                text = savedModel,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        },
                    )
                    AnimatedVisibility(visible = expandModelPicker) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AppPreferences.MODEL_PRESETS.forEach { preset ->
                                        val selected = savedModel == preset
                                        Surface(
                                            onClick = { viewModel.selectPresetModel(preset) },
                                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) TextPrimary else BgRaised,
                                            border = if (selected) null else BorderStroke(1.dp, Hairline),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = preset,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) BgPage else TextPrimary,
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = state.modelInput,
                                        onValueChange = viewModel::onModelInputChanged,
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        isError = state.modelError != null,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { viewModel.saveModelInput() }),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = MonoFont,
                                            color = TextPrimary,
                                        ),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = BgRaised,
                                            unfocusedContainerColor = BgRaised,
                                            focusedBorderColor = Accent,
                                            unfocusedBorderColor = Hairline,
                                            errorBorderColor = Negative,
                                            errorContainerColor = BgRaised,
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    OutlinedButton(
                                        onClick = viewModel::saveModelInput,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        Text("Save", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                state.modelError?.let { err ->
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Negative,
                                    )
                                }
                                state.modelSavedNotice?.let { notice ->
                                    Text(
                                        text = notice,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Positive,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Downloader")
                GroupedCard {
                    val lastCheckText = remember(lastUpdateCheckMs) {
                        if (lastUpdateCheckMs <= 0L) "Auto-checks weekly and after failures"
                        else "Checked ${SimpleDateFormat("MMM d", Locale.US).format(Date(lastUpdateCheckMs))} · Auto weekly"
                    }
                    GroupedRow(
                        label = "yt-dlp engine",
                        supportingText = lastCheckText,
                        onClick = { expandEngineControls = !expandEngineControls },
                        trailing = {
                            Text(
                                text = ytdlpVersion ?: "Bundled 0.18.1",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        },
                    )
                    AnimatedVisibility(visible = expandEngineControls) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = viewModel::updateDownloader,
                                    enabled = !state.isUpdatingDownloader,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, Hairline),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = BgRaised,
                                        contentColor = TextPrimary,
                                    ),
                                ) {
                                    if (state.isUpdatingDownloader) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 1.5.dp,
                                            color = TextPrimary,
                                        )
                                    } else {
                                        Text("Update downloader", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                state.downloaderUpdateMessage?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.downloaderUpdateIsError) Negative else Positive,
                                    )
                                }
                            }
                        }
                    }
                    GroupedRow(
                        label = "Download on Wi-Fi only",
                        showDivider = true,
                        onClick = { viewModel.setWifiOnlyDownloads(!wifiOnly) },
                        trailing = {
                            PlatformToggle(
                                checked = wifiOnly,
                                onCheckedChange = viewModel::setWifiOnlyDownloads,
                            )
                        },
                    )
                    GroupedRow(
                        label = "Pause when battery is low",
                        showDivider = true,
                        onClick = { viewModel.setBatterySaverAware(!batterySaverAware) },
                        trailing = {
                            PlatformToggle(
                                checked = batterySaverAware,
                                onCheckedChange = viewModel::setBatterySaverAware,
                            )
                        },
                    )
                    GroupedRow(
                        label = "Auto-update downloader (weekly)",
                        supportingText = "Downloads and runs updated downloader code from yt-dlp releases (stable channel).",
                        showDivider = true,
                        onClick = { viewModel.setAutoUpdateDownloader(!autoUpdateDownloader) },
                        trailing = {
                            PlatformToggle(
                                checked = autoUpdateDownloader,
                                onCheckedChange = viewModel::setAutoUpdateDownloader,
                            )
                        },
                    )
                    GroupedRow(
                        label = "Cookies (advanced fallback)",
                        supportingText = if (hasCookies) "Encrypted cookies saved for fallback retries" else "Off by default — public Reels work anonymously",
                        showDivider = true,
                        onClick = { expandCookiesControls = !expandCookiesControls },
                        trailing = {
                            Text(
                                text = if (hasCookies) "Saved" else "Off",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasCookies) Accent else TextMuted,
                            )
                        },
                    )
                    AnimatedVisibility(visible = expandCookiesControls) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "Use Netscape cookies.txt only if anonymous downloads keep asking to log in. Always use a secondary account, never your main account.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                                OutlinedTextField(
                                    value = state.cookiesInput,
                                    onValueChange = viewModel::onCookiesInputChanged,
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 2,
                                    maxLines = 4,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = MonoFont,
                                        color = TextPrimary,
                                    ),
                                    placeholder = {
                                        Text(
                                            text = "Paste Netscape cookies.txt",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont),
                                            color = TextMuted,
                                        )
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = BgRaised,
                                        unfocusedContainerColor = BgRaised,
                                        focusedBorderColor = Accent,
                                        unfocusedBorderColor = Hairline,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary,
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = viewModel::saveCookiesInput,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        Text("Save cookies", style = MaterialTheme.typography.labelLarge)
                                    }
                                    if (hasCookies) {
                                        OutlinedButton(
                                            onClick = viewModel::clearCookies,
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Hairline),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = BgRaised,
                                                contentColor = Negative,
                                            ),
                                        ) {
                                            Text("Clear", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                                state.cookiesNotice?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.cookiesIsError) Negative else Positive,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Library")
                GroupedCard {
                    GroupedRow(
                        label = "Tags",
                        supportingText = "${state.tagCounts.size} tags across saved clips",
                        onClick = {
                            expandLibraryManager = !expandLibraryManager
                            if (expandLibraryManager) viewModel.refreshTags()
                        },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                    AnimatedVisibility(visible = expandLibraryManager) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SectionLabel("Tags (rename, merge, or remove)")
                                if (state.tagCounts.isEmpty()) {
                                    Text(
                                        text = "No tags stored yet. Save or edit a clip to organize tags here.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextMuted,
                                    )
                                } else {
                                    state.tagCounts.forEach { (tag, count) ->
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "#$tag ($count)",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = TextPrimary,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                MiniActionChip("Rename / Merge") {
                                                    editingTagTarget = tag
                                                    tagTargetInput = tag
                                                }
                                                MiniActionChip("Delete", isDanger = true) { viewModel.deleteTag(tag) }
                                            }
                                            if (editingTagTarget == tag) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    OutlinedTextField(
                                                        value = tagTargetInput,
                                                        onValueChange = { tagTargetInput = it },
                                                        modifier = Modifier.weight(1f),
                                                        singleLine = true,
                                                        placeholder = { Text("New or existing tag", color = TextMuted) },
                                                        shape = RoundedCornerShape(10.dp),
                                                    )
                                                    MiniActionChip("Apply") {
                                                        viewModel.renameOrMergeTag(tag, tagTargetInput)
                                                        editingTagTarget = null
                                                    }
                                                    MiniActionChip("Cancel") { editingTagTarget = null }
                                                }
                                            }
                                        }
                                    }
                                }

                                state.libraryMessage?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.libraryIsError) Negative else Positive,
                                    )
                                }
                            }
                        }
                    }

                    GroupedRow(
                        label = "Export or import library",
                        supportingText = "Zip of clips, summaries, tags, and vectors (no API key or cookies)",
                        showDivider = true,
                        onClick = { expandBackupControls = !expandBackupControls },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                    GroupedRow(
                        label = "Ask AI context clips",
                        supportingText = "Top matching clips included per question ($askContextLimit)",
                        showDivider = true,
                        bottomContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppPreferences.ASK_CONTEXT_OPTIONS.forEach { count ->
                                    val selected = count == askContextLimit
                                    MiniActionChip(
                                        label = "$count",
                                        selected = selected,
                                        onClick = { viewModel.setAskContextLimit(count) },
                                    )
                                }
                            }
                        },
                    )
                    AnimatedVisibility(visible = expandBackupControls) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { exportLauncher.launch("dumpyard_backup.zip") },
                                        enabled = !state.isBackupBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        Text("Export zip", style = MaterialTheme.typography.labelLarge)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                        },
                                        enabled = !state.isBackupBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        Text("Import zip", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                state.backupMessage?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.backupIsError) Negative else Positive,
                                    )
                                }
                            }
                        }
                    }

                    GroupedRow(
                        label = "Diagnostics & logs",
                        supportingText = "Scrubbed logs — API keys and cookies are redacted",
                        showDivider = true,
                        onClick = {
                            expandDiagnostics = !expandDiagnostics
                            if (expandDiagnostics) {
                                diagnosticsCopied = false
                                viewModel.refreshDiagnostics()
                            }
                        },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                    AnimatedVisibility(visible = expandDiagnostics) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = BgRaised,
                                    border = BorderStroke(1.dp, Hairline),
                                ) {
                                    Text(
                                        text = state.diagnosticsText.ifBlank { "No diagnostic entries recorded." },
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont),
                                        color = TextSecondary,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("dumpYard diagnostics", state.diagnosticsText))
                                            diagnosticsCopied = true
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 44.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextPrimary,
                                        ),
                                    ) {
                                        Text(
                                            text = if (diagnosticsCopied) "Copied diagnostics" else "Copy diagnostics",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            diagnosticsCopied = false
                                            viewModel.clearDiagnostics()
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Hairline),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = BgRaised,
                                            contentColor = TextSecondary,
                                        ),
                                    ) {
                                        Text("Clear", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Privacy")
                GroupedCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "• YouTube links are sent to Google's Gemini API, which fetches the video.\n" +
                                "• Instagram videos are downloaded temporarily on-device, uploaded to the Gemini Files API, and deleted immediately after.\n" +
                                "• Saved titles, summaries, and tags are sent to Gemini when you use Ask AI; clip text is sent for embeddings.\n" +
                                "• Nothing is sent to anyone else. Your library is included in Android's encrypted device backup; your API key and cookies are not.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    GroupedRow(
                        label = "Google Gemini API Terms",
                        supportingText = "Review how Google handles data under free vs paid API use · v${BuildConfig.VERSION_NAME}",
                        showDivider = true,
                        onClick = { runCatching { uriHandler.openUri("https://ai.google.dev/gemini-api/terms") } },
                        trailing = {
                            AppIcon(kind = AppIconKind.ExternalLink, tint = TextMuted, size = 16.dp)
                        },
                    )
                }
            }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp),
        )
        }
    }
}

@Composable
private fun MiniActionChip(
    label: String,
    isDanger: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) Accent else BgRaised,
        border = BorderStroke(
            1.dp,
            when {
                isDanger -> Negative.copy(alpha = 0.5f)
                selected -> Accent
                else -> Hairline
            },
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                isDanger -> Negative
                selected -> OnAccent
                else -> TextSecondary
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}
