package io.github.xdanmo.dumpyard.queue

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.xdanmo.dumpyard.MainActivity
import io.github.xdanmo.dumpyard.R
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

fun interface WorkScheduler {
    fun enqueueIntake(clipId: String, wifiOnly: Boolean)
    fun replaceIntake(clipId: String, wifiOnly: Boolean) = enqueueIntake(clipId, wifiOnly)
    fun cancelIntake(clipId: String) {}
    fun enqueueEmbeddingBackfill() {}
}

class WorkManagerScheduler(
    private val context: Context,
    private val preferences: AppPreferences? = null,
) : WorkScheduler {

    override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
        enqueueIntakeWithPolicy(clipId, wifiOnly, ExistingWorkPolicy.KEEP)
    }

    override fun replaceIntake(clipId: String, wifiOnly: Boolean) {
        enqueueIntakeWithPolicy(clipId, wifiOnly, ExistingWorkPolicy.REPLACE)
    }

    override fun cancelIntake(clipId: String) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(uniqueWorkName(clipId))
    }

    private fun enqueueIntakeWithPolicy(
        clipId: String,
        wifiOnly: Boolean,
        policy: ExistingWorkPolicy,
    ) {
        val batteryNotLow = preferences?.batterySaverAware?.value == true
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(batteryNotLow)
            .build()
        val request = OneTimeWorkRequestBuilder<ClipIntakeWorker>()
            .setInputData(workDataOf(ClipIntakeWorker.KEY_CLIP_ID to clipId))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                uniqueWorkName(clipId),
                policy,
                request,
            )
    }

    override fun enqueueEmbeddingBackfill() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<EmbeddingBackfillWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .addTag(BACKFILL_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                EmbeddingBackfillWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
    }

    companion object {
        const val WORK_TAG = "dumpyard_clip_intake"
        const val BACKFILL_TAG = "dumpyard_embedding_backfill"
        fun uniqueWorkName(clipId: String): String = "clip_intake_$clipId"
    }
}

class ClipIntakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    private val intakeManager: ClipIntakeManager by inject()

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createForegroundInfo("Processing saved clip…")

    override suspend fun doWork(): Result {
        val clipId = inputData.getString(KEY_CLIP_ID) ?: return Result.failure()
        ensureNotificationChannels(applicationContext)
        updateForegroundStage("Processing saved clip…")
        return executeClipWork(
            clipId = clipId,
            runAttemptCount = runAttemptCount,
            intakeManager = intakeManager,
            onUpdateStage = ::updateForegroundStage,
            onNotifyComplete = { notifyBatchComplete(applicationContext) },
            onNotifyAttention = { failed -> notifyNeedsAttention(applicationContext, failed) },
        )
    }

    private suspend fun updateForegroundStage(stage: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                setForeground(createForegroundInfo(stage))
            } catch (fgs: ForegroundServiceStartNotAllowedException) {
                AppDiagnostics.logError("WorkerFgs", fgs)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppDiagnostics.logError("WorkerFgs", t)
            }
        } else {
            runCatchingCancellable { setForeground(createForegroundInfo(stage)) }
                .onFailure { AppDiagnostics.logError("WorkerFgs", it) }
        }
    }

    private fun createForegroundInfo(statusText: String): ForegroundInfo {
        val intent = Intent(applicationContext, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            applicationContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_PROGRESS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("dumpYard")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .build()
        return ForegroundInfo(PROGRESS_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_CLIP_ID = "clip_id"
        internal const val MAX_ATTEMPTS = 6
        internal const val JOB_TIMEOUT_MS = 20L * 60L * 1_000L

        internal suspend fun executeClipWork(
            clipId: String,
            runAttemptCount: Int,
            intakeManager: ClipIntakeManager,
            onUpdateStage: suspend (String) -> Unit,
            onNotifyComplete: () -> Unit,
            onNotifyAttention: (Int) -> Unit,
        ): Result = try {
            intakeManager.clearTempMediaCache()
            withTimeout(JOB_TIMEOUT_MS) {
                when (val outcome = intakeManager.processClip(clipId, onUpdateStage)) {
                    ProcessOutcome.Done -> {
                        if (!intakeManager.hasActiveQueuedJobs()) {
                            val failed = intakeManager.failedCount()
                            if (failed > 0) {
                                onNotifyAttention(failed)
                            } else {
                                onNotifyComplete()
                            }
                        }
                        Result.success()
                    }
                    is ProcessOutcome.Permanent -> {
                        if (!intakeManager.hasActiveQueuedJobs()) {
                            onNotifyAttention(intakeManager.failedCount().coerceAtLeast(1))
                        }
                        Result.success()
                    }
                    is ProcessOutcome.RetryLater -> {
                        if (runAttemptCount >= MAX_ATTEMPTS) {
                            intakeManager.markGaveUp(clipId, outcome.reason)
                            onNotifyAttention(intakeManager.failedCount().coerceAtLeast(1))
                            Result.success()
                        } else {
                            Result.retry()
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                intakeManager.markInterrupted(clipId)
            }
            throw ce
        } catch (t: Throwable) {
            AppDiagnostics.logError("Worker", t)
            intakeManager.markFailed(clipId, t)
            onNotifyAttention(intakeManager.failedCount().coerceAtLeast(1))
            Result.success()
        }
        private const val GROUP_CLIPS = "dumpyard_clips_group"
        private const val CHANNEL_PROGRESS = "dumpyard_intake_progress"
        private const val CHANNEL_DONE = "dumpyard_intake_done"
        private const val CHANNEL_ATTENTION = "dumpyard_intake_attention"
        private const val PROGRESS_NOTIF_ID = 4101
        private const val DONE_NOTIF_ID = 4102
        private const val ATTENTION_NOTIF_ID = 4103

        fun ensureNotificationChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_CLIPS, "Saved clips"))
            val progress = NotificationChannel(
                CHANNEL_PROGRESS,
                "Clip processing",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { group = GROUP_CLIPS }
            val done = NotificationChannel(
                CHANNEL_DONE,
                "Clip ready updates",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { group = GROUP_CLIPS }
            val attention = NotificationChannel(
                CHANNEL_ATTENTION,
                "Clip errors needing attention",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { group = GROUP_CLIPS }
            nm.createNotificationChannel(progress)
            nm.createNotificationChannel(done)
            nm.createNotificationChannel(attention)
        }

        private fun notifyBatchComplete(context: Context) {
            if (!canPostNotifications(context)) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val pending = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_DONE)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Saved clips indexed")
                .setContentText("Your queued videos are summarized and searchable.")
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            nm.notify(DONE_NOTIF_ID, notification)
        }

        private fun notifyNeedsAttention(context: Context, failedCount: Int) {
            if (!canPostNotifications(context) || failedCount <= 0) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val intent = Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_FAILED, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                2,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val label = if (failedCount == 1) "1 clip needs attention" else "$failedCount clips need attention"
            val notification = NotificationCompat.Builder(context, CHANNEL_ATTENTION)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(label)
                .setContentText("Tap to review and retry failed videos.")
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            nm.notify(ATTENTION_NOTIF_ID, notification)
        }

        private fun canPostNotifications(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
}
