package app.talkslate.tts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import app.talkslate.tts.MainActivity
import app.talkslate.tts.R
import app.talkslate.tts.playback.Narrator
import app.talkslate.tts.playback.NarratorConfig
import app.talkslate.tts.playback.NarratorState
import app.talkslate.tts.playback.PauseReason
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shows what the app is reading and keeps it in the foreground, which Android
 * 16 asks for before it lets anything be heard. The reading itself is the
 * [Narrator]'s: this draws the notification and the media controls from its
 * state ([ServiceUi]) and passes their buttons on. It starts with
 * [ACTION_HOST] and stops itself once nothing is being read.
 */
@AndroidEntryPoint
class PlaybackService : Service() {

    @Inject lateinit var narrator: Narrator

    @Inject lateinit var host: ServiceHost

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Newest start id delivered to [onStartCommand]. Stopping with
     * `stopSelfResult(lastStartId)` rather than a bare `stopSelf()` leaves the
     * service up when a newer start is already in flight — above all a
     * startForegroundService(HOST), which must reach its startForeground.
     */
    private var lastStartId = 0

    private var mediaSession: MediaSessionCompat? = null
    private var notificationManager: NotificationManager? = null

    /** What is shown: [ServiceUi.render] of the latest state (null before the first). */
    private var ui: ServiceUi? = null
    private var mediaState = PlaybackStateCompat.STATE_NONE
    private var idleCheck: Job? = null

    /** Left the foreground because nothing was on air ([leaveForegroundIfIdle]); a new read brings it back. */
    private var demotedIdle = false

    /** Locking or unlocking re-renders the notification, with or without its quote. */
    private val lockWatch = LockScreenWatch(this, onScreenOn = { narrator.onScreenOn() }) {
        ui?.takeIf { it.onAir }?.let { notificationManager?.notify(NOTIFICATION_ID, buildNotification(it)) }
    }

    /** Headphones unplugged or a headset gone mid-read: pause rather than carry on aloud. */
    private val noisyWatch = NoisyWatch(this) {
        Log.i(TAG, "audio becoming noisy: pausing")
        narrator.pause(PauseReason.Unplugged)
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()
        ensureMediaSession()
        lockWatch.start()
        scope.launch { narrator.state.collect(::show) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            // Sent with startForegroundService before anything that plays.
            ACTION_HOST -> runCatching { promoteToForeground() }
                .onFailure { Log.w(TAG, "Could not enter the foreground", it) }
            // The notification's buttons.
            ACTION_PAUSE -> narrator.pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> narrator.stop()
            // Only shown while the article is on air, but a stale
            // PendingIntent can still land after it stopped.
            ACTION_READER_NEXT -> if (ui?.showNext == true) narrator.next()
            ACTION_READER_PREVIOUS -> if (ui?.showPrevious == true) narrator.previous()
            // A system restart with no intent — START_NOT_STICKY means this
            // should not happen.
            null -> Unit
            else -> Log.w(TAG, "Unknown action: ${intent.action}")
        }
        // A control intent can land on a fresh instance with nothing to play;
        // this puts it straight back down.
        scheduleIdleCheck()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // Detached after a permanent focus loss with the article still paused
        // in place: the system may stop a background service like this one,
        // but the article and its notification stay.
        val detachedOnAir = !host.foreground && ui?.let { it.onAir && !it.ongoing } == true
        // Destroyed while hosting (the system took the service away): nothing
        // on air can be heard any more, so the Narrator stops it. The service's
        // own idle stop has already left the foreground, and a service detached
        // after a permanent focus loss keeps its paused article (the Narrator's
        // paused timeout ends it) — neither reports a loss, so a play racing
        // this teardown isn't stopped by it.
        if (host.foreground) {
            host.foreground = false
            narrator.onHostChanged(false)
        }
        lockWatch.stop()
        noisyWatch.listening = false
        scope.cancel()
        mediaSession?.release()
        mediaSession = null
        if (detachedOnAir) {
            // Re-posted without the released media session: a plain
            // notification whose Resume (which brings a new instance up),
            // Stop and swipe-away still reach the article.
            notificationManager?.notify(NOTIFICATION_ID, buildNotification(ui))
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            notificationManager?.cancel(NOTIFICATION_ID)
        }
        super.onDestroy()
    }

