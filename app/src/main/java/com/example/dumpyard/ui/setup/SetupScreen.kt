package com.example.dumpyard.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dumpyard.ui.common.DumpYardWordmark
import com.example.dumpyard.ui.common.KeyStatusBanner
import com.example.dumpyard.ui.common.SectionCard
import com.example.dumpyard.ui.theme.BorderHairline
import com.example.dumpyard.ui.theme.Ivory
import com.example.dumpyard.ui.theme.MutedSage
import com.example.dumpyard.ui.theme.Obsidian
import com.example.dumpyard.ui.theme.Phosphor
import com.example.dumpyard.ui.theme.PhosphorDim
import com.example.dumpyard.ui.theme.SubtleText
import com.example.dumpyard.ui.theme.SurfaceElevated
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(PhosphorDim.copy(alpha = 0.24f), Obsidian, Obsidian),
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isReplaceMode) "REPLACE KEY" else "VAULT SETUP",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSage,
                )
                if (isReplaceMode && onCancelReplace != null) {
                    TextButton(onClick = onCancelReplace) {
                        Text("Cancel", color = Ivory)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DumpYardWordmark(fontSize = 36.sp)
                Text(
                    text = "SAVE IT NOW. FIND IT LATER.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSage,
                )
            }

            SectionCard(
                label = "GEMINI API KEY",
                trailing = {
                    Text(
                        text = if (state.verifiedKey != null) "VERIFIED" else model.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.verifiedKey != null) Phosphor else MutedSage,
                    )
                },
            ) {
                OutlinedTextField(
                    value = state.keyInput,
                    onValueChange = viewModel::onKeyChanged,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !state.isTesting,
                    placeholder = {
                        Text(
                            text = "Paste your Gemini API key",
                            color = MutedSage,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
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
                    ),
                    trailingIcon = {
                        TextButton(onClick = viewModel::toggleVisibility) {
                            Text(
                                text = if (state.showInput) "Hide" else "Show",
                                color = SubtleText,
                                fontSize = 12.sp,
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Obsidian,
                        unfocusedContainerColor = Obsidian,
                        focusedBorderColor = Phosphor.copy(alpha = 0.6f),
                        unfocusedBorderColor = BorderHairline,
                        focusedTextColor = Ivory,
                        unfocusedTextColor = Ivory,
                    ),
                    shape = RoundedCornerShape(12.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { uriHandler.openUri(GEMINI_KEY_PORTAL_URL) },
                    ) {
                        Text(
                            text = "Get a free Gemini key ↗",
                            color = Phosphor,
                            fontSize = 12.sp,
                        )
                    }
                    OutlinedButton(
                        onClick = viewModel::testKey,
                        enabled = !state.isTesting,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, BorderHairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SurfaceElevated,
                            contentColor = Ivory,
                        ),
                    ) {
                        if (state.isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Phosphor,
                            )
                        } else {
                            Text("Test key", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }

                state.testStatus?.let { status ->
                    KeyStatusBanner(status = status)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TrustItem(
                    index = "01",
                    title = "Everything stays on your phone",
                    detail = "No backend and no account. Your key lives only in Android Keystore.",
                )
                HorizontalDivider(color = BorderHairline)
                TrustItem(
                    index = "02",
                    title = "Analyzed via your own Gemini key",
                    detail = "Shared videos and text go directly to Google Gemini. Free-tier data rules can differ from paid; check Google's terms.",
                )
                HorizontalDivider(color = BorderHairline)
                TrustItem(
                    index = "03",
                    title = "Public content, personal use",
                    detail = "Private accounts are unsupported and you are responsible for platform terms.",
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Button(
                onClick = { viewModel.saveAndContinue(onCompleted) },
                enabled = !state.isTesting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ivory,
                    contentColor = Obsidian,
                    disabledContainerColor = Ivory.copy(alpha = 0.5f),
                    disabledContentColor = Obsidian,
                ),
            ) {
                Text(
                    text = if (state.isTesting) "Checking key..." else "Save & Continue →",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun TrustItem(index: String, title: String, detail: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = index,
            style = MaterialTheme.typography.labelSmall,
            color = Phosphor,
            modifier = Modifier.padding(top = 2.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Ivory,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
            Text(
                text = detail,
                color = MutedSage,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }
}
