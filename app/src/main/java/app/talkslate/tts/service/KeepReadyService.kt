package app.talkslate.tts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import app.talkslate.tts.MainActivity
import app.talkslate.tts.R

/**
 * Keepalive starts sent but not yet in the foreground, and whether a stop is
 * waiting for them . The last request wins: a start after a stop
 * cancels the stop.
 */
internal class PendingStarts {
    private var pending = 0
    private var stopWanted = false

    @Synchronized
    fun started() {
        pending++
        stopWanted = false
    }

    /** True to stop the service now; false when a start is on its way and will stop itself. */
    @Synchronized
    fun stopNow(): Boolean {
        if (pending == 0) return true
        stopWanted = true
        return false
    }

    /** One start reached startForeground: true when a stop waited for it and the service should stop. */
    @Synchronized
    fun foregrounded(): Boolean {
        if (pending > 0) pending--
        if (pending > 0 || !stopWanted) return false
        stopWanted = false
        return true
    }
}

/**
 * Keeps the app running after it spoke, so the model is still loaded for the
 * next text: for [SMART_TIMEOUT_MS], or until it is switched off. It does
 * nothing itself. Android only lets it start while the app is in front or
 * playing.
 */
class KeepReadyService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var stopRunnable: Runnable? = null
    private var notificationManager: NotificationManager? = null
    private var persistent: Boolean = false

    /**
     * Newest start id delivered — the timer stops with
     * `stopSelfResult(lastStartId)` so a refresh already in flight (a
     * startForegroundService that must still reach its startForeground)
     * keeps the service rather than dying with it.
     */
    private var lastStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val newPersistent = intent?.getBooleanExtra(EXTRA_PERSISTENT, false) ?: false
        val notification = buildNotification(newPersistent)
        var stopWaited = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }
        } finally {
            stopWaited = pendingStarts.foregrounded()
        }
        if (stopWaited) {
            // A stop came while this start was on its way (see [stop]). By this
            // start's id: a newer start sent meanwhile keeps the service, as it
            // must still reach its startForeground (R3 review L1).
            Log.d(TAG, "Stop requested during start — stopping now")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        persistent = newPersistent
        rescheduleStopLocked()
        return START_NOT_STICKY
    }

    /**
     * Cancel any pending self-stop. Smart-mode start-or-refresh always
     * reschedules; persistent-mode never schedules.
     */
    private fun rescheduleStopLocked() {
        stopRunnable?.let(mainHandler::removeCallbacks)
        stopRunnable = null
        if (!persistent) {
            val r = Runnable {
                Log.d(TAG, "Smart-keepalive timeout — stopping")
                stopSelfResult(lastStartId)
            }
            stopRunnable = r
            mainHandler.postDelayed(r, SMART_TIMEOUT_MS)
        }
    }

    override fun onDestroy() {
        stopRunnable?.let(mainHandler::removeCallbacks)
        stopRunnable = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -- notification ---------------------------------------------------------

    private fun ensureChannel() {
        val mgr = notificationManager ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.keep_ready_channel),
                NotificationManager.IMPORTANCE_MIN, // silent + collapsed
            ).apply {
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(persistent: Boolean): Notification {
        val text = getString(if (persistent) R.string.keep_ready_always else R.string.keep_ready_minutes)
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_talkslate)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val TAG = "KeepReadyService"
        private const val CHANNEL_ID = "keep_ready"
        // Distinct from PlaybackService.NOTIFICATION_ID (= 1) so
        // both can be foregrounded concurrently without one's
        // startForeground replacing the other's notification.
        private const val NOTIFICATION_ID = 1729
        private const val EXTRA_PERSISTENT = "app.talkslate.tts.extra.PERSISTENT"

        /**
         * Start (or refresh) the keepalive service in the given [mode].
         *
         *   - [KeepaliveMode.Off]:        calls [stop] and returns.
         *   - [KeepaliveMode.Smart]:      start/refresh in smart mode.
         *   - [KeepaliveMode.Persistent]: start in persistent mode.
         *
         * MUST be called from a foreground-allowed context — typically
         * from a UI thread tied to an active activity, or from inside
         * another foreground service. Calling from a background broadcast
         * receiver on Android 12+ throws and is caught + logged.
         */
        fun refresh(context: Context, mode: KeepaliveMode) {
            if (mode == KeepaliveMode.Off) {
                stop(context)
                return
            }
            val intent = Intent(context, KeepReadyService::class.java)
                .putExtra(EXTRA_PERSISTENT, mode == KeepaliveMode.Persistent)
            try {
                synchronized(pendingStarts) {
                    context.startForegroundService(intent)
                    pendingStarts.started()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Keepalive start refused — likely background-restricted: ${t.message}")
            }
        }

        /**
         * Stop the keepalive service if it's running. Always safe: a service
         * started with startForegroundService that is stopped before it
         * reaches startForeground crashes the app ("did not then call
         * startForeground()", C L2), so while a start is on its way the stop
         * is left to the service, which stops itself once foreground.
         */
        fun stop(context: Context) {
            // One lock with refresh's start, so a start can't slip in between the check and the stop.
            synchronized(pendingStarts) {
                if (!pendingStarts.stopNow()) return
                try {
                    context.stopService(Intent(context, KeepReadyService::class.java))
                } catch (t: Throwable) {
                    Log.w(TAG, "Keepalive stop failed: ${t.message}")
                }
            }
        }

        private val pendingStarts = PendingStarts()
    }
}