    /**
     * Android 14+ (API 34) requires the type argument to match the manifest
     * declaration (mediaPlayback); the 3-arg overload exists since API 29.
     */
    private fun promoteToForeground() {
        val notification = buildNotification(ui)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
        idleCheck?.cancel()
        demotedIdle = false
        host.foreground = true
        narrator.onHostChanged(true)
    }

    /**
     * Play/resume from the notification, the lock screen or a media key. After
     * a permanent focus loss the service left the foreground and must return
     * to it to be heard; if the OS refuses, the Narrator fails the session once
     * its host timeout passes.
     */
    private fun resume() {
        if (!host.foreground) {
            runCatching { promoteToForeground() }
                .onFailure { Log.w(TAG, "Could not return to the foreground", it) }
        }
        narrator.play()
    }

    // -- state → notification, media session, foreground --------------------

    private fun show(state: NarratorState) {
        val next = ServiceUi.render(state, mediaState)
        val wasOnAir = ui?.onAir == true
        ui = next
        noisyWatch.listening = ServiceUi.watchesForUnplug(state)
        mediaState = next.mediaState
        updateMediaSession(next)
        when {
            !next.onAir -> {
                // Stopped or done: the "Speaking…" notification and its live
                // Pause go now; only stopping the service waits for the grace.
                if (wasOnAir) leaveForegroundIfIdle()
                scheduleIdleCheck()
            }
            next.ongoing -> {
                // A read started again right after an idle demotion (Stop,
                // then Play in the reader): back to the foreground.
                if (demotedIdle && !host.foreground) {
                    runCatching { promoteToForeground() }
                        .onFailure { Log.w(TAG, "Could not return to the foreground", it) }
                }
                notificationManager?.notify(NOTIFICATION_ID, buildNotification(next))
            }
            else -> {
                // §6 Q6: another app took the sound for good. Paused in place,
                // out of the foreground, and the notification can be swiped
                // away (its delete intent stops the article).
                if (host.foreground) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    host.foreground = false
                }
                notificationManager?.notify(NOTIFICATION_ID, buildNotification(next))
            }
        }
    }

    /**
     * Nothing on air: leave the foreground and
     * remove the notification at once. The service itself stops after the
     * grace ([scheduleIdleCheck]); a read arriving meanwhile promotes again.
     */
    private fun leaveForegroundIfIdle() {
        if (!host.foreground) return
        if (ServiceUi.render(narrator.state.value, mediaState).onAir) return
        host.foreground = false
        demotedIdle = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager?.cancel(NOTIFICATION_ID)
    }

    /**
     * Stop once nothing is on air,
     * checked after [IDLE_GRACE_MS], so a command sent right behind its start
     * intent (a reader play behind ACTION_HOST) reaches the Narrator first.
     */
    private fun scheduleIdleCheck() {
        idleCheck?.cancel()
        idleCheck = scope.launch {
            delay(IDLE_GRACE_MS)
            if (ServiceUi.render(narrator.state.value, mediaState).onAir) return@launch
            host.foreground = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            notificationManager?.cancel(NOTIFICATION_ID)
            stopSelfResult(lastStartId)
        }
    }

    // -- media session ----------------------------------------------------------

    private fun ensureMediaSession() {
        if (mediaSession != null) return
        val session = MediaSessionCompat(this, "TalkSlate")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = resume()
            override fun onPause() = narrator.pause()
            override fun onStop() = narrator.stop()

            // A headset's play/pause toggle resolves to onPlay for any state
            // but PLAYING (MediaSession's default handling), so while the
            // first audio is still being synthesised it would do nothing.
            // There it means "pause", as it will once audio plays.
            override fun onMediaButtonEvent(mediaButtonEvent: Intent): Boolean {
                val key = IntentCompat.getParcelableExtra(
                    mediaButtonEvent,
                    Intent.EXTRA_KEY_EVENT,
                    KeyEvent::class.java,
                )
                if (key != null && key.action == KeyEvent.ACTION_DOWN &&
                    key.repeatCount == 0 && ServiceUi.playPauseKeyPauses(key.keyCode, mediaState)
                ) {
                    narrator.pause()
                    return true
                }
                return super.onMediaButtonEvent(mediaButtonEvent)
            }

            // Headset / Bluetooth track-skip buttons step the article while it
            // is on air. Shared text has no "next track".
            override fun onSkipToNext() {
                if (ui?.showNext == true) narrator.next()
            }

            override fun onSkipToPrevious() {
                if (ui?.showPrevious == true) narrator.previous()
            }

            override fun onCustomAction(action: String?, extras: Bundle?) {
                if (action == CUSTOM_ACTION_STOP) narrator.stop()
            }
        })
        session.isActive = true
        mediaSession = session
    }

    private fun updateMediaSession(ui: ServiceUi) {
        val session = mediaSession ?: return
        val pb = PlaybackStateCompat.Builder()
            .setActions(ui.actions)
            .setState(ui.mediaState, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
        // Android 13+ builds the shade's media controls from this state, not
        // from the notification's actions, and ACTION_STOP has no button
        // there — Stop only shows as a custom action. Older versions keep
        // using the notification's own Stop (buildNotification).
        if (ui.showStop) {
            pb.addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_ACTION_STOP,
                    getString(R.string.stop),
                    android.R.drawable.ic_menu_close_clear_cancel,
                ).build(),
            )
        }
        session.setPlaybackState(pb.build())
    }

    // -- notification ------------------------------------------------------------

    private fun ensureNotificationChannel() {
        val manager = notificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.reading_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    /**
     * The playback notification, drawn from [ui] (null: before the first
     * state — "Preparing…"). Pause/resume and stop always; previous/next
     * around the pause while the article is on air, and tapping it reopens the
     * article (reader-mode design point 7).
     */
    internal fun buildNotification(ui: ServiceUi?): Notification {
        val stateText = when (ui?.text) {
            ServiceUi.Text.Speaking ->
                if (ui.snippet.isNotBlank() && lockWatch.mayQuote) {
                    getString(R.string.state_speaking_text, ui.snippet)
                } else {
                    getString(R.string.state_speaking)
                }
            ServiceUi.Text.Paused -> getString(R.string.paused)
            ServiceUi.Text.Preparing, null -> getString(R.string.preparing)
        }
        val pauseAction = NotificationCompat.Action(
            android.R.drawable.ic_media_pause,
            getString(R.string.pause),
            servicePendingIntent(ACTION_PAUSE),
        )
        val resumeAction = NotificationCompat.Action(
            android.R.drawable.ic_media_play,
            getString(R.string.resume),
            servicePendingIntent(ACTION_RESUME),
        )
        val stopAction = NotificationCompat.Action(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(R.string.stop),
            servicePendingIntent(ACTION_STOP),
        )
        // Transport order, so the compact view (which takes the first three)
        // reads previous / play-pause / next like every other media
        // notification. Stop trails behind in the expanded view.
        val actions = buildList {
            if (ui?.showPrevious == true) {
                add(
                    NotificationCompat.Action(
                        android.R.drawable.ic_media_previous,
                        getString(R.string.previous),
                        servicePendingIntent(ACTION_READER_PREVIOUS),
                    ),
                )
            }
            add(if (ui?.paused == true) resumeAction else pauseAction)
            if (ui?.showNext == true) {
                add(
                    NotificationCompat.Action(
                        android.R.drawable.ic_media_next,
                        getString(R.string.next),
                        servicePendingIntent(ACTION_READER_NEXT),
                    ),
                )
            }
            add(stopAction)
        }
        val ongoing = ui?.ongoing ?: true
        // The snippet may be private (a shared message), so the notification
        // follows the phone's "hide sensitive content" setting: a locked screen
        // that hides it shows the public version, which never quotes.
        // The lock screen's media player ignores that, hence LockScreenWatch.
        val publicText = if (ui?.text == ServiceUi.Text.Speaking) getString(R.string.state_speaking) else stateText
        val public = playbackBuilder(ui, publicText, actions, ongoing)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        return playbackBuilder(ui, stateText, actions, ongoing).setPublicVersion(public).build()
    }

    private fun playbackBuilder(
        ui: ServiceUi?,
        stateText: String,
        actions: List<NotificationCompat.Action>,
        ongoing: Boolean,
    ): NotificationCompat.Builder {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(stateText)
            .setSmallIcon(R.drawable.ic_stat_talkslate)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        actions.forEach(builder::addAction)
        // Dismissing the notification stops the read: Android 14+ lets
        // the user dismiss a foreground service's notification despite
        // setOngoing. Android 13+ shows this one as the shade's media player
        // instead, and swiping that player away only hides it: SystemUI marks
        // it timed out ("Media carousel swiped away") and tells the app
        // nothing, playing or paused (Pixel 6a, Android 14). It comes back on
        // the next pause/play.
        builder.setDeleteIntent(servicePendingIntent(ACTION_STOP))
        // The notification left after a permanent focus loss may outlive this
        // service (onDestroy), so it clears itself once the Narrator's paused
        // timeout has ended the read.
        if (!ongoing) builder.setTimeoutAfter(PAUSED_NOTIFICATION_TIMEOUT_MS)
        builder.setContentIntent(openApp())
        mediaSession?.sessionToken?.let { token ->
            val compact = IntArray(minOf(COMPACT_ACTIONS, actions.size)) { it }
            builder.setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(*compact),
            )
        }
        return builder
    }

    private fun servicePendingIntent(action: String): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Back to the app, at the text being read. */
    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_SHOW_READING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "PlaybackService"

        private const val CHANNEL_ID = "reading"
        private const val NOTIFICATION_ID = 1

        /** How many actions MediaStyle's collapsed view can show. */
        private const val COMPACT_ACTIONS = 3

        /** The Narrator's paused timeout: a detached notification goes with it. */
        private val PAUSED_NOTIFICATION_TIMEOUT_MS = NarratorConfig().pausedTimeoutMs

        /** How long nothing on air must last before the service stops (see scheduleIdleCheck). */
        private const val IDLE_GRACE_MS = 1_500L

        /** The media session's Stop, as a custom action — see updateMediaSession. */
        internal const val CUSTOM_ACTION_STOP = "app.talkslate.tts.media.STOP"

        const val ACTION_PAUSE: String = "app.talkslate.tts.action.PAUSE"
        const val ACTION_RESUME: String = "app.talkslate.tts.action.RESUME"
        const val ACTION_STOP: String = "app.talkslate.tts.action.STOP"

        /**
         * In-app only: bring the service up as the foreground host of the
         * Narrator's audio (the reader, before a command that plays). Sent
         * with startForegroundService.
         */
        const val ACTION_HOST: String = "app.talkslate.tts.action.HOST"

        /**
         * Step the article from the notification. In-app only — the buttons
         * exist only while the article is on air, and are ignored otherwise.
         */
        const val ACTION_READER_NEXT: String = "app.talkslate.tts.action.READER_NEXT"
        const val ACTION_READER_PREVIOUS: String = "app.talkslate.tts.action.READER_PREVIOUS"


    }
}
