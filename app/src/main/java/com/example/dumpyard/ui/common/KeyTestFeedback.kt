package com.example.dumpyard.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dumpyard.ai.KeyTestResult
import com.example.dumpyard.ui.theme.BorderHairline
import com.example.dumpyard.ui.theme.ErrorCoral
import com.example.dumpyard.ui.theme.Ivory
import com.example.dumpyard.ui.theme.MutedSage
import com.example.dumpyard.ui.theme.Phosphor
import com.example.dumpyard.ui.theme.SurfaceDark

data class KeyTestStatus(
    val isSuccess: Boolean,
    val label: String,
    val detail: String,
)

fun KeyTestResult.toStatus(): KeyTestStatus = when (this) {
    is KeyTestResult.Valid -> KeyTestStatus(
        isSuccess = true,
        label = if (warning != null) "VALID (MODEL BUSY)" else "VALID",
        detail = warning ?: "Connected to $model.",
    )
    is KeyTestResult.InvalidKey -> KeyTestStatus(
        isSuccess = false,
        label = "INVALID KEY",
        detail = "$detail Check your Gemini API key and try again.",
    )
    is KeyTestResult.ModelUnavailable -> KeyTestStatus(
        isSuccess = false,
        label = "MODEL ERROR",
        detail = "$detail You can change the model name in Settings.",
    )
    is KeyTestResult.QuotaExceeded -> KeyTestStatus(
        isSuccess = false,
        label = "QUOTA EXCEEDED",
        detail = detail,
    )
    KeyTestResult.NoInternet -> KeyTestStatus(
        isSuccess = false,
        label = "NO INTERNET",
        detail = "Could not reach Gemini. Check your connection and retry.",
    )
    is KeyTestResult.ServiceError -> KeyTestStatus(
        isSuccess = false,
        label = "REQUEST FAILED",
        detail = detail,
    )
}

@Composable
fun DumpYardWordmark(fontSize: TextUnit = 32.sp) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = Ivory, fontWeight = FontWeight.Bold)) {
                append("dump")
            }
            withStyle(
                SpanStyle(
                    color = Phosphor,
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Normal,
                ),
            ) {
                append("Yard")
            }
        },
        fontSize = fontSize,
    )
}

@Composable
fun KeyStatusBanner(status: KeyTestStatus, modifier: Modifier = Modifier) {
    val accent = if (status.isSuccess) Phosphor else ErrorCoral
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.38f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = status.label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
            )
            Text(
                text = status.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = Ivory,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
fun SectionCard(
    label: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = SurfaceDark,
        border = BorderStroke(1.dp, BorderHairline),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSage,
                )
                if (trailing != null) trailing()
            }
            content()
        }
    }
}
