package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/**
 * Runs in the foreground while [DownloadTranslator] has chapters to translate, which it does in the app's own
 * scope, so the system doesn't stop the app midway once the downloads are done or the app is left.
 */
class DownloadTranslationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val translator = applicationContext.appGraph.downloadTranslator
        setForegroundSafely()
        coroutineScope {
            val progress = launch {
                translator.states.collectLatest { states ->
                    val current = states.values.filterIsInstance<ChapterTranslation.Translating>().firstOrNull()
                    if (current != null) showProgress(current)
                }
            }
            translator.busy.first { !it }
            progress.cancel()
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null)

    private suspend fun showProgress(progress: ChapterTranslation.Translating) {
        try {
            setForeground(foregroundInfo(progress))
        } catch (_: IllegalStateException) {
            // Not allowed in the foreground right now; the translation goes on all the same
        }
    }

    private fun foregroundInfo(progress: ChapterTranslation.Translating?): ForegroundInfo {
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle(applicationContext.stringResource(MR.strings.chapter_translation_notification))
            if (progress != null) {
                setContentText(
                    applicationContext.stringResource(
                        MR.strings.chapter_translation_progress,
                        progress.page + 1,
                        progress.pages,
                    ),
                )
                setProgress(progress.pages, progress.page + 1, false)
            }
            setSmallIcon(android.R.drawable.stat_notify_sync)
            setOngoing(true)
            setOnlyAlertOnce(true)
        }.build()
        return ForegroundInfo(
            Notifications.ID_CHAPTER_TRANSLATION_PROGRESS,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    companion object {
        private const val WORK_NAME = "download-translation"

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadTranslationWorker>().build()
            // Appended, as one that's ending once the queue emptied wouldn't wait for chapters queued meanwhile
            context.workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
