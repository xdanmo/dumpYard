package com.example.dumpyard.share

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.dumpyard.MainActivity
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.queue.IntakeEnqueueResult
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** Receives links shared from Instagram, YouTube, or browsers, queues safely, and returns cleanly. */
class ShareReceiverActivity : ComponentActivity() {
    private val intakeManager: ClipIntakeManager by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action != Intent.ACTION_SEND) {
            finish()
            return
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: ""

        lifecycleScope.launch {
            when (val result = intakeManager.intakeLink(sharedText, allowShareExtract = true)) {
                is IntakeEnqueueResult.Queued -> {
                    val msg = when {
                        result.offlineSaved -> "Saved offline — tap Retry when connected"
                        result.waitingWifi -> "Saved — waiting for Wi-Fi"
                        else -> "Saved, processing in background"
                    }
                    Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
                }
                is IntakeEnqueueResult.Duplicate -> {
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
                }
                is IntakeEnqueueResult.Invalid -> {
                    Toast.makeText(applicationContext, result.reason, Toast.LENGTH_LONG).show()
                }
            }
            finish()
        }
    }
}
