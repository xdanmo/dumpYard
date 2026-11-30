package com.example.dumpyard.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dumpyard.BuildConfig
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.KeyStatusBanner
import com.example.dumpyard.ui.common.SectionCard
import com.example.dumpyard.ui.theme.BorderHairline
import com.example.dumpyard.ui.theme.Ivory
import com.example.dumpyard.ui.theme.MutedSage
import com.example.dumpyard.ui.theme.Obsidian
import com.example.dumpyard.ui.theme.Phosphor
import com.example.dumpyard.ui.theme.SubtleText
import com.example.dumpyard.ui.theme.SurfaceDark
import com.example.dumpyard.ui.theme.SurfaceElevated
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onReplaceKey: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val maskedKey by viewModel.maskedKey.collectAsState()
    val savedModel by viewModel.savedModelName.collectAsState()
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Obsidian)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "SETTINGS",
                style = MaterialTheme.typography.labelSmall,
                color = MutedSage,
            )
            Text(
                text = "Vault & Gemini",
                style = MaterialTheme.typography.headlineLarge,
                color = Ivory,
            )
        }

        SectionCard(
            label = "GEMINI API KEY",
            trailing = {
                Text(
                    text = if (maskedKey != null) "KEYSTORE LOCKED" else "MISSING",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (maskedKey != null) Phosphor else MutedSage,
                )
            },
        ) {
            Text(
                text = maskedKey ?: "No key stored",
                fontFamily = FontFamily.Monospace,
                fontSize = 15.sp,
                color = Ivory,
            )
            Text(
                text = "Only the last four characters are displayed. Excluded from Android auto-backup.",
                fontSize = 12.sp,
                color = MutedSage,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = viewModel::testSavedKey,
                    enabled = maskedKey != null && !state.isTestingSavedKey,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceElevated,
                        contentColor = Ivory,
                    ),
                ) {
                    if (state.isTestingSavedKey) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Phosphor,
                        )
                    } else {
                        Text("Test saved key", fontSize = 13.sp)
                    }
                }
                Button(
                    onClick = onReplaceKey,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Ivory,
                        contentColor = Obsidian,
                    ),
                ) {
                    Text("Replace key", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            state.savedKeyStatus?.let { KeyStatusBanner(status = it) }
        }

        SectionCard(
            label = "GEMINI MODEL",
            trailing = {
                Text(
                    text = "ACTIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = Phosphor,
                )
            },
        ) {
            OutlinedTextField(
                value = state.modelInput,
                onValueChange = viewModel::onModelInputChanged,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    color = Ivory,
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Obsidian,
                    unfocusedContainerColor = Obsidian,
                    focusedBorderColor = Phosphor.copy(alpha = 0.6f),
                    unfocusedBorderColor = BorderHairline,
                ),
                shape = RoundedCornerShape(12.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppPreferences.MODEL_PRESETS.forEach { preset ->
                    val selected = savedModel == preset
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.selectPresetModel(preset) },
                        label = {
                            Text(
                                text = preset,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Obsidian,
                            labelColor = SubtleText,
                            selectedContainerColor = Ivory,
                            selectedLabelColor = Obsidian,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = BorderHairline,
                            selectedBorderColor = Ivory,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.modelSavedNotice ?: "Current: $savedModel",
                    fontSize = 12.sp,
                    color = if (state.modelSavedNotice != null) Phosphor else MutedSage,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = viewModel::saveModelInput,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceElevated,
                        contentColor = Ivory,
                    ),
                ) {
                    Text("Save model", fontSize = 13.sp)
                }
            }
        }

        SectionCard(label = "ABOUT DUMPYARD") {
            Text(
                text = "dumpYard v${BuildConfig.VERSION_NAME}",
                fontWeight = FontWeight.SemiBold,
                color = Ivory,
                fontSize = 14.sp,
            )
            Text(
                text = "Local-first archive for saving public Instagram Reels and YouTube Shorts with your own Gemini API key. No backend, no account, and no analytics.",
                color = SubtleText,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Text(
                text = "Dependencies: Kotlin, Jetpack Compose & AndroidX Navigation (Apache 2.0), Koin (Apache 2.0).",
                color = MutedSage,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            TextButton(
                onClick = { uriHandler.openUri("https://ai.google.dev/gemini-api/terms") },
            ) {
                Text("Review Google Gemini API terms ↗", color = Phosphor, fontSize = 12.sp)
            }
        }
    }
}
