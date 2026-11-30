package com.example.dumpyard

import android.app.Application
import com.example.dumpyard.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class DumpYardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@DumpYardApp)
            modules(appModule)
        }
    }
}
