package io.github.xdanmo.dumpyard

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.xdanmo.dumpyard.ui.navigation.DumpYardNavHost
import io.github.xdanmo.dumpyard.ui.theme.DumpYardTheme

class MainActivity : ComponentActivity() {
    private var openClipId by mutableStateOf<String?>(null)
    private var openFailedFilter by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openClipId = intent?.getStringExtra(EXTRA_OPEN_CLIP_ID)
        openFailedFilter = intent?.getBooleanExtra(EXTRA_OPEN_FAILED, false) == true
        enableEdgeToEdge()
        setContent {
            DumpYardTheme {
                DumpYardNavHost(
                    externalOpenClipId = openClipId,
                    onConsumedExternalClip = { openClipId = null },
                    externalOpenFailedFilter = openFailedFilter,
                    onConsumedExternalFailedFilter = { openFailedFilter = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_CLIP_ID)?.let { openClipId = it }
        if (intent.getBooleanExtra(EXTRA_OPEN_FAILED, false)) {
            openFailedFilter = true
        }
    }

    companion object {
        const val EXTRA_OPEN_CLIP_ID = "extra_open_clip_id"
        const val EXTRA_OPEN_FAILED = "extra_open_failed"
    }
}
