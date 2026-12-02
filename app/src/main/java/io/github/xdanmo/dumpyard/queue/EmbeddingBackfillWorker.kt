package io.github.xdanmo.dumpyard.queue

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.xdanmo.dumpyard.ai.EmbedBackfillResult
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import kotlinx.coroutines.delay
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Backfills missing or outdated 768-dim search vectors in 20-clip batches whenever online. */
class EmbeddingBackfillWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    private val repository: ClipRepository by inject()
    private val preferences: AppPreferences by inject()
    private val networkStatus: NetworkStatusProvider by inject()
    private val embedder: TextEmbedder by inject()

    override suspend fun doWork(): Result =
        runBackfillPass(repository, preferences, networkStatus, embedder)

    companion object {
        const val UNIQUE_WORK_NAME = "embedding_backfill"
        private const val BATCH_SIZE = 20
        private const val RATE_PAUSE_MS = 250L

        internal suspend fun runBackfillPass(
            repository: ClipRepository,
            preferences: AppPreferences,
            networkStatus: NetworkStatusProvider,
            embedder: TextEmbedder,
            pauseMs: Long = RATE_PAUSE_MS,
        ): Result {
            val apiKey = preferences.readKeyForRequest() ?: return Result.success()
            if (!networkStatus.isOnline()) return Result.retry()

            while (true) {
                val batch = repository.findMissingEmbeddingWork(limit = BATCH_SIZE)
                if (batch.isEmpty()) return Result.success()

                batch.forEach { row ->
                    if (!networkStatus.isOnline()) return Result.retry()
                    when (val outcome = embedder.embedForBackfill(row.searchDocument, apiKey)) {
                        is EmbedBackfillResult.Ok -> repository.updateEmbedding(row.id, outcome.vector)
                        EmbedBackfillResult.QuotaOrRateLimited,
                        EmbedBackfillResult.TransientFailure,
                        -> return Result.retry()
                        EmbedBackfillResult.AuthError -> {
                            AppDiagnostics.log("Backfill", "Stopping backfill on Gemini auth rejection")
                            return Result.success()
                        }
                    }
                    if (pauseMs > 0L) delay(pauseMs)
                }
            }
        }
    }
}
