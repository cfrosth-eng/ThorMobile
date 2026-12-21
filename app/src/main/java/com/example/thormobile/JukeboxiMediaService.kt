package com.example.thormobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiStation
import java.util.concurrent.CopyOnWriteArrayList

class JukeboxiMediaService : Service() {

    companion object {
        private const val TAG = "JukeboxiMediaService"
        private const val CHANNEL_ID = "thor_jukeboxi_media"
        private const val NOTIF_ID = 33601

        const val ACTION_PLAY_ITEM = "com.example.thormobile.JUKEBOXI_PLAY_ITEM"
        const val ACTION_TOGGLE = "com.example.thormobile.JUKEBOXI_TOGGLE"
        const val ACTION_NEXT = "com.example.thormobile.JUKEBOXI_NEXT"
        const val ACTION_PREV = "com.example.thormobile.JUKEBOXI_PREV"
        const val ACTION_STOP = "com.example.thormobile.JUKEBOXI_STOP"

        @Volatile
        private var currentState: JukeboxiPlaybackState = JukeboxiPlaybackState()
        private val listeners = CopyOnWriteArrayList<(JukeboxiPlaybackState) -> Unit>()
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        var activeQueue: List<JukeboxiStation> = emptyList()
        @Volatile
        var activeIndex: Int = -1
        @Volatile
        var sovereignToken: String = ""
        @Volatile
        var cloudUrl: String = "https://api.thegodofthunder.com"

        fun snapshotState(): JukeboxiPlaybackState = currentState

        fun addStateListener(l: (JukeboxiPlaybackState) -> Unit) {
            listeners.addIfAbsent(l)
            mainHandler.post { l(currentState) }
        }

        fun removeStateListener(l: (JukeboxiPlaybackState) -> Unit) {
            listeners.remove(l)
        }

        fun publishState(next: JukeboxiPlaybackState) {
            currentState = next
            mainHandler.post {
                for (l in listeners) {
                    try {
                        l(next)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private var mediaSession: MediaSession? = null
    private var mediaPlayer: MediaPlayer? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pausePlayback("Paused for audio focus")
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try { mediaPlayer?.setVolume(0.25f, 0.25f) } catch (_: Exception) {}
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try { mediaPlayer?.setVolume(1.0f, 1.0f) } catch (_: Exception) {}
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ensureNotificationChannel()
        val session = MediaSession(this, "ThorJukeboxiSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resumePlayback() }
                override fun onPause() { pausePlayback("Paused via car/media control") }
                override fun onSkipToNext() { skipQueue(1) }
                override fun onSkipToPrevious() { skipQueue(-1) }
                override fun onStop() { stopPlaybackAndService() }
            })
            isActive = true
        }
        mediaSession = session
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_ITEM -> {
                val id = intent.getStringExtra("item_id") ?: ""
                val title = intent.getStringExtra("item_title") ?: "Jukeboxi Stream"
                val sub = intent.getStringExtra("item_subtitle") ?: ""
                val badge = intent.getStringExtra("item_badge") ?: "RADIO"
                val url = intent.getStringExtra("item_url") ?: ""
                if (url.isNotBlank()) {
                    startStream(JukeboxiStation(id, title, sub, badge, url, "direct_audio"))
                }
            }
            ACTION_TOGGLE -> {
                if (currentState.isPlaying) pausePlayback("Paused") else resumePlayback()
            }
            ACTION_NEXT -> skipQueue(1)
            ACTION_PREV -> skipQueue(-1)
            ACTION_STOP -> stopPlaybackAndService()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releasePlayer()
        abandonFocus()
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null
        super.onDestroy()
    }

    private fun startStream(item: JukeboxiStation) {
        releasePlayer()
        requestFocus()
        publishState(
            JukeboxiPlaybackState(
                currentId = item.id,
                title = item.name,
                subtitle = item.subtitle,
                sourceBadge = item.badge,
                streamUrl = item.url,
                isPlaying = false,
                isBuffering = true,
                statusNote = "Connecting HTTPS audio stream...",
            )
        )
        updateMediaSession(isPlaying = false, isBuffering = true, title = item.name, subtitle = item.subtitle)
        promoteForeground()

        try {
            val headers = HashMap<String, String>()
            headers["User-Agent"] = "ThorJukeboxi/1.0"
            if (item.url.startsWith(cloudUrl.trimEnd('/')) && sovereignToken.isNotBlank()) {
                headers["X-Thor-Key"] = sovereignToken
            }
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(this@JukeboxiMediaService, Uri.parse(item.url), headers)
                setOnPreparedListener { player ->
                    try {
                        player.start()
                        publishState(
                            currentState.copy(
                                isPlaying = true,
                                isBuffering = false,
                                statusNote = "Streaming via MediaSession (Car & Bluetooth controls active)",
                            )
                        )
                        updateMediaSession(isPlaying = true, isBuffering = false, title = item.name, subtitle = item.subtitle)
                        promoteForeground()
                    } catch (e: Exception) {
                        Log.e(TAG, "Start error: ${e.message}")
                    }
                }
                setOnCompletionListener {
                    if (activeQueue.size > 1) {
                        skipQueue(1)
                    } else {
                        publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = "Stream finished"))
                        updateMediaSession(isPlaying = false, isBuffering = false, title = item.name, subtitle = item.subtitle)
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error what=$what extra=$extra url=${item.url}")
                    publishState(
                        currentState.copy(
                            isPlaying = false,
                            isBuffering = false,
                            statusNote = "Stream unavailable (code $what/$extra) — tap another station or NEXT.",
                        )
                    )
                    updateMediaSession(isPlaying = false, isBuffering = false, title = item.name, subtitle = item.subtitle)
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            Log.e(TAG, "Setup error: ${e.message}")
            publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = "Audio error: ${e.message}"))
        }
    }

