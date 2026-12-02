package com.example.dumpyard.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class AppIconKind {
    Back,
    Search,
    Add,
    Close,
    ChatBubble,
    Settings,
    Trash,
    ArrowForward,
    ExternalLink,
    Eye,
    EyeOff,
    Star,
    StarFilled,
    Edit,
    Refresh,
    Check,
}

/** Crisp 18dp 1.5dp-stroke icon set aligned to a 24x24 viewBox. */
@Composable
fun AppIcon(
    kind: AppIconKind,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.5.dp.toPx()
        val s = this.size.width / 24f
        fun pt(x: Float, y: Float) = Offset(x * s, y * s)

        when (kind) {
            AppIconKind.Back -> {
                val path = Path().apply {
                    moveTo(15f * s, 6f * s)
                    lineTo(9f * s, 12f * s)
                    lineTo(15f * s, 18f * s)
                }
                drawPath(
                    path = path,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            AppIconKind.Search -> {
                drawCircle(
                    color = tint,
                    radius = 7f * s,
                    center = pt(11f, 11f),
                    style = Stroke(width = stroke),
                )
                drawLine(
                    color = tint,
                    start = pt(20f, 20f),
                    end = pt(16f, 16f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            AppIconKind.Add -> {
                drawLine(color = tint, start = pt(12f, 5f), end = pt(12f, 19f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color = tint, start = pt(5f, 12f), end = pt(19f, 12f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            AppIconKind.Close -> {
                drawLine(color = tint, start = pt(6f, 6f), end = pt(18f, 18f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color = tint, start = pt(18f, 6f), end = pt(6f, 18f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            AppIconKind.ChatBubble -> {
                val path = Path().apply {
                    moveTo(4f * s, 5f * s)
                    lineTo(20f * s, 5f * s)
                    lineTo(20f * s, 16f * s)
                    lineTo(9f * s, 16f * s)
                    lineTo(4f * s, 20f * s)
                    close()
                }
                drawPath(
                    path = path,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            AppIconKind.Settings -> {
                val rows = listOf(6f to 9f, 12f to 16f, 18f to 11f)
                rows.forEach { (y, kx) ->
                    val r = 2f
                    drawLine(color = tint, start = pt(4f, y), end = pt(kx - r, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(color = tint, start = pt(kx + r, y), end = pt(20f, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawCircle(color = tint, radius = r * s, center = pt(kx, y), style = Stroke(width = stroke))
                }
            }
            AppIconKind.Trash -> {
                drawLine(color = tint, start = pt(4f, 7f), end = pt(20f, 7f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color = tint, start = pt(9f, 7f), end = pt(9f, 4f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color = tint, start = pt(9f, 4f), end = pt(15f, 4f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color = tint, start = pt(15f, 4f), end = pt(15f, 7f), strokeWidth = stroke, cap = StrokeCap.Round)
                val body = Path().apply {
                    moveTo(6f * s, 7f * s)
                    lineTo(7.5f * s, 19.5f * s)
                    lineTo(16.5f * s, 19.5f * s)
                    lineTo(18f * s, 7f * s)
                }
                drawPath(path = body, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            AppIconKind.ArrowForward -> {
                drawLine(color = tint, start = pt(5f, 12f), end = pt(19f, 12f), strokeWidth = stroke, cap = StrokeCap.Round)
                val head = Path().apply {
                    moveTo(13f * s, 6f * s)
                    lineTo(19f * s, 12f * s)
                    lineTo(13f * s, 18f * s)
                }
                drawPath(
                    path = head,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            AppIconKind.ExternalLink -> {
                drawLine(color = tint, start = pt(6f, 18f), end = pt(19f, 5f), strokeWidth = stroke, cap = StrokeCap.Round)
                val head = Path().apply {
                    moveTo(12f * s, 5f * s)
                    lineTo(19f * s, 5f * s)
                    lineTo(19f * s, 12f * s)
                }
                drawPath(
                    path = head,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            AppIconKind.Eye, AppIconKind.EyeOff -> {
                drawOval(
                    color = tint,
                    topLeft = pt(2.5f, 6.5f),
                    size = Size(19f * s, 11f * s),
                    style = Stroke(width = stroke),
                )
                drawCircle(
                    color = tint,
                    radius = 3f * s,
                    center = pt(12f, 12f),
                    style = Stroke(width = stroke),
                )
                if (kind == AppIconKind.EyeOff) {
                    drawLine(color = tint, start = pt(4f, 20f), end = pt(20f, 4f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
            AppIconKind.Star, AppIconKind.StarFilled -> {
                val star = Path().apply {
                    moveTo(12f * s, 3f * s)
                    lineTo(14.9f * s, 8.8f * s)
                    lineTo(21.2f * s, 9.7f * s)
                    lineTo(16.6f * s, 14.2f * s)
                    lineTo(17.7f * s, 20.5f * s)
                    lineTo(12f * s, 17.5f * s)
                    lineTo(6.3f * s, 20.5f * s)
                    lineTo(7.4f * s, 14.2f * s)
                    lineTo(2.8f * s, 9.7f * s)
                    lineTo(9.1f * s, 8.8f * s)
                    close()
                }
                if (kind == AppIconKind.StarFilled) {
                    drawPath(path = star, color = tint)
                } else {
                    drawPath(path = star, color = tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
                }
            }
            AppIconKind.Edit -> {
                val body = Path().apply {
                    moveTo(4f * s, 20f * s)
                    lineTo(5f * s, 15.5f * s)
                    lineTo(16.5f * s, 4f * s)
                    lineTo(20f * s, 7.5f * s)
                    lineTo(8.5f * s, 19f * s)
                    close()
                }
                drawPath(path = body, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            AppIconKind.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = 35f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = pt(4.5f, 4.5f),
                    size = Size(15f * s, 15f * s),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                val head = Path().apply {
                    moveTo(16f * s, 4.5f * s)
                    lineTo(19.5f * s, 7.5f * s)
                    lineTo(15.5f * s, 9.5f * s)
                }
                drawPath(path = head, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            AppIconKind.Check -> {
                val tick = Path().apply {
                    moveTo(5f * s, 12.5f * s)
                    lineTo(10f * s, 17.5f * s)
                    lineTo(19f * s, 7f * s)
                }
                drawPath(path = tick, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
