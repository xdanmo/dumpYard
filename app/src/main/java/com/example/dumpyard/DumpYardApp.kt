package com.example.dumpyard

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.dumpyard.di.appModule
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.settings.AppDiagnostics
import com.example.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class DumpYardApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@DumpYardApp)
            modules(appModule)
        }
        // Non-blocking Direct Share shortcut, temp cleanup, stuck-job recovery & yt-dlp checks.
        appScope.launch {
            publishShareShortcut()
            runCatchingCancellable {
                val intakeManager: ClipIntakeManager = get()
                intakeManager.clearTempMediaCache()
                intakeManager.resumePendingJobs()
                intakeManager.refreshDownloaderVersion()
                intakeManager.checkWeeklyUpdateIfDue()
            }.onFailure { AppDiagnostics.logError("Startup", it) }
        }
    }

    private fun publishShareShortcut() {
        runCatching {
            val shortcut = ShortcutInfoCompat.Builder(this, "save_to_dumpyard")
                .setShortLabel("Save to dumpYard")
                .setLongLabel("Fetch & save Reel or Short")
                .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
                .setCategories(setOf("com.example.dumpyard.SHARE_TARGET"))
                .setLongLived(true)
                .setIntent(
                    Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW),
                )
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
        }.onFailure { AppDiagnostics.logError("Shortcuts", it) }
    }
}
