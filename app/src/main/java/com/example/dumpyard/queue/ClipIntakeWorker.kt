package com.example.dumpyard.queue

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

fun interface WorkScheduler {
    fun enqueueIntake(clipId: String, wifiOnly: Boolean)
}

class WorkManagerScheduler(
    private val context: Context,
) : WorkScheduler {
    override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<ClipIntakeWorker>()
            .setInputData(workDataOf(ClipIntakeWorker.KEY_CLIP_ID to clipId))
            .setConstraints(constraints)
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                uniqueWorkName(clipId),
                ExistingWorkPolicy.REPLACE,
                request,
            )
    }

    companion object {
        const val WORK_TAG = "dumpyard_clip_intake"
        fun uniqueWorkName(clipId: String): String = "clip_intake_$clipId"
    }
}

class ClipIntakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    private val intakeManager: ClipIntakeManager by inject()

    override suspend fun doWork(): Result {
        val clipId = inputData.getString(KEY_CLIP_ID) ?: return Result.failure()
        intakeManager.processClip(clipId)
        return Result.success()
    }

    companion object {
        const val KEY_CLIP_ID = "clip_id"
    }
}
