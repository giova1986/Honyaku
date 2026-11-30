package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.util.concurrent.TimeUnit

/**
 * Downloads the Qwen model as a foreground job, so leaving the app or the screen turning off doesn't cut off a
 * download of 1.6 GB, and the system starts it again where it stopped when the process was killed.
 */
class LocalModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        setForegroundSafely()
        val succeeded = coroutineScope {
            val progress = launch {
                LocalLanguageModel.state.collectLatest { state ->
                    if (state is LocalLanguageModel.ModelState.Downloading) {
                        showProgress(state.percent)
                    }
                }
            }
            withContext(Dispatchers.IO) {
                LocalLanguageModel.downloadNow(applicationContext, applicationContext.appGraph.networkHelper.client)
            }.also { progress.cancel() }
        }
        return when {
            succeeded -> Result.success()
            // Tried again later, from where it stopped, as a phone's connection can be gone for a while
            runAttemptCount < MAX_RUNS -> Result.retry()
            else -> Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0)

    private suspend fun showProgress(percent: Int) {
        try {
            setForeground(foregroundInfo(percent))
        } catch (_: IllegalStateException) {
            // Not allowed in the foreground right now; the download goes on all the same
        }
    }

    private fun foregroundInfo(percent: Int): ForegroundInfo {
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle(applicationContext.stringResource(MR.strings.pref_local_llm_model))
            setContentText(applicationContext.stringResource(MR.strings.pref_local_llm_downloading, percent))
            setSmallIcon(android.R.drawable.stat_sys_download)
            setProgress(100, percent, false)
            setOngoing(true)
            setOnlyAlertOnce(true)
        }.build()
        return ForegroundInfo(
            Notifications.ID_TRANSLATION_MODEL_PROGRESS,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    companion object {
        private const val WORK_NAME = "translation-model-download"
        private const val MAX_RUNS = 10

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<LocalModelDownloadWorker>()
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            context.workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
