package io.github.xdanmo.dumpyard.share

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.xdanmo.dumpyard.MainActivity
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.settings.AppPreferences
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

/** Receives links shared from Instagram, YouTube, or browsers, queues safely, and returns cleanly. */
class ShareReceiverActivity : ComponentActivity() {
    private val intakeManager: ClipIntakeManager by inject()
    private val preferences: AppPreferences by inject()
    private var activeShares = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) {
            if (activeShares == 0) finish()
            return
        }

        val sharedText = extractSharedPayload(incoming)
        activeShares += 1
        lifecycleScope.launch {
            try {
                // Keep DB save alive if user presses Back during a slow /share/ redirect lookup.
                val result = withContext(NonCancellable) {
                    intakeManager.intakeLink(sharedText, allowShareExtract = true)
                }
                when (result) {
                    is IntakeEnqueueResult.Queued -> {
                        val msg = when {
                            result.offlineSaved -> "Saved offline — tap Retry when connected"
                            result.waitingWifi -> "Saved — waiting for Wi-Fi"
                            else -> "Saved — fetching in background"
                        }
                        Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
                    }
                    is IntakeEnqueueResult.Duplicate -> {
                        if (preferences.hasKey.value) {
                            Toast.makeText(
                                applicationContext,
                                "Already saved — opening clip",
                                Toast.LENGTH_SHORT,
                            ).show()
                            startActivity(
                                Intent(this@ShareReceiverActivity, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    putExtra(MainActivity.EXTRA_OPEN_CLIP_ID, result.existingClip.id)
                                },
                            )
                        } else {
                            Toast.makeText(
                                applicationContext,
                                "Already saved — finish setup to view",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    is IntakeEnqueueResult.Invalid -> {
                        Toast.makeText(applicationContext, result.reason, Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                activeShares -= 1
                if (activeShares <= 0) finish()
            }
        }
    }

    private fun extractSharedPayload(incoming: Intent): String {
        val candidates = buildList {
            incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(::add)
            incoming.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    val item = clip.getItemAt(i)
                    item.text?.toString()?.let(::add)
                    item.uri?.toString()?.let(::add)
                }
            }
            incoming.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()?.let(::add)
            incoming.dataString?.let(::add)
        }.map { it.trim() }.filter { it.isNotEmpty() }

        return candidates.firstOrNull {
            it.contains("http://", ignoreCase = true) || it.contains("https://", ignoreCase = true)
        } ?: candidates.firstOrNull().orEmpty()
    }
}
