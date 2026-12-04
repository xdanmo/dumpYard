package io.github.xdanmo.dumpyard.di

import io.github.xdanmo.dumpyard.ai.GeminiChatClient
import io.github.xdanmo.dumpyard.ai.GeminiEmbedder
import io.github.xdanmo.dumpyard.ai.GeminiKeyTester
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalyzer
import io.github.xdanmo.dumpyard.ai.LibraryChatClient
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.backup.BackupManager
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.YtDlpDownloader
import io.github.xdanmo.dumpyard.library.LibraryViewModel
import io.github.xdanmo.dumpyard.queue.AndroidNetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.ClipIntakeWorker
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkManagerScheduler
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.search.EmbeddingIndex
import io.github.xdanmo.dumpyard.search.LibrarySearchEngine
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import io.github.xdanmo.dumpyard.ui.settings.SettingsViewModel
import io.github.xdanmo.dumpyard.ui.setup.SetupViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.io.File

val appModule = module {
    single { KeyVault(androidContext()) }
    single { AppPreferences(androidContext(), get()) }
    single { GeminiKeyTester() }
    single<VideoAnalyzer> { GeminiVideoAnalyzer() }
    single<TextEmbedder> { GeminiEmbedder() }
    single<LibraryChatClient> { GeminiChatClient() }
    single { DumpYardDatabase.create(androidContext()) }
    single { get<DumpYardDatabase>().clipDao() }
    single { TxRunner(get<DumpYardDatabase>()) }
    single { ClipRepository(get(), get()) }
    single<MediaDownloader> { YtDlpDownloader(androidContext()) }
    single<NetworkStatusProvider> { AndroidNetworkStatusProvider(androidContext()) }
    single<WorkScheduler> { WorkManagerScheduler(androidContext(), get()) }
    single { EmbeddingIndex(get(), CoroutineScope(SupervisorJob() + Dispatchers.Default)) }
    single {
        ClipIntakeManager(
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            immediateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            embeddingIndex = get(),
            onNotifyBatchComplete = { ClipIntakeWorker.notifyBatchComplete(androidContext()) },
            onNotifyAttention = { failed -> ClipIntakeWorker.notifyNeedsAttention(androidContext(), failed) },
        )
    }
    single { LibrarySearchEngine(get(), get(), get(), get(), get(), get()) }
    single {
        BackupManager(
            repository = get(),
            workScheduler = get(),
            contentResolver = androidContext().contentResolver,
            snapshotDir = File(androidContext().filesDir, "backups"),
        )
    }
    viewModel { LibraryViewModel(get(), get(), get(), get()) }
    viewModel { SetupViewModel(get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get()) }
}
