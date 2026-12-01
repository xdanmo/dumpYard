package com.example.dumpyard.ui.home

import android.content.ClipboardManager
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import com.example.dumpyard.data.ClipIntakeStatus
import com.example.dumpyard.data.DownloadErrorKind
import com.example.dumpyard.downloader.formatDurationLabel
import com.example.dumpyard.library.ClipLinkStatus
import com.example.dumpyard.library.LibraryCategory
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.library.parseClipLink
import com.example.dumpyard.library.searchClips
import com.example.dumpyard.library.statusText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.dumpyard.ui.common.AccentPrimaryButton
import com.example.dumpyard.ui.common.AppIcon
import com.example.dumpyard.ui.common.AppIconKind
import com.example.dumpyard.ui.common.DumpYardSnackbar
import com.example.dumpyard.ui.common.SectionLabel
import com.example.dumpyard.ui.common.SquareTileButton
import com.example.dumpyard.ui.common.tactilePress
import com.example.dumpyard.ui.theme.Accent
import com.example.dumpyard.ui.theme.BgCard
import com.example.dumpyard.ui.theme.BgCardElevated
import com.example.dumpyard.ui.theme.BgPage
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.HairlineStrong
import com.example.dumpyard.ui.theme.LocalReducedMotion
import com.example.dumpyard.ui.theme.Negative
import com.example.dumpyard.ui.theme.OnAccent
import com.example.dumpyard.ui.theme.Positive
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary

private val EaseOutUi = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    clips: List<SavedClip>,
    snackbarHostState: SnackbarHostState,
    pendingOpenClipId: String? = null,
    onConsumedOpenClip: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenAsk: (String?) -> Unit,
    onAddClipLink: (String) -> Unit,
    onRetryClip: (String) -> Unit = {},
    onRemoveClip: (SavedClip) -> Unit,
) {
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCategory = remember(selectedCategoryName) {
        selectedCategoryName?.let { name -> LibraryCategory.entries.firstOrNull { it.name == name } }
    }
    val selectCategory: (LibraryCategory?) -> Unit = { cat -> selectedCategoryName = cat?.name }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var inspectingClipId by rememberSaveable { mutableStateOf<String?>(null) }
    val inspectingClip = remember(clips, inspectingClipId) {
        inspectingClipId?.let { id -> clips.firstOrNull { it.id == id } }
    }

    LaunchedEffect(pendingOpenClipId, clips) {
        if (pendingOpenClipId != null && clips.any { it.id == pendingOpenClipId }) {
            selectCategory(null)
            inspectingClipId = pendingOpenClipId
            onConsumedOpenClip()
        }
    }

    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val reducedMotion = LocalReducedMotion.current

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFocusRequester.requestFocus()
        }
    }

    BackHandler(enabled = isSearchActive) {
        searchQuery = ""
        isSearchActive = false
        focusManager.clearFocus()
    }

    val filteredClips = remember(clips, selectedCategory, searchQuery) {
        val byCategory = if (selectedCategory == null) clips else clips.filter { it.category == selectedCategory }
        if (searchQuery.isBlank()) {
            byCategory
        } else {
            searchClips(byCategory, searchQuery).map { it.clip }
        }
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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(top = 14.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = !isSearchActive,
                    enter = if (reducedMotion) {
                        fadeIn(tween(120))
                    } else {
                        expandHorizontally(tween(220, easing = EaseOutUi), expandFrom = Alignment.Start) +
                            slideInHorizontally(tween(220, easing = EaseOutUi)) { -it / 2 } +
                            fadeIn(tween(200, easing = EaseOutUi))
                    },
                    exit = if (reducedMotion) {
                        fadeOut(tween(100))
                    } else {
                        shrinkHorizontally(tween(200, easing = EaseOutUi), shrinkTowards = Alignment.Start) +
                            slideOutHorizontally(tween(200, easing = EaseOutUi)) { -it / 2 } +
                            fadeOut(tween(150, easing = EaseOutUi))
                    },
                ) {
                    Row {
                        SquareTileButton(onClick = onOpenSettings, contentDescription = "Settings") {
                            AppIcon(kind = AppIconKind.Settings, tint = TextPrimary)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                }

                val searchInteraction = remember { MutableInteractionSource() }
                val searchBorderColor by animateColorAsState(
                    targetValue = when {
                        isSearchActive && searchQuery.isNotEmpty() -> Accent
                        isSearchActive -> HairlineStrong
                        else -> Hairline
                    },
                    animationSpec = tween(160, easing = EaseOutUi),
                    label = "searchBorderColor",
                )
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .let { mod ->
                            if (!isSearchActive) {
                                mod
                                    .tactilePress(searchInteraction)
                                    .clickable(
                                        interactionSource = searchInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                    ) { isSearchActive = true }
                            } else {
                                mod
                            }
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = BgRaised,
                    border = BorderStroke(1.dp, searchBorderColor),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isSearchActive) 4.dp else 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isSearchActive) 4.dp else 10.dp),
                    ) {
                        if (!isSearchActive) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AppIcon(kind = AppIconKind.Search, tint = TextMuted)
                                Text(
                                    text = "Search",
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                    color = TextMuted,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clickable(role = Role.Button) {
                                        searchQuery = ""
                                        isSearchActive = false
                                        focusManager.clearFocus()
                                    }
                                    .semantics { contentDescription = "Close search" },
                                contentAlignment = Alignment.Center,
                            ) {
                                AppIcon(kind = AppIconKind.Back, tint = TextPrimary)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(searchFocusRequester)
                                    .semantics { contentDescription = "Search input" },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = { focusManager.clearFocus() },
                                ),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 20.sp,
                                    color = TextPrimary,
                                ),
                                cursorBrush = SolidColor(Accent),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search titles, summaries, tools...",
                                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                            color = TextMuted,
                                            maxLines = 1,
                                        )
                                    }
                                    inner()
                                },
                            )
                            if (searchQuery.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clickable(role = Role.Button) { searchQuery = "" }
                                        .semantics { contentDescription = "Clear search" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AppIcon(kind = AppIconKind.Close, tint = TextMuted, size = 16.dp)
                                }
                            } else {
                                Spacer(modifier = Modifier.width(10.dp))
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = !isSearchActive,
                    enter = if (reducedMotion) {
                        fadeIn(tween(120))
                    } else {
                        expandHorizontally(tween(220, easing = EaseOutUi), expandFrom = Alignment.End) +
                            slideInHorizontally(tween(220, easing = EaseOutUi)) { it / 2 } +
                            fadeIn(tween(200, easing = EaseOutUi))
                    },
                    exit = if (reducedMotion) {
                        fadeOut(tween(100))
                    } else {
                        shrinkHorizontally(tween(200, easing = EaseOutUi), shrinkTowards = Alignment.End) +
                            slideOutHorizontally(tween(200, easing = EaseOutUi)) { it / 2 } +
                            fadeOut(tween(150, easing = EaseOutUi))
                    },
                ) {
                    Row {
                        Spacer(modifier = Modifier.width(8.dp))
                        SquareTileButton(
                            onClick = { showAddSheet = true },
                            accent = true,
                            contentDescription = "Add Reel or Short",
                        ) {
                            AppIcon(kind = AppIconKind.Add, tint = OnAccent)
                        }
                    }
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    CategoryChip(
                        label = "All",
                        count = clips.size,
                        selected = selectedCategory == null,
                        onClick = { selectCategory(null) },
                    )
                }
                items(LibraryCategory.entries) { category ->
                    CategoryChip(
                        label = category.label,
                        count = categoryCounts[category] ?: 0,
                        selected = selectedCategory == category,
                        onClick = {
                            selectCategory(if (selectedCategory == category) null else category)
                        },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val activeQuery = searchQuery.trim()
                val sectionTitle = when {
                    activeQuery.isNotEmpty() && selectedCategory != null -> "${selectedCategory.label} · Matches (${filteredClips.size})"
                    activeQuery.isNotEmpty() -> "Matches (${filteredClips.size})"
                    selectedCategory != null -> "${selectedCategory.label} (${filteredClips.size})"
                    else -> "Recent (${filteredClips.size})"
                }
                SectionLabel(text = sectionTitle)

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
                                    text = when {
                                        activeQuery.isNotEmpty() -> "No exact word match for \"$activeQuery\"."
                                        selectedCategory != null -> "No ${selectedCategory.label} clips yet"
                                        else -> "Your library is empty"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                )
                                Text(
                                    text = if (activeQuery.isNotEmpty()) {
                                        "Try another keyword across titles, summaries, and tools, or ask AI directly."
                                    } else {
                                        "Add a public Instagram Reel or YouTube Short link to preview how clips are organized."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (activeQuery.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = { searchQuery = "" },
                                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, Hairline),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = BgRaised,
                                                contentColor = TextPrimary,
                                            ),
                                        ) {
                                            Text("Clear search", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                    if (selectedCategory != null) {
                                        OutlinedButton(
                                            onClick = { selectCategory(null) },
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
                                        onClick = {
                                            if (activeQuery.isNotEmpty()) onOpenAsk(activeQuery) else showAddSheet = true
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Accent,
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (activeQuery.isNotEmpty()) "Ask AI" else "Add link",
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
                                                onClick = { inspectingClipId = clip.id },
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
                .padding(horizontal = 12.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    DumpYardSnackbar(snackbarData = data)
                }
                val askInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { onOpenAsk(searchQuery.trim().ifEmpty { null }) },
                    interactionSource = askInteraction,
                    modifier = Modifier
                        .fillMaxWidth()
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
            }
        }

        if (showAddSheet) {
            AddReelModalSheet(
                onDismiss = { showAddSheet = false },
                onSaveAndAnalyze = { url ->
                    selectCategory(null)
                    onAddClipLink(url)
                    showAddSheet = false
                },
            )
        }

        inspectingClip?.let { clip ->
            ClipDetailModalSheet(
                clip = clip,
                onDismiss = { inspectingClipId = null },
                onAskAbout = {
                    val prompt = clip.title
                    inspectingClipId = null
                    onOpenAsk(prompt)
                },
                onRetry = if (clip.intakeStatus == ClipIntakeStatus.FAILED ||
                    clip.intakeStatus == ClipIntakeStatus.METADATA_ONLY
                ) {
                    { onRetryClip(clip.id) }
                } else {
                    null
                },
                onOpenSettings = if (clip.errorKind == DownloadErrorKind.LOGIN_REQUIRED) {
                    {
                        inspectingClipId = null
                        onOpenSettings()
                    }
                } else {
                    null
                },
                onRemove = {
                    inspectingClipId = null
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
private fun rememberLocalThumbnail(path: String?): ImageBitmap? {
    val thumb by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    return thumb
}

@Composable
private fun MasonryClipCard(
    clip: SavedClip,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val thumb = rememberLocalThumbnail(clip.thumbnailPath)
    val isFailed = clip.intakeStatus == ClipIntakeStatus.FAILED
    val needsRetry = isFailed || clip.intakeStatus == ClipIntakeStatus.METADATA_ONLY
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .tactilePress(interaction),
        shape = RoundedCornerShape(20.dp),
        color = BgCard,
        border = BorderStroke(
            1.dp,
            when {
                isFailed -> Negative.copy(alpha = 0.45f)
                clip.isAnalyzing -> Accent.copy(alpha = 0.35f)
                else -> Hairline
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            thumb?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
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
                val tagLabel = when (clip.intakeStatus) {
                    ClipIntakeStatus.QUEUED -> "Queued"
                    ClipIntakeStatus.FETCHING_METADATA -> "Fetching info…"
                    ClipIntakeStatus.DOWNLOADING -> "Downloading…"
                    ClipIntakeStatus.METADATA_ONLY -> "Metadata saved · Retry"
                    ClipIntakeStatus.FAILED -> clip.retryActionLabel ?: "Tap to retry"
                    ClipIntakeStatus.READY -> clip.category?.label ?: "Video saved"
                    ClipIntakeStatus.SAMPLE -> clip.category?.label.orEmpty()
                }
                if (tagLabel.isNotEmpty()) {
                    Text(
                        text = tagLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            isFailed -> Negative
                            clip.isAnalyzing || needsRetry -> Accent
                            else -> TextMuted
                        },
                    )
                }
                val dur = formatDurationLabel(clip.durationSec)
                Text(
                    text = if (dur != null) "${clip.timeLabel} · $dur" else clip.timeLabel,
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

    var urlInput by rememberSaveable { mutableStateOf("") }
    var pasteNotice by remember { mutableStateOf<String?>(null) }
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
                .padding(horizontal = 12.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Add a Reel or Short",
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                color = TextPrimary,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .background(BgRaised, RoundedCornerShape(12.dp))
                    .border(
                        width = 1.dp,
                        color = when (status) {
                            is ClipLinkStatus.Unsupported -> Negative
                            is ClipLinkStatus.Ready -> Positive
                            ClipLinkStatus.Empty -> HairlineStrong
                        },
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        pasteNotice = null
                    },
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
                                text = "instagram.com/reel/..., youtube.com/shorts/..., or youtu.be/...",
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
                            .clickable(role = Role.Button) {
                                urlInput = ""
                                pasteNotice = null
                            }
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
                            if (!text.isNullOrBlank()) {
                                urlInput = text.trim()
                                pasteNotice = null
                            } else {
                                pasteNotice = "Clipboard has no text link to paste."
                            }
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

            Text(
                text = if (pasteNotice != null && status is ClipLinkStatus.Empty) pasteNotice!! else status.statusText(),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    pasteNotice != null && status is ClipLinkStatus.Empty -> Accent
                    status is ClipLinkStatus.Ready -> Positive
                    status is ClipLinkStatus.Unsupported -> Negative
                    else -> TextSecondary
                },
            )

            Text(
                text = "Fetches metadata (caption, creator, hashtags, thumbnail) first, then downloads a compact MP4 locally.",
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
                text = "Or share directly from Instagram & YouTube using Save to dumpYard",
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
internal fun ClipDetailModalSheet(
    clip: SavedClip,
    onDismiss: () -> Unit,
    onAskAbout: () -> Unit,
    onRetry: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val thumb = rememberLocalThumbnail(clip.thumbnailPath)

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
                .padding(horizontal = 12.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val badgeLabel = clip.category?.label ?: when (clip.intakeStatus) {
                    ClipIntakeStatus.QUEUED -> "Queued"
                    ClipIntakeStatus.FETCHING_METADATA -> "Fetching metadata"
                    ClipIntakeStatus.DOWNLOADING -> "Downloading video"
                    ClipIntakeStatus.METADATA_ONLY -> "Metadata saved"
                    ClipIntakeStatus.FAILED -> "Retry needed"
                    ClipIntakeStatus.READY -> "${clip.kind.label} saved"
                    ClipIntakeStatus.SAMPLE -> clip.kind.label
                }
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (clip.intakeStatus == ClipIntakeStatus.FAILED) Negative else TextSecondary,
                )
                Text(
                    text = "· ${clip.timeLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
            }

            thumb?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = "Saved clip thumbnail",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )
            }

            Text(
                text = clip.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = TextPrimary,
            )

            val metaParts = buildList {
                clip.uploader?.let { add(it) }
                formatDurationLabel(clip.durationSec)?.let { add(it) }
                clip.uploadDate?.takeIf { !clip.isSample }?.let { add(it) }
                if (clip.mediaBytes > 0L) {
                    add(String.format(java.util.Locale.US, "%.1f MB mp4", clip.mediaBytes / 1_048_576.0))
                }
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextMuted,
                )
            }

            clip.errorMessage?.let { err ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = BgRaised,
                    border = BorderStroke(
                        1.dp,
                        if (clip.intakeStatus == ClipIntakeStatus.METADATA_ONLY) Accent.copy(alpha = 0.45f) else Negative.copy(alpha = 0.55f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            onRetry?.let { retry ->
                                OutlinedButton(
                                    onClick = retry,
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, HairlineStrong),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = BgCard,
                                        contentColor = Accent,
                                    ),
                                ) {
                                    Text(
                                        text = clip.retryActionLabel ?: "Retry now",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                            onOpenSettings?.let { openSettings ->
                                OutlinedButton(
                                    onClick = openSettings,
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, Hairline),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = BgCard,
                                        contentColor = TextPrimary,
                                    ),
                                ) {
                                    Text("Settings", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }

            clip.snippet?.let { snippet ->
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }

            if (clip.hashtags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    clip.hashtags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = BgRaised,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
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
                            Text(
                                text = "–",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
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
                onRemove?.let { remove ->
                    OutlinedButton(
                        onClick = remove,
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