    private fun pausePlayback(note: String) {
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
        } catch (_: Exception) {}
        publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = note))
        updateMediaSession(isPlaying = false, isBuffering = false, title = currentState.title, subtitle = currentState.subtitle)
        promoteForeground()
    }

    private fun resumePlayback() {
        val mp = mediaPlayer
        if (mp != null) {
            try {
                requestFocus()
                mp.start()
                publishState(currentState.copy(isPlaying = true, isBuffering = false, statusNote = "Streaming via MediaSession"))
                updateMediaSession(isPlaying = true, isBuffering = false, title = currentState.title, subtitle = currentState.subtitle)
                promoteForeground()
                return
            } catch (_: Exception) {}
        }
        val q = activeQueue
        if (q.isNotEmpty()) {
            val idx = activeIndex.coerceIn(0, q.lastIndex)
            activeIndex = idx
            startStream(q[idx])
        }
    }

    private fun skipQueue(delta: Int) {
        val playable = activeQueue.filter { it.streamType == "direct_audio" || it.streamType == "vault_track" }
        if (playable.isEmpty()) return
        val curPos = playable.indexOfFirst { it.id == currentState.currentId }.takeIf { it >= 0 } ?: 0
        val nextPos = ((curPos + delta) % playable.size + playable.size) % playable.size
        activeIndex = nextPos
        startStream(playable[nextPos])
    }

    private fun stopPlaybackAndService() {
        releasePlayer()
        abandonFocus()
        publishState(
            JukeboxiPlaybackState(
                title = "Ready to Tune",
                subtitle = "Stopped",
                sourceBadge = "IDLE",
                isPlaying = false,
                isBuffering = false,
            )
        )
        updateMediaSession(isPlaying = false, isBuffering = false, title = "Jukeboxi", subtitle = "Stopped")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Exception) {}
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusListener)
            }
        } catch (_: Exception) {}
    }

    private fun updateMediaSession(isPlaying: Boolean, isBuffering: Boolean, title: String, subtitle: String) {
        val session = mediaSession ?: return
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_STOP
        val stateCode = when {
            isBuffering -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (isPlaying) 1.0f else 0.0f)
                .build()
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle.ifBlank { "Project Thor Jukeboxi" })
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Jukeboxi Universal Tuner")
                .build()
        )
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Jukeboxi Media Playback", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Car Bluetooth & Lock-Screen Jukeboxi Audio Controls"
                    }
                )
            }
        }
    }

    private fun actionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, JukeboxiMediaService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, reqCode, i, flags)
    }

    private fun promoteForeground() {
        val openIntent = Intent(this, JukeboxiActivity::class.java).apply {
            putExtra("cloud_url", cloudUrl)
            putExtra("sovereign_token", sovereignToken)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPi = PendingIntent.getActivity(
            this, 3360, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val toggleLabel = if (currentState.isPlaying) "Pause" else "Play"
        val toggleIcon = if (currentState.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

        builder
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(currentState.title)
            .setContentText(currentState.subtitle.ifBlank { "Jukeboxi Universal Tuner" })
            .setContentIntent(contentPi)
            .setOngoing(currentState.isPlaying || currentState.isBuffering)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Prev", actionPendingIntent(ACTION_PREV, 3361)).build())
            .addAction(Notification.Action.Builder(toggleIcon, toggleLabel, actionPendingIntent(ACTION_TOGGLE, 3362)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", actionPendingIntent(ACTION_NEXT, 3363)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", actionPendingIntent(ACTION_STOP, 3364)).build())

        mediaSession?.let { sess ->
            builder.style = Notification.MediaStyle()
                .setMediaSession(sess.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
        }
        val notif = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}
