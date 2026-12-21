package com.example.thormobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.example.thormobile.sharedui.JUKEBOXI_EQ_FREQS_HZ
import com.example.thormobile.sharedui.JUKEBOXI_EQ_PRESETS
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiStation
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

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
        const val ACTION_SEEK = "com.example.thormobile.JUKEBOXI_SEEK"
        const val ACTION_VOLUME = "com.example.thormobile.JUKEBOXI_VOLUME"
        const val ACTION_SHUFFLE = "com.example.thormobile.JUKEBOXI_SHUFFLE"
        const val ACTION_REPEAT = "com.example.thormobile.JUKEBOXI_REPEAT"
        const val ACTION_AI_DJ = "com.example.thormobile.JUKEBOXI_AI_DJ"
        const val ACTION_AUTO_LEVEL = "com.example.thormobile.JUKEBOXI_AUTO_LEVEL"
        const val ACTION_EQ_BAND = "com.example.thormobile.JUKEBOXI_EQ_BAND"
        const val ACTION_EQ_PRESET = "com.example.thormobile.JUKEBOXI_EQ_PRESET"

        @Volatile
        private var currentState: JukeboxiPlaybackState = JukeboxiPlaybackState()
        private val listeners = CopyOnWriteArrayList<(JukeboxiPlaybackState) -> Unit>()
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile var activeQueue: List<JukeboxiStation> = emptyList()
        @Volatile var activeIndex: Int = -1
        @Volatile var sovereignToken: String = ""
        @Volatile var cloudUrl: String = "https://api.thegodofthunder.com"
        @Volatile var offlineDirPath: String = ""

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
                    try { l(next) } catch (_: Exception) {}
                }
            }
        }
    }

    private var mediaSession: MediaSession? = null
    private var mediaPlayer: MediaPlayer? = null
    private var djPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val progressTicker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (mp != null) {
                try {
                    if (mp.isPlaying) {
                        val pos = mp.currentPosition.toLong().coerceAtLeast(0L)
                        val dur = mp.duration.toLong().coerceAtLeast(0L)
                        if (pos != currentState.positionMs || dur != currentState.durationMs) {
                            publishState(currentState.copy(positionMs = pos, durationMs = dur))
                        }
                    }
                } catch (_: Exception) {}
            }
            mainHandler.postDelayed(this, 600L)
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pausePlayback("Paused for audio focus")
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try { mediaPlayer?.setVolume(currentState.volume * 0.25f, currentState.volume * 0.25f) } catch (_: Exception) {}
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try { mediaPlayer?.setVolume(currentState.volume, currentState.volume) } catch (_: Exception) {}
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ensureNotificationChannel()
        mediaSession = MediaSession(this, "ThorJukeboxiSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resumePlayback() }
                override fun onPause() { pausePlayback("Paused via car/media control") }
                override fun onSkipToNext() { skipQueue(1) }
                override fun onSkipToPrevious() { skipQueue(-1) }
                override fun onStop() { stopPlaybackAndService() }
            })
            isActive = true
        }
        mainHandler.postDelayed(progressTicker, 600L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_ITEM -> {
                val id = intent.getStringExtra("item_id") ?: ""
                val title = intent.getStringExtra("item_title") ?: "Jukeboxi Stream"
                val sub = intent.getStringExtra("item_subtitle") ?: ""
                val badge = intent.getStringExtra("item_badge") ?: "RADIO"
                val url = intent.getStringExtra("item_url") ?: ""
                val sType = intent.getStringExtra("item_stream_type") ?: "direct_audio"
                val isPrev = intent.getBooleanExtra("item_is_preview", false)
                if (url.isNotBlank()) {
                    startItemWithOptionalAiDj(JukeboxiStation(id, title, sub, badge, url, sType, isPreview = isPrev))
                }
            }
            ACTION_TOGGLE -> if (currentState.isPlaying) pausePlayback("Paused") else resumePlayback()
            ACTION_NEXT -> skipQueue(1)
            ACTION_PREV -> skipQueue(-1)
            ACTION_STOP -> stopPlaybackAndService()
            ACTION_SEEK -> {
                val frac = intent.getFloatExtra("fraction", 0f).coerceIn(0f, 1f)
                val mp = mediaPlayer
                if (mp != null && currentState.durationMs > 0L) {
                    try {
                        val targetMs = (currentState.durationMs * frac).toInt()
                        mp.seekTo(targetMs)
                        publishState(currentState.copy(positionMs = targetMs.toLong()))
                    } catch (_: Exception) {}
                }
            }
            ACTION_VOLUME -> {
                val vol = intent.getFloatExtra("volume", 1.0f).coerceIn(0f, 1f)
                publishState(currentState.copy(volume = vol))
                try { mediaPlayer?.setVolume(vol, vol) } catch (_: Exception) {}
            }
            ACTION_SHUFFLE -> publishState(currentState.copy(shuffleOn = !currentState.shuffleOn))
            ACTION_REPEAT -> {
                val nextMode = when (currentState.repeatMode) {
                    "all" -> "one"
                    "one" -> "off"
                    else -> "all"
                }
                publishState(currentState.copy(repeatMode = nextMode))
            }
            ACTION_AI_DJ -> publishState(currentState.copy(aiDjOn = !currentState.aiDjOn))
            ACTION_AUTO_LEVEL -> {
                val nextOn = !currentState.autoLevelOn
                publishState(currentState.copy(autoLevelOn = nextOn))
                applyDspToSession()
            }
            ACTION_EQ_BAND -> {
                val idx = intent.getIntExtra("band_index", 0).coerceIn(0, 4)
                val db = intent.getIntExtra("gain_db", 0).coerceIn(-10, 10)
                val updated = currentState.eqBandsDb.toMutableList()
                while (updated.size < 5) updated.add(0)
                updated[idx] = db
                publishState(currentState.copy(eqBandsDb = updated, activeEqPreset = "custom"))
                applyDspToSession()
            }
            ACTION_EQ_PRESET -> {
                val name = intent.getStringExtra("preset_name") ?: "flat"
                val bands = JUKEBOXI_EQ_PRESETS[name.lowercase()] ?: listOf(0, 0, 0, 0, 0)
                publishState(currentState.copy(eqBandsDb = bands, activeEqPreset = name.lowercase()))
                applyDspToSession()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacks(progressTicker)
        releasePlayersAndDsp()
        abandonFocus()
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null
        super.onDestroy()
    }

    private fun startItemWithOptionalAiDj(item: JukeboxiStation) {
        releasePlayersAndDsp()
        requestFocus()
        publishState(
            currentState.copy(
                currentId = item.id,
                title = item.name,
                subtitle = item.subtitle,
                sourceBadge = item.badge,
                streamUrl = item.url,
                isPlaying = false,
                isBuffering = true,
                isPreview = item.isPreview,
                positionMs = 0L,
                durationMs = 0L,
                statusNote = if (currentState.aiDjOn && item.streamType == "vault_track") "Michael Caine AI DJ cueing intro..." else "Spinning up audio stream...",
            )
        )
        updateMediaSession(false, true, item.name, item.subtitle)
        promoteForeground()

        if (currentState.aiDjOn && item.streamType == "vault_track" && item.id.isNotBlank()) {
            Thread {
                val wavFile = fetchCaineDjIntroWav(item.id)
                mainHandler.post {
                    if (wavFile != null && currentState.currentId == item.id) {
                        playDjWavThenMain(wavFile, item)
                    } else if (currentState.currentId == item.id) {
                        startStreamNow(item)
                    }
                }
            }.start()
        } else {
            startStreamNow(item)
        }
    }

    private fun fetchCaineDjIntroWav(trackId: String): File? {
        return try {
            val url = "${cloudUrl.trimEnd('/')}/api/music?action=dj_intro&track_id=${URLEncoder.encode(trackId, "UTF-8")}"
            val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 20_000
                setRequestProperty("X-Thor-Key", sovereignToken)
            }
            val code = conn.responseCode
            val body = if (code in 200..299) conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else ""
            conn.disconnect()
            if (body.isBlank()) return null
            val b64 = JSONObject(body).optString("wav_b64", "")
            if (b64.isBlank()) return null
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val tmp = File(cacheDir, "jukeboxi_dj_intro.wav")
            tmp.writeBytes(bytes)
            tmp
        } catch (_: Exception) {
            null
        }
    }

    private fun playDjWavThenMain(wavFile: File, item: JukeboxiStation) {
        try {
            publishState(currentState.copy(statusNote = "Michael Caine AI DJ introducing '${item.name}'..."))
            val dp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(wavFile.absolutePath)
                setOnCompletionListener {
                    try { it.release() } catch (_: Exception) {}
                    djPlayer = null
                    if (currentState.currentId == item.id) startStreamNow(item)
                }
                setOnErrorListener { mp, _, _ ->
                    try { mp.release() } catch (_: Exception) {}
                    djPlayer = null
                    if (currentState.currentId == item.id) startStreamNow(item)
                    true
                }
                prepare()
                start()
            }
            djPlayer = dp
        } catch (_: Exception) {
            startStreamNow(item)
        }
    }

    private fun resolveOfflineFile(trackId: String): File? {
        if (offlineDirPath.isBlank() || trackId.isBlank()) return null
        val clean = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val f = File(offlineDirPath, "$clean.bin")
        return if (f.isFile && f.length() > 1024L) f else null
    }

    private fun startStreamNow(item: JukeboxiStation) {
        try {
            val offlineHit = if (item.streamType == "vault_track") resolveOfflineFile(item.id) else null
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                if (offlineHit != null) {
                    setDataSource(offlineHit.absolutePath)
                } else {
                    val headers = HashMap<String, String>()
                    headers["User-Agent"] = "ThorJukeboxi/2.0"
                    if (item.url.startsWith(cloudUrl.trimEnd('/')) && sovereignToken.isNotBlank()) {
                        headers["X-Thor-Key"] = sovereignToken
                    }
                    setDataSource(this@JukeboxiMediaService, Uri.parse(item.url), headers)
                }
                setVolume(currentState.volume, currentState.volume)
                setOnPreparedListener { player ->
                    try {
                        attachHardwareDsp(player.audioSessionId)
                        player.start()
                        val dur = player.duration.toLong().coerceAtLeast(0L)
                        publishState(
                            currentState.copy(
                                isPlaying = true,
                                isBuffering = false,
                                durationMs = dur,
                                statusNote = if (offlineHit != null) "Playing Offline • Hardware 5-Band EQ Active" else "Hardware 5-Band EQ & Car MediaSession Active",
                            )
                        )
                        updateMediaSession(true, false, item.name, item.subtitle)
                        promoteForeground()
                        if (item.streamType == "vault_track") recordVaultPlayAsync(item.id)
                    } catch (e: Exception) {
                        Log.e(TAG, "Start error: ${e.message}")
                    }
                }
                setOnCompletionListener {
                    when {
                        currentState.repeatMode == "one" -> startStreamNow(item)
                        activeQueue.size > 1 && currentState.repeatMode != "off" -> skipQueue(1)
                        else -> {
                            publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = "Track finished"))
                            updateMediaSession(false, false, item.name, item.subtitle)
                        }
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error what=$what extra=$extra url=${item.url}")
                    publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = "Stream unavailable ($what/$extra) — tap NEXT or another station."))
                    updateMediaSession(false, false, item.name, item.subtitle)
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

    private fun recordVaultPlayAsync(trackId: String) {
        Thread {
            try {
                val u = "${cloudUrl.trimEnd('/')}/api/music?action=record_play&track_id=${URLEncoder.encode(trackId, "UTF-8")}"
                val c = (URI(u).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("X-Thor-Key", sovereignToken)
                }
                c.responseCode
                c.disconnect()
            } catch (_: Exception) {}
        }.start()
    }

    private fun attachHardwareDsp(audioSessionId: Int) {
        releaseDsp()
        try {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
        } catch (_: Throwable) {
            equalizer = null
        }
        try {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId)
        } catch (_: Throwable) {
            loudnessEnhancer = null
        }
        applyDspToSession()
    }

    private fun applyDspToSession() {
        equalizer?.let { eq ->
            try {
                val range = eq.bandLevelRange
                val minMb = range[0].toInt()
                val maxMb = range[1].toInt()
                val numBands = eq.numberOfBands.toInt()
                if (numBands > 0) {
                    JUKEBOXI_EQ_FREQS_HZ.forEachIndexed { idx, hz ->
                        val gainDb = currentState.eqBandsDb.getOrElse(idx) { 0 }
                        val targetMb = (gainDb * 100).coerceIn(minMb, maxMb).toShort()
                        val band = try {
                            eq.getBand(hz * 1000)
                        } catch (_: Throwable) {
                            idx.coerceIn(0, numBands - 1).toShort()
                        }
                        if (band in 0 until numBands) {
                            eq.setBandLevel(band, targetMb)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        loudnessEnhancer?.let { le ->
            try {
                le.setTargetGain(if (currentState.autoLevelOn) 350 else 0)
                le.enabled = currentState.autoLevelOn
            } catch (_: Throwable) {}
        }
    }

    private fun releaseDsp() {
        try { equalizer?.release() } catch (_: Throwable) {}
        try { loudnessEnhancer?.release() } catch (_: Throwable) {}
        equalizer = null
        loudnessEnhancer = null
    }

    private fun pausePlayback(note: String) {
        try { if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause() } catch (_: Exception) {}
        publishState(currentState.copy(isPlaying = false, isBuffering = false, statusNote = note))
        updateMediaSession(false, false, currentState.title, currentState.subtitle)
        promoteForeground()
    }

    private fun resumePlayback() {
        val mp = mediaPlayer
        if (mp != null) {
            try {
                requestFocus()
                mp.start()
                publishState(currentState.copy(isPlaying = true, isBuffering = false, statusNote = "Hardware 5-Band EQ & MediaSession Active"))
                updateMediaSession(true, false, currentState.title, currentState.subtitle)
                promoteForeground()
                return
            } catch (_: Exception) {}
        }
        val q = activeQueue
        if (q.isNotEmpty()) {
            val idx = activeIndex.coerceIn(0, q.lastIndex)
            activeIndex = idx
            startItemWithOptionalAiDj(q[idx])
        }
    }

    private fun skipQueue(delta: Int) {
        val playable = activeQueue.filter { it.streamType == "direct_audio" || it.streamType == "vault_track" || it.streamType == "preview_audio" }
        if (playable.isEmpty()) return
        val curPos = playable.indexOfFirst { it.id == currentState.currentId }.takeIf { it >= 0 } ?: 0
        val nextPos = if (currentState.shuffleOn && playable.size > 1) {
            var r = Random.nextInt(playable.size)
            if (r == curPos) r = (curPos + 1) % playable.size
            r
        } else {
            ((curPos + delta) % playable.size + playable.size) % playable.size
        }
        activeIndex = nextPos
        startItemWithOptionalAiDj(playable[nextPos])
    }

    private fun stopPlaybackAndService() {
        releasePlayersAndDsp()
        abandonFocus()
        publishState(
            currentState.copy(
                currentId = "",
                title = "No Track Spinning",
                subtitle = "Stopped",
                sourceBadge = "STANDBY",
                streamUrl = "",
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                statusNote = "",
            )
        )
        updateMediaSession(false, false, "Jukeboxi", "Stopped")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun releasePlayersAndDsp() {
        releaseDsp()
        try { djPlayer?.stop() } catch (_: Exception) {}
        try { djPlayer?.release() } catch (_: Exception) {}
        djPlayer = null
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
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
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        val stateCode = when {
            isBuffering -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, currentState.positionMs, if (isPlaying) 1.0f else 0.0f)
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
        return PendingIntent.getService(this, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildIconAction(resId: Int, label: String, action: String, reqCode: Int): Notification.Action {
        return Notification.Action.Builder(Icon.createWithResource(this, resId), label, actionPendingIntent(action, reqCode)).build()
    }

    private fun promoteForeground() {
        val openIntent = Intent(this, JukeboxiActivity::class.java).apply {
            putExtra("cloud_url", cloudUrl)
            putExtra("sovereign_token", sovereignToken)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPi = PendingIntent.getActivity(this, 3360, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
            .addAction(buildIconAction(android.R.drawable.ic_media_previous, "Prev", ACTION_PREV, 3361))
            .addAction(buildIconAction(toggleIcon, toggleLabel, ACTION_TOGGLE, 3362))
            .addAction(buildIconAction(android.R.drawable.ic_media_next, "Next", ACTION_NEXT, 3363))
            .addAction(buildIconAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", ACTION_STOP, 3364))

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
