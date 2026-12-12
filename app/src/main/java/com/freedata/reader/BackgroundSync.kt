package com.freedata.reader

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * The safety net for when the app is not running.
 *
 * The foreground service is precise but only lives while the app does. WorkManager is fuzzy but
 * survives being closed, killed and rebooted. Running both is the honest way to get "it updates
 * itself": the service does the frequent passes, WorkManager catches up afterwards.
 *
 * WorkManager will coalesce and delay these; that is expected and acceptable. It is also why the
 * retry policy matters — a source that was rate limited by the service is still cooled off here,
 * because both paths read the same [SourceHealth] rows.
 */
class BackgroundSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        return try {
            val outcome = SyncEngine.runOnce(applicationContext, store)
            LibraryUpdates.publish(outcome)
            Result.success()
        } catch (_: Exception) {
            // Never surface a failure to WorkManager for a network problem; the health table
            // already recorded it and the next window will try again.
            Result.success()
        } finally {
            store.close()
        }
    }

    companion object {
        private const val UNIQUE_PERIODIC = "library_sync_periodic"
        private const val UNIQUE_ONESHOT = "library_sync_now"

        /** Called once from Application.onCreate. Safe to call repeatedly. */
        fun schedule(context: Context) {
            val prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("enabled", true)) {
                cancel(context)
                return
            }
            val minutes = SyncSchedule.minutes(prefs).toLong()
            val request = PeriodicWorkRequestBuilder<BackgroundSyncWorker>(
                minutes.coerceAtLeast(15), TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** One immediate pass, used when the user adds a source. */
        fun syncNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_ONESHOT, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC)
        }
    }
}

/**
 * Process-wide startup. Kept tiny: open nothing eagerly, schedule the background pass, and let
 * the service take over once an activity starts.
 */
class ReaderApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        BackgroundSyncWorker.schedule(this)
    }
}
