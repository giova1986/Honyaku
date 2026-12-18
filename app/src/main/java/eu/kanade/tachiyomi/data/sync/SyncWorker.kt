package eu.kanade.tachiyomi.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject
    private lateinit var librarySync: LibrarySync

    @Inject
    private lateinit var preferences: SyncPreferences

    override suspend fun doWork(): Result {
        graph.inject(this)
        if (!preferences.enabled.get()) return Result.success()
        // A restore rewrites the library under the sync's feet
        if (BackupRestoreWorker.isRunning(applicationContext.workManager)) return Result.retry()

        return try {
            librarySync.sync()
            Result.success()
        } catch (e: GoogleDrive.NeedsConsent) {
            logcat(LogPriority.WARN, e)
            preferences.lastError.set(NEEDS_CONSENT)
            Result.failure()
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            preferences.lastError.set(e.message ?: e.javaClass.simpleName)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "DriveSync"

        /** Stored in [SyncPreferences.lastError] when the user has to link Google Drive again. */
        const val NEEDS_CONSENT = "needs_consent"

        fun startNow(context: Context) {
            if (!context.appGraph.syncPreferences.enabled.get()) return
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .addTag(TAG)
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            // A change made while a sync runs still needs a sync after it
            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun isRunningFlow(context: Context): Flow<Boolean> {
            return context.workManager.getWorkInfosForUniqueWorkFlow(TAG)
                .map { infos -> infos.any { !it.state.isFinished } }
        }
    }
}
