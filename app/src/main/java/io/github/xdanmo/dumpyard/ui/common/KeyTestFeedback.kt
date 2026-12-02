package io.github.xdanmo.dumpyard.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.xdanmo.dumpyard.ai.KeyTestResult
import io.github.xdanmo.dumpyard.ui.theme.BgCard
import io.github.xdanmo.dumpyard.ui.theme.BgRaised
import io.github.xdanmo.dumpyard.ui.theme.Hairline
import io.github.xdanmo.dumpyard.ui.theme.Negative
import io.github.xdanmo.dumpyard.ui.theme.Positive
import io.github.xdanmo.dumpyard.ui.theme.TextMuted
import io.github.xdanmo.dumpyard.ui.theme.TextPrimary
import io.github.xdanmo.dumpyard.ui.theme.TextSecondary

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
        detail = if ("paste" in detail.lowercase() || "cannot contain" in detail.lowercase()) {
            detail
        } else {
            "$detail Check your Gemini API key and try again."
        },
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
fun KeyStatusBanner(status: KeyTestStatus, modifier: Modifier = Modifier) {
    val labelColor = if (status.isSuccess) Positive else Negative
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
            Text(
                text = status.label,
                style = MaterialTheme.typography.titleMedium,
                color = labelColor,
            )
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
