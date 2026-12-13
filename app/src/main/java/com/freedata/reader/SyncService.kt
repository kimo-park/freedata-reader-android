package com.freedata.reader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The invisible engine, running as a foreground service.
 *
 * The user never opens a scan, pastes a link or presses refresh. This loop wakes on a schedule,
 * asks [SyncEngine] for one pass, and goes back to sleep. It is deliberately a foreground service
 * rather than background work: Android kills background coroutines, and a reader that is supposed
 * to "just have new chapters" cannot depend on the process surviving.
 *
 * Polling stops when the user says so. Everything about the schedule lives in [SyncSchedule].
 */
class SyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Must happen before anything else: Android requires startForeground() within a few
        // seconds of the service starting, or it kills us with ForegroundServiceDidNotStartInTime.
        if (!inForeground) {
            startForegroundWithNotification(getString(R.string.sync_idle))
            inForeground = true
        }

        if (intent?.action == ACTION_NUDGE) {
            // A user-initiated nudge is allowed to run outside the schedule, but never concurrently
            // with the loop's own pass.
            scope.launch { if (loopJob?.isActive != true) runOnePass(forced = true) }
            return START_STICKY
        }

        if (loopJob?.isActive != true) {
            loopJob = scope.launch { schedulingLoop() }
        }

        // START_STICKY: if the platform kills us under memory pressure, come back and keep going.
        return START_STICKY
    }

    private suspend fun schedulingLoop() {
        val prefs = getSharedPreferences("sync", Context.MODE_PRIVATE)
        while (scope.isActive) {
            val enabled = prefs.getBoolean(KEY_ENABLED, true)
            if (!enabled) break

            // Wait out whatever remains of the interval before scanning again.
            val interval = SyncSchedule.intervalMs(prefs)
            val lastPass = prefs.getLong(KEY_LAST_PASS, 0)
            // lastPass == 0 means "never scanned"; scan immediately instead of waiting a full
            // interval from the epoch, which is what a stale timestamp would otherwise do.
            val wait = if (lastPass == 0L) 0 else (lastPass + interval) - System.currentTimeMillis()
            if (wait > 0) {
                updateNotification(getString(R.string.sync_idle))
                delay(wait.coerceAtMost(MAX_SINGLE_SLEEP_MS))
                continue
            }

            runOnePass(forced = false)
            // Small floor so a very short interval cannot spin.
            delay(MIN_BETWEEN_PASSES_MS)
        }
        stopSelf()
    }

    private suspend fun runOnePass(forced: Boolean) {
        val prefs = getSharedPreferences("sync", Context.MODE_PRIVATE)
        val store = Store(applicationContext)
        try {
            updateNotification(getString(R.string.sync_working))
            val outcome = withContext(Dispatchers.IO) {
                SyncEngine.runOnce(applicationContext, store, onProgress = { state ->
                    if (state.running && state.added > 0) {
                        updateNotification(getString(R.string.sync_found, state.added))
                    }
                })
            }
            prefs.edit().putLong(KEY_LAST_PASS, System.currentTimeMillis()).apply()

            when {
                outcome.report == null && outcome.blockedSources > 0 ->
                    updateNotification(getString(R.string.sync_cooling, outcome.blockedSources))
                outcome.foundSomething -> {
                    updateNotification(getString(R.string.sync_found, outcome.newChapters))
                    notifyNewChapters(outcome.newChapters)
                }
                else -> updateNotification(getString(R.string.sync_idle))
            }

            // Tell the UI (if visible) that the library changed underneath it.
            LibraryUpdates.publish(outcome)
        } catch (_: Exception) {
            // A pass must never kill the service. Back off and try again next tick.
            updateNotification(getString(R.string.sync_retrying))
            prefs.edit().putLong(KEY_LAST_FAILURE, System.currentTimeMillis()).apply()
        } finally {
            store.close()
        }
    }

    private fun notifyNewChapters(count: Int) {
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = baseNotification()
            .setContentTitle(getString(R.string.notif_new_chapters_title, count))
            .setContentText(getString(R.string.notif_new_chapters_text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager().notify(NOTIF_UPDATES, notification)
    }

    private fun startForegroundWithNotification(text: String) {
        val notification = baseNotification()
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_SYNC, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_SYNC, notification)
        }
    }

    private fun updateNotification(text: String) {
        val notification = baseNotification()
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .build()
        manager().notify(NOTIF_SYNC, notification)
    }

    private fun baseNotification(): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SyncService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.sync_stop), stop)
    }

    private fun manager(): NotificationManager =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.sync_channel),
            NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        channel.description = getString(R.string.sync_channel_desc)
        manager().createNotificationChannel(channel)

        val updates = NotificationChannel(
            CHANNEL_UPDATES,
            getString(R.string.notif_channel_updates),
            NotificationManager.IMPORTANCE_DEFAULT)
        manager().createNotificationChannel(updates)
    }

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "sync"
        const val CHANNEL_UPDATES = "updates"
        const val NOTIF_SYNC = 1001
        const val NOTIF_UPDATES = 1002
        const val ACTION_STOP = "com.freedata.reader.STOP_SYNC"
        const val ACTION_NUDGE = "com.freedata.reader.NUDGE_SYNC"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAST_PASS = "last_pass"
        private const val KEY_LAST_FAILURE = "last_failure"
        private const val MIN_BETWEEN_PASSES_MS = 30_000L
        private const val MAX_SINGLE_SLEEP_MS = 15 * 60 * 1000L

        fun start(context: Context) {
            val intent = Intent(context, SyncService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SyncService::class.java))
        }

        /** Ask for an immediate pass (used right after the user adds a source). */
        fun nudge(context: Context) {
            context.startService(
                Intent(context, SyncService::class.java).setAction(ACTION_NUDGE))
        }
    }
}

/** Polling cadence, in one place so the settings screen and the service cannot disagree. */
object SyncSchedule {
    const val DEFAULT_MINUTES = 20
    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 240

    fun intervalMs(prefs: android.content.SharedPreferences): Long =
        minutes(prefs) * 60_000L

    fun minutes(prefs: android.content.SharedPreferences): Int =
        prefs.getInt("interval_minutes", DEFAULT_MINUTES).coerceIn(MIN_MINUTES, MAX_MINUTES)
}

/** A tiny broadcast bus so a running UI refreshes when the service finds something. */
object LibraryUpdates {
    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<SyncOutcome>(extraBufferCapacity = 4)
    val events: kotlinx.coroutines.flow.SharedFlow<SyncOutcome> = _events

    fun publish(outcome: SyncOutcome) { _events.tryEmit(outcome) }
}
