package io.github.xdanmo.dumpyard.ui.ask

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.library.AskSessionController
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import io.github.xdanmo.dumpyard.search.localAskAnswer
import io.github.xdanmo.dumpyard.ui.common.AdaptiveContentBox
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
import io.github.xdanmo.dumpyard.ui.common.DumpYardSnackbar
import io.github.xdanmo.dumpyard.ui.common.SectionLabel
import io.github.xdanmo.dumpyard.ui.common.SquareTileButton
import io.github.xdanmo.dumpyard.ui.home.ClipDetailModalSheet
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgPage
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.HairlineStrong
import io.github.xdanmo.dumpyard.ui.theme.OnAccent
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary
import io.github.xdanmo.dumpyard.ui.theme.ThumbSlate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskScreen(
    clips: List<SavedClip>,
    initialPrompt: String?,
    onBack: () -> Unit,
    onAskQuestion: (
        suspend (
            question: String,
            historyTurns: List<ChatHistoryMessage>,
            contextClips: List<SavedClip>,
            onStreamDelta: suspend (String) -> Unit,
        ) -> AskAnswerResult
    )? = null,
    askController: AskSessionController? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    findSimilarClips: (String) -> List<SavedClip> = { emptyList() },
    onRetryClip: (String) -> Unit = {},
    onReanalyzeClip: (String) -> Unit = {},
    onSaveClipEdits: (String, ClipEditDraft) -> Unit = { _, _ -> },
    onRemoveClip: ((SavedClip) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val activeController = askController ?: remember(scope, onAskQuestion) {
        AskSessionController(scope) { currentClips, question, history, contextClips, onDelta ->
            if (onAskQuestion != null) {
                onAskQuestion(question, history, contextClips, onDelta)
            } else {
                localAskAnswer(currentClips, question, contextClips)
            }
        }
    }
    val state by activeController.state.collectAsState()
    val clipsById = remember(clips) { clips.associateBy { it.id } }
    val starterPrompts = remember(clips) {
        clips.asSequence()
            .filter { it.intakeStatus == ClipIntakeStatus.READY && it.title.isNotBlank() }
            .take(3)
            .map { it.title }
            .toList()
    }

    var composerText by rememberSaveable { mutableStateOf("") }
    var inspectingClipId by rememberSaveable { mutableStateOf<String?>(null) }
    val inspectingClip = remember(clips, inspectingClipId) {
        inspectingClipId?.let { id -> clipsById[id] }
    }

    fun submitQuestion(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || state.isThinking) return
        focusManager.clearFocus()
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        activeController.submit(clean, clips)
    }

    LaunchedEffect(initialPrompt, activeController) {
        activeController.submitInitialIfNeeded(initialPrompt, clips)
    }

    LaunchedEffect(state.turns.size, state.streamingAnswer, state.isThinking) {
        if (state.turns.isEmpty() && !state.isThinking) return@LaunchedEffect
        val nearBottom = scrollState.maxValue - scrollState.value <= 160 || state.streamingAnswer.isEmpty()
        if (!nearBottom) return@LaunchedEffect
        withFrameNanos { }
        val target = scrollState.maxValue
        if (state.isThinking && state.streamingAnswer.isNotEmpty()) {
            scrollState.scrollTo(target)
        } else {
            scrollState.animateScrollTo(target)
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
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Ask AI",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                    )
                    Text(
                        text = "Answers come only from what you saved",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (state.turns.isEmpty() && !state.isThinking) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = BgCard,
                        border = BorderStroke(1.dp, Hairline),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Describe any reel, tool, or takeaway",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                            Text(
                                text = "Searches saved titles, descriptions, mentioned items, and tags via FTS + embeddings, with offline keyword fallback.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            if (starterPrompts.isNotEmpty()) {
                                SectionLabel("Try asking")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    starterPrompts.forEach { sample ->
                                        Surface(
                                            onClick = { submitQuestion(sample) },
                                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            color = BgRaised,
                                            border = BorderStroke(1.dp, Hairline),
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = sample,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = TextPrimary,
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "Save a Reel or Short first, then ask about it here.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextMuted,
                                )
                            }
                        }
                    }
                } else {
                    state.turns.forEach { turn ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .widthIn(max = 290.dp),
                                shape = RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomEnd = 4.dp,
                                    bottomStart = 16.dp,
                                ),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Text(
                                    text = turn.prompt,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectionContainer {
                                Text(
                                    text = turn.answer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                )
                            }
                            Text(
                                text = when {
                                    turn.usedGemini -> "Grounded in saved library · Gemini"
                                    turn.fallbackReason != null ->
                                        "Answered from your library only — ${turn.fallbackReason.userLabel}"
                                    else -> "Offline local library match"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        }

                        val liveCitedClips = remember(turn.citedClipIds, clipsById) {
                            turn.citedClipIds.mapNotNull { clipsById[it] }
                        }
                        liveCitedClips.forEach { source ->
                            SourceClipCard(
                                clip = source,
                                onClick = { inspectingClipId = source.id },
                            )
                        }

                        if (turn.suggestions.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                turn.suggestions.forEach { label ->
                                    Surface(
                                        onClick = { submitQuestion(label) },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = BgCard,
                                        border = BorderStroke(1.dp, Hairline),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = TextPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (state.isThinking) {
                        state.streamingPrompt?.let { pendingQ ->
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .widthIn(max = 290.dp),
                                    shape = RoundedCornerShape(
                                        topStart = 16.dp,
                                        topEnd = 16.dp,
                                        bottomEnd = 4.dp,
                                        bottomStart = 16.dp,
                                    ),
                                    color = BgRaised,
                                    border = BorderStroke(1.dp, Hairline),
                                ) {
                                    Text(
                                        text = pendingQ,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextPrimary,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    )
                                }
                            }
                        }
                        if (state.streamingAnswer.isNotEmpty()) {
                            Text(
                                text = state.streamingAnswer,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 1.5.dp,
                                color = Accent,
                            )
                            Text(
                                text = if (state.streamingAnswer.isEmpty()) "Searching your dumpyard…" else "Streaming answer…",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    DumpYardSnackbar(snackbarData = data)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)
                    .defaultMinSize(minHeight = 52.dp)
                    .background(BgRaised, RoundedCornerShape(14.dp))
                    .border(
                        width = 1.dp,
                        color = if (composerText.isNotBlank()) Accent else HairlineStrong,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = composerText,
                    onValueChange = { composerText = it },
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 10.dp)
                        .semantics { contentDescription = "Question input" },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (!state.isThinking && composerText.isNotBlank()) {
                                val sent = composerText
                                composerText = ""
                                submitQuestion(sent)
                            }
                        },
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 20.sp,
                        color = TextPrimary,
                    ),
                    cursorBrush = SolidColor(Accent),
                    decorationBox = { inner ->
                        if (composerText.isEmpty()) {
                            Text(
                                text = "Describe what you remember",
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                color = TextMuted,
                            )
                        }
                        inner()
                    },
                )
                val canSend = composerText.isNotBlank() && !state.isThinking
                if (state.isThinking) {
                    Surface(
                        onClick = activeController::cancelActive,
                        modifier = Modifier
                            .size(44.dp)
                            .semantics {
                                contentDescription = "Stop generating"
                                role = Role.Button
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = BgCard,
                        border = BorderStroke(1.dp, HairlineStrong),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AppIcon(
                                kind = AppIconKind.Close,
                                tint = TextPrimary,
                                size = 16.dp,
                            )
                        }
                    }
                } else {
                    Surface(
                        onClick = {
                            val sent = composerText
                            composerText = ""
                            submitQuestion(sent)
                        },
                        enabled = canSend,
                        modifier = Modifier
                            .size(44.dp)
                            .semantics {
                                contentDescription = "Send question"
                                role = Role.Button
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (canSend) Accent else BgCard,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AppIcon(
                                kind = AppIconKind.ArrowForward,
                                tint = if (canSend) OnAccent else TextMuted,
                            )
                        }
                    }
                }
            }
        }
    }

    inspectingClip?.let { clip ->
        var similarClips by remember(clip.id) { mutableStateOf<List<SavedClip>>(emptyList()) }
        LaunchedEffect(clip.id, clips) {
            similarClips = withContext(Dispatchers.Default) { findSimilarClips(clip.id) }
        }
        ClipDetailModalSheet(
            clip = clip,
            similarClips = similarClips,
            onSelectSimilar = { inspectingClipId = it.id },
            onDismiss = { inspectingClipId = null },
            onAskAbout = {
                inspectingClipId = null
                activeController.submit(clip.title, clips, pinnedClips = listOf(clip))
            },
            onRetry = if (clip.canRetry) {
                { onRetryClip(clip.id) }
            } else {
                null
            },
            onReanalyze = { onReanalyzeClip(clip.id) },
            onSaveEdits = { draft -> onSaveClipEdits(clip.id, draft) },
            onRemove = onRemoveClip?.let { rem ->
                {
                    inspectingClipId = null
                    rem(clip)
                }
            },
        )
    }
}

@Composable
private fun SourceClipCard(
    clip: SavedClip,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = BgCard,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(72.dp)
                    .background(ThumbSlate, RoundedCornerShape(8.dp)),
            ) {
                Canvas(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .size(8.dp),
                ) {
                    val play = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, size.height / 2f)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(play, color = TextPrimary.copy(alpha = 0.78f))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    clip.tags.firstOrNull()?.let { tag ->
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                        )
                    }
                    Text(
                        text = if (clip.tags.isNotEmpty()) "· ${clip.timeLabel}" else clip.timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                }
            }
        }
    }
}
