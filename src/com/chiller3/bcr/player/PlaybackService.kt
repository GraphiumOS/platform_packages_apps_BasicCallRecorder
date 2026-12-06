package com.chiller3.bcr.player

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.IBinder
import android.util.Log
import com.chiller3.bcr.MainActivity
import com.chiller3.bcr.Notifications

/**
 * Plays recordings with the platform MediaPlayer and MediaSession (the Android Studio build used
 * AndroidX Media3, which AOSP doesn't have). MainActivity binds to it; it is started, and in the
 * foreground, only while a recording is loaded.
 */
class PlaybackService : Service() {
    private var player: MediaPlayer? = null
    private var prepared = false
    private lateinit var notifications: Notifications
    private var currentRecording: Recording? = null
    private var playlist: List<Recording> = emptyList()
    private var playbackSpeed = 1.0f
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private lateinit var mediaSession: MediaSession
    private var inForeground = false

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Paused for a transient audio focus loss: resume when focus comes back. */
    private var resumeOnFocusGain = false

    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        resumeOnFocusGain = false
                        togglePlayback(forcePause = true)
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        // Speech: pause rather than duck, so that nothing is missed.
                        resumeOnFocusGain = isPlaying()
                        togglePlayback(forcePause = true)
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        if (resumeOnFocusGain) togglePlayback(forcePlay = true)
                        resumeOnFocusGain = false
                    }
                }
            }
            .build()
    }

    /** Headphones unplugged or Bluetooth disconnected: pause instead of playing aloud. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                togglePlayback(forcePause = true)
            }
        }
    }

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    private val binder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        notifications = Notifications(this)
        mediaSession = MediaSession(this, TAG).apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = togglePlayback(forcePlay = true)
                override fun onPause() = togglePlayback(forcePause = true)
                override fun onStop() = stopPlayback()
                override fun onSkipToNext() = skipNext()
                override fun onSkipToPrevious() = skipPrevious()
                override fun onSeekTo(pos: Long) = seekTo(pos)
                override fun onFastForward() = fastForward()
                override fun onRewind() = rewind()
            })
        }
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayback()
            ACTION_STOP -> stopPlayback()
            ACTION_NEXT -> skipNext()
            ACTION_PREVIOUS -> skipPrevious()
            ACTION_REWIND -> rewind()
            ACTION_FF -> fastForward()
            else -> updateNotification()
        }
        if (currentRecording == null) {
            // A notification action after playback ended.
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun notifyStateChanged() {
        updatePlaybackState()
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    fun play(recording: Recording, playlist: List<Recording> = emptyList()) {
        if (playlist.isNotEmpty()) {
            this.playlist = playlist
        }

        if (currentRecording?.uri == recording.uri && player != null) {
            togglePlayback(forcePlay = true)
            return
        }

        releasePlayer()
        currentRecording = recording
        // Started, so that playback continues when MainActivity unbinds.
        startService(Intent(this, PlaybackService::class.java))

        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(this, recording.uri)
            mp.setOnPreparedListener {
                prepared = true
                updateMetadata()
                togglePlayback(forcePlay = true)
            }
            mp.setOnCompletionListener {
                // Stay on the recording, at its start, ready to play again.
                abandonFocus()
                it.seekTo(0)
                updateNotification()
                notifyStateChanged()
            }
            mp.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error: $what, $extra")
                stopPlayback()
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "Can't play the recording", e)
            stopPlayback()
            return
        }
        updateMetadata()
        updateNotification()
        notifyStateChanged()
    }

    fun skipNext() {
        val currentIndex = playlist.indexOfFirst { it.uri == currentRecording?.uri }
        if (currentIndex != -1 && currentIndex < playlist.size - 1) {
            play(playlist[currentIndex + 1], playlist)
        } else {
            stopPlayback()
        }
    }

    /** Back to the start of the recording, or to the previous one when already near it. */
    fun skipPrevious() {
        val currentIndex = playlist.indexOfFirst { it.uri == currentRecording?.uri }
        if (getCurrentPosition() > 3000 || currentIndex <= 0) {
            seekTo(0)
        } else {
            play(playlist[currentIndex - 1], playlist)
        }
    }

    fun togglePlayback(forcePlay: Boolean = false, forcePause: Boolean = false) {
        val mp = player ?: return
        if (!prepared) return
        try {
            val play = when {
                forcePlay -> true
                forcePause -> false
                else -> !mp.isPlaying
            }
            if (play && !mp.isPlaying) {
                if (requestFocus()) {
                    mp.start()
                    applySpeed()
                }
            } else if (!play && mp.isPlaying) {
                mp.pause()
            }
            updateNotification()
            notifyStateChanged()
        } catch (e: Exception) {
            Log.e(TAG, "togglePlayback error", e)
        }
    }

    fun stopPlayback() {
        try {
            releasePlayer()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping media player", e)
        } finally {
            currentRecording = null
            mediaSession.isActive = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
            notificationManager.cancel(PLAYBACK_NOTIFICATION_ID)
            notifyStateChanged()
            stopSelf()
        }
    }

    private fun releasePlayer() {
        abandonFocus()
        player?.release()
        player = null
        prepared = false
    }

    fun seekTo(position: Long) {
        if (prepared) player?.seekTo(position.toInt())
        updateNotification()
        notifyStateChanged()
    }

    fun rewind() = seekTo((getCurrentPosition() - 10000).coerceAtLeast(0L))

    fun fastForward() = seekTo((getCurrentPosition() + 10000).coerceAtMost(getDuration()))

    fun setSpeed(speed: Float) {
        playbackSpeed = speed
        applySpeed()
        updateNotification()
        notifyStateChanged()
    }

    /**
     * Only while playing: setting the speed of a paused MediaPlayer starts it. A paused player
     * gets the speed when it starts.
     */
    private fun applySpeed() {
        val mp = player ?: return
        if (prepared && mp.isPlaying) {
            try {
                mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
            } catch (e: Exception) {
                Log.w(TAG, "Can't set speed $playbackSpeed", e)
            }
        }
    }

    fun getSpeed(): Float = playbackSpeed

    fun isPlaying(): Boolean = prepared && player?.isPlaying == true

    fun getCurrentPosition(): Long = if (prepared) player?.currentPosition?.toLong() ?: 0L else 0L

    fun getDuration(): Long = if (prepared) {
        player?.duration?.toLong()?.coerceAtLeast(0L) ?: 0L
    } else {
        currentRecording?.durationMillis ?: 0L
    }

    fun getCurrentRecording(): Recording? = currentRecording

    private fun requestFocus(): Boolean =
        audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    private fun abandonFocus() {
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private fun updateMetadata() {
        val recording = currentRecording ?: return
        mediaSession.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, recording.readableName)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, getDuration())
            .build())
        mediaSession.isActive = true
    }

    private fun updatePlaybackState() {
        val state = when {
            currentRecording == null -> PlaybackState.STATE_STOPPED
            !prepared -> PlaybackState.STATE_BUFFERING
            isPlaying() -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        mediaSession.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                    PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_FAST_FORWARD or
                    PlaybackState.ACTION_REWIND)
            .setState(state, getCurrentPosition(), if (isPlaying()) playbackSpeed else 0f)
            .build())
    }

    private fun serviceIntent(action: String) = PendingIntent.getService(
        this,
        0,
        Intent(applicationContext, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun updateNotification() {
        val recording = currentRecording ?: return

        val activityIntent = Intent(applicationContext, MainActivity::class.java)
        val openAppPendingIntent = PendingIntent.getActivity(this, 0, activityIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val notification: Notification = notifications.createPlaybackNotification(
            recording.readableName,
            isPlaying(),
            serviceIntent(ACTION_PLAY_PAUSE),
            serviceIntent(ACTION_STOP),
            serviceIntent(ACTION_NEXT),
            serviceIntent(ACTION_PREVIOUS),
            serviceIntent(ACTION_REWIND),
            serviceIntent(ACTION_FF),
            mediaSession.sessionToken,
            openAppPendingIntent
        )

        if (isPlaying() || !prepared) {
            startForeground(PLAYBACK_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            inForeground = true
        } else {
            // Paused: keep the notification, but let it be dismissed and the service stopped.
            if (inForeground) {
                stopForeground(STOP_FOREGROUND_DETACH)
                inForeground = false
            }
            notificationManager.notify(PLAYBACK_NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        unregisterReceiver(noisyReceiver)
        releasePlayer()
        mediaSession.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlaybackService"
        const val ACTION_PLAY_PAUSE = "com.chiller3.bcr.player.ACTION_PLAY_PAUSE"
        const val ACTION_STOP = "com.chiller3.bcr.player.ACTION_STOP"
        const val ACTION_NEXT = "com.chiller3.bcr.player.ACTION_NEXT"
        const val ACTION_PREVIOUS = "com.chiller3.bcr.player.ACTION_PREVIOUS"
        const val ACTION_REWIND = "com.chiller3.bcr.player.ACTION_REWIND"
        const val ACTION_FF = "com.chiller3.bcr.player.ACTION_FF"
        const val ACTION_STATE_CHANGED = "com.chiller3.bcr.player.ACTION_STATE_CHANGED"
        const val PLAYBACK_NOTIFICATION_ID = 1002
    }
}
