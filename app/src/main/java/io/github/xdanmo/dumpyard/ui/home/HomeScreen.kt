package io.github.xdanmo.dumpyard.ui.home

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.intake.extractShareUrl
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.library.parseClipLink
import io.github.xdanmo.dumpyard.library.searchClips
import io.github.xdanmo.dumpyard.library.statusText
import io.github.xdanmo.dumpyard.search.SearchState
import io.github.xdanmo.dumpyard.ui.common.AccentPrimaryButton
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
import io.github.xdanmo.dumpyard.ui.common.DumpYardSnackbar
import io.github.xdanmo.dumpyard.ui.common.QuietSheetDragHandle
import io.github.xdanmo.dumpyard.ui.common.SquareTileButton
import io.github.xdanmo.dumpyard.ui.common.tactilePress
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgCardElevated
import io.github.xdanmo.dumpyard.ui.theme.BgPage
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.HairlineStrong
import io.github.xdanmo.dumpyard.ui.theme.LocalReducedMotion
import io.github.xdanmo.dumpyard.ui.theme.Negative
import io.github.xdanmo.dumpyard.ui.theme.OnAccent
import io.github.xdanmo.dumpyard.ui.theme.Positive
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EaseOutUi = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    clips: List<SavedClip>,
    snackbarHostState: SnackbarHostState,
    pendingOpenClipId: String? = null,
    onConsumedOpenClip: () -> Unit = {},
    pendingOpenFailedFilter: Boolean = false,
    onConsumedFailedFilter: () -> Unit = {},
    searchState: SearchState = SearchState.Idle,
    onSearchQueryChanged: (String) -> Unit = {},
    findSimilarClips: (String) -> List<SavedClip> = { emptyList() },
    onOpenSettings: () -> Unit,
    onOpenAsk: (String?) -> Unit,
    onAddClipLink: (String) -> Unit,
    onRetryClip: (String) -> Unit = {},
    onRetryAllFailed: () -> Unit = {},
    onReanalyzeClip: (String) -> Unit = {},
    onSaveClipEdits: (String, ClipEditDraft) -> Unit = { _, _ -> },
    onRemoveClip: (SavedClip) -> Unit,
) {
    var selectedTagFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var filterFailedOnly by rememberSaveable { mutableStateOf(false) }

    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var inspectingClipId by rememberSaveable { mutableStateOf<String?>(null) }
    val inspectingClip = remember(clips, inspectingClipId) {
        inspectingClipId?.let { id -> clips.firstOrNull { it.id == id } }
    }

    LaunchedEffect(pendingOpenClipId, clips) {
        if (pendingOpenClipId != null && clips.any { it.id == pendingOpenClipId }) {
            selectedTagFilter = null
            filterFailedOnly = false
            inspectingClipId = pendingOpenClipId
            onConsumedOpenClip()
        }
    }

    LaunchedEffect(pendingOpenFailedFilter) {
        if (pendingOpenFailedFilter) {
            selectedTagFilter = null
            filterFailedOnly = true
            onConsumedFailedFilter()
        }
    }

    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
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
        onSearchQueryChanged("")
        isSearchActive = false
        focusManager.clearFocus()
    }

    val currentTags = remember(clips) {
        clips.asSequence()
            .flatMap { it.tags.asSequence() }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    val scopedClips = remember(clips, selectedTagFilter, filterFailedOnly) {
        clips.filter { clip ->
            val tagOk = selectedTagFilter == null || clip.tags.any { it.equals(selectedTagFilter, ignoreCase = true) }
            val failedOk = !filterFailedOnly || clip.intakeStatus == ClipIntakeStatus.FAILED || clip.intakeStatus == ClipIntakeStatus.WAITING_QUOTA
            tagOk && failedOk
        }
    }
    var asyncFallbackMatches by remember { mutableStateOf<Pair<String, List<SavedClip>>?>(null) }
    val cleanQuery = searchQuery.trim()
    LaunchedEffect(scopedClips, cleanQuery, searchState) {
        if (cleanQuery.isEmpty() || (searchState is SearchState.Results && searchState.query == cleanQuery)) {
            asyncFallbackMatches = null
        } else {
            val matches = withContext(Dispatchers.Default) {
                searchClips(scopedClips, cleanQuery).map { it.clip }
            }
            asyncFallbackMatches = cleanQuery to matches
        }
    }
    val filteredClips = remember(scopedClips, cleanQuery, searchState, asyncFallbackMatches) {
        if (cleanQuery.isEmpty()) {
            scopedClips
        } else if (searchState is SearchState.Results && searchState.query == cleanQuery) {
            val allowedByFilter = scopedClips.associateBy { it.id }
            searchState.orderedIds.mapNotNull { allowedByFilter[it] }
        } else {
            asyncFallbackMatches?.takeIf { it.first == cleanQuery }?.second ?: scopedClips
        }
    }

    val failedRetryCount = remember(clips) {
        clips.count { it.intakeStatus == ClipIntakeStatus.FAILED || it.intakeStatus == ClipIntakeStatus.WAITING_QUOTA }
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
                .padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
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
                                        onSearchQueryChanged("")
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
                                onValueChange = {
                                    searchQuery = it
                                    onSearchQueryChanged(it)
                                },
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
                                            text = "Search",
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
                                        .clickable(role = Role.Button) {
                                            searchQuery = ""
                                            onSearchQueryChanged("")
                                        }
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
                        val askInteraction = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { onOpenAsk(searchQuery.trim().ifEmpty { null }) },
                            interactionSource = askInteraction,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .tactilePress(askInteraction)
                                .semantics {
                                    contentDescription = "Ask AI"
                                    role = Role.Button
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = BgRaised,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AppIcon(kind = AppIconKind.ChatBubble, tint = Accent, size = 18.dp)
                                Text(
                                    text = "Ask AI",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TextPrimary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            if (currentTags.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(currentTags) { tag ->
                        TagChip(
                            label = tag,
                            selected = selectedTagFilter.equals(tag, ignoreCase = true),
                            onClick = {
                                selectedTagFilter = if (selectedTagFilter.equals(tag, ignoreCase = true)) null else tag
                            },
                        )
                    }
                }
            }

            val activeQuery = searchQuery.trim()
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val showFreshEmpty = clips.isEmpty() && activeQuery.isEmpty() && selectedTagFilter == null && !filterFailedOnly
                if (showFreshEmpty) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 96.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Your dumpYard is empty.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextMuted,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    val columnCount = when {
                        maxWidth >= 600.dp -> 3
                        maxWidth >= 320.dp -> 2
                        else -> 1
                    }
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(columnCount),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 112.dp),
                        verticalItemSpacing = 10.dp,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (failedRetryCount > 0 || filterFailedOnly) {
                            item(key = "retry_all_bar", span = StaggeredGridItemSpan.FullLine) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                ) {
                                    if (filterFailedOnly) {
                                        Surface(
                                            onClick = { filterFailedOnly = false },
                                            shape = RoundedCornerShape(8.dp),
                                            color = BgRaised,
                                            border = BorderStroke(1.dp, Hairline),
                                        ) {
                                            Text(
                                                text = "Failed only · Show all",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextPrimary,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    if (failedRetryCount > 0) {
                                        Surface(
                                            onClick = onRetryAllFailed,
                                            shape = RoundedCornerShape(8.dp),
                                            color = BgRaised,
                                            border = BorderStroke(1.dp, Negative.copy(alpha = 0.55f)),
                                        ) {
                                            Text(
                                                text = "Retry all ($failedRetryCount)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Accent,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (filteredClips.isEmpty()) {
                            item(key = "empty_state_card", span = StaggeredGridItemSpan.FullLine) {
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
                                                selectedTagFilter != null -> "No #$selectedTagFilter clips yet"
                                                else -> "No failed clips right now"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = TextPrimary,
                                        )
                                        Text(
                                            text = if (activeQuery.isNotEmpty()) {
                                                "Try another keyword or ask AI directly."
                                            } else {
                                                "Clear the active filter to see your saved clips."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (activeQuery.isNotEmpty()) {
                                                OutlinedButton(
                                                    onClick = {
                                                        searchQuery = ""
                                                        onSearchQueryChanged("")
                                                    },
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
                                            if (selectedTagFilter != null || filterFailedOnly) {
                                                OutlinedButton(
                                                    onClick = {
                                                        selectedTagFilter = null
                                                        filterFailedOnly = false
                                                    },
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
                                            if (activeQuery.isNotEmpty()) {
                                                Surface(
                                                    onClick = { onOpenAsk(activeQuery) },
                                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = Accent,
                                                ) {
                                                    Box(
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = "Ask AI",
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = OnAccent,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            gridItems(filteredClips, key = { it.id }) { clip ->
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
                val dumpInteraction = remember { MutableInteractionSource() }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .tactilePress(dumpInteraction)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            interactionSource = dumpInteraction,
                            indication = LocalIndication.current,
                            onClickLabel = "Add link",
                            onLongClickLabel = "Paste clipboard link and fetch",
                            onClick = { showAddSheet = true },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val extracted = extractShareUrl(readClipboardText(context))
                                val linkStatus = parseClipLink(extracted)
                                if (linkStatus is ClipLinkStatus.Ready) {
                                    selectedTagFilter = null
                                    onAddClipLink(extracted)
                                } else {
                                    val errorMsg = when (linkStatus) {
                                        is ClipLinkStatus.Unsupported -> linkStatus.reason
                                        ClipLinkStatus.Empty -> "Clipboard has no link to dump."
                                        is ClipLinkStatus.Ready -> ""
                                    }
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar(errorMsg)
                                    }
                                }
                            },
                        ),
                    shape = RoundedCornerShape(16.dp),
                    color = Accent,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "dump",
                            style = MaterialTheme.typography.titleMedium,
                            color = OnAccent,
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
                    selectedTagFilter = null
                    onAddClipLink(url)
                    showAddSheet = false
                },
            )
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
                    val prompt = clip.title
                    inspectingClipId = null
                    onOpenAsk(prompt)
                },
                onRetry = if (clip.canRetry) {
                    { onRetryClip(clip.id) }
                } else {
                    null
                },
                onReanalyze = { onReanalyzeClip(clip.id) },
                onOpenSettings = if (clip.errorKind == DownloadErrorKind.LOGIN_REQUIRED ||
                    clip.errorKind == DownloadErrorKind.GEMINI_AUTH
                ) {
                    {
                        inspectingClipId = null
                        onOpenSettings()
                    }
                } else {
                    null
                },
                onSaveEdits = { draft -> onSaveClipEdits(clip.id, draft) },
                onRemove = {
                    inspectingClipId = null
                    onRemoveClip(clip)
                },
            )
        }
    }
}

@Composable
private fun TagChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .defaultMinSize(minHeight = 42.dp)
            .tactilePress(interaction)
            .semantics { contentDescription = "Filter $label" },
        shape = RoundedCornerShape(10.dp),
        color = if (selected) TextPrimary else BgCard,
        border = if (selected) BorderStroke(1.dp, TextPrimary) else BorderStroke(1.dp, Hairline),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) OnAccent else TextPrimary,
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
    val isFailed = clip.intakeStatus == ClipIntakeStatus.FAILED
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
            val activeStatusLabel = when (clip.intakeStatus) {
                ClipIntakeStatus.QUEUED -> "Queued"
                ClipIntakeStatus.DOWNLOADING -> "Downloading video…"
                ClipIntakeStatus.ANALYZING -> "Analyzing with Gemini…"
                ClipIntakeStatus.INDEXING -> "Indexing search…"
                ClipIntakeStatus.WAITING_QUOTA -> "Waiting for quota"
                ClipIntakeStatus.FAILED -> clip.retryActionLabel ?: "Tap to retry"
                ClipIntakeStatus.READY -> null
            }
            if (activeStatusLabel != null) {
                Text(
                    text = activeStatusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isFailed || clip.intakeStatus == ClipIntakeStatus.WAITING_QUOTA) Negative else Accent,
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
        dragHandle = { QuietSheetDragHandle() },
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
                            val text = extractShareUrl(readClipboardText(context))
                            if (text.isNotEmpty()) {
                                urlInput = text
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
                text = "Sends YouTube links directly to Gemini, or temporarily downloads Reels with audio for Gemini analysis, keeping only the source link and notes.",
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

private fun readClipboardText(context: Context): String {
    val cm = context.getSystemService(ClipboardManager::class.java)
    return cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
}
