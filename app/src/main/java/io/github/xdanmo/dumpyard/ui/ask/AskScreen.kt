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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.library.answerFromLibrary
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.ui.common.AdaptiveContentBox
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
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
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.launch

private data class AskTurn(
    val prompt: String,
    val answer: String,
    val citedClips: List<SavedClip>,
    val suggestions: List<String> = emptyList(),
    val usedGemini: Boolean = false,
    val fallbackReason: ChatFailureReason? = null,
)

private val STARTER_PROMPTS = listOf(
    "App that removes photo backgrounds?",
    "Focused morning habits",
    "Cold email tool comparison",
)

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
            contextClip: SavedClip?,
            onStreamDelta: suspend (String) -> Unit,
        ) -> AskAnswerResult
    )? = null,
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

    fun localTurn(question: String, contextClip: SavedClip?): AskTurn {
        val (reply, source) = answerFromLibrary(clips, question, contextClip)
        val chips = if (source != null && !source.sourceUrl.isNullOrBlank() &&
            !question.contains("link", ignoreCase = true)
        ) {
            listOf("Show the link")
        } else {
            emptyList()
        }
        return AskTurn(prompt = question, answer = reply, citedClips = listOfNotNull(source), suggestions = chips)
    }

    val turns = remember {
        mutableStateListOf<AskTurn>().apply {
            if (!initialPrompt.isNullOrBlank() && onAskQuestion == null) {
                add(localTurn(initialPrompt.trim(), null))
            }
        }
    }
    var composerText by rememberSaveable { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }
    var streamingPrompt by remember { mutableStateOf<String?>(null) }
    var streamingAnswer by remember { mutableStateOf("") }
    var inspectingClipId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAutoScroll by remember { mutableStateOf(turns.isNotEmpty()) }
    val inspectingClip = remember(clips, inspectingClipId) {
        inspectingClipId?.let { id -> clips.firstOrNull { it.id == id } }
    }

    fun submitQuestion(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || isThinking) return
        focusManager.clearFocus()
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val contextClip = turns.lastOrNull()?.citedClips?.firstOrNull()

        if (onAskQuestion == null) {
            turns.add(localTurn(clean, contextClip))
            pendingAutoScroll = true
            return
        }

        val history = turns.takeLast(6).map { ChatHistoryMessage(it.prompt, it.answer) }
        streamingPrompt = clean
        streamingAnswer = ""
        isThinking = true
        scope.launch {
            val res = runCatchingCancellable {
                onAskQuestion(clean, history, contextClip) { partial ->
                    streamingAnswer = partial
                    pendingAutoScroll = true
                }
            }
                .onFailure { AppDiagnostics.logError("Ask", it) }
                .getOrNull()
            isThinking = false
            streamingPrompt = null
            streamingAnswer = ""
            if (res != null) {
                turns.add(
                    AskTurn(
                        prompt = clean,
                        answer = res.answer,
                        citedClips = res.citedClips,
                        suggestions = res.suggestions,
                        usedGemini = res.usedGemini,
                        fallbackReason = res.fallbackReason,
                    ),
                )
            } else {
                turns.add(localTurn(clean, contextClip))
            }
            pendingAutoScroll = true
        }
    }

    LaunchedEffect(initialPrompt) {
        val clean = initialPrompt?.trim().orEmpty()
        if (clean.isNotEmpty() && onAskQuestion != null && turns.isEmpty()) {
            submitQuestion(clean)
        }
    }

    LaunchedEffect(pendingAutoScroll, scrollState.maxValue, isThinking) {
        if (!pendingAutoScroll && !isThinking) return@LaunchedEffect
        withFrameNanos { }
        val target = scrollState.maxValue
        scrollState.animateScrollTo(target)
        if (scrollState.maxValue == target && !isThinking) {
            pendingAutoScroll = false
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
                if (turns.isEmpty() && !isThinking) {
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
                            SectionLabel("Try asking")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                STARTER_PROMPTS.forEach { sample ->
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
                        }
                    }
                } else {
                    turns.forEach { turn ->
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
                            Text(
                                text = turn.answer,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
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

                        turn.citedClips.forEach { source ->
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

                    if (isThinking) {
                        streamingPrompt?.let { pendingQ ->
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
                        if (streamingAnswer.isNotEmpty()) {
                            Text(
                                text = streamingAnswer,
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
                                text = if (streamingAnswer.isEmpty()) "Searching your saved clips…" else "Streaming answer…",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                    }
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
                        .semantics { contentDescription = "Question input" },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (!isThinking && composerText.isNotBlank()) {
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
                val canSend = composerText.isNotBlank() && !isThinking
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

    inspectingClip?.let { clip ->
        val similarClips = remember(clip.id, clips) { findSimilarClips(clip.id) }
        ClipDetailModalSheet(
            clip = clip,
            similarClips = similarClips,
            onSelectSimilar = { inspectingClipId = it.id },
            onDismiss = { inspectingClipId = null },
            onAskAbout = {
                inspectingClipId = null
                submitQuestion(clip.title)
            },
            onRetry = if (clip.intakeStatus == ClipIntakeStatus.FAILED || clip.intakeStatus == ClipIntakeStatus.WAITING_QUOTA) {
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
