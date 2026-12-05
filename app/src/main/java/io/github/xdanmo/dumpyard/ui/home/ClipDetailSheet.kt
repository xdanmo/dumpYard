package io.github.xdanmo.dumpyard.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.ui.common.AccentPrimaryButton
import io.github.xdanmo.dumpyard.ui.common.AppIcon
import io.github.xdanmo.dumpyard.ui.common.AppIconKind
import io.github.xdanmo.dumpyard.ui.common.QuietSheetDragHandle
import io.github.xdanmo.dumpyard.ui.common.SectionLabel
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.HairlineStrong
import io.github.xdanmo.dumpyard.ui.theme.Negative
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary

// Absorb unconsumed vertical scroll/fling inside sheet content so fast scrolling does not collapse or bounce the sheet.
private val BlockSheetScrollConnection = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = Offset(0f, available.y)

    override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
    ): Velocity = Velocity(0f, available.y)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ClipDetailModalSheet(
    clip: SavedClip,
    similarClips: List<SavedClip> = emptyList(),
    onSelectSimilar: ((SavedClip) -> Unit)? = null,
    onDismiss: () -> Unit,
    onAskAbout: () -> Unit,
    onRetry: (() -> Unit)? = null,
    onReanalyze: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onSaveEdits: ((ClipEditDraft) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val uriHandler = LocalUriHandler.current
    var isEditing by rememberSaveable(clip.id) { mutableStateOf(false) }
    val maxContentHeight = ((LocalConfiguration.current.screenHeightDp * 0.75f).dp - 24.dp).coerceAtLeast(240.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgCard,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { QuietSheetDragHandle() },
    ) {
        if (isEditing && onSaveEdits != null) {
            ClipEditContent(
                clip = clip,
                maxHeight = maxContentHeight,
                onCancel = { isEditing = false },
                onSave = { draft ->
                    onSaveEdits(draft)
                    isEditing = false
                },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxContentHeight)
                    .nestedScroll(BlockSheetScrollConnection)
                    .verticalScroll(rememberScrollState(), overscrollEffect = null)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val activeStatus = when (clip.intakeStatus) {
                        ClipIntakeStatus.QUEUED -> "Queued"
                        ClipIntakeStatus.DOWNLOADING -> "Downloading video"
                        ClipIntakeStatus.ANALYZING -> "Analyzing with Gemini"
                        ClipIntakeStatus.INDEXING -> "Indexing search…"
                        ClipIntakeStatus.WAITING_QUOTA -> "Waiting for quota"
                        ClipIntakeStatus.FAILED -> "Retry needed"
                        ClipIntakeStatus.READY -> null
                    }
                    Text(
                        text = if (activeStatus != null) "$activeStatus · ${clip.timeLabel}" else clip.timeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (clip.intakeStatus == ClipIntakeStatus.FAILED) Negative else TextMuted,
                        modifier = Modifier.weight(1f),
                    )

                    if (onSaveEdits != null) {
                        Surface(
                            onClick = { isEditing = true },
                            modifier = Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = "Edit clip"
                                    role = Role.Button
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = BgRaised,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AppIcon(kind = AppIconKind.Edit, tint = TextSecondary, size = 16.dp)
                            }
                        }
                    }

                    if (!clip.sourceUrl.isNullOrBlank() && !clip.isAnalyzing && onReanalyze != null) {
                        Surface(
                            onClick = onReanalyze,
                            modifier = Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = "Re-analyze clip"
                                    role = Role.Button
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = BgRaised,
                            border = BorderStroke(1.dp, Hairline),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AppIcon(kind = AppIconKind.Refresh, tint = TextSecondary, size = 16.dp)
                            }
                        }
                    }
                }

                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = TextPrimary,
                )

                val statusMessage = clip.errorMessage
                    ?: if (clip.intakeStatus == ClipIntakeStatus.QUEUED && onRetry != null) {
                        "Waiting in queue — tap Retry now to start immediately."
                    } else {
                        null
                    }
                statusMessage?.let { err ->
                    val isErrorState = clip.errorMessage != null
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = BgRaised,
                        border = BorderStroke(
                            1.dp,
                            if (isErrorState) Negative.copy(alpha = 0.55f) else HairlineStrong,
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

                clip.snippet?.let { description ->
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }

                if (clip.mentions.isNotEmpty()) {
                    HorizontalDivider(color = Hairline)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("Mentioned")
                        clip.mentions.forEach { item ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Text(
                                    text = item,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }

                if (clip.tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        clip.tags.forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                if (similarClips.isNotEmpty() && onSelectSimilar != null) {
                    HorizontalDivider(color = Hairline)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("Similar clips")
                        similarClips.take(3).forEach { sim ->
                            Surface(
                                onClick = { onSelectSimilar(sim) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = BgRaised,
                                border = BorderStroke(1.dp, Hairline),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = sim.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AppIcon(kind = AppIconKind.ArrowForward, tint = TextMuted, size = 14.dp)
                                }
                            }
                        }
                    }
                }

                clip.sourceUrl?.let { url ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 40.dp)
                            .clickable { runCatching { uriHandler.openUri(url) } },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AppIcon(kind = AppIconKind.ExternalLink, tint = TextMuted, size = 14.dp)
                    }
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
}

@Composable
private fun ClipEditContent(
    clip: SavedClip,
    maxHeight: Dp,
    onCancel: () -> Unit,
    onSave: (ClipEditDraft) -> Unit,
) {
    var title by rememberSaveable(clip.id) { mutableStateOf(clip.title) }
    var description by rememberSaveable(clip.id) { mutableStateOf(clip.snippet.orEmpty()) }
    var mentionsText by rememberSaveable(clip.id) { mutableStateOf(clip.mentions.joinToString("\n")) }
    var tagsText by rememberSaveable(clip.id) { mutableStateOf(clip.tags.joinToString(", ")) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = BgRaised,
        unfocusedContainerColor = BgRaised,
        focusedBorderColor = Accent,
        unfocusedBorderColor = Hairline,
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .imePadding()
            .nestedScroll(BlockSheetScrollConnection)
            .verticalScroll(rememberScrollState(), overscrollEffect = null)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Edit saved clip",
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp),
            color = TextPrimary,
        )

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Title") },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Description") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = mentionsText,
            onValueChange = { mentionsText = it },
            label = { Text("Mentioned items (one per line)") },
            minLines = 2,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = tagsText,
            onValueChange = { tagsText = it },
            label = { Text("Tags (comma separated)") },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 50.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Hairline),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = BgRaised,
                    contentColor = TextPrimary,
                ),
            ) {
                Text("Cancel", style = MaterialTheme.typography.labelLarge)
            }
            Box(modifier = Modifier.weight(1f)) {
                AccentPrimaryButton(
                    text = "Save changes",
                    onClick = {
                        onSave(
                            ClipEditDraft(
                                title = title,
                                summary = description,
                                mentions = mentionsText.lines().map { it.trim() }.filter { it.isNotEmpty() },
                                tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                            ),
                        )
                    },
                )
            }
        }
    }
}
