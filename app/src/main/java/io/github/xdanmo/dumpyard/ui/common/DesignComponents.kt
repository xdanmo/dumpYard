package io.github.xdanmo.dumpyard.ui.common

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xdanmo.dumpyard.ui.theme.Accent
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgCardElevated
import io.github.xdanmo.dumpyard.ui.theme.BgPage
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.HairlineStrong
import io.github.xdanmo.dumpyard.ui.theme.LocalReducedMotion
import io.github.xdanmo.dumpyard.ui.theme.OnAccent
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary

/** Responds immediately on pointer-down with an interruptible critically damped spring scale. */
@Composable
fun Modifier.tactilePress(
    interactionSource: InteractionSource,
    targetScale: Float = 0.965f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = LocalReducedMotion.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) targetScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "tactilePress",
    )
    return graphicsLayer(scaleX = scale, scaleY = scale)
}

/** 48dp-minimum interactive square control tile meeting Android touch target standards. */
@Composable
fun SquareTileButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    cornerRadius: Dp = 12.dp,
    accent: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .size(size)
            .tactilePress(interaction)
            .let {
                if (contentDescription != null) {
                    it.semantics {
                        this.contentDescription = contentDescription
                        this.role = Role.Button
                    }
                } else {
                    it
                }
            },
        shape = RoundedCornerShape(cornerRadius),
        color = if (accent) Accent else BgRaised,
        contentColor = if (accent) OnAccent else TextPrimary,
        border = if (accent) null else BorderStroke(1.dp, Hairline),
    ) {
        Box(contentAlignment = Alignment.Center, content = content)
    }
}

/** Responsive centered container cap for readable forms/lists on tablets & foldables. */
@Composable
fun AdaptiveContentBox(
    modifier: Modifier = Modifier,
    maxWidth: Dp = 640.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = maxWidth),
            content = content,
        )
    }
}

/** Device/brand mark square used in Settings header without hardcoding a fake user name. */
@Composable
fun MonogramBadge(
    label: String = "dY",
    size: Dp = 56.dp,
    cornerRadius: Dp = 16.dp,
    fontSize: TextUnit = 18.sp,
) {
    Surface(
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = BgRaised,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = fontSize),
                color = Accent,
            )
        }
    }
}

/** Grouped card container (`BgCard`, `14dp`, `1dp Hairline`). */
@Composable
fun GroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = BgCard,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Column(content = content)
    }
}

/** Accessible row inside [GroupedCard] honoring >= 48dp touch height and font scaling. */
@Composable
fun GroupedRow(
    label: String,
    showDivider: Boolean = false,
    onClick: (() -> Unit)? = null,
    supportingText: String? = null,
    bottomContent: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Column {
        if (showDivider) {
            HorizontalDivider(color = Hairline)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .let {
                    if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                )
                if (supportingText != null) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                if (bottomContent != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    bottomContent()
                }
            }
            trailing()
        }
    }
}

/** Non-interactive bottom-sheet drag indicator pill with no touch highlight or ripple. */
@Composable
fun QuietSheetDragHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .background(HairlineStrong, RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary,
        modifier = modifier,
    )
}

/** Native Material 3 Switch styled in dumpYard tokens with TalkBack Role.Switch + haptic click. */
@Composable
fun PlatformToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Switch(
        checked = checked,
        onCheckedChange = { next ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onCheckedChange(next)
        },
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = OnAccent,
            checkedTrackColor = Accent,
            checkedBorderColor = Accent,
            uncheckedThumbColor = TextMuted,
            uncheckedTrackColor = BgRaised,
            uncheckedBorderColor = Hairline,
        ),
    )
}

/** Full-width 48dp+ tactile solar-yellow primary CTA. */
@Composable
fun AccentPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 50.dp)
            .tactilePress(interaction),
        shape = RoundedCornerShape(14.dp),
        color = if (enabled) Accent else BgRaised,
        contentColor = if (enabled) OnAccent else TextMuted,
        border = if (enabled) null else BorderStroke(1.dp, Hairline),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) OnAccent else TextMuted,
            )
        }
    }
}

@Composable
fun DumpYardSnackbar(snackbarData: SnackbarData) {
    Snackbar(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        containerColor = BgCardElevated,
        contentColor = TextPrimary,
        actionContentColor = Accent,
        action = {
            snackbarData.visuals.actionLabel?.let { label ->
                TextButton(onClick = { snackbarData.performAction() }) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = Accent,
                    )
                }
            }
        },
    ) {
        Text(
            text = snackbarData.visuals.message,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
        )
    }
}
