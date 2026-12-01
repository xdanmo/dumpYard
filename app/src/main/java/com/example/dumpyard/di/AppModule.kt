package com.example.dumpyard.di

import com.example.dumpyard.ai.GeminiKeyTester
import com.example.dumpyard.data.ClipRepository
import com.example.dumpyard.data.DumpYardDatabase
import com.example.dumpyard.downloader.MediaDownloader
import com.example.dumpyard.downloader.YtDlpDownloader
import com.example.dumpyard.library.LibraryViewModel
import com.example.dumpyard.queue.AndroidNetworkStatusProvider
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.queue.NetworkStatusProvider
import com.example.dumpyard.queue.WorkManagerScheduler
import com.example.dumpyard.queue.WorkScheduler
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.settings.KeyVault
import com.example.dumpyard.ui.settings.SettingsViewModel
import com.example.dumpyard.ui.setup.SetupViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single { KeyVault(androidContext()) }
    single { AppPreferences(androidContext(), get()) }
    single { GeminiKeyTester() }
    single { DumpYardDatabase.create(androidContext()) }
    single { get<DumpYardDatabase>().clipDao() }
    single { ClipRepository(get(), get()) }
    single<MediaDownloader> { YtDlpDownloader(androidContext()) }
    single<NetworkStatusProvider> { AndroidNetworkStatusProvider(androidContext()) }
    single<WorkScheduler> { WorkManagerScheduler(androidContext()) }
    single { ClipIntakeManager(get(), get(), get(), get(), get()) }
    viewModel { LibraryViewModel(get(), get()) }
    viewModel { SetupViewModel(get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get()) }
}
