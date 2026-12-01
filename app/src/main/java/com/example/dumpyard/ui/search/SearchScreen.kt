package com.example.dumpyard.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dumpyard.library.INITIAL_RECENT_SEARCHES
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.library.searchClips
import com.example.dumpyard.ui.common.AdaptiveContentBox
import com.example.dumpyard.ui.common.AppIcon
import com.example.dumpyard.ui.common.AppIconKind
import com.example.dumpyard.ui.common.GroupedCard
import com.example.dumpyard.ui.common.GroupedRow
import com.example.dumpyard.ui.common.SectionLabel
import com.example.dumpyard.ui.common.SquareTileButton
import com.example.dumpyard.ui.common.StatusDot
import com.example.dumpyard.ui.theme.Accent
import com.example.dumpyard.ui.theme.BgCard
import com.example.dumpyard.ui.theme.BgPage
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.HighlightMark
import com.example.dumpyard.ui.theme.OnAccent
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    clips: List<SavedClip>,
    initialQuery: String = "",
    onBack: () -> Unit,
    onAskAi: (String) -> Unit,
    onSelectClip: (SavedClip) -> Unit,
) {
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    val matches = remember(clips, query) { searchClips(clips, query) }
    val keyboard = LocalSoftwareKeyboardController.current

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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SquareTileButton(onClick = onBack, contentDescription = "Back") {
                    AppIcon(kind = AppIconKind.Back, tint = TextPrimary)
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .background(BgRaised, RoundedCornerShape(12.dp))
                        .border(1.dp, Accent, RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppIcon(kind = AppIconKind.Search, tint = TextPrimary)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = "Search input" },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            lineHeight = 20.sp,
                            color = TextPrimary,
                        ),
                        cursorBrush = SolidColor(Accent),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = "Search saved notes, tools...",
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                    color = TextMuted,
                                    maxLines = 1,
                                )
                            }
                            inner()
                        },
                    )
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(role = Role.Button) { query = "" }
                                .semantics {
                                    contentDescription = "Clear search"
                                    role = Role.Button
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            AppIcon(kind = AppIconKind.Close, tint = TextMuted, size = 16.dp)
                        }
                    }
                }

                Surface(
                    onClick = { onAskAi(query) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Accent,
                    contentColor = OnAccent,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppIcon(kind = AppIconKind.ChatBubble, tint = OnAccent, size = 16.dp)
                        Text(
                            text = "Ask AI",
                            style = MaterialTheme.typography.titleMedium,
                            color = OnAccent,
                        )
                    }
                }
            }

            if (query.isBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Quick lookups")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        INITIAL_RECENT_SEARCHES.forEach { term ->
                            Surface(
                                onClick = { query = term },
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = BgCard,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = term,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = TextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(if (query.isBlank()) "Saved in preview (${matches.size})" else "Matches (${matches.size})")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    matches.forEach { match ->
                        Surface(
                            onClick = { onSelectClip(match.clip) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = BgCard,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                HighlightedText(
                                    text = match.clip.title,
                                    query = query,
                                    style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    match.clip.category?.let { cat ->
                                        StatusDot(color = cat.dotColor, size = 7.dp)
                                    }
                                    HighlightedText(
                                        text = match.subline,
                                        query = query,
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
                                    )
                                }
                            }
                        }
                    }
                    if (matches.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = BgCard,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "No exact word match for \"$query\".",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                )
                                Text(
                                    text = "Try describing what you remember in Ask AI to search across tools, concepts, and summaries.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                                Surface(
                                    onClick = { onAskAi(query) },
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    color = BgRaised,
                                    border = BorderStroke(1.dp, Hairline),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AppIcon(kind = AppIconKind.ChatBubble, tint = Accent, size = 16.dp)
                                        Text(
                                            text = "Ask AI about \"$query\"",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TextPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (query.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Quick lookups")
                    GroupedCard {
                        INITIAL_RECENT_SEARCHES.forEachIndexed { idx, term ->
                            GroupedRow(
                                label = term,
                                showDivider = idx > 0,
                                onClick = { query = term },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

/** Draws a bottom-42% yellow highlighter bar across matched substrings, safely handling wrapping. */
@Composable
private fun HighlightedText(
    text: String,
    query: String,
    style: TextStyle,
) {
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val trimmed = query.trim()
    val startIndex = remember(text, trimmed) {
        if (trimmed.isEmpty()) -1 else text.indexOf(trimmed, ignoreCase = true)
    }

    Text(
        text = text,
        style = style,
        onTextLayout = { layout = it },
        modifier = Modifier.drawBehind {
            val tl = layout ?: return@drawBehind
            if (startIndex >= 0) {
                val endIndex = (startIndex + trimmed.length - 1).coerceAtMost(text.lastIndex)
                if (endIndex >= startIndex) {
                    val startLine = tl.getLineForOffset(startIndex)
                    val endLine = tl.getLineForOffset(endIndex)
                    for (line in startLine..endLine) {
                        val lineLeft = if (line == startLine) {
                            tl.getHorizontalPosition(startIndex, usePrimaryDirection = true)
                        } else {
                            tl.getLineLeft(line)
                        }
                        val lineRight = if (line == endLine) {
                            tl.getBoundingBox(endIndex).right
                        } else {
                            tl.getLineRight(line)
                        }
                        val top = tl.getLineTop(line)
                        val bottom = tl.getLineBottom(line)
                        val barTop = top + (bottom - top) * 0.58f
                        drawRect(
                            color = HighlightMark,
                            topLeft = Offset(lineLeft, barTop),
                            size = Size((lineRight - lineLeft).coerceAtLeast(0f), bottom - barTop),
                        )
                    }
                }
            }
        },
    )
}
