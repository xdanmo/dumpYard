package io.github.xdanmo.dumpyard

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.xdanmo.dumpyard.di.appModule
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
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
                val preferences: AppPreferences = get()
                val workScheduler: WorkScheduler = get()
                intakeManager.clearTempMediaCache()
                intakeManager.resumePendingJobs()
                if (preferences.hasKey.value) {
                    workScheduler.enqueueEmbeddingBackfill()
                    if (preferences.lastYtdlpUpdateCheckMs.value > 0L) {
                        intakeManager.checkWeeklyUpdateIfDue()
                    }
                }
            }.onFailure { AppDiagnostics.logError("Startup", it) }
        }
        appScope.launch {
            runCatchingCancellable {
                val networkStatus: NetworkStatusProvider = get()
                val preferences: AppPreferences = get()
                val workScheduler: WorkScheduler = get()
                networkStatus.onlineState.drop(1).collect { online ->
                    if (online) {
                        get<ClipIntakeManager>().kickQueuedJobs()
                        if (preferences.hasKey.value) {
                            workScheduler.enqueueEmbeddingBackfill()
                        }
                    }
                }
            }.onFailure { AppDiagnostics.logError("NetObserver", it) }
        }
    }

    private fun publishShareShortcut() {
        runCatching {
            val shortcut = ShortcutInfoCompat.Builder(this, "save_to_dumpyard")
                .setShortLabel("Save to dumpYard")
                .setLongLabel("Fetch & save Reel or Short")
                .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
                .setCategories(setOf("io.github.xdanmo.dumpyard.SHARE_TARGET"))
                .setLongLived(true)
                .setIntent(
                    Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW),
                )
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
        }.onFailure { AppDiagnostics.logError("Shortcuts", it) }
    }
}
