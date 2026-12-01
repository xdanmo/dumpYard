package com.example.dumpyard.di

import com.example.dumpyard.ai.GeminiKeyTester
import com.example.dumpyard.library.LibraryViewModel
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
    viewModel { LibraryViewModel() }
    viewModel { SetupViewModel(get(), get()) }
    viewModel { SettingsViewModel(get(), get()) }
}
