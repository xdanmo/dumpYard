package io.github.xdanmo.dumpyard.ui.setup

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xdanmo.dumpyard.ui.common.AccentPrimaryButton
import io.github.xdanmo.dumpyard.ui.common.AdaptiveContentBox
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
import io.github.xdanmo.dumpyard.ui.common.KeyStatusBanner
import io.github.xdanmo.dumpyard.ui.common.MonogramBadge
import io.github.xdanmo.dumpyard.ui.common.Panel
import io.github.xdanmo.dumpyard.ui.common.SquareTileButton
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgPage
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.MonoFont
import io.github.xdanmo.dumpyard.ui.theme.Positive
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary
import org.koin.androidx.compose.koinViewModel

private const val GEMINI_KEY_PORTAL_URL = "https://aistudio.google.com/apikey"

@Composable
fun SetupScreen(
    isReplaceMode: Boolean,
    onCompleted: () -> Unit,
    onCancelReplace: (() -> Unit)? = null,
    viewModel: SetupViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val model by viewModel.currentModel.collectAsState()
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(state.testStatus?.isSuccess) {
        if (state.testStatus?.isSuccess == true) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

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
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (isReplaceMode && onCancelReplace != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SquareTileButton(onClick = onCancelReplace, contentDescription = "Back") {
                        AppIcon(kind = AppIconKind.Back, tint = TextPrimary)
                    }
                    Text(
                        text = "Replace Gemini key",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MonogramBadge(label = "dY", size = 36.dp, cornerRadius = 10.dp, fontSize = 14.sp)
                        Text(
                            text = "dumpYard",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                            color = TextPrimary,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Connect your Gemini key",
                            style = MaterialTheme.typography.headlineLarge,
                            color = TextPrimary,
                        )
                        Text(
                            text = "Save public Instagram Reels and YouTube Shorts locally. Your key stays in Android Keystore and calls Gemini directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            }

            Panel(
                label = "Gemini API key",
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.verifiedKey != null) {
                            Text(
                                text = "Verified",
                                style = MaterialTheme.typography.labelSmall,
                                color = Positive,
                            )
                        } else {
                            Text(
                                text = model,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        }
                    }
                },
            ) {
                OutlinedTextField(
                    value = state.keyInput,
                    onValueChange = viewModel::onKeyChanged,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !state.isTesting,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = MonoFont,
                        color = TextPrimary,
                    ),
                    placeholder = {
                        Text(
                            text = "Paste key",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                            color = TextMuted,
                        )
                    },
                    visualTransformation = if (state.showInput) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { viewModel.saveAndContinue(onCompleted) },
                    ),
                    trailingIcon = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            if (state.keyInput.isEmpty()) {
                                Surface(
                                    onClick = {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                        if (!pasted.isNullOrBlank()) {
                                            viewModel.onKeyChanged(pasted.trim())
                                        } else {
                                            viewModel.onClipboardEmpty()
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    color = BgCard,
                                    border = BorderStroke(1.dp, Hairline),
                                ) {
                                    Text(
                                        text = "Paste",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            IconButton(onClick = viewModel::toggleVisibility) {
                                AppIcon(
                                    kind = if (state.showInput) AppIconKind.EyeOff else AppIconKind.Eye,
                                    tint = TextMuted,
                                )
                            }
                        }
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable { runCatching { uriHandler.openUri(GEMINI_KEY_PORTAL_URL) } }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Get free key in AI Studio",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                        )
                        AppIcon(
                            kind = AppIconKind.ExternalLink,
                            tint = TextMuted,
                            size = 14.dp,
                        )
                    }

                    OutlinedButton(
                        onClick = viewModel::testKey,
                        enabled = !state.isTesting,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Hairline),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = BgRaised,
                            contentColor = TextPrimary,
                        ),
                    ) {
                        if (state.isTesting) {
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
                }

                AnimatedVisibility(
                    visible = state.testStatus != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    state.testStatus?.let { KeyStatusBanner(status = it) }
                }
            }

            AccentPrimaryButton(
                text = when {
                    state.isTesting -> "Verifying key..."
                    isReplaceMode -> "Save key"
                    else -> "Continue"
                },
                enabled = !state.isTesting,
                onClick = { viewModel.saveAndContinue(onCompleted) },
            )

            Text(
                text = "YouTube links are sent to Google Gemini to inspect; Instagram clips are downloaded temporarily on-device, uploaded to Gemini Files API, and deleted. Saved text/tags go to Gemini for search embeddings and Ask AI — nothing goes anywhere else. Auto-updates download updated downloader code from yt-dlp releases. Your library is included in Android's encrypted device backup; your API key and cookies are not.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .clickable { runCatching { uriHandler.openUri("https://ai.google.dev/gemini-api/terms") } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Google Gemini API Terms",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                )
                AppIcon(kind = AppIconKind.ExternalLink, tint = TextMuted, size = 14.dp)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
