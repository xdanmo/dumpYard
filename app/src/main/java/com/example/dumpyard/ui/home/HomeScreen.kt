package com.example.dumpyard.ui.home

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dumpyard.library.ANALYZING_DOT_COLOR
import com.example.dumpyard.library.ClipLinkStatus
import com.example.dumpyard.library.LibraryCategory
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.library.dotColor
import com.example.dumpyard.library.parseClipLink
import com.example.dumpyard.library.statusText
import com.example.dumpyard.ui.common.AccentPrimaryButton
import com.example.dumpyard.ui.common.AppIcon
import com.example.dumpyard.ui.common.AppIconKind
import com.example.dumpyard.ui.common.DumpYardSnackbar
import com.example.dumpyard.ui.common.MonogramBadge
import com.example.dumpyard.ui.common.SectionLabel
import com.example.dumpyard.ui.common.SquareTileButton
import com.example.dumpyard.ui.common.StatusDot
import com.example.dumpyard.ui.common.tactilePress
import com.example.dumpyard.ui.theme.Accent
import com.example.dumpyard.ui.theme.BgCard
import com.example.dumpyard.ui.theme.BgCardElevated
import com.example.dumpyard.ui.theme.BgPage
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.HairlineStrong
import com.example.dumpyard.ui.theme.OnAccent
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    clips: List<SavedClip>,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAsk: (String?) -> Unit,
    onAddClipLink: (String) -> Unit,
    onRemoveClip: (SavedClip) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf<LibraryCategory?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var inspectingClip by remember { mutableStateOf<SavedClip?>(null) }

    val filteredClips = remember(clips, selectedCategory) {
        if (selectedCategory == null) clips else clips.filter { it.category == selectedCategory }
    }

    val categoryCounts = remember(clips) {
        LibraryCategory.entries.associateWith { cat -> clips.count { it.category == cat } }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgPage),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(top = 14.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MonogramBadge(label = "dY", size = 38.dp, cornerRadius = 11.dp, fontSize = 14.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "dumpYard",
                                style = MaterialTheme.typography.headlineSmall,
                                color = TextPrimary,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Text(
                                    text = "Preview",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                    color = TextMuted,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SquareTileButton(onClick = onOpenSearch, contentDescription = "Search saved notes") {
                        AppIcon(kind = AppIconKind.Search, tint = TextPrimary)
                    }
                    SquareTileButton(onClick = onOpenSettings, contentDescription = "Settings") {
                        AppIcon(kind = AppIconKind.Settings, tint = TextPrimary)
                    }
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    CategoryChip(
                        label = "All",
                        count = clips.size,
                        dotColor = null,
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                    )
                }
                items(LibraryCategory.entries) { category ->
                    CategoryChip(
                        label = category.label,
                        count = categoryCounts[category] ?: 0,
                        dotColor = category.dotColor,
                        selected = selectedCategory == category,
                        onClick = {
                            selectedCategory = if (selectedCategory == category) null else category
                        },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SectionLabel(
                    text = if (selectedCategory == null) "Recent (${filteredClips.size})" else "${selectedCategory?.label} (${filteredClips.size})",
                )

                AnimatedContent(
                    targetState = filteredClips,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "libraryFilterTransition",
                ) { currentClips ->
                    if (currentClips.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = BgCard,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = if (selectedCategory != null) {
                                        "No ${selectedCategory?.label} clips yet"
                                    } else {
                                        "Your library is empty"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                )
                                Text(
                                    text = "Add a public Instagram Reel or YouTube Short link to preview how clips are organized.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (selectedCategory != null) {
                                        OutlinedButton(
                                            onClick = { selectedCategory = null },
                                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, Hairline),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = BgRaised,
                                                contentColor = TextPrimary,
                                            ),
                                        ) {
                                            Text("Show all", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                    Surface(
                                        onClick = { showAddSheet = true },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Accent,
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Add link",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = OnAccent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val columnCount = when {
                                maxWidth >= 600.dp -> 3
                                maxWidth >= 320.dp -> 2
                                else -> 1
                            }
                            val columns = remember(currentClips, columnCount) {
                                val cols = List(columnCount) { mutableListOf<SavedClip>() }
                                val heights = IntArray(columnCount)
                                currentClips.forEach { clip ->
                                    val shortest = heights.indices.minByOrNull { heights[it] } ?: 0
                                    cols[shortest].add(clip)
                                    heights[shortest] += clip.title.length + (clip.snippet?.length ?: 0) + 48
                                }
                                cols
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                columns.forEach { colClips ->
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        colClips.forEach { clip ->
                                            MasonryClipCard(
                                                clip = clip,
                                                onClick = { inspectingClip = clip },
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

        // Bottom thumb-zone action dock over soft scroll-edge fade (no hard divider).
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            BgPage.copy(alpha = 0.88f),
                            BgPage,
                        ),
                    ),
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    DumpYardSnackbar(snackbarData = data)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val askInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onOpenAsk(null) },
                        interactionSource = askInteraction,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 52.dp)
                            .tactilePress(askInteraction),
                        shape = RoundedCornerShape(16.dp),
                        color = BgCardElevated,
                        border = BorderStroke(1.dp, HairlineStrong),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AppIcon(kind = AppIconKind.ChatBubble, tint = Accent)
                            Text(
                                text = "Ask AI about saved...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                maxLines = 1,
                            )
                        }
                    }

                    val addInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { showAddSheet = true },
                        interactionSource = addInteraction,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 56.dp, minHeight = 52.dp)
                            .tactilePress(addInteraction)
                            .semantics {
                                contentDescription = "Add Reel or Short"
                                role = Role.Button
                            },
                        shape = RoundedCornerShape(16.dp),
                        color = Accent,
                        contentColor = OnAccent,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppIcon(kind = AppIconKind.Add, tint = OnAccent)
                            Text(
                                text = "Add",
                                style = MaterialTheme.typography.titleMedium,
                                color = OnAccent,
                            )
                        }
                    }
                }
            }
        }

        if (showAddSheet) {
            AddReelModalSheet(
                onDismiss = { showAddSheet = false },
                onSaveAndAnalyze = { url ->
                    onAddClipLink(url)
                    showAddSheet = false
                },
            )
        }

        inspectingClip?.let { clip ->
            ClipDetailModalSheet(
                clip = clip,
                onDismiss = { inspectingClip = null },
                onAskAbout = {
                    val prompt = clip.title
                    inspectingClip = null
                    onOpenAsk(prompt)
                },
                onRemove = {
                    inspectingClip = null
                    onRemoveClip(clip)
                },
            )
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    count: Int,
    dotColor: Color?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .defaultMinSize(minHeight = 42.dp)
            .tactilePress(interaction),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) TextPrimary else BgCard,
        border = if (selected) BorderStroke(1.dp, TextPrimary) else BorderStroke(1.dp, Hairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (dotColor != null) {
                StatusDot(
                    color = if (selected) OnAccent.copy(alpha = 0.72f) else dotColor,
                    size = 7.dp,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) OnAccent else TextPrimary,
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) OnAccent.copy(alpha = 0.65f) else TextMuted,
            )
        }
    }
}

