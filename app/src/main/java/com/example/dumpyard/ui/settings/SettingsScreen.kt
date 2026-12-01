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
import androidx.compose.ui.unit.sp
import com.example.dumpyard.BuildConfig
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.AdaptiveContentBox
import com.example.dumpyard.ui.common.AppIcon
import com.example.dumpyard.ui.common.AppIconKind
import com.example.dumpyard.ui.common.GroupedCard
import com.example.dumpyard.ui.common.GroupedRow
import com.example.dumpyard.ui.common.KeyStatusBanner
import com.example.dumpyard.ui.common.MonogramBadge
import com.example.dumpyard.ui.common.PlatformToggle
import com.example.dumpyard.ui.common.SectionLabel
import com.example.dumpyard.ui.common.SquareTileButton
import com.example.dumpyard.ui.common.StatusDot
import com.example.dumpyard.ui.theme.Accent
import com.example.dumpyard.ui.theme.BgPage
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.MonoFont
import com.example.dumpyard.ui.theme.OnAccent
import com.example.dumpyard.ui.theme.Positive
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    clipCount: Int,
    onBack: () -> Unit,
    onReplaceKey: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val maskedKey by viewModel.maskedKey.collectAsState()
    val savedModel by viewModel.savedModelName.collectAsState()
    val wifiOnly by viewModel.wifiOnlyDownloads.collectAsState()
    val uriHandler = LocalUriHandler.current

    var expandKeyControls by remember { mutableStateOf(false) }
    var expandModelPicker by remember { mutableStateOf(false) }
    var libraryNotice by remember { mutableStateOf<String?>(null) }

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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(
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

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MonogramBadge(label = "dY", size = 56.dp, cornerRadius = 16.dp, fontSize = 18.sp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Local workspace",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                        color = TextPrimary,
                    )
                    Text(
                        text = "$clipCount preview clips · Stored on this phone",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Gemini")
                GroupedCard {
                    GroupedRow(
                        label = "API key",
                        supportingText = if (maskedKey != null) "Stored in Android Keystore" else "No key stored",
                        onClick = { expandKeyControls = !expandKeyControls },
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusDot(
                                    color = if (maskedKey != null) Positive else TextMuted,
                                    size = 7.dp,
                                )
                                Text(
                                    text = compactKeyMask,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                )
                            }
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
                        onClick = { expandModelPicker = !expandModelPicker },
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
                                state.modelSavedNotice?.let { notice ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        StatusDot(color = Positive, size = 6.dp)
                                        Text(
                                            text = notice,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Downloader")
                GroupedCard {
                    GroupedRow(
                        label = "yt-dlp engine",
                        supportingText = "Scheduled for Phase 2 background media intake",
                        trailing = {
                            Text(
                                text = "Phase 2",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        },
                    )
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
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Library")
                GroupedCard {
                    GroupedRow(
                        label = "Categories and tags",
                        onClick = {
                            libraryNotice = "Custom tag management unlocks once local Room persistence arrives in Phase 2."
                        },
                        trailing = {
                            AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted)
                        },
                    )
                    GroupedRow(
                        label = "Export or import backup",
                        showDivider = true,
                        onClick = {
                            libraryNotice = "Encrypted JSON backup unlocks alongside local clip storage in Phase 2."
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
