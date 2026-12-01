package com.example.dumpyard

import android.app.Application
import com.example.dumpyard.di.appModule
import com.example.dumpyard.queue.ClipIntakeManager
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
        // Non-blocking background version check & weekly yt-dlp update when due.
        appScope.launch {
            runCatching {
                val intakeManager: ClipIntakeManager = get()
                intakeManager.refreshDownloaderVersion()
                intakeManager.checkWeeklyUpdateIfDue()
            }
        }
    }
}