@Composable
private fun MasonryClipCard(
    clip: SavedClip,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .tactilePress(interaction),
        shape = RoundedCornerShape(20.dp),
        color = BgCard,
        border = BorderStroke(1.dp, if (clip.isAnalyzing) Accent.copy(alpha = 0.35f) else Hairline),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = clip.title,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
            )
            clip.snippet?.let { snippet ->
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 3,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    val dotTint = if (clip.isAnalyzing) {
                        ANALYZING_DOT_COLOR
                    } else {
                        clip.category?.dotColor ?: TextMuted
                    }
                    StatusDot(color = dotTint, size = 7.dp)
                    Text(
                        text = if (clip.isAnalyzing) "Queued (Phase 2)" else clip.category?.label.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (clip.isAnalyzing) Accent else TextMuted,
                    )
                }
                Text(
                    text = clip.timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddReelModalSheet(
    onDismiss: () -> Unit,
    onSaveAndAnalyze: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val clipboardUrl = remember {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        raw?.takeIf { parseClipLink(it) is ClipLinkStatus.Ready }
    }

    var urlInput by remember { mutableStateOf("") }
    val status = parseClipLink(urlInput)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgCard,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = BgRaised)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Add a Reel or Short",
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                color = TextPrimary,
            )

            clipboardUrl?.let { detected ->
                if (urlInput.isBlank()) {
                    Surface(
                        onClick = { urlInput = detected },
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = BgRaised,
                        border = BorderStroke(1.dp, Accent.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusDot(color = Accent, size = 7.dp)
                            Text(
                                text = "Use copied link: $detected",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .background(BgRaised, RoundedCornerShape(12.dp))
                    .border(
                        width = 1.dp,
                        color = if (status is ClipLinkStatus.Unsupported) Accent else HairlineStrong,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = "Clip link input" },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            if (status is ClipLinkStatus.Ready) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSaveAndAnalyze(urlInput.trim())
                            }
                        },
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 20.sp,
                        color = TextPrimary,
                    ),
                    cursorBrush = SolidColor(Accent),
                    decorationBox = { innerTextField ->
                        if (urlInput.isEmpty()) {
                            Text(
                                text = "instagram.com/reel/... or youtube.com/shorts/...",
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                color = TextMuted,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    },
                )
                if (urlInput.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable(role = Role.Button) { urlInput = "" }
                            .semantics { contentDescription = "Clear link" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIcon(kind = AppIconKind.Close, tint = TextMuted, size = 16.dp)
                    }
                } else {
                    Surface(
                        onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!text.isNullOrBlank()) urlInput = text.trim()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = BgCard,
                        border = BorderStroke(1.dp, Hairline),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Paste",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(color = status.dotColor(), size = 8.dp)
                Text(
                    text = status.statusText(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status is ClipLinkStatus.Ready) TextPrimary else TextSecondary,
                )
            }

            Text(
                text = "Validates the public link now and queues a preview card. Automated video download and Gemini extraction ship in Phase 2.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            AccentPrimaryButton(
                text = "Save link",
                enabled = status is ClipLinkStatus.Ready,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSaveAndAnalyze(urlInput.trim())
                },
            )

            Text(
                text = "Instagram Reels & YouTube Shorts share target coming in Phase 2",
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ClipDetailModalSheet(
    clip: SavedClip,
    onDismiss: () -> Unit,
    onAskAbout: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgCard,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = BgRaised)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(
                    color = if (clip.isAnalyzing) ANALYZING_DOT_COLOR else clip.category?.dotColor ?: TextMuted,
                    size = 8.dp,
                )
                Text(
                    text = clip.category?.label ?: if (clip.isAnalyzing) "Queued clip" else clip.kind.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                )
                Text(
                    text = "· ${clip.timeLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
            }

            Text(
                text = clip.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = TextPrimary,
            )

            clip.snippet?.let { snippet ->
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }

            if (clip.tools.isNotEmpty()) {
                HorizontalDivider(color = Hairline)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Tools & apps")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        clip.tools.forEach { tool ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Text(
                                    text = tool,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (clip.actionItems.isNotEmpty()) {
                HorizontalDivider(color = Hairline)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Action items")
                    clip.actionItems.forEach { action ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            StatusDot(color = Accent, size = 6.dp, modifier = Modifier.padding(top = 7.dp))
                            Text(
                                text = action,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                            )
                        }
                    }
                }
            }

            clip.sourceUrl?.let { url ->
                Text(
                    text = url,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onRemove,
                    modifier = Modifier.defaultMinSize(minHeight = 50.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Hairline),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = BgRaised,
                        contentColor = TextPrimary,
                    ),
                ) {
                    AppIcon(kind = AppIconKind.Trash, tint = TextSecondary, size = 16.dp)
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Remove", style = MaterialTheme.typography.labelLarge)
                }

                Box(modifier = Modifier.weight(1f)) {
                    AccentPrimaryButton(
                        text = "Ask AI about this",
                        onClick = onAskAbout,
                    )
                }
            }
        }
    }
}
