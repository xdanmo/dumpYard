package io.github.xdanmo.dumpyard.queue

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.xdanmo.dumpyard.MainActivity
import io.github.xdanmo.dumpyard.R
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

fun interface WorkScheduler {
    fun enqueueIntake(clipId: String, wifiOnly: Boolean)

    fun enqueueDelayedRetry(clipId: String, wifiOnly: Boolean, delayMinutes: Long) {
        enqueueIntake(clipId, wifiOnly)
    }
}

class WorkManagerScheduler(
    private val context: Context,
    private val preferences: AppPreferences? = null,
) : WorkScheduler {

    override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
        enqueueInternal(clipId, wifiOnly, delayMinutes = 0L)
    }

    override fun enqueueDelayedRetry(clipId: String, wifiOnly: Boolean, delayMinutes: Long) {
        enqueueInternal(clipId, wifiOnly, delayMinutes = delayMinutes.coerceAtLeast(1L))
    }

    private fun enqueueInternal(clipId: String, wifiOnly: Boolean, delayMinutes: Long) {
        val batteryNotLow = preferences?.batterySaverAware?.value == true
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(batteryNotLow)
            .build()
        val builder = OneTimeWorkRequestBuilder<ClipIntakeWorker>()
            .setInputData(workDataOf(ClipIntakeWorker.KEY_CLIP_ID to clipId))
            .setConstraints(constraints)
            .addTag(WORK_TAG)
        val wm = WorkManager.getInstance(context.applicationContext)
        if (delayMinutes > 0L) {
            builder.setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            // Distinct work name prevents self-cancelling the running worker on 429/503 retries.
            wm.enqueueUniqueWork(
                quotaRetryWorkName(clipId),
                ExistingWorkPolicy.REPLACE,
                builder.build(),
            )
        } else {
            wm.cancelUniqueWork(quotaRetryWorkName(clipId))
            wm.enqueueUniqueWork(
                uniqueWorkName(clipId),
                ExistingWorkPolicy.REPLACE,
                builder.build(),
            )
        }
    }

    companion object {
        const val WORK_TAG = "dumpyard_clip_intake"
        fun uniqueWorkName(clipId: String): String = "clip_intake_$clipId"
        fun quotaRetryWorkName(clipId: String): String = "clip_quota_retry_$clipId"
    }
}

class ClipIntakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    private val intakeManager: ClipIntakeManager by inject()

    override suspend fun doWork(): Result {
        val clipId = inputData.getString(KEY_CLIP_ID) ?: return Result.failure()
        ensureNotificationChannels(applicationContext)
        runCatchingCancellable { setForeground(createForegroundInfo("Processing saved clip…")) }
            .onFailure { AppDiagnostics.logError("WorkerForeground", it) }
        val succeeded = intakeManager.processClip(clipId)
        if (succeeded && !intakeManager.hasActiveQueuedJobs()) {
            notifyBatchComplete(applicationContext)
        }
        return Result.success()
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
        private const val CHANNEL_PROGRESS = "dumpyard_intake_progress"
        private const val CHANNEL_DONE = "dumpyard_intake_done"
        private const val PROGRESS_NOTIF_ID = 4101
        private const val DONE_NOTIF_ID = 4102

        fun ensureNotificationChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val progress = NotificationChannel(
                CHANNEL_PROGRESS,
                "Clip processing",
                NotificationManager.IMPORTANCE_LOW,
            )
            val done = NotificationChannel(
                CHANNEL_DONE,
                "Clip ready updates",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            nm.createNotificationChannel(progress)
            nm.createNotificationChannel(done)
        }

        private fun notifyBatchComplete(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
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
    }
}
