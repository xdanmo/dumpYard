package com.example.dumpyard.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.dumpyard.ai.KeyTestResult
import com.example.dumpyard.ui.theme.BgCard
import com.example.dumpyard.ui.theme.BgRaised
import com.example.dumpyard.ui.theme.Hairline
import com.example.dumpyard.ui.theme.Negative
import com.example.dumpyard.ui.theme.Positive
import com.example.dumpyard.ui.theme.TextMuted
import com.example.dumpyard.ui.theme.TextPrimary
import com.example.dumpyard.ui.theme.TextSecondary

data class KeyTestStatus(
    val isSuccess: Boolean,
    val label: String,
    val detail: String,
)

fun KeyTestResult.toStatus(): KeyTestStatus = when (this) {
    is KeyTestResult.Valid -> KeyTestStatus(
        isSuccess = true,
        label = if (warning != null) "Key valid, model busy" else "Key verified",
        detail = warning ?: "Connected to $model",
    )
    is KeyTestResult.InvalidKey -> KeyTestStatus(
        isSuccess = false,
        label = "Invalid key",
        detail = "$detail Check your Gemini API key and try again.",
    )
    is KeyTestResult.ModelUnavailable -> KeyTestStatus(
        isSuccess = false,
        label = "Model unavailable",
        detail = "$detail You can change the model name in Settings.",
    )
    is KeyTestResult.QuotaExceeded -> KeyTestStatus(
        isSuccess = false,
        label = "Quota exceeded",
        detail = detail,
    )
    KeyTestResult.NoInternet -> KeyTestStatus(
        isSuccess = false,
        label = "No connection",
        detail = "Could not reach Gemini. Check your connection and retry.",
    )
    is KeyTestResult.ServiceError -> KeyTestStatus(
        isSuccess = false,
        label = "Request failed",
        detail = detail,
    )
}

@Composable
fun StatusDot(
    color: Color,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .background(color = color, shape = CircleShape),
    )
}

@Composable
fun KeyStatusBanner(status: KeyTestStatus, modifier: Modifier = Modifier) {
    val dotColor = if (status.isSuccess) Positive else Negative
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = BgRaised,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(color = dotColor)
                Text(
                    text = status.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
            }
            Text(
                text = status.detail,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
fun Panel(
    label: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
            trailing?.invoke()
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = BgCard,
            border = BorderStroke(1.dp, Hairline),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}
