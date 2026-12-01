package com.example.dumpyard.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.dumpyard.BuildConfig
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.AdaptiveContentBox
import com.example.dumpyard.ui.common.AppIcon
import com.example.dumpyard.ui.common.AppIconKind
import com.example.dumpyard.ui.common.GroupedCard
import com.example.dumpyard.ui.common.GroupedRow
import com.example.dumpyard.ui.common.KeyStatusBanner
import com.example.dumpyard.ui.common.PlatformToggle
import com.example.dumpyard.ui.common.SectionLabel
import com.example.dumpyard.ui.common.SquareTileButton
import com.example.dumpyard.ui.theme.Accent
import com.example.dumpyard.ui.theme.BgPage
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.MonoFont
import com.example.dumpyard.ui.theme.Negative
import com.example.dumpyard.ui.theme.OnAccent
import com.example.dumpyard.ui.theme.Positive
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary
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
    val ytdlpVersion by viewModel.ytdlpVersion.collectAsState()
    val lastUpdateCheckMs by viewModel.lastYtdlpUpdateCheckMs.collectAsState()
    val hasCookies by viewModel.hasCookies.collectAsState()
    val uriHandler = LocalUriHandler.current

    var expandKeyControls by remember { mutableStateOf(false) }
    var expandModelPicker by remember { mutableStateOf(false) }
    var expandEngineControls by remember { mutableStateOf(false) }
    var expandCookiesControls by remember { mutableStateOf(false) }
    var libraryNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshDownloaderVersion()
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
                        label = "Categories and tags",
                        onClick = {
                            libraryNotice = "Custom tag management arrives alongside AI tagging and editing in upcoming phases."
                        },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                    GroupedRow(
                        label = "Export or import backup",
                        showDivider = true,
                        onClick = {
                            libraryNotice = "Full library zip export and import without keys arrives in Phase 7."
                        },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                }
                AnimatedVisibility(visible = libraryNotice != null) {
                    libraryNotice?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Shared videos are analyzed by Google Gemini with your own key. Free-tier data handling can differ from paid. Public content, personal use only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { uriHandler.openUri("https://ai.google.dev/gemini-api/terms") },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Gemini API terms · v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                    AppIcon(kind = AppIconKind.ExternalLink, tint = TextMuted, size = 14.dp)
                }
            }
            }
        }
    }
}
