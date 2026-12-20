package com.example.thormobile

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

class FloatingThorService : Service() {

    companion object {
        private const val TAG = "ThorService"
        private const val TAG_AUDIO = "ThorAudio"
        private const val TAG_WS = "ThorWebSocket"
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "ThorOverlayNoBadgeV2"
        const val ACTION_STOP = "com.example.thormobile.action.STOP"
        const val ACTION_KEEP_ALIVE = "com.example.thormobile.action.KEEP_ALIVE"
        @Volatile var isServiceRunning = false
        @Volatile private var activeInstance: FloatingThorService? = null

        fun isVoiceSessionOpen(): Boolean {
            val inst = activeInstance ?: return false
            synchronized(inst.lock) {
                return inst.socketReady && inst.activeSession != 0 && inst.webSocket != null
            }
        }

        fun sendJsonToActiveBridge(jsonPayload: String): Boolean {
            val inst = activeInstance ?: return false
            synchronized(inst.lock) {
                val ws = inst.webSocket
                if (inst.socketReady && ws != null) {
                    return try {
                        ws.send(jsonPayload)
                    } catch (_: Exception) {
                        false
                    }
                }
            }
            return false
        }
        @Volatile var userRequestedStop = false
        @Volatile var serviceCreatedElapsedMs = 0L
        private const val BRIDGE_URL = "wss://api.thegodofthunder.com"
        private const val TETHER_AUTH_TOKEN = "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"
        // Single-Cloud Architecture (V25.2): Direct connection to primary thor-api only
        // WO-345: Expose token helper to sibling com.example.thormobile services (zero duplicate literals)
        internal fun getCloudAuthToken(): String = TETHER_AUTH_TOKEN
        private const val END_SESSION_TEXT = "END_SESSION"
        private const val END_DRAIN_MAX_MS = 28_000L
        private const val END_DRAIN_TAIL_MS = 850L
        private const val MIC_SETTLE_DELAY_MS = 25L
        private const val ASSET_DIR = "wakeword"
        private const val WAKE_THRESHOLD = 0.8f
        private const val CAPTURE_SAMPLE_RATE = 16000
        private const val CAPTURE_FRAME_BYTES = 1600
        private const val PRE_ROLL_IDLE_MAX_BYTES = 16000 * 2
        private const val PRE_ROLL_CONNECT_MAX_BYTES = 480000 // 15.0s of 16kHz PCM16 speech across valley dips * 2 * 8
        private const val PLAYBACK_SAMPLE_RATE = 24000
        private const val PLAYBACK_SLICE_BYTES = 1920
        private const val CAPTURE_RING_BYTES = CAPTURE_SAMPLE_RATE * 2
        private const val MAX_SEND_QUEUE_BYTES = 1024L * 1024L

        private const val PRE_BUFFER_DELAY_MS = 110L
        private const val OVERLAY_PREFS = "thor_overlay_v2"
        private const val KEY_POS_X = "overlay_pos_x"
        private const val KEY_POS_Y = "overlay_pos_y"
        private const val KEY_BOSS_PHONE = "boss_phone_fallback"

        const val ACTION_THOR_RESUME_MIC = "com.example.thormobile.ACTION_THOR_RESUME_MIC"
        const val ACTION_PAUSE_MIC_FOR_SAGA = "com.example.thormobile.ACTION_PAUSE_MIC_FOR_SAGA"
        const val ACTION_RESUME_MIC_AFTER_SAGA = "com.example.thormobile.ACTION_RESUME_MIC_AFTER_SAGA"
        @Volatile var pausedForSaga: Boolean = false
        @Volatile var canAutoResumeMic: Boolean = false

        private val FLUSH_MARKER: ByteString =
            byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()).toByteString()
    }

    private class PcmChunk(
        val generation: Int,
        val data: ByteArray,
        val enqueueTime: Long = SystemClock.elapsedRealtime()
    )

    /**
     * Animates ONLY the actual painted lightning bolts extracted from image_5.png
     * (core + electric bloom halo) cascading downward in 8 stepped-leader jumps
     * over the 100% undimmed original Mjolnir artwork. Zero fake drawn lines.
     */
    private class ActualArtworkBoltDrawable(
        private val coreBitmap: Bitmap,
        private val haloBitmap: Bitmap
    ) : Drawable() {
        private val haloPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val corePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dstRect = Rect()
        private val steps = 8

        // progress: 0.0f..0.70f (stepped downward cascade along real bolts),
        //           0.70f..0.92f (return-stroke flash across all real forks),
        //           0.92f..1.30f (top-to-bottom tail sweep & fade)
        var strikeProgress: Float = -1f
            set(value) {
                field = value
                invalidateSelf()
            }

        override fun draw(canvas: Canvas) {
            val p = strikeProgress
            if (p < 0f || p > 1.30f) return

            val b = bounds
            if (b.isEmpty) return
            dstRect.set(b)
            val h = b.height()

            if (p <= 0.70f) {
                // Phase 1: Stepped-leader downward cascade along the artwork's actual lightning forks
                val rawNorm = (p / 0.70f).coerceIn(0f, 1f)
                val steppedNorm = ((rawNorm * steps).toInt() + 1).toFloat() / steps.toFloat()
                val frontY = b.top + (h * steppedNorm.coerceIn(0f, 1f)).toInt()
                val leaderBand = (h * 0.24f).toInt().coerceAtLeast(10)
                val leaderTop = (frontY - leaderBand).coerceAtLeast(b.top)

                // Upper trail already ignited
                haloPaint.alpha = 185
                corePaint.alpha = 210
                canvas.save()
                canvas.clipRect(b.left, b.top, b.right, frontY)
                canvas.drawBitmap(haloBitmap, null, dstRect, haloPaint)
                canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                canvas.restore()

                // Blazing downward-moving leading wave tip on the real forks
                haloPaint.alpha = 255
                corePaint.alpha = 255
                canvas.save()
                canvas.clipRect(b.left, leaderTop, b.right, frontY)
                canvas.drawBitmap(haloBitmap, null, dstRect, haloPaint)
                canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                canvas.restore()
            } else if (p <= 0.92f) {
                // Phase 2: Full return-stroke flash along all real lightning bolts in image_5
                val crackle = if (p in 0.78f..0.82f) 0.55f else 1.0f
                haloPaint.alpha = (255 * crackle).toInt()
                corePaint.alpha = (255 * crackle).toInt()
                canvas.drawBitmap(haloBitmap, null, dstRect, haloPaint)
                canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                if (crackle == 1.0f) {
                    canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                }
            } else {
                // Phase 3: Top-to-bottom tail sweep as the surge dissipates into the hammer
                val fadeNorm = ((p - 0.92f) / 0.38f).coerceIn(0f, 1f)
                val tailTopY = b.top + (h * fadeNorm * 0.60f).toInt()
                val alpha = ((1f - fadeNorm) * 255f).toInt().coerceIn(0, 255)
                haloPaint.alpha = alpha
                corePaint.alpha = alpha
                canvas.save()
                canvas.clipRect(b.left, tailTopY, b.right, b.bottom)
                canvas.drawBitmap(haloBitmap, null, dstRect, haloPaint)
                canvas.drawBitmap(coreBitmap, null, dstRect, corePaint)
                canvas.restore()
            }
        }

        override fun setAlpha(alpha: Int) {
            corePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            corePaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    @Volatile private var lastKnownLat: Double? = null
    @Volatile private var lastKnownLon: Double? = null
    @Volatile private var lastKnownSpeedMph: Double = 0.0
    @Volatile private var lastKnownHeading: Double = 0.0

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: View
    private var glowRingView: ImageView? = null
    private var hammerImageView: ImageView? = null
    private var lightningUpperView: ImageView? = null
    private var lightningLowerView: ImageView? = null
    private var badgeCardView: View? = null

    private var artworkBoltDrawable: ActualArtworkBoltDrawable? = null
    private var boltAnimator: ValueAnimator? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var ringRotateAnimator: ObjectAnimator? = null
    private var nextIdleStrikeAt = 0L

    private lateinit var audioManager: AudioManager
    private lateinit var powerGuard: PowerGuard
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var destroyed = false
    @Volatile private var isStandby = false

    private lateinit var db: ThorDatabase
    private lateinit var networkSentinel: NetworkSentinel
    private lateinit var localBrain: ThorLocalBrain
    private val outboxExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var offlineModeActive = false
    @Volatile private var localFirstTurnOnline = false
    @Volatile private var forceCloudHandoffOnce = false
    @Volatile private var pendingCloudHandoffPcm: ByteArray? = null
    @Volatile private var lastSignalPushMs = 0L
    @Volatile private var lastSignalPushKey = ""
    @Volatile private var valleyReconnectAttempts = 0
    @Volatile private var activeConnectionTier = 3 // 3=Cloud, 2=Laptop Tether, 1=Phone Standalone
    private val tierProbeExecutor = Executors.newSingleThreadExecutor()
    private val offlineTurnBuffer = java.io.ByteArrayOutputStream()
    private val currentTurnPcm = java.io.ByteArrayOutputStream()
    @Volatile private var turnSpeechDetected = false
    @Volatile private var turnLastVoiceMs = 0L
    @Volatile private var lastHardwareSpeechActiveMs = 0L
    @Volatile private var socketDroppedDuringTurn = false
    @Volatile private var waitingForCloudBurst = false
    @Volatile private var offlineSpeechDetected = false
    @Volatile private var offlineLastVoiceMs = 0L
    @Volatile private var offlineStartedMs = 0L

    private val lock = Any()
    @Volatile private var activeSession = 0
    @Volatile private var socketReady = false
    private val sessionSeq = AtomicInteger(0)
    private var webSocket: WebSocket? = null
    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private val preRoll = PreRollBuffer()
    @Volatile private var detector: WakeWordDetector? = null
    private var detectorModels: WakeWordModels? = null
    @Volatile private var detectorResetRequested = false

    private val captureToken = AtomicInteger(0)
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    private var aec: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile private var sharedAudioSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE
    @Volatile private var localNoiseFloorRms: Double = 95.0
    @Volatile private var localBargeInStreak: Int = 0

    private var audioTrack: AudioTrack? = null
    private var playbackThread: Thread? = null
    private val playbackQueue = LinkedBlockingQueue<PcmChunk>()
    private val flushGeneration = AtomicInteger(0)
    @Volatile private var lastFailoverTurnId: String = ""
    @Volatile private var lastFailoverSmsAtMs: Long = 0L
    @Volatile private var userSpokeInActiveSession: Boolean = false
    @Volatile private var awaitingThorReply: Boolean = false
    @Volatile private var awaitingReplySinceMs: Long = 0L
    @Volatile private var lastPcmChunkArrivalMs: Long = 0L
    @Volatile private var cellularJitterEwmaMs: Double = 25.0

    @Volatile private var isPlayingAudio = false
    @Volatile private var playbackBusy = false
    @Volatile private var serverSpeechInFlight = false
    @Volatile private var serverSpeechInFlightSinceMs = 0L
    @Volatile private var currentPlaybackRms: Double = 0.0
    @Volatile private var lastPlaybackTime = 0L
    @Volatile private var totalFramesWritten: Long = 0L
    @Volatile private var speechEndFrame: Long = 0L
    // WO-173: Lock-free 2048-bin (~41s @ 480 frames/bin) PCM amplitude ring buffer indexed by AudioTrack.playbackHeadPosition
    private val speechEnvBinFrames = 480L
    private val speechEnvRing = FloatArray(2048)
    @Volatile private var speechPeakRmsEwma: Double = 7800.0
    @Volatile private var playbackStartedAtMs: Long = 0L
    @Volatile private var echoBaselineRms: Double = 260.0
    @Volatile private var lastKnownMusicVol: Int = -1
    @Volatile private var volChangedCooldownUntilMs: Long = 0L
    @Volatile private var lastOutputDevCheckMs: Long = 0L
    @Volatile private var cachedExternalAudioOut: Boolean = false
    @Volatile private var bargeRecordingActive: Boolean = false
    @Volatile private var bargeStartedMs: Long = 0L
    @Volatile private var bargeLastVoiceMs: Long = 0L
    @Volatile private var lastBargeCheckSentMs: Long = 0L
    @Volatile private var ambientCabinNoiseRms: Double = 95.0
    private val bargePcmBuffer = java.io.ByteArrayOutputStream()

    @Volatile private var endingSession = false
    @Volatile private var micSettling = false

    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile private var hasAudioFocus = false
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        Log.d(TAG_AUDIO, "Audio focus changed: $change")
    }

    private val stormTicker = object : Runnable {
        override fun run() {
            if (destroyed) return
            val now = SystemClock.elapsedRealtime()
            val speaking = playbackBusy || remainingHardwareSpeechMs() > 0L || (now - lastHardwareSpeechActiveMs < 350L)
            val micListening = !isStandby && activeSession != 0 && !endingSession && !speaking
            LivingPedestalDirector.updateServiceAudioVisualState(
                isStandby = isStandby,
                sessionActive = (activeSession != 0 || endingSession),
                speakingActive = speaking,
                micListeningActive = micListening
            )
            mainHandler.postDelayed(this, if (speaking || activeSession != 0) 48L else 420L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ObdLinkAutoWatchdog.attachContext(this)
        ObdLinkAutoWatchdog.startAutonomousWatchdog("https://" + "api.thegodofthunder.com")
        VikingPopupOverlayManager.start(this, "https://" + "api.thegodofthunder.com")
        RavenHeraldService.ensureRunning(this)
        isServiceRunning = true
        activeInstance = this
        canAutoResumeMic = !isStandby
        LivingPedestalDirector.speechEnvelopeSupplier = { if (destroyed) 0f else sampleLiveHardwareSpeechEnvelope() }

        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        powerGuard = PowerGuard(this)

        db = ThorDatabase.getDatabase(this)
        networkSentinel = NetworkSentinel(this)
        localBrain = ThorLocalBrain(this)
        networkSentinel.onConnectionRestored = {
            synchronized(lock) {
                if (activeSession != 0) {
                    if (!socketReady && webSocket == null) {
                        openBridgeSocket(activeSession)
                    } else if (socketReady) {
                        flushOutbox()
                    }
                }
            }
            RavenCenterActivity.flushOfflineQueueInBackground(this@FloatingThorService)
            ThorLocalReflexRouter.flushQueuedQuickNotesInBackground(this@FloatingThorService)
            ThorHealthCameraActivity.flushAutoAnalyzeQueueInBackground(this@FloatingThorService)
        }
        networkSentinel.onConnectionLost = {
            var sessToHandover = 0
            synchronized(lock) {
                if (activeSession != 0 && activeConnectionTier == 3 && !offlineModeActive && !destroyed && !isStandby) {
                    socketReady = false
                    socketDroppedDuringTurn = true
                    try { webSocket?.cancel() } catch (_: Exception) {}
                    webSocket = null
                    sessToHandover = activeSession
                }
            }
            if (sessToHandover != 0) {
                Log.w(TAG_WS, "WO-256 Proactive Dead-Zone Handover: fast-failing active session $sessToHandover to Tier 2/1.")
                connectTier2OrTier1Offline(sessToHandover)
            }
        }
        networkSentinel.onSignalChanged = { snap ->
            val nowMs = SystemClock.elapsedRealtime()
            val key = "${snap.state}|${snap.networkType}|${snap.level}|${if (snap.dbm in -150..-30) snap.dbm / 6 else 0}"
            if ((key != lastSignalPushKey && (nowMs - lastSignalPushMs) >= 8000L) || (nowMs - lastSignalPushMs) >= 20000L) {
                lastSignalPushKey = key
                lastSignalPushMs = nowMs
                NetworkSentinel.latestJitterMs = cellularJitterEwmaMs
                synchronized(lock) {
                    if (socketReady && webSocket != null) {
                        try { webSocket?.send(snap.toTelemetryJson().toString()) } catch (_: Exception) {
                            NetworkSentinel.latestSendFailures += 1
                        }
                    }
                }
            }
        }
        networkSentinel.startMonitoring()
        if (networkSentinel.isConnected) {
            RavenCenterActivity.flushOfflineQueueInBackground(this)
        }

        createNotificationChannel()
        try {
            val notification = buildNotification(sessionActive = false, wakeReady = false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cannot enter foreground", e)
            stopSelf()
            return
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val pedestalView = LivingPedestalDirector.createAndAttachPedestalView(this)
        floatingView = pedestalView

        val layoutFlag: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val metrics = resources.displayMetrics
        val touchSlopPx = (10 * metrics.density).toInt().coerceAtLeast(10)
        val defaultX = -(4 * metrics.density).toInt()
        val defaultY = (20 * metrics.density).toInt()
        val posPrefs = getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE)
        val keyPedX = "pedestal_v153_pos_x"
        val keyPedY = "pedestal_v153_pos_y"

        val params = WindowManager.LayoutParams(
            pedestalView.totalWindowWidthPx,
            pedestalView.totalWindowHeightPx,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = defaultX
        params.y = defaultY
        // WO-230 Single-Icon Guard: clear any standalone Raven emblem so strictly ONE icon occupies (-4dp, 20dp)
        VikingPopupOverlayManager.hideLivingRavenEmblem()
        windowManager.addView(floatingView, params)

        applyVisualState()
        loadWakeWordAsync()
        mainHandler.post(stormTicker)

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        var longPressFired = false

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (LivingPedestalDirector.hasUnreadRaven) {
                    VikingPopupOverlayManager.openPendingRavenFromPedestal()
                    return true
                }
                if (!isStandby) {
                    fireArtworkLightningCascade(durationMs = 450L)
                    handleOverlayTap()
                } else {
                    LivingPedestalDirector.pulseMutedRunesFeedback()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isStandby && activeSession != 0) {
                    stopStreamingAudio()
                } else {
                    toggleStandby()
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                longPressFired = true
                shutdownService()
            }
        })

        floatingView.setOnTouchListener { _: View, event: MotionEvent ->
            gestureDetector.onTouchEvent(event)
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    longPressFired = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY

                    if (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx) {
                        isDragging = true
                        params.x = initialX + dx.toInt()
                        params.y = initialY + dy.toInt()
                        windowManager.updateViewLayout(floatingView, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        posPrefs.edit()
                            .putInt(keyPedX, params.x)
                            .putInt(keyPedY, params.y)
                            .apply()
                    }
                }
            }
            true
        }

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                for (location in locationResult.locations) {
                    val lat = location.latitude
                    val lon = location.longitude
                    val spdMph = if (location.hasSpeed()) (location.speed * 2.2369363) else 0.0
                    val hdg = if (location.hasBearing()) location.bearing.toDouble() else 0.0
                    lastKnownLat = lat
                    lastKnownLon = lon
                    lastKnownSpeedMph = spdMph
                    lastKnownHeading = hdg
                    VikingPopupOverlayManager.pushLiveGpsAsync(lat, lon)
                    val sigNow = networkSentinel.currentSnapshot()
                    val payload = org.json.JSONObject()
                        .put("type", "gps_update")
                        .put("lat", lat)
                        .put("lon", lon)
                        .put("speed_mph", Math.round(spdMph * 10.0) / 10.0)
                        .put("heading", Math.round(hdg))
                        .put("signal_state", sigNow.state)
                        .put("network_type", sigNow.networkType)
                        .put("signal_transport", sigNow.transport)
                        .put("signal_level", sigNow.level)
                        .apply { if (sigNow.dbm in -150..-30) put("signal_dbm", sigNow.dbm) }
                        .toString()
                    synchronized(lock) {
                        if (socketReady && webSocket != null) {
                            try {
                                webSocket?.send(payload)
                            } catch (e: Exception) {
                                Log.e(TAG_WS, "Failed to send gps_update", e)
                            }
                        }
                    }
                }
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10000)
                .setMinUpdateDistanceMeters(10f)
                .build()
            fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback!!, Looper.getMainLooper())
            fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    lastKnownLat = loc.latitude
                    lastKnownLon = loc.longitude
                    VikingPopupOverlayManager.pushLiveGpsAsync(loc.latitude, loc.longitude, force = true)
                }
            }
        }

        loadWakeWordAsync()
    }

    /**
     * Keeps image_5.png 100% untouched on hammerImageView, and extracts ONLY the real
     * cyan-white lightning forks from image_5.png into a supercharged core + bloom halo
     * so the artwork's own lightning bolts visibly cascade downward from top to bottom.
     */
    private fun buildActualArtworkLightningLayer() {
        try {
            hammerImageView?.setImageResource(R.drawable.image_5)
            hammerImageView?.alpha = 1.0f

            val src = BitmapFactory.decodeResource(resources, R.drawable.image_5) ?: return
            val w = src.width
            val h = src.height
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)

            val corePixels = IntArray(w * h)
            val haloSeedPixels = IntArray(w * h)

            for (y in 0 until h) {
                val rowOffset = y * w
                for (x in 0 until w) {
                    val idx = rowOffset + x
                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF

                    val cyanExcess = b - (r * 0.58f).toInt()
                    val luma = (r * 0.25f + g * 0.40f + b * 0.35f).toInt()

                    // Strictly match only the real cyan-white lightning forks in image_5.png
                    if (b > 140 && g > 120 && cyanExcess > 42 && luma > 135) {
                        val alpha = ((luma - 125) * 2.5f).toInt().coerceIn(0, 255)
                        // Pure white-hot core on the exact bolt filaments
                        corePixels[idx] = (alpha shl 24) or (255 shl 16) or (255 shl 8) or 255
                        // Electric cyan-blue halo seed around the forks
                        haloSeedPixels[idx] = (alpha shl 24) or (110 shl 16) or (230 shl 8) or 255
                    }
                }
            }

            val coreBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            coreBmp.setPixels(corePixels, 0, w, 0, 0, w, h)

            val haloSeedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            haloSeedBmp.setPixels(haloSeedPixels, 0, w, 0, 0, w, h)

            // Fast downscale-upscale bloom so the real lightning forks expand & glow when struck
            val smallW = (w / 5).coerceAtLeast(16)
            val smallH = (h / 5).coerceAtLeast(16)
            val smallBmp = Bitmap.createScaledBitmap(haloSeedBmp, smallW, smallH, true)
            val haloBmp = Bitmap.createScaledBitmap(smallBmp, w, h, true)

            val drawable = ActualArtworkBoltDrawable(coreBmp, haloBmp)
            artworkBoltDrawable = drawable
            lightningUpperView?.colorFilter = null
            lightningUpperView?.alpha = 1.0f
            lightningUpperView?.setImageDrawable(drawable)
            lightningLowerView?.alpha = 0.0f
        } catch (e: Exception) {
            Log.e(TAG, "Failed building artwork lightning layer", e)
        }
    }

    private fun fireArtworkLightningCascade(durationMs: Long) {
        if (destroyed || isStandby) return
        LivingPedestalDirector.triggerLightningPulse()
    }

    private fun applyVisualState() {
        mainHandler.post {
            if (destroyed) return@post
            val now = SystemClock.elapsedRealtime()
            val speaking = playbackBusy || remainingHardwareSpeechMs() > 0L || (now - lastHardwareSpeechActiveMs < 350L)
            val micListening = !isStandby && activeSession != 0 && !endingSession && !speaking
            LivingPedestalDirector.updateServiceAudioVisualState(
                isStandby = isStandby,
                sessionActive = (activeSession != 0 || endingSession),
                speakingActive = speaking,
                micListeningActive = micListening
            )
        }
    }

    private fun toggleStandby() {
        if (isStandby) {
            isStandby = false
            canAutoResumeMic = true
            mainHandler.post {
                applyVisualState()
                fireArtworkLightningCascade(durationMs = 450L)
                // WO-164: Gold pedestal runes indicate Mic ON (no bottom toast)
            }
            synchronized(lock) { ensureCapture() }
            mainHandler.post { refreshNotification() }
        } else {
            isStandby = true
            canAutoResumeMic = false
            if (awaitingThorReply) {
                VikingPopupOverlayManager.enableFastReplyWatchPoll(this, "https://" + "api.thegodofthunder.com", 45_000L)
            }
            awaitingThorReply = false
            stopStreamingAudio()
            stopCaptureAndReleaseMic()
            mainHandler.post {
                applyVisualState()
                // WO-164: Crimson pedestal runes indicate Mic OFF (no bottom toast)
                refreshNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "com.example.thormobile.DEMO_SILENT_STANDBY") {
            if (!isStandby) toggleStandby()
            VikingPopupOverlayManager.showRavenCard(this, "https://api.thegodofthunder.com", "Huginn Patrol — V4 Polish", "Mic muted in Standby so you can watch in peace, Boss. Double-tap pedestal tomorrow to wake mic.", eventKeyOverride = "RAVEN_V4_${System.currentTimeMillis()}")
            return START_STICKY
        }
        if (intent?.action == "com.example.thormobile.DEMO_SILENT_RAVEN") {
            VikingPopupOverlayManager.showRavenCard(
                context = this,
                serverBaseUrl = "https://api.thegodofthunder.com",
                title = "Huginn Patrol — Fluid V3 Check",
                message = "60fps mesh Raven, continuous C1 spline flight, rich 24k 6:00 funnel drip, and full-bottom growing molten gold pile active in silent mode, Boss.",
                eventKeyOverride = "RAVEN_SILENT_${System.currentTimeMillis()}"
            )
            return START_STICKY
        }
        if (intent?.action == ACTION_PAUSE_MIC_FOR_SAGA) {
            if (!isStandby) {
                pausedForSaga = true
                toggleStandby()
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_RESUME_MIC_AFTER_SAGA) {
            if (pausedForSaga) {
                pausedForSaga = false
                if (isStandby && !userRequestedStop) {
                    toggleStandby()
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_THOR_RESUME_MIC) {
            if (!destroyed && !userRequestedStop && !isStandby && canAutoResumeMic && hasMicPermission()) {
                Log.i(TAG_AUDIO, "WO-139: Autonomous Thor Mic Re-Open triggered to deliver pending reply.")
                if (activeSession == 0) {
                    startSession(keepPreRoll = false)
                } else {
                    synchronized(lock) { endingSession = false }
                    applyVisualState()
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            ThorDisplayShareService.stopSharing(this)
            ThorFlashlightAndLensService.stopRearCamera(this)
            userRequestedStop = true
            canAutoResumeMic = false
            getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).edit().putBoolean("user_stopped", true).apply()
            shutdownService()
            return START_NOT_STICKY
        }
        userRequestedStop = false
        canAutoResumeMic = !isStandby
        getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).edit().putBoolean("user_stopped", false).apply()
        RavenHeraldService.ensureRunning(this)
        VikingPopupOverlayManager.start(this, "https://" + "api.thegodofthunder.com")
        return START_STICKY
    }

    private fun scheduleKeepAliveIfAllowed() {
        val stoppedByUser = userRequestedStop ||
            getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).getBoolean("user_stopped", false)
        val ranLongEnough = (android.os.SystemClock.elapsedRealtime() - serviceCreatedElapsedMs) > 1500L
        if (!stoppedByUser && ranLongEnough && android.provider.Settings.canDrawOverlays(this) && hasMicPermission()) {
            try {
                val keepIntent = Intent(applicationContext, FloatingThorService::class.java).apply {
                    action = ACTION_KEEP_ALIVE
                }
                val pi = PendingIntent.getForegroundService(
                    applicationContext,
                    777,
                    keepIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(android.app.AlarmManager::class.java)
                am?.set(
                    android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + 450L,
                    pi
                )
            } catch (_: Exception) {}
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        scheduleKeepAliveIfAllowed()
        super.onTaskRemoved(rootIntent)
    }

    private fun cancelOverlayNotificationCompletely() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {}
        try {
            val nm = getSystemService(NotificationManager::class.java)
                nm?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    private fun shutdownService() {
        // WO-196 Uber/Lyft Safety Lock: always terminate Display Share & Rear Camera when Floating Thor closes
        try { ThorDisplayShareService.stopSharing(this) } catch (_: Exception) {}
        try { ThorFlashlightAndLensService.stopRearCamera(this) } catch (_: Exception) {}
        val wasAwaiting = awaitingThorReply
        userRequestedStop = true
        canAutoResumeMic = false
        awaitingThorReply = false
        isServiceRunning = false
        if (activeInstance === this) activeInstance = null
        getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).edit().putBoolean("user_stopped", true).apply()
        if (destroyed) {
            cancelOverlayNotificationCompletely()
            RavenHeraldService.ensureRunning(this)
            return
        }
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        stopStreamingAudio()
        mainHandler.removeCallbacksAndMessages(null)
        cancelOverlayNotificationCompletely()
        // Keep zero-mic Silent Raven Herald alive even after long-press shutdown so Ravens always reach Boss!
        RavenHeraldService.ensureRunning(this)
        if (wasAwaiting) {
            VikingPopupOverlayManager.enableFastReplyWatchPoll(this, "https://" + "api.thegodofthunder.com", 45_000L)
        }
        stopSelf()
    }

    private fun resolveContactNameOrNumber(rawAddress: String): String {
        if (rawAddress.isBlank()) return "Unknown"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return rawAddress
        }
        try {
            val uri = android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(rawAddress))
            contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return "$name ($rawAddress)"
                }
            }
        } catch (_: Exception) {}
        return rawAddress
    }

    private fun normalizeDialableSmsNumber(raw: String): String {
        val trimmed = raw.trim()
        val sb = StringBuilder()
        for (ch in trimmed) {
            if (ch.isDigit() || (ch == '+' && sb.isEmpty())) sb.append(ch)
        }
        return sb.toString()
    }

    private fun resolvePhoneNumberFromContactName(nameQuery: String): String {
        val clean = nameQuery.trim()
        if (clean.isEmpty()) return ""
        val hasLetters = clean.any { it.isLetter() }
        if (!hasLetters) {
            val norm = normalizeDialableSmsNumber(clean)
            return if (norm.count { it.isDigit() } >= 7) norm else ""
        }
        if (clean.lowercase() in setOf("boss", "me", "myself", "my phone", "my number")) {
            val savedBoss = getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).getString(KEY_BOSS_PHONE, "") ?: ""
            val normSaved = normalizeDialableSmsNumber(savedBoss)
            if (normSaved.count { it.isDigit() } >= 7) return normSaved
        }
        val embedded = Regex("[+0-9][0-9()\\-\\s.]{6,}").find(clean)?.value
        if (embedded != null) {
            val normEmb = normalizeDialableSmsNumber(embedded)
            if (normEmb.count { it.isDigit() } >= 7) return normEmb
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return ""
        }
        var bestNumber = ""
        try {
            val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val proj = arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                android.provider.ContactsContract.CommonDataKinds.Phone.TYPE
            )
            val sel = "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            contentResolver.query(uri, proj, sel, arrayOf("%$clean%"), null)?.use { c ->
                while (c.moveToNext()) {
                    val candidate = normalizeDialableSmsNumber(c.getString(0) ?: "")
                    val pType = c.getInt(1)
                    if (candidate.count { it.isDigit() } >= 7) {
                        if (bestNumber.isEmpty() || pType == android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) {
                            bestNumber = candidate
                            if (pType == android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) break
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return bestNumber
    }

    // WO-282: Single-pass Android ContactsContract reader (phones, emails, addresses, org, notes, starred)
    private fun readAndroidContactsJson(queryFilter: String = "", starredOnly: Boolean = false, maxResults: Int = 350): org.json.JSONArray {
        val out = org.json.JSONArray()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return out
        }
        val qClean = queryFilter.trim().lowercase()
        val qDigits = qClean.filter { it.isDigit() }
        val qTokens = qClean.split(Regex("\\s+")).filter { it.length >= 2 }

        class ContactAcc(val id: Long, var name: String, var starred: Boolean) {
            val phones = LinkedHashSet<String>()
            val phoneObjs = mutableListOf<Pair<String, String>>()
            val emails = LinkedHashSet<String>()
            val addresses = LinkedHashSet<String>()
            var company: String = ""
            var title: String = ""
            var note: String = ""
        }

        val byId = LinkedHashMap<Long, ContactAcc>()
        try {
            val proj = arrayOf(
                android.provider.ContactsContract.Data.CONTACT_ID,
                android.provider.ContactsContract.Data.DISPLAY_NAME_PRIMARY,
                android.provider.ContactsContract.Data.STARRED,
                android.provider.ContactsContract.Data.MIMETYPE,
                android.provider.ContactsContract.Data.DATA1,
                android.provider.ContactsContract.Data.DATA2,
                android.provider.ContactsContract.Data.DATA3,
                android.provider.ContactsContract.Data.DATA4
            )
            val sel = "${android.provider.ContactsContract.Data.MIMETYPE} IN (?,?,?,?,?)"
            val selArgs = arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                android.provider.ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE,
                android.provider.ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                android.provider.ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE
            )
            contentResolver.query(
                android.provider.ContactsContract.Data.CONTENT_URI,
                proj,
                sel,
                selArgs,
                "${android.provider.ContactsContract.Data.STARRED} DESC, ${android.provider.ContactsContract.Data.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val cid = c.getLong(0)
                    val disp = (c.getString(1) ?: "").trim()
                    val isStar = c.getInt(2) == 1
                    val mime = c.getString(3) ?: ""
                    val d1 = (c.getString(4) ?: "").trim()
                    val d2 = c.getInt(5)
                    val d3 = (c.getString(6) ?: "").trim()
                    val d4 = (c.getString(7) ?: "").trim()
                    if (starredOnly && !isStar) continue

                    val acc = byId.getOrPut(cid) { ContactAcc(cid, disp, isStar) }
                    if (acc.name.isEmpty() && disp.isNotEmpty()) acc.name = disp
                    if (isStar) acc.starred = true

                    when (mime) {
                        android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                            val norm = normalizeDialableSmsNumber(d1)
                            if (norm.count { it.isDigit() } >= 3 && acc.phones.add(norm)) {
                                val lbl = when (d2) {
                                    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "mobile"
                                    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "home"
                                    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "work"
                                    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MAIN -> "main"
                                    else -> d3.ifBlank { "other" }
                                }
                                acc.phoneObjs.add(Pair(d1, lbl))
                            }
                        }
                        android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> {
                            if (d1.contains("@")) acc.emails.add(d1)
                        }
                        android.provider.ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> {
                            if (d1.isNotEmpty()) acc.addresses.add(d1.replace("\n", ", "))
                        }
                        android.provider.ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> {
                            if (d1.isNotEmpty() && acc.company.isEmpty()) acc.company = d1
                            if (d4.isNotEmpty() && acc.title.isEmpty()) acc.title = d4
                        }
                        android.provider.ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
                            if (d1.isNotEmpty() && acc.note.isEmpty()) acc.note = d1.take(240)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("ThorContacts", "WO-282 ContactsContract read note: ${e.message}")
        }

        for (acc in byId.values) {
            if (acc.name.isEmpty() && acc.phoneObjs.isEmpty() && acc.emails.isEmpty()) continue
            if (qClean.isNotEmpty()) {
                val hay = buildString {
                    append(acc.name.lowercase()).append(' ')
                    append(acc.company.lowercase()).append(' ')
                    append(acc.title.lowercase()).append(' ')
                    append(acc.note.lowercase()).append(' ')
                    acc.emails.forEach { append(it.lowercase()).append(' ') }
                    acc.addresses.forEach { append(it.lowercase()).append(' ') }
                    acc.phoneObjs.forEach { append(it.first.lowercase()).append(' ') }
                }
                val digitHit = qDigits.length >= 4 && acc.phones.any { p ->
                    val pd = p.filter { it.isDigit() }
                    pd.contains(qDigits) || (qDigits.length >= 7 && pd.endsWith(qDigits.takeLast(7)))
                }
                val textHit = hay.contains(qClean) || (qTokens.isNotEmpty() && qTokens.all { hay.contains(it) })
                if (!textHit && !digitHit) continue
            }
            val phonesArr = org.json.JSONArray()
            for ((num, lbl) in acc.phoneObjs.take(5)) {
                phonesArr.put(org.json.JSONObject().put("number", num).put("label", lbl))
            }
            val emailsArr = org.json.JSONArray()
            acc.emails.take(4).forEach { emailsArr.put(it) }
            val addrArr = org.json.JSONArray()
            acc.addresses.take(3).forEach { addrArr.put(it) }

            val obj = org.json.JSONObject()
                .put("name", acc.name.ifBlank { acc.phoneObjs.firstOrNull()?.first ?: "Unnamed" })
                .put("starred", acc.starred)
                .put("phones", phonesArr)
            if (emailsArr.length() > 0) obj.put("emails", emailsArr)
            if (addrArr.length() > 0) obj.put("addresses", addrArr)
            if (acc.company.isNotEmpty()) obj.put("company", acc.company)
            if (acc.title.isNotEmpty()) obj.put("title", acc.title)
            if (acc.note.isNotEmpty()) obj.put("note", acc.note)
            out.put(obj)
            if (out.length() >= maxResults) break
        }
        return out
    }

    private fun readRecentGoogleMessagesJson(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return arr
        }
        try {
            val uri = android.net.Uri.parse("content://sms")
            contentResolver.query(uri, arrayOf("address", "body", "date", "type", "read"), null, null, "date DESC LIMIT 10")?.use { c ->
                val sdf = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US)
                while (c.moveToNext()) {
                    val addr = c.getString(0) ?: ""
                    val body = c.getString(1) ?: ""
                    val dateMs = c.getLong(2)
                    val msgType = c.getInt(3)
                    val isRead = c.getInt(4) == 1
                    val item = org.json.JSONObject()
                        .put("sender", resolveContactNameOrNumber(addr))
                        .put("address", addr)
                        .put("direction", if (msgType == 2) "SENT_BY_BOSS" else "RECEIVED")
                        .put("unread", !isRead && msgType == 1)
                        .put("time", sdf.format(java.util.Date(dateMs)))
                        .put("body", body.take(400))
                    arr.put(item)
                }
            }
        } catch (e: Exception) {
            Log.w("ThorSMS", "Failed reading SMS inbox: ${e.message}")
        }
        return arr
    }

    private fun sendSmsAckToServer(reqId: String, recipientRaw: String, number: String, ok: Boolean, status: String) {
        try {
            val ack = org.json.JSONObject()
                .put("type", "sms_delivery_ack")
                .put("req_id", reqId)
                .put("recipient", recipientRaw)
                .put("number", number)
                .put("ok", ok)
                .put("status", status)
            webSocket?.send(ack.toString())
        } catch (_: Exception) {}
    }

    private fun triggerLocalVoiceOutageFailover(
        ws: WebSocket,
        turnId: String,
        replyText: String,
        bossPhone: String,
        reasonLabel: String,
        allowSmsBackup: Boolean
    ) {
        if (replyText.isBlank() || turnId == lastFailoverTurnId) return
        lastFailoverTurnId = turnId
        Log.w(TAG_AUDIO, "WO-125 Voice Failover triggered ($reasonLabel) for $turnId")

        // 1. Instant Visual Heads-Up Card on screen (Zero extra notification-badge clutter!)
        VikingPopupOverlayManager.showDirectVoiceFailoverCard(
            this@FloatingThorService,
            "https://api.thegodofthunder.com",
            reasonLabel,
            replyText
        )

        // 2. Carrier SMS Backup when screen is off, overlays blocked, or audio pipeline failed (45s cooldown)
        val pm = try { getSystemService(android.os.PowerManager::class.java) } catch (_: Exception) { null }
        val screenOff = pm != null && !pm.isInteractive
        val overlayBlocked = !android.provider.Settings.canDrawOverlays(this)
        val savedPhone = bossPhone.ifBlank {
            getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).getString(KEY_BOSS_PHONE, "") ?: ""
        }
        val nowEl = SystemClock.elapsedRealtime()
        if ((allowSmsBackup || screenOff || overlayBlocked) &&
            savedPhone.count { it.isDigit() } >= 7 &&
            (nowEl - lastFailoverSmsAtMs) >= 45_000L
        ) {
            lastFailoverSmsAtMs = nowEl
            dispatchGoogleMessageSms(savedPhone, "[Thor Voice Backup - $reasonLabel] ${replyText.take(300)}", "failover_$turnId")
        }

        // 3. Closed-Loop Telemetry ACK back to thor-api
        try {
            val curVol = try { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (_: Exception) { -1 }
            ws.send(
                org.json.JSONObject()
                    .put("type", "voice_playback_ack")
                    .put("turn_id", turnId)
                    .put("heard_ok", false)
                    .put("volume", curVol)
                    .put("reason", reasonLabel)
                    .toString()
            )
        } catch (_: Exception) {}
    }

    private fun scheduleVoiceTurnClosedLoopCheck(
        ws: WebSocket,
        sessionAtStart: Int,
        turnId: String,
        replyText: String,
        bossPhone: String
    ) {
        if (bossPhone.count { it.isDigit() } >= 7) {
            getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit().putString(KEY_BOSS_PHONE, bossPhone).apply()
        }
        val curVol = try { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (_: Exception) { 8 }
        val isMuted = curVol <= 0 || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioManager.isStreamMute(AudioManager.STREAM_MUSIC))
        if (isMuted) {
            triggerLocalVoiceOutageFailover(ws, turnId, replyText, bossPhone, "MEDIA VOLUME MUTED", allowSmsBackup = false)
            return
        }
        val genAtStart = flushGeneration.get()
        val framesBase = totalFramesWritten
        val headBase = try { (audioTrack?.playbackHeadPosition?.toLong() ?: 0L) and 0xFFFFFFFFL } catch (_: Exception) { 0L }

        mainHandler.postDelayed({
            if (sessionAtStart != activeSession || destroyed || isStandby) return@postDelayed
            if (genAtStart != flushGeneration.get()) return@postDelayed
            val framesNow = totalFramesWritten
            val headNow = try { (audioTrack?.playbackHeadPosition?.toLong() ?: 0L) and 0xFFFFFFFFL } catch (_: Exception) { 0L }
            val volNow = try { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (_: Exception) { 8 }
            if (volNow <= 0) {
                triggerLocalVoiceOutageFailover(ws, turnId, replyText, bossPhone, "MEDIA VOLUME MUTED", allowSmsBackup = false)
            } else if (framesNow <= framesBase) {
                triggerLocalVoiceOutageFailover(ws, turnId, replyText, bossPhone, "NO AUDIO FRAMES RECEIVED", allowSmsBackup = true)
            } else if (headNow <= headBase && remainingHardwareSpeechMs() > 0L) {
                triggerLocalVoiceOutageFailover(ws, turnId, replyText, bossPhone, "AUDIOTRACK PLAYHEAD STALLED", allowSmsBackup = true)
            } else {
                try {
                    ws.send(
                        org.json.JSONObject()
                            .put("type", "voice_playback_ack")
                            .put("turn_id", turnId)
                            .put("heard_ok", true)
                            .put("volume", volNow)
                            .put("reason", "verified_speaker_advance")
                            .toString()
                    )
                } catch (_: Exception) {}
            }
        }, 3200L)
    }

    private fun dispatchGoogleMessageSms(recipientRaw: String, messageBody: String, reqId: String = "latest") {
        val targetNumber = resolvePhoneNumberFromContactName(recipientRaw)
        if (targetNumber.count { it.isDigit() } < 7 || messageBody.isBlank()) {
            Log.w("ThorSMS", "Cannot send SMS: unresolved contact/number for '$recipientRaw'")
            sendSmsAckToServer(reqId, recipientRaw, targetNumber, false, "contact_not_found")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            try {
                val smsMgr = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    getSystemService(android.telephony.SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    android.telephony.SmsManager.getDefault()
                }
                if (smsMgr != null) {
                    val ackAction = "com.example.thormobile.SMS_ACK_${System.nanoTime()}"
                    val ackDone = java.util.concurrent.atomic.AtomicBoolean(false)
                    val ackReceiver = object : android.content.BroadcastReceiver() {
                        override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                            if (ackDone.compareAndSet(false, true)) {
                                try { unregisterReceiver(this) } catch (_: Exception) {}
                                val sentOk = (resultCode == android.app.Activity.RESULT_OK)
                                val st = if (sentOk) "carrier_radio_sent" else "carrier_radio_error_$resultCode"
                                Log.i("ThorSMS", "Carrier SMS ACK ($targetNumber): $st")
                                sendSmsAckToServer(reqId, recipientRaw, targetNumber, sentOk, st)
                            }
                        }
                    }
                    ContextCompat.registerReceiver(
                        this,
                        ackReceiver,
                        android.content.IntentFilter(ackAction),
                        ContextCompat.RECEIVER_EXPORTED
                    )
                    mainHandler.postDelayed({
                        if (ackDone.compareAndSet(false, true)) {
                            try { unregisterReceiver(ackReceiver) } catch (_: Exception) {}
                        }
                    }, 15_000L)

                    val piFlags = android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    val piIntent = Intent(ackAction).setPackage(packageName)
                    val sentPi = android.app.PendingIntent.getBroadcast(this, (System.nanoTime() and 0x7FFFFFFF).toInt(), piIntent, piFlags)
                    val parts = smsMgr.divideMessage(messageBody)
                    if (parts != null && parts.size > 1) {
                        val sentIntents = java.util.ArrayList<android.app.PendingIntent>(parts.size)
                        for (idx in 0 until parts.size) {
                            if (idx == parts.size - 1 && sentPi != null) {
                                sentIntents.add(sentPi)
                            } else {
                                val noopIntent = Intent("com.example.thormobile.SMS_PART_NOOP_$idx").setPackage(packageName)
                                val noopPi = android.app.PendingIntent.getBroadcast(this, idx + 1000, noopIntent, piFlags)
                                if (noopPi != null) sentIntents.add(noopPi)
                            }
                        }
                        smsMgr.sendMultipartTextMessage(targetNumber, null, parts, sentIntents, null)
                    } else {
                        smsMgr.sendTextMessage(targetNumber, null, messageBody, sentPi, null)
                    }
                    Log.i("ThorSMS", "Dispatched background carrier SMS (${parts?.size ?: 1} part(s)) to $targetNumber")
                    return
                }
            } catch (e: Exception) {
                Log.w("ThorSMS", "Direct SmsManager threw, falling back to composer: ${e.message}")
            }
        }
        try {
            val smsUri = android.net.Uri.parse("smsto:" + android.net.Uri.encode(targetNumber))
            val i = Intent(Intent.ACTION_SENDTO, smsUri).apply {
                putExtra("sms_body", messageBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
            sendSmsAckToServer(reqId, recipientRaw, targetNumber, false, "opened_composer_permission_needed")
        } catch (e: Exception) {
            Log.e("ThorSMS", "SMS composer intent failed", e)
            sendSmsAckToServer(reqId, recipientRaw, targetNumber, false, "sms_failed_${e.javaClass.simpleName}")
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun handleOverlayTap() {
        if (activeSession != 0) {
            if (playbackBusy || playbackQueue.isNotEmpty() || SystemClock.elapsedRealtime() - lastPlaybackTime < 500L) {
                flushPlayback()
                try { webSocket?.send("INTERRUPT") } catch (_: Exception) {}
            } else {
                // WO-164: Silent active listening
            }
        } else if (hasMicPermission()) {
            startSession(keepPreRoll = false)
        } else {
            toast("Microphone permission required")
        }
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    private fun loadWakeWordAsync() {
        Thread({
            try {
                fun asset(name: String): ByteArray = assets.open("$ASSET_DIR/$name").use { it.readBytes() }
                val models = WakeWordModels(
                    asset("melspectrogram.onnx"), asset("embedding_model.onnx"), asset("thor.onnx")
                )
                if (destroyed) {
                    models.close()
                    return@Thread
                }
                detectorModels = models
                detector = WakeWordDetector(models, threshold = WAKE_THRESHOLD)
                if (hasMicPermission() && !isStandby) {
                    synchronized(lock) { ensureCapture() }
                    mainHandler.post { refreshNotification() }
                }
            } catch (e: Exception) {
                if (hasMicPermission() && !isStandby) {
                    synchronized(lock) { ensureCapture() }
                }
            }
        }, "ThorWakeLoad").start()
    }

    private fun startSession(keepPreRoll: Boolean) {
        synchronized(lock) {
            if (activeSession != 0 || destroyed || isStandby || !hasMicPermission()) return
            ensureCapture()
            if (captureThread == null) return
            if (!keepPreRoll) preRoll.clear()
            requestMicAudioFocus()
            startPlayback()
            endingSession = false
            socketReady = false
                offlineModeActive = false
                valleyReconnectAttempts = 0
            turnSpeechDetected = false
            userSpokeInActiveSession = false
            awaitingThorReply = false
            awaitingReplySinceMs = 0L
            lastPcmChunkArrivalMs = 0L
            socketDroppedDuringTurn = false
            waitingForCloudBurst = false
            currentTurnPcm.reset()
            val id = sessionSeq.incrementAndGet()
            activeSession = id
            micSettling = true
            mainHandler.postDelayed({ openBridgeSocket(id) }, MIC_SETTLE_DELAY_MS)
        }
        applyVisualState()
        mainHandler.post {
            fireArtworkLightningCascade(durationMs = 450L)
            refreshNotification()
        }
    }

    private fun enterOfflineLocalSession(id: Int, isLocalFirstOnline: Boolean = false) {
        synchronized(lock) {
            if (id != activeSession || destroyed) return
            micSettling = false
            socketReady = false
            offlineModeActive = true
            localFirstTurnOnline = isLocalFirstOnline
            offlineSpeechDetected = false
            val now = SystemClock.elapsedRealtime()
            offlineStartedMs = now
            offlineLastVoiceMs = now
            offlineTurnBuffer.reset()
            // WO-255 fix: drain pre-roll into offlineTurnBuffer only; complete utterance is saved once to outbox if truly offline
            preRoll.drain { chunk ->
                offlineTurnBuffer.write(chunk, 0, chunk.size)
            }
        }
        Log.i(TAG_AUDIO, "Entered Local Brain session (session=$id, localFirstOnline=$isLocalFirstOnline)")
        mainHandler.post {
            toast(
                if (isLocalFirstOnline) "Local Reflex Mode: On-Device Gemma + Caine listening..."
                else "Tier 1 Offline: Gemma 4 + Michael Caine Voice listening..."
            )
        }
    }

    private fun connectTier2OrTier1Offline(id: Int) {
        tierProbeExecutor.execute {
            if (id != activeSession || destroyed || isStandby) return@execute
            val laptopUrl = ThorTetherDiscovery.discoverLaptopTetherUrl(TETHER_AUTH_TOKEN, 350)
            if (laptopUrl != null) {
                synchronized(lock) {
                    if (id != activeSession || destroyed || isStandby) return@execute
                    micSettling = false
                    activeConnectionTier = 2
                    val req = Request.Builder()
                        .url(laptopUrl)
                        .addHeader("X-Thor-Token", TETHER_AUTH_TOKEN)
                        .build()
                    webSocket = okHttpClient.newWebSocket(req, BridgeListener(id))
                }
                Log.i(TAG_WS, "[WO-210 TIER-2] Auto-tethered to Dell XPS local engine: $laptopUrl")
                mainHandler.post { toast("Tier 2 Tether: Linked to Dell XPS (12B + Michael Caine)") }
            } else {
                activeConnectionTier = 1
                valleyReconnectAttempts = 0
                enterOfflineLocalSession(id)
            }
        }
    }

    private fun openBridgeSocket(id: Int) {
        // WO-210 Seamless 3-Tier Handover:
        // Tier 3 (Cloud) when online -> Tier 2 (Dell XPS USB/Hotspot Tether) -> Tier 1 (Phone Gemma 4 E2B + Michael Caine INT8)
        // WO-258 Opt-In Local-First Reflex Routing (default OFF -> Cloud Tier 3 fast-path)
        val cloudOverride = forceCloudHandoffOnce
        forceCloudHandoffOnce = false
        if (!cloudOverride && ThorLocalReflexRouter.isLocalFirstEnabled(this) && networkSentinel.isConnected) {
            activeConnectionTier = 1
            enterOfflineLocalSession(id, isLocalFirstOnline = true)
            return
        }
        // WO-210 + WO-256 Seamless 3-Tier Handover with Proactive Dead-Zone Fast-Fail:
        if (networkSentinel.shouldFastFailOffline() || valleyReconnectAttempts >= 2) {
            connectTier2OrTier1Offline(id)
            return
        }
        synchronized(lock) {
            if (id != activeSession || destroyed) return
            micSettling = false
            activeConnectionTier = 3
            val targetUrl = BRIDGE_URL
            val request = Request.Builder()
                .url(targetUrl)
                .addHeader("X-Thor-Key", TETHER_AUTH_TOKEN)
                .addHeader("ngrok-skip-browser-warning", "true")
                .build()
            webSocket = okHttpClient.newWebSocket(request, BridgeListener(id))
        }
    }

    private fun stopCaptureAndReleaseMic() {
        var threadToJoin: Thread? = null
        var recordToRelease: AudioRecord? = null
        synchronized(lock) {
            captureToken.incrementAndGet()
            threadToJoin = captureThread
            captureThread = null
            recordToRelease = audioRecord
            audioRecord = null
            preRoll.clear()
            currentTurnPcm.reset()
            turnSpeechDetected = false
        }
        try { threadToJoin?.interrupt() } catch (_: Exception) {}
        releaseCapture(recordToRelease)
        try { powerGuard.releaseWakeLock() } catch (_: Exception) {}
    }

    private fun stopStreamingAudio() {
        var socketToClose: WebSocket? = null
        synchronized(lock) {
            if (activeSession == 0) {
                abandonMicAudioFocus()
                return
            }
            activeSession = 0
            socketReady = false
            endingSession = false
            micSettling = false
            socketToClose = webSocket
            webSocket = null
            preRoll.clear()
            currentTurnPcm.reset()
            turnSpeechDetected = false
            detectorResetRequested = true
            stopPlayback()
            // Immediately release AudioFocus so YouTube / Music resumes playing automatically!
            abandonMicAudioFocus()
        }
        if (isStandby) {
            stopCaptureAndReleaseMic()
        }
        socketToClose?.close(1000, "Client disconnect")
        applyVisualState()
        mainHandler.post { refreshNotification() }
    }

    private fun beginEndDrain(sessionId: Int) {
        synchronized(lock) {
            if (sessionId != activeSession || endingSession) return
            endingSession = true
        }
        val deadline = SystemClock.elapsedRealtime() + END_DRAIN_MAX_MS
        var quietChecks = 0
        mainHandler.post(object : Runnable {
            override fun run() {
                if (sessionId != activeSession || !endingSession) return
                val nowEl = SystemClock.elapsedRealtime()
                val sinceLastChunk = if (lastPcmChunkArrivalMs > 0L) (nowEl - lastPcmChunkArrivalMs) else 9999L
                val quiet = !awaitingThorReply &&
                    playbackQueue.isEmpty() &&
                    !playbackBusy &&
                    remainingHardwareSpeechMs() <= 0L &&
                    sinceLastChunk >= 650L
                quietChecks = if (quiet) quietChecks + 1 else 0
                when {
                    quietChecks >= 6 -> mainHandler.postDelayed({
                        if (sessionId == activeSession && endingSession && !playbackBusy && playbackQueue.isEmpty()) {
                            stopStreamingAudio()
                        }
                    }, END_DRAIN_TAIL_MS)
                    nowEl >= deadline -> stopStreamingAudio()
                    else -> mainHandler.postDelayed(this, 100)
                }
            }
        })
    }

    private fun launchUrlOrYouTubeOnPhone(rawUrl: String, ytVideoId: String = "") {
        var cleanUrl = rawUrl.trim()
        if (cleanUrl.isEmpty() && ytVideoId.isNotBlank()) {
            cleanUrl = "https://www.youtube.com/watch?v=${ytVideoId.trim()}"
        }
        if (cleanUrl.isEmpty()) return
        val isNavUri = cleanUrl.startsWith("google.navigation:", ignoreCase = true) ||
            cleanUrl.contains("maps.google.", ignoreCase = true) ||
            cleanUrl.contains("google.com/maps", ignoreCase = true)
        if (!isNavUri && !cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            cleanUrl = "https://$cleanUrl"
        }
        mainHandler.post {
            if (isNavUri) {
                try {
                    val uriObj = android.net.Uri.parse(cleanUrl)
                    val navUri = if (cleanUrl.startsWith("google.navigation:", ignoreCase = true)) {
                        uriObj
                    } else {
                        val destParam = uriObj.getQueryParameter("daddr")
                            ?: uriObj.getQueryParameter("destination")
                            ?: uriObj.getQueryParameter("q")
                        if (!destParam.isNullOrBlank()) {
                            android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(destParam))
                        } else {
                            uriObj
                        }
                    }
                    val mapIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
                        setPackage("com.google.android.apps.maps")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(mapIntent)
                    Log.i("ThorBridge", "Launched native Google Maps navigation: $navUri")
                    return@post
                } catch (_: Exception) {}
            }
            val isYt = ytVideoId.isNotBlank() ||
                cleanUrl.contains("youtube.com", ignoreCase = true) ||
                cleanUrl.contains("youtu.be", ignoreCase = true)
            if (isYt) {
                try {
                    val ytIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(cleanUrl)).apply {
                        setPackage("com.google.android.youtube")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(ytIntent)
                    Log.i("ThorBridge", "Launched YouTube app: $cleanUrl")
                    return@post
                } catch (_: Exception) {}
            }
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(cleanUrl)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(webIntent)
                Log.i("ThorBridge", "Launched browser URL: $cleanUrl")
            } catch (e: Exception) {
                Log.e("ThorBridge", "Failed to open URL: $cleanUrl", e)
            }
        }
    }

    private inner class BridgeListener(private val sessionId: Int) : WebSocketListener() {
        override fun onOpen(ws: WebSocket, response: Response) {
            synchronized(lock) {
                if (sessionId != activeSession) {
                    ws.close(1000, "Stale session")
                    return
                }
                preRoll.drain { ws.send(it.toByteString(0, it.size)) }
                socketReady = true
                socketDroppedDuringTurn = false
                waitingForCloudBurst = false
                valleyReconnectAttempts = 0
                val lat = lastKnownLat
                val lon = lastKnownLon
                if (lat != null && lon != null) {
                    try {
                        ws.send(
                                org.json.JSONObject()
                                    .put("type", "gps_update")
                                    .put("lat", lat)
                                    .put("lon", lon)
                                    .put("speed_mph", Math.round(lastKnownSpeedMph * 10.0) / 10.0)
                                    .put("heading", Math.round(lastKnownHeading))
                                    .put("sms_recent", readRecentGoogleMessagesJson())
                                    .toString()
                            )
                    } catch (e: Exception) {
                        Log.e(TAG_WS, "Failed to send initial gps_update on connect", e)
                    }
                }
            }
            // WO-313: Force an immediate fresh high-accuracy GPS ping on wake/connect so thor-api always has live location
            if (ContextCompat.checkSelfPermission(this@FloatingThorService, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this@FloatingThorService, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                try {
                    val cts = CancellationTokenSource()
                    fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                        .addOnSuccessListener { freshLoc ->
                            if (freshLoc != null) {
                                val fLat = freshLoc.latitude
                                val fLon = freshLoc.longitude
                                val fSpd = if (freshLoc.hasSpeed()) (freshLoc.speed * 2.2369363) else 0.0
                                val fHdg = if (freshLoc.hasBearing()) freshLoc.bearing.toDouble() else 0.0
                                lastKnownLat = fLat
                                lastKnownLon = fLon
                                lastKnownSpeedMph = fSpd
                                lastKnownHeading = fHdg
                                val sigFresh = networkSentinel.currentSnapshot()
                                val freshPayload = org.json.JSONObject()
                                    .put("type", "gps_update")
                                    .put("lat", fLat)
                                    .put("lon", fLon)
                                    .put("speed_mph", Math.round(fSpd * 10.0) / 10.0)
                                    .put("heading", Math.round(fHdg))
                                    .put("signal_state", sigFresh.state)
                                    .put("network_type", sigFresh.networkType)
                                    .put("signal_transport", sigFresh.transport)
                                    .put("signal_level", sigFresh.level)
                                    .apply { if (sigFresh.dbm in -150..-30) put("signal_dbm", sigFresh.dbm) }
                                    .toString()
                                synchronized(lock) {
                                    if (socketReady && webSocket === ws) {
                                        try {
                                            ws.send(freshPayload)
                                        } catch (e: Exception) {
                                            Log.e(TAG_WS, "Failed to send fresh wake gps_update", e)
                                        }
                                    }
                                }
                            }
                        }
                } catch (e: Exception) {
                    Log.w(TAG_WS, "Immediate wake GPS probe skipped: ${e.message}")
                }
            }
            try {
                ws.send(
                    org.json.JSONObject()
                        .put("type", "phone_hw_state")
                        .put("torch_on", ThorFlashlightAndLensService.isTorchOn)
                        .put("display_share", ThorDisplayShareService.isDisplayShareActive)
                        .put("rear_camera", ThorFlashlightAndLensService.isRearCameraActive)
                        .toString()
                )
            } catch (_: Exception) {}
            try {
                ws.send(networkSentinel.currentSnapshot().toTelemetryJson().toString())
            } catch (_: Exception) {}
            val handoffBytes = pendingCloudHandoffPcm
            if (handoffBytes != null && handoffBytes.isNotEmpty()) {
                pendingCloudHandoffPcm = null
                awaitingThorReply = true
                awaitingReplySinceMs = SystemClock.elapsedRealtime()
                try {
                    var off = 0
                    while (off < handoffBytes.size) {
                        val len = minOf(32000, handoffBytes.size - off)
                        ws.send(handoffBytes.toByteString(off, len))
                        off += len
                    }
                    ws.send("END_OF_TURN")
                    Log.i(TAG_WS, "WO-258 Cloud Handoff burst sent (${handoffBytes.size} PCM bytes).")
                } catch (e: Exception) {
                    Log.e(TAG_WS, "WO-258 Cloud Handoff send failed", e)
                }
            }
            if (ThorFlashlightAndLensService.isRearCameraActive && ThorFlashlightAndLensService.latestCamFrameJson.isNotEmpty()) {
                try { ws.send(ThorFlashlightAndLensService.latestCamFrameJson) } catch (_: Exception) {}
            } else if (ThorDisplayShareService.isDisplayShareActive) {
                if (ThorDisplayShareService.latestFrameJson.isNotEmpty()) {
                    try { ws.send(ThorDisplayShareService.latestFrameJson) } catch (_: Exception) {}
                } else {
                    ThorDisplayShareService.sendImmediateNativeFrame()
                }
            }
            Thread {
                try {
                    val cArr = readAndroidContactsJson(maxResults = 400)
                    if (cArr.length() > 0 && socketReady) {
                        ws.send(
                            org.json.JSONObject()
                                .put("type", "contacts_sync")
                                .put("count", cArr.length())
                                .put("contacts", cArr)
                                .toString()
                        )
                    }
                } catch (_: Exception) {}
            }.start()
            flushOutbox()
        }

        override fun onMessage(ws: WebSocket, text: String) {
            if (sessionId != activeSession) return

            if (text == END_SESSION_TEXT) {
                beginEndDrain(sessionId)
                return
            }

            try {
                val json = org.json.JSONObject(text)
                if (json.optString("action") == "thinking_heartbeat") {
                    valleyReconnectAttempts = 0
                    lastPlaybackTime = SystemClock.elapsedRealtime()
                    mainHandler.post {
                        if (!destroyed && !isStandby && activeSession != 0 && boltAnimator?.isRunning != true) {
                            fireArtworkLightningCascade(durationMs = 360L)
                        }
                    }
                    return
                }
                if (json.optString("action") == "rearm_mic") {
                    synchronized(lock) {
                        if (sessionId == activeSession) {
                            endingSession = false
                            waitingForCloudBurst = false
                        }
                    }
                    if (activeSession == 0 && !destroyed && !isStandby && hasMicPermission()) {
                        startSession(keepPreRoll = true)
                    } else {
                        applyVisualState()
                    }
                    return
                }
                if (json.optString("action") == "request_sms_sync") {
                        try {
                            ws.send(org.json.JSONObject().put("type", "sms_sync").put("messages", readRecentGoogleMessagesJson()).toString())
                        } catch (_: Exception) {}
                    }
                if (json.optString("action") == "contacts_query") {
                    val cReqId = json.optString("req_id", "latest")
                    val cQuery = json.optString("query", "")
                    val cAct = json.optString("action_type", "search").lowercase()
                    val cStarOnly = (cAct == "list_starred")
                    val cLimit = if (cAct == "count") 400 else 25
                    Thread {
                        try {
                            val hasPerm = ContextCompat.checkSelfPermission(this@FloatingThorService, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
                            val matches = if (hasPerm) readAndroidContactsJson(cQuery, starredOnly = cStarOnly, maxResults = cLimit) else org.json.JSONArray()
                            ws.send(
                                org.json.JSONObject()
                                    .put("type", "contacts_result")
                                    .put("req_id", cReqId)
                                    .put("permission_granted", hasPerm)
                                    .put("query", cQuery)
                                    .put("count", matches.length())
                                    .put("contacts", matches)
                                    .toString()
                            )
                        } catch (ce: Exception) {
                            Log.w("ThorContacts", "WO-282 contacts_query reply note: ${ce.message}")
                        }
                    }.start()
                    return
                }
                if (json.optString("action") == "thinking_complete") {
                    lastPlaybackTime = SystemClock.elapsedRealtime()
                    return
                }
                if (json.optString("action") == "speech_complete") {
                    serverSpeechInFlight = false
                    lastPlaybackTime = SystemClock.elapsedRealtime()
                    return
                }
                if (json.optString("action") == "voice_turn_envelope") {
                    awaitingThorReply = false
                    serverSpeechInFlight = true
                    serverSpeechInFlightSinceMs = SystemClock.elapsedRealtime()
                    scheduleVoiceTurnClosedLoopCheck(
                            ws = ws,
                            sessionAtStart = sessionId,
                            turnId = json.optString("turn_id", "vt_${System.currentTimeMillis()}"),
                            replyText = json.optString("reply_text"),
                            bossPhone = json.optString("boss_phone")
                        )
                    }
                    if (json.optString("action") == "voice_turn_server_failed") {
                        triggerLocalVoiceOutageFailover(
                            ws = ws,
                            turnId = json.optString("turn_id", "vt_${System.currentTimeMillis()}"),
                            replyText = json.optString("reply_text"),
                            bossPhone = json.optString("boss_phone"),
                            reasonLabel = "CLOUD TTS OFFLINE",
                            allowSmsBackup = true
                        )
                    }
                    if (json.optString("action") == "raven_card") {
                        VikingPopupOverlayManager.showRavenCard(
                            context = this@FloatingThorService,
                            serverBaseUrl = "https://" + "api.thegodofthunder.com",
                            title = json.optString("title", "Raven Dispatch"),
                            message = json.optString("message", ""),
                            linksJson = json.optJSONArray("links"),
                            eventKeyOverride = json.optString("msg_id", "")
                        )
                    }
                    if (json.optString("action") == "open_url") {
                        launchUrlOrYouTubeOnPhone(
                            rawUrl = json.optString("url", ""),
                            ytVideoId = json.optString("youtube_video_id", "")
                        )
                    }
                    if (json.optString("action") == "upgrade_progress_event") {
                        val directPop = json.optJSONObject("reply_popup")
                        if (directPop != null) {
                            VikingPopupOverlayManager.showRavenCard(
                                context = this@FloatingThorService,
                                serverBaseUrl = "https://" + "api.thegodofthunder.com",
                                title = directPop.optString("title", "Raven Dispatch"),
                                message = directPop.optString("body", ""),
                                linksJson = directPop.optJSONArray("links")
                            )
                        } else {
                            VikingPopupOverlayManager.pollNow(this@FloatingThorService, "https://" + "api.thegodofthunder.com")
                        }
                    }
                    if (json.optString("action") == "request_native_frame_now") {
                    if (ThorFlashlightAndLensService.isRearCameraActive) {
                        ThorFlashlightAndLensService.sendImmediateHighResFrame()
                    } else {
                        ThorDisplayShareService.sendImmediateNativeFrame()
                    }
                }
                if (json.optString("action") == "capture_camera_snapshot") {
                    val pid = json.optString("photo_id", "PHOTO-${System.currentTimeMillis()}")
                    val bNote = json.optString("boss_note", "")
                    val wTorch = json.optBoolean("with_torch", false)
                    mainHandler.post {
                        ThorFlashlightAndLensService.capturePhotoSnapshot(this@FloatingThorService, pid, bNote, wTorch)
                    }
                }
                if (json.optString("action") == "show_visual_memory_card") {
                    VikingPopupOverlayManager.showVisualMemoryPopup(
                        context = this@FloatingThorService,
                        photoId = json.optString("photo_id", ""),
                        title = json.optString("title", "Visual Memory"),
                        summary = json.optString("summary", ""),
                        ocrText = json.optString("ocr_text", ""),
                        timestampEt = json.optString("timestamp_et", ""),
                        jpegB64 = json.optString("jpeg_b64", "")
                    )
                }
                if (json.optString("action") == "rear_camera_control") {
                    val en = json.optBoolean("enable", false)
                    val tr = json.optBoolean("torch", false)
                    mainHandler.post {
                        if (en) ThorFlashlightAndLensService.startRearCamera(this@FloatingThorService, tr)
                        else ThorFlashlightAndLensService.stopRearCamera(this@FloatingThorService)
                    }
                }
                if (json.optString("action") == "screen_watcher_control") {
                    val enableShare = json.optBoolean("enable", false)
                    mainHandler.post {
                        if (enableShare) {
                            if (!ThorDisplayShareService.isDisplayShareActive) {
                                DisplayShareConsentActivity.launchConsent(this@FloatingThorService)
                            }
                        } else {
                            ThorDisplayShareService.stopSharing(this@FloatingThorService)
                        }
                    }
                }
                if (json.optString("action") == "phone_intent") {
                    val intentType = json.optString("intent_type")
                    val label = json.optString("label", "Thor")
                    when (intentType) {
                            "send_sms" -> {
                                val recip = json.optString("recipient")
                                val body = json.optString("message_body")
                                val reqId = json.optString("req_id", "latest")
                                dispatchGoogleMessageSms(recip, body, reqId)
                            }
                            "timer" -> {
                            val secs = json.optInt("seconds", 60)
                            val i = Intent(android.provider.AlarmClock.ACTION_SET_TIMER).apply {
                                putExtra(android.provider.AlarmClock.EXTRA_LENGTH, secs)
                                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
                                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            try { startActivity(i) } catch (e: Exception) { Log.e("ThorBridge", "Timer intent failed", e) }
                        }
                        "alarm" -> {
                            val hr = json.optInt("hour", 7)
                            val min = json.optInt("minute", 0)
                            val i = Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                                putExtra(android.provider.AlarmClock.EXTRA_HOUR, hr)
                                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, min)
                                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
                                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            try { startActivity(i) } catch (e: Exception) { Log.e("ThorBridge", "Alarm intent failed", e) }
                        }
                        "torch_on" -> mainHandler.post { ThorFlashlightAndLensService.setTorch(this@FloatingThorService, true) }
                        "torch_off" -> mainHandler.post { ThorFlashlightAndLensService.setTorch(this@FloatingThorService, false) }
                        "torch_toggle" -> mainHandler.post { ThorFlashlightAndLensService.toggleTorch(this@FloatingThorService) }
                        "rear_camera_on" -> mainHandler.post { ThorFlashlightAndLensService.startRearCamera(this@FloatingThorService, false) }
                        "rear_camera_off" -> mainHandler.post { ThorFlashlightAndLensService.stopRearCamera(this@FloatingThorService) }
                        "display_share_on" -> mainHandler.post { if (!ThorDisplayShareService.isDisplayShareActive) DisplayShareConsentActivity.launchConsent(this@FloatingThorService) }
                        "display_share_off" -> mainHandler.post { ThorDisplayShareService.stopSharing(this@FloatingThorService) }
                        "dial" -> {
                            val num = json.optString("phone_number")
                            if (num.isNotEmpty()) {
                                val i = Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + android.net.Uri.encode(num))).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                try { startActivity(i) } catch (e: Exception) { Log.e("ThorBridge", "Dial intent failed", e) }
                            }
                        }
                    }
                }
                if (json.optString("action") == "launch_maps") {
                    val dest = json.optString("destination")
                    val waypointsRaw = json.optString("waypoints", "").trim()
                    if (dest.isNotEmpty()) {
                        val gmmIntentUri = if (waypointsRaw.isNotEmpty()) {
                            android.net.Uri.parse(
                                "https://www.google.com/maps/dir/?api=1" +
                                "&destination=" + android.net.Uri.encode(dest) +
                                "&waypoints=" + android.net.Uri.encode(waypointsRaw) +
                                "&travelmode=driving&dir_action=navigate"
                            )
                        } else {
                            android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(dest))
                        }

                        val mapIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, gmmIntentUri)
                        mapIntent.setPackage("com.google.android.apps.maps")
                        mapIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

                        try {
                            startActivity(mapIntent)
                            android.util.Log.i("ThorBridge", "Launching Google Maps to: $dest (waypoints=$waypointsRaw)")
                        } catch (e: Exception) {
                            android.util.Log.e("ThorBridge", "Google Maps app not found.", e)
                            val fallbackUri = android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(dest))
                            val fallbackIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, fallbackUri)
                            fallbackIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(fallbackIntent)
                        }
                    }
                }
            } catch (e: Exception) {
            }
        }

        override fun onMessage(ws: WebSocket, bytes: ByteString) {
            if (sessionId != activeSession) return
            if (bytes == FLUSH_MARKER) {
                lastPcmChunkArrivalMs = 0L
                flushPlayback()
            } else {
                awaitingThorReply = false
                val nowArr = SystemClock.elapsedRealtime()
                val prevArr = lastPcmChunkArrivalMs
                lastPcmChunkArrivalMs = nowArr
                if (prevArr > 0L) {
                    val gapMs = nowArr - prevArr
                    if (gapMs in 15L..950L) {
                        val dev = kotlin.math.abs(gapMs.toDouble() - 260.0)
                        cellularJitterEwmaMs = (0.78 * cellularJitterEwmaMs + 0.22 * dev).coerceIn(15.0, 260.0)
                        NetworkSentinel.latestJitterMs = cellularJitterEwmaMs
                    }
                }
                playbackQueue.add(PcmChunk(flushGeneration.get(), bytes.toByteArray()))
            }
        }
        override fun onClosing(ws: WebSocket, code: Int, reason: String) {
            try { ws.close(1000, null) } catch (_: Exception) {}
            if (sessionId == activeSession) {
                synchronized(lock) {
                    socketReady = false
                    if (webSocket === ws) webSocket = null
                }
                if (endingSession || playbackQueue.isNotEmpty() || playbackBusy || remainingHardwareSpeechMs() > 0L) {
                    beginEndDrain(sessionId)
                } else {
                    stopStreamingAudio()
                }
            }
        }
        override fun onClosed(ws: WebSocket, code: Int, reason: String) {
            if (sessionId == activeSession) {
                val stillWaitingOnThor = awaitingThorReply && !endingSession && !userRequestedStop && !isStandby && canAutoResumeMic
                synchronized(lock) {
                    socketReady = false
                    if (webSocket === ws) webSocket = null
                }
                if (stillWaitingOnThor) {
                    Log.w(TAG_WS, "WO-139: Socket closed while Thor was still thinking -> keeping mic open & reconnecting!")
                    VikingPopupOverlayManager.enableFastReplyWatchPoll(
                        this@FloatingThorService,
                        "https://" + "api.thegodofthunder.com",
                        45_000L
                    )
                    mainHandler.postDelayed({
                        if (sessionId == activeSession && !socketReady && !destroyed && !isStandby && !userRequestedStop) {
                            openBridgeSocket(sessionId)
                        }
                    }, 650L)
                } else if (endingSession || playbackQueue.isNotEmpty() || playbackBusy || remainingHardwareSpeechMs() > 0L) {
                    beginEndDrain(sessionId)
                } else {
                    stopStreamingAudio()
                }
            }
        }
        override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                    val wasReady = socketReady
                    Log.w(TAG_WS, "Hill-Hopper WebSocket dip (wasReady=$wasReady, attempts=$valleyReconnectAttempts): ${t.message}")
                    if (sessionId == activeSession && !destroyed && !isStandby) {
                        synchronized(lock) {
                            socketReady = false
                            webSocket = null
                            socketDroppedDuringTurn = true
                            valleyReconnectAttempts += 1
                        }
                        try { ws.cancel() } catch (_: Exception) {}

                        // HILL-HOPPER VALLEY RECOVERY:
                        // Keep activeSession & microphone capture running into preRoll for up to 12 reconnect attempts (~14 seconds)
                        // so when Boss crests the next hill, preRoll bursts the entire uninterrupted sentence to thor-api!
                        val maxRetries = if (activeConnectionTier == 2 || networkSentinel.shouldFastFailOffline()) 0 else if (networkSentinel.isMarginalSignal()) 1 else 2
                        if (valleyReconnectAttempts <= maxRetries) {
                            val retryDelayMs = if (wasReady) 800L else 1100L
                            mainHandler.postDelayed({
                                if (sessionId == activeSession && !socketReady && !offlineModeActive && !destroyed && !isStandby) {
                                    openBridgeSocket(sessionId)
                                }
                            }, retryDelayMs)
                    } else {
                        // Extended connection loss mid-session -> notify Boss via Raven Card & fast-poll for pending resume when signal returns
                        val wasWaitingReply = awaitingThorReply
                        val notifyDrop = wasWaitingReply || userSpokeInActiveSession || socketDroppedDuringTurn
                        valleyReconnectAttempts = 0
                        if (wasWaitingReply) {
                            VikingPopupOverlayManager.enableFastReplyWatchPoll(
                                this@FloatingThorService,
                                "https://" + "api.thegodofthunder.com",
                                120_000L
                            )
                        }
                        if (notifyDrop) {
                            val dropTitle = if (wasWaitingReply) "Thor Still Thinking — Signal Lost" else "Voice Line Interrupted"
                            val dropBody = if (wasWaitingReply) {
                                "Cell signal dropped before Thor finished answering. Thor saved your reply and will automatically re-open the mic & send a Raven as soon as signal returns."
                            } else {
                                "Cloud voice link dropped in weak coverage — switched to local standby. Tap Thor whenever you want to continue."
                            }
                            mainHandler.post {
                                VikingPopupOverlayManager.showRavenCard(
                                    context = this@FloatingThorService,
                                    serverBaseUrl = "https://" + "api.thegodofthunder.com",
                                    title = dropTitle,
                                    message = dropBody,
                                    linksJson = null
                                )
                            }
                        }
                        if (activeConnectionTier == 3) {
                            connectTier2OrTier1Offline(sessionId)
                        } else {
                            activeConnectionTier = 1
                            enterOfflineLocalSession(sessionId)
                        }
                    }
                    }
            }
    }

    private fun flushOutbox() {
        outboxExecutor.execute {
            try {
                val pending = db.outboxDao().getPendingAudio()
                if (pending.isEmpty()) return@execute

                // WO-255 STORAGE AUTO-PURGE GUARD (fixed: filter valid items BEFORE transmitting)
                val nowMs = System.currentTimeMillis()
                // WO-308: 15-minute dead-zone outbox TTL prevents 2-hour-old ghost wakeword replays
                val cutoffMs = nowMs - (15L * 60L * 1000L)
                val keepList = if (pending.size > 20) {
                    for (oldItem in pending.dropLast(20)) {
                        try { db.outboxDao().deleteAudio(oldItem) } catch (_: Exception) {}
                    }
                    pending.takeLast(20)
                } else {
                    pending
                }

                val validToSend = ArrayList<OutboxAudio>()
                for (item in keepList) {
                    if (item.timestamp < cutoffMs || item.audioData.size < 9600) {
                        try { db.outboxDao().deleteAudio(item) } catch (_: Exception) {}
                    } else {
                        validToSend.add(item)
                    }
                }
                if (validToSend.isEmpty()) return@execute

                var targetWs: WebSocket? = null
                synchronized(lock) { targetWs = webSocket }
                if (targetWs == null || !socketReady) return@execute

                val sigSnap = networkSentinel.currentSnapshot()
                Log.i(TAG_WS, "WO-255 Flushing ${validToSend.size} valid offline clip(s) with staleness telemetry...")
                for (audio in validToSend) {
                    val flushAtMs = System.currentTimeMillis()
                    val holdMs = (flushAtMs - audio.timestamp).coerceAtLeast(0L)
                    val ageSec = holdMs / 1000L
                    val metaJson = org.json.JSONObject()
                        .put("type", "outbox_audio_meta")
                        .put("outbox_id", audio.id)
                        .put("recorded_at_ms", audio.timestamp)
                        .put("flushed_at_ms", flushAtMs)
                        .put("buffer_hold_ms", holdMs)
                        .put("age_sec", ageSec)
                        .put("network_type", sigSnap.networkType)
                        .put("signal_state", sigSnap.state)
                        .put("signal_level", sigSnap.level)
                        .apply { if (sigSnap.dbm in -150..-30) put("signal_dbm", sigSnap.dbm) }
                        .toString()
                    targetWs!!.send(metaJson)
                    var off = 0
                    while (off < audio.audioData.size) {
                        val len = minOf(32000, audio.audioData.size - off)
                        targetWs!!.send(audio.audioData.toByteString(off, len))
                        off += len
                    }
                    targetWs!!.send("END_OF_TURN")
                    db.outboxDao().deleteAudio(audio)
                    Log.i(TAG_WS, "WO-255 Flushed outbox id=${audio.id} (age=${ageSec}s, hold=${holdMs}ms, bytes=${audio.audioData.size})")
                }
            } catch (e: Exception) {
                Log.e(TAG_WS, "Error flushing Outbox", e)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestMicAudioFocus() {
        if (hasAudioFocus) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                // WO-231: allow smooth ducking instead of pausing/cutting playback on Uber offer notification pings
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusListener, mainHandler)
                .build()
            audioFocusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
        }
        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    @Suppress("DEPRECATION")
    private fun abandonMicAudioFocus() {
        if (!hasAudioFocus && audioFocusRequest == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            audioManager.abandonAudioFocus(audioFocusListener)
        }
        audioFocusRequest = null
        hasAudioFocus = false
    }

    private fun ensureCapture() {
        if (captureThread != null || destroyed || !hasMicPermission() || isStandby) return
        val record = createAudioRecord() ?: return

        audioRecord = record
        powerGuard.acquireWakeLock()
        val token = captureToken.incrementAndGet()
        val thread = Thread({ captureLoop(token, record) }, "ThorCapture")
        captureThread = thread
        thread.start()
    }

    @Suppress("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = if (minBuffer > 0) maxOf(minBuffer, CAPTURE_RING_BYTES) else CAPTURE_RING_BYTES
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize
            )
        } catch (e: Exception) { return null }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }

        sharedAudioSessionId = record.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(record.audioSessionId)
            aec?.enabled = true
            Log.i(TAG_AUDIO, "Acoustic Echo Canceler natively bound to session ${record.audioSessionId}")
        } else {
            Log.w(TAG_AUDIO, "Acoustic Echo Canceler not available on this device.")
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)
            noiseSuppressor?.enabled = true
            Log.i(TAG_AUDIO, "Hardware NoiseSuppressor natively bound to session ${record.audioSessionId}")
        } else {
            Log.w(TAG_AUDIO, "Hardware NoiseSuppressor not available on this device.")
        }

        return record
    }

    private fun captureLoop(token: Int, record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var failed = false
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                failed = true
                return
            }
            val frame = ByteArray(CAPTURE_FRAME_BYTES)
            val shorts = ShortArray(CAPTURE_FRAME_BYTES / 2)
            var droppedFrames = 0

            while (token == captureToken.get()) {
                val read = record.read(frame, 0, frame.size)
                if (read < 0) {
                    failed = true
                    break
                }
                if (read == 0) continue

                // V26 FULL-DUPLEX HARDWARE AEC +VOCAL-BAND FILTER + SUB-25MS LOCAL BARGE-IN
                var vocalSumSq = 0.0
                val scCount = read / 2
                var prevSample = 0.0
                for (i in 0 until scCount) {
                    val curSample = ((frame[2 * i + 1].toInt() shl 8) or (frame[2 * i].toInt() and 0xFF)).toShort().toDouble()
                    // First-order 300Hz+ vocal high-pass difference filter strips sub-250Hz road/heater hum
                    val hpDiff = curSample - (0.86 * prevSample)
                    prevSample = curSample
                    vocalSumSq += hpDiff * hpDiff
                }
                val vocalRms = if (scCount > 0) kotlin.math.sqrt(vocalSumSq / scCount) else 0.0
                val nowPlaybackMs = SystemClock.elapsedRealtime()
                val curVol = try { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (_: Exception) { 8 }
                val maxVol = try { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) } catch (_: Exception) { 15 }
                val volRatio = curVol.toDouble() / maxVol.toDouble()
                if (lastKnownMusicVol != -1 && curVol != lastKnownMusicVol) {
                    volChangedCooldownUntilMs = nowPlaybackMs + 1000L
                    bargeRecordingActive = false
                    bargePcmBuffer.reset()
                    localBargeInStreak = 0
                }
                lastKnownMusicVol = curVol

                if (nowPlaybackMs - lastOutputDevCheckMs >= 2000L) {
                    lastOutputDevCheckMs = nowPlaybackMs
                    cachedExternalAudioOut = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                                    it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
                            }
                        } else false
                    } catch (_: Exception) { false }
                }

                val remHwMs = remainingHardwareSpeechMs()
                if (playbackBusy || playbackQueue.isNotEmpty() || remHwMs > 0L) {
                    lastHardwareSpeechActiveMs = nowPlaybackMs
                }
                val postPlaybackEchoTailMs = if (cachedExternalAudioOut) 1150L else 680L
                val inPlaybackWindow = playbackBusy || playbackQueue.isNotEmpty() || remHwMs > 0L || (nowPlaybackMs - lastHardwareSpeechActiveMs < postPlaybackEchoTailMs)
                val canBargeNow = playbackQueue.isNotEmpty() || remHwMs > 320L

                if (inPlaybackWindow) {
                    val inCalibOrVolGrace = (nowPlaybackMs < volChangedCooldownUntilMs) || (nowPlaybackMs - playbackStartedAtMs < 420L)
                    // WO-231: raised wet-road/rain cabin spray margin & sustained-voice streak (9 frames / 2.2s cooldown)
                    val bargeTrig = if (cachedExternalAudioOut) {
                        kotlin.math.max(950.0, echoBaselineRms * 2.15 + 420.0)
                    } else {
                        kotlin.math.max(1150.0 + volRatio * 680.0, echoBaselineRms * 2.20 + 480.0)
                    }

                    if (inCalibOrVolGrace || !canBargeNow) {
                        if (inCalibOrVolGrace) {
                            echoBaselineRms = 0.80 * echoBaselineRms + 0.20 * kotlin.math.min(vocalRms, 2600.0)
                        }
                        localBargeInStreak = 0
                    } else if (vocalRms >= bargeTrig) {
                        localBargeInStreak += 1
                        if (localBargeInStreak >= 9 && !bargeRecordingActive && (nowPlaybackMs - lastBargeCheckSentMs) >= 2200L) {
                            bargeRecordingActive = true
                            bargeStartedMs = nowPlaybackMs
                            bargeLastVoiceMs = nowPlaybackMs
                            bargePcmBuffer.reset()
                        }
                        if (bargeRecordingActive) {
                            bargeLastVoiceMs = nowPlaybackMs
                        }
                    } else {
                        localBargeInStreak = 0
                        if (!bargeRecordingActive) {
                            echoBaselineRms = 0.92 * echoBaselineRms + 0.08 * kotlin.math.min(vocalRms, 2400.0)
                        }
                    }

                    if (bargeRecordingActive) {
                        if (bargePcmBuffer.size() < 48000) {
                            bargePcmBuffer.write(frame, 0, read)
                        }
                        val quietSinceBargeVoice = nowPlaybackMs - bargeLastVoiceMs
                        val totalBargeMs = nowPlaybackMs - bargeStartedMs
                        if ((bargePcmBuffer.size() >= 12800 && quietSinceBargeVoice >= 420L) || totalBargeMs >= 1350L) {
                            val clipBytes = bargePcmBuffer.toByteArray()
                            bargeRecordingActive = false
                            bargePcmBuffer.reset()
                            lastBargeCheckSentMs = nowPlaybackMs
                            val wsNow = webSocket
                            if (wsNow != null && socketReady && clipBytes.size >= 12800) {
                                try {
                                    val b64 = android.util.Base64.encodeToString(clipBytes, android.util.Base64.NO_WRAP)
                                    val msgJson = org.json.JSONObject()
                                        .put("type", "barge_in_check")
                                        .put("pcm_b64", b64)
                                        .toString()
                                    wsNow.send(msgJson)
                                } catch (_: Exception) {}
                            }
                        }
                    }

                    synchronized(lock) {
                        preRoll.clear()
                        currentTurnPcm.reset()
                        turnSpeechDetected = false
                    }
                    continue
                } else if (bargeRecordingActive) {
                    bargeRecordingActive = false
                    bargePcmBuffer.reset()
                }

                var target: WebSocket? = null
                var listening = false
                var shouldSaveToOutbox = false

                synchronized(lock) {
                    when {
                        activeSession == 0 -> {
                            preRoll.add(frame.copyOf(read))
                            preRoll.trimTo(PRE_ROLL_IDLE_MAX_BYTES)
                            listening = true
                        }
                        endingSession -> Unit
                        micSettling -> Unit
                        socketReady && networkSentinel.isConnected -> target = webSocket
                        !socketReady && networkSentinel.isConnected -> {
                            preRoll.add(frame.copyOf(read))
                            preRoll.trimTo(PRE_ROLL_CONNECT_MAX_BYTES)
                        }
                        else -> {
                            shouldSaveToOutbox = true
                        }
                    }
                }

                if (activeSession != 0 && !offlineModeActive && !endingSession) {
                    val pcmCopy = frame.copyOf(read)
                    val nowMs = SystemClock.elapsedRealtime()
                    val dynOnsetThresh = kotlin.math.max(210.0, kotlin.math.min(430.0, localNoiseFloorRms + 130.0))
                    val dynSustainThresh = kotlin.math.max(135.0, kotlin.math.min(290.0, localNoiseFloorRms + 65.0))
                    val dynSpeechThresh = if (turnSpeechDetected) dynSustainThresh else dynOnsetThresh
                    if (!inPlaybackWindow && vocalRms >= dynSpeechThresh) {
                        if (!turnSpeechDetected) {
                            turnSpeechDetected = true
                            userSpokeInActiveSession = true
                            currentTurnPcm.reset()
                        }
                        turnLastVoiceMs = nowMs
                    } else if (!turnSpeechDetected && !inPlaybackWindow) {
                        localNoiseFloorRms = (0.92 * localNoiseFloorRms) + (0.08 * kotlin.math.min(vocalRms, 320.0))
                        ambientCabinNoiseRms = (0.90 * ambientCabinNoiseRms) + (0.10 * kotlin.math.min(vocalRms, 1200.0))
                    }
                    // WO-308: Raised to 3.84MB (120s) for uninterrupted storytelling; auto-wiped when turn finishes
                    if (turnSpeechDetected && currentTurnPcm.size() < 3_840_000) {
                        currentTurnPcm.write(pcmCopy, 0, pcmCopy.size)
                    }
                    val turnBytes = currentTurnPcm.size()
                    val requiredSilenceMs = when {
                        turnBytes < 22400 -> 1350L
                        turnBytes <= 160000 -> 1850L
                        else -> 2400L
                    }
                    if (turnSpeechDetected && (nowMs - turnLastVoiceMs) >= requiredSilenceMs && turnBytes >= 9600) {
                        if (target != null && !socketDroppedDuringTurn) {
                            try {
                                val noiseMsg = org.json.JSONObject()
                                    .put("type", "ambient_noise")
                                    .put("noise_rms", Math.round(ambientCabinNoiseRms * 10.0) / 10.0)
                                    .toString()
                                target!!.send(noiseMsg)
                            } catch (_: Exception) {}
                            awaitingThorReply = true
                            awaitingReplySinceMs = nowMs
                            VikingPopupOverlayManager.enableFastReplyWatchPoll(
                                this@FloatingThorService,
                                "https://" + "api.thegodofthunder.com",
                                40_000L
                            )
                            try { target!!.send("END_OF_TURN") } catch (_: Exception) {}
                            turnSpeechDetected = false
                            currentTurnPcm.reset()
                        } else if (!waitingForCloudBurst) {
                            waitingForCloudBurst = true
                            val turnSnapshot = currentTurnPcm.toByteArray()
                            val snapSession = activeSession
                            mainHandler.postDelayed({
                                if (waitingForCloudBurst && snapSession == activeSession && socketReady && !offlineModeActive) {
                                    waitingForCloudBurst = false
                                    socketDroppedDuringTurn = false
                                    awaitingThorReply = true
                                    awaitingReplySinceMs = SystemClock.elapsedRealtime()
                                    try { webSocket?.send(turnSnapshot.toByteString(0, turnSnapshot.size)) } catch (_: Exception) {}
                                    try { webSocket?.send("END_OF_TURN") } catch (_: Exception) {}
                                    turnSpeechDetected = false
                                    currentTurnPcm.reset()
                                } else if (waitingForCloudBurst && snapSession == activeSession && !socketReady && !offlineModeActive) {
                                    waitingForCloudBurst = false
                                    turnSpeechDetected = false
                                    currentTurnPcm.reset()
                                    val ts = System.currentTimeMillis()
                                    outboxExecutor.execute {
                                        try { db.outboxDao().insertAudio(OutboxAudio(timestamp = ts, audioData = turnSnapshot)) } catch (_: Exception) {}
                                    }
                                    offlineModeActive = true
                                    localBrain.processOfflineVoiceTurn(
                                        pcm16kMono = turnSnapshot,
                                        onStartSpeaking = { playbackBusy = true },
                                        onFinishedSpeaking = {
                                            playbackBusy = false
                                            offlineModeActive = false
                                            lastPlaybackTime = SystemClock.elapsedRealtime()
                                            mainHandler.post { stopStreamingAudio() }
                                        }
                                    )
                                }
                            }, 3800L)
                        }
                    }
                }

                if (target != null) {
                    if (target!!.queueSize() <= MAX_SEND_QUEUE_BYTES) {
                        target!!.send(frame.toByteString(0, read))
                    } else {
                        socketDroppedDuringTurn = true
                        droppedFrames++
                        if (droppedFrames % 100 == 1) {
                            Log.w(TAG_AUDIO, "Uplink stalled: send queue over cap, marked turn for burst recovery.")
                        }
                    }
                } else if (shouldSaveToOutbox) {
                    val chunk = frame.copyOf(read)
                    val ts = System.currentTimeMillis()
                    // Per-20ms frame DB spam disabled; complete turn is saved once when utterance completes
                        if (offlineModeActive) {
                            offlineTurnBuffer.write(chunk, 0, chunk.size)
                            var sumSq = 0.0
                            val sampleCount = read / 2
                            for (i in 0 until sampleCount) {
                                val s = ((chunk[2 * i + 1].toInt() shl 8) or (chunk[2 * i].toInt() and 0xFF)).toShort().toDouble()
                                sumSq += s * s
                            }
                            val rms = if (sampleCount > 0) kotlin.math.sqrt(sumSq / sampleCount) else 0.0
                            val now = SystemClock.elapsedRealtime()
                            if (rms > 320.0) {
                                offlineSpeechDetected = true
                                offlineLastVoiceMs = now
                            }
                            val silenceMs = now - offlineLastVoiceMs
                            val totalMs = now - offlineStartedMs
                            if ((offlineSpeechDetected && offlineTurnBuffer.size() >= 16000 && silenceMs >= 1300L) || offlineTurnBuffer.size() >= 384000) {
                                val wasLocalFirstOnline = localFirstTurnOnline
                                val snapSess = activeSession
                                offlineModeActive = false
                                localFirstTurnOnline = false
                                val recordedPcm = offlineTurnBuffer.toByteArray()
                                offlineTurnBuffer.reset()
                                Log.i(TAG_AUDIO, "Dispatching ${recordedPcm.size} PCM bytes to Gemma 4 Local Brain (localFirstOnline=$wasLocalFirstOnline).")
                                if (!wasLocalFirstOnline) {
                                    val recTs = System.currentTimeMillis()
                                    outboxExecutor.execute {
                                        try { db.outboxDao().insertAudio(OutboxAudio(timestamp = recTs, audioData = recordedPcm)) } catch (_: Exception) {}
                                    }
                                }
                                localBrain.processOfflineVoiceTurn(
                                    pcm16kMono = recordedPcm,
                                    onStartSpeaking = {
                                        playbackBusy = true
                                    },
                                    onFinishedSpeaking = {
                                        playbackBusy = false
                                        lastPlaybackTime = SystemClock.elapsedRealtime()
                                        mainHandler.post { stopStreamingAudio() }
                                    },
                                    localFirstOnlineMode = wasLocalFirstOnline,
                                    onCloudHandoffRequested = {
                                        mainHandler.post {
                                            if (snapSess == activeSession && !destroyed && !isStandby) {
                                                pendingCloudHandoffPcm = recordedPcm
                                                forceCloudHandoffOnce = true
                                                toast("Escalating to Sovereign Cloud Thor...")
                                                openBridgeSocket(snapSess)
                                            }
                                        }
                                    }
                                )
                            } else if (!offlineSpeechDetected && totalMs >= 6500L) {
                                offlineModeActive = false
                                offlineTurnBuffer.reset()
                                mainHandler.post { stopStreamingAudio() }
                            }
                        }
                } else if (listening) {
                    runWakeWord(shorts, frame, read)
                }
            }
        } catch (e: Exception) {
            failed = true
        } finally {
            var current = false
            synchronized(lock) {
                if (token == captureToken.get()) {
                    current = true
                    captureThread = null
                    audioRecord = null
                    powerGuard.releaseWakeLock()
                }
            }
            releaseCapture(record)

            if (current && failed && !destroyed && !isStandby) {
                Log.w(TAG_AUDIO, "Microphone preempted. Entering Auto-Standby.")
                mainHandler.post {
                    if (!isStandby) toggleStandby()
                    VikingPopupOverlayManager.showRavenCard(
                        context = this@FloatingThorService,
                        serverBaseUrl = "https://" + "api.thegodofthunder.com",
                        title = "Microphone Paused",
                        message = "Android temporarily claimed the microphone. Double-tap the red Thor ring to wake the mic back up.",
                        linksJson = null
                    )
                }
            }
        }
    }

    private fun runWakeWord(shorts: ShortArray, frame: ByteArray, read: Int) {
        val det = detector ?: return
        if (detectorResetRequested) {
            det.reset()
            detectorResetRequested = false
        }
        val n = read / 2
        for (i in 0 until n) {
            shorts[i] = ((frame[2 * i + 1].toInt() shl 8) or (frame[2 * i].toInt() and 0xFF)).toShort()
        }
        val triggered = try {
            det.process(shorts, n)
        } catch (e: Exception) {
            detector = null
            mainHandler.post { refreshNotification() }
            false
        }
        if (triggered) startSession(keepPreRoll = true)
    }

    private fun releaseCapture(record: AudioRecord?) {
        try { aec?.release()
        try { noiseSuppressor?.release() } catch (_: Exception) {}
        noiseSuppressor = null; aec = null } catch (e: Exception) {}
        try { if (record?.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() } catch (e: Exception) {}
        try { record?.release() } catch (e: Exception) {}
    }

    private fun startPlayback() {
        playbackQueue.clear()
        val minBuffer = AudioTrack.getMinBufferSize(
            PLAYBACK_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val oneSecBytes = PLAYBACK_SAMPLE_RATE * 2
        val bufferSize = if (minBuffer > 0) maxOf(minBuffer * 4, oneSecBytes) else oneSecBytes

        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(PLAYBACK_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
        try {
            if (sharedAudioSessionId > 0) {
                trackBuilder.setSessionId(sharedAudioSessionId)
            }
        } catch (_: Exception) {}
        val track = trackBuilder.build()
        track.play()
        audioTrack = track

        totalFramesWritten = 0L
        speechEndFrame = 0L
        isPlayingAudio = true
        val silenceKeepAlive = ByteArray(960) // 20ms of 24kHz PCM16 post-sentence flush (never injected mid-sentence!)
        var lastRealSpeechWriteMs = 0L
        var awaitingUtterancePrebuffer = true
        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                while (isPlayingAudio) {
                    val chunk = playbackQueue.poll(20, TimeUnit.MILLISECONDS)
                    if (chunk == null) {
                        val remSpeechMs = remainingHardwareSpeechMs()
                        val nowPollMs = SystemClock.elapsedRealtime()
                        val sinceWriteMs = nowPollMs - lastRealSpeechWriteMs
                        val inFlightFresh = serverSpeechInFlight && (nowPollMs - serverSpeechInFlightSinceMs < 90_000L)
                        // WO-308: Never inject silence or reset prebuffer between live clauses while server is streaming!
                        if (lastRealSpeechWriteMs > 0L && (sinceWriteMs < 480L || (inFlightFresh && sinceWriteMs < 2200L))) {
                            if (remSpeechMs <= 0L && playbackQueue.isEmpty()) {
                                currentPlaybackRms = 0.0
                            }
                            continue
                        }
                        if (playbackQueue.isEmpty() && remSpeechMs <= 0L) {
                            playbackBusy = false
                            currentPlaybackRms = 0.0
                            if (!inFlightFresh) {
                                awaitingUtterancePrebuffer = true
                            }
                        }
                        // Only feed keepalive silence when hardware buffer is nearly drained (prevents queued dead-air lag)
                        if (remSpeechMs > 40L || inFlightFresh) {
                            continue
                        }
                        val sw = try { track.write(silenceKeepAlive, 0, silenceKeepAlive.size) } catch (_: Exception) { 0 }
                        if (sw > 0) {
                            val fStart = totalFramesWritten
                            val fEnd = fStart + (sw / 2).toLong()
                            var bIdx = fStart / speechEnvBinFrames
                            val bLast = fEnd / speechEnvBinFrames
                            while (bIdx <= bLast) {
                                speechEnvRing[(bIdx and 2047L).toInt()] = 0f
                                bIdx++
                            }
                            totalFramesWritten = fEnd
                        }
                        continue
                    }
                    if (chunk.generation != flushGeneration.get()) {
                        awaitingUtterancePrebuffer = true
                        continue
                    }

                    if (awaitingUtterancePrebuffer && remainingHardwareSpeechMs() <= 0L) {
                        val adaptiveWaitMs = (90L + (cellularJitterEwmaMs * 0.45).toLong()).coerceIn(90L, 175L)
                        val waitStart = SystemClock.elapsedRealtime()
                        while ((SystemClock.elapsedRealtime() - waitStart) < adaptiveWaitMs &&
                            chunk.generation == flushGeneration.get()
                        ) {
                            var bufferedBytes = chunk.data.size
                            for (qChunk in playbackQueue) {
                                bufferedBytes += qChunk.data.size
                                if (bufferedBytes >= 19200) break
                            }
                            if (bufferedBytes >= 19200) break
                            Thread.sleep(10L)
                        }
                        awaitingUtterancePrebuffer = false
                    }

                    if (!playbackBusy && remainingHardwareSpeechMs() <= 0L) {
                        playbackStartedAtMs = SystemClock.elapsedRealtime()
                    }
                    playbackBusy = true
                    try {
                        var sq = 0.0
                        val nSamp = chunk.data.size / 2
                        for (i in 0 until nSamp step 4) {
                            val s = ((chunk.data[2 * i + 1].toInt() shl 8) or (chunk.data[2 * i].toInt() and 0xFF)).toShort().toDouble()
                            sq += s * s
                        }
                        currentPlaybackRms = if (nSamp > 0) kotlin.math.sqrt(sq / ((nSamp + 3) / 4)) else 0.0
                        var offset = 0
                        while (offset < chunk.data.size && chunk.generation == flushGeneration.get()) {
                            val length = min(PLAYBACK_SLICE_BYTES * 4, chunk.data.size - offset)
                            val written = track.write(chunk.data, offset, length)
                            if (written < 0) break
                            if (written > 0) recordWrittenPcmEnvelope(chunk.data, offset, written, totalFramesWritten)
                            offset += written
                            totalFramesWritten += (written / 2).toLong()
                            speechEndFrame = totalFramesWritten
                            val nowEl = SystemClock.elapsedRealtime()
                            lastPlaybackTime = nowEl
                            lastRealSpeechWriteMs = nowEl
                        }
                    } finally {
                        lastPlaybackTime = SystemClock.elapsedRealtime()
                        if (playbackQueue.isEmpty() && remainingHardwareSpeechMs() <= 0L) {
                            playbackBusy = false
                            currentPlaybackRms = 0.0
                        }
                    }
                }
            } catch (e: InterruptedException) {
            } catch (e: Exception) {}
        }, "ThorPlayback")
        playbackThread = thread
        thread.start()
    }

    private fun recordWrittenPcmEnvelope(pcm: ByteArray, byteOffset: Int, byteCount: Int, startFrame: Long) {
        val totalSamples = byteCount / 2
        if (totalSamples <= 0) return
        var curFrame = startFrame
        val endFrame = startFrame + totalSamples.toLong()
        var sPos = 0
        while (curFrame < endFrame) {
            val binIdx = ((curFrame / speechEnvBinFrames) and 2047L).toInt()
            val isBinStart = (curFrame % speechEnvBinFrames == 0L)
            val nextBoundary = min(endFrame, ((curFrame / speechEnvBinFrames) + 1L) * speechEnvBinFrames)
            val take = (nextBoundary - curFrame).toInt()
            var sumSq = 0.0
            var k = 0
            while (k < take) {
                val bi = byteOffset + (sPos + k) * 2
                val sample = ((pcm[bi + 1].toInt() shl 8) or (pcm[bi].toInt() and 0xFF)).toShort().toDouble()
                sumSq += sample * sample
                k += 2
            }
            val counted = (take + 1) / 2
            val rms = if (counted > 0) kotlin.math.sqrt(sumSq / counted) else 0.0
            if (rms > 1400.0) {
                speechPeakRmsEwma = if (rms > speechPeakRmsEwma) rms else (speechPeakRmsEwma * 0.985 + rms * 0.015).coerceIn(3800.0, 16500.0)
            }
            val floorRms = speechPeakRmsEwma * 0.16
            val spanRms = kotlin.math.max(1800.0, speechPeakRmsEwma * 0.62)
            val lin = if (rms <= floorRms) 0.0 else ((rms - floorRms) / spanRms).coerceIn(0.0, 1.0)
            val norm = (lin * kotlin.math.sqrt(lin)).toFloat()
            speechEnvRing[binIdx] = if (isBinStart) norm else kotlin.math.max(speechEnvRing[binIdx], norm)
            sPos += take
            curFrame = nextBoundary
        }
    }

    private fun sampleLiveHardwareSpeechEnvelope(): Float {
        val track = audioTrack
        val endF = speechEndFrame
        if (track != null && endF > 0L) {
            try {
                val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                if (endF > head) {
                    val bin0 = ((head / speechEnvBinFrames) and 2047L).toInt()
                    val bin1 = (((head / speechEnvBinFrames) + 1L) and 2047L).toInt()
                    return kotlin.math.max(speechEnvRing[bin0], speechEnvRing[bin1] * 0.78f).coerceIn(0f, 1f)
                }
            } catch (_: Exception) {}
        }
        if (playbackBusy && offlineModeActive) {
            val t = SystemClock.elapsedRealtime().toDouble() / 1000.0
            val syll = kotlin.math.max(0.0, kotlin.math.sin(t * 17.5)) * (0.65 + 0.35 * kotlin.math.sin(t * 6.8))
            return syll.coerceIn(0.0, 1.0).toFloat()
        }
        return 0f
    }

    private fun remainingHardwareSpeechMs(): Long {
        val track = audioTrack ?: return 0L
        val endF = speechEndFrame
        if (endF <= 0L) return 0L
        return try {
            val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            if (endF > head) ((endF - head) * 1000L) / PLAYBACK_SAMPLE_RATE else 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun flushPlayback() {
        flushGeneration.incrementAndGet()
        playbackQueue.clear()
        playbackBusy = false
        serverSpeechInFlight = false
        currentPlaybackRms = 0.0
        speechEnvRing.fill(0f)
        bargeRecordingActive = false
        bargePcmBuffer.reset()
        val track = audioTrack ?: return
        try {
            track.pause()
            track.flush()
            val headNow = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            totalFramesWritten = headNow
            speechEndFrame = headNow
            track.play()
        } catch (e: Exception) {}
    }

    private fun stopPlayback() {
        isPlayingAudio = false
        playbackBusy = false
        currentPlaybackRms = 0.0
        totalFramesWritten = 0L
        speechEndFrame = 0L
        speechEnvRing.fill(0f)
        bargeRecordingActive = false
        bargePcmBuffer.reset()
        playbackThread?.interrupt()
        playbackThread = null
        flushGeneration.incrementAndGet()
        playbackQueue.clear()
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            try { track.pause(); track.flush() } catch (e: Exception) {}
            try { track.release() } catch (e: Exception) {}
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            try { nm?.deleteNotificationChannel("ThorChannelId") } catch (_: Exception) {}
            val channel = NotificationChannel(CHANNEL_ID, "Thor Service Channel", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(sessionActive: Boolean, wakeReady: Boolean): Notification {
        val text = when {
            sessionActive -> "In conversation. Double-tap icon or pause 28s to hang up."
            isStandby -> "Standby Mode (Mic Free). Double-tap icon to wake."
            wakeReady -> "Listening for 'Thor' (or Single-Tap icon to talk)."
            else -> "Single-Tap icon to talk, Double-Tap to free mic."
        }
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, FloatingThorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Thor Voice Overlay")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setNumber(0)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .addAction(0, "Stop Thor", stopIntent)
            .build()
    }

    private fun refreshNotification() {
        if (destroyed || !isServiceRunning || userRequestedStop) return
        val wakeReady = detector != null && captureThread != null
        val notification = buildNotification(sessionActive = activeSession != 0, wakeReady = wakeReady)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // WO-196 Fail-Safe: never let MediaProjection screen capture outlive FloatingThorService
        if (ThorDisplayShareService.isDisplayShareActive) {
            try { ThorDisplayShareService.stopSharing(this) } catch (_: Exception) {}
        }
        if (ThorFlashlightAndLensService.isRearCameraActive) {
            try { ThorFlashlightAndLensService.stopRearCamera(this) } catch (_: Exception) {}
        }
        val shouldReviveAfterTaskSwipe = !userRequestedStop &&
            !getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).getBoolean("user_stopped", false)
        if (shouldReviveAfterTaskSwipe) {
            scheduleKeepAliveIfAllowed()
        }
        destroyed = true
        canAutoResumeMic = false
        awaitingThorReply = false
        isServiceRunning = false
        if (activeInstance === this) activeInstance = null
        cancelOverlayNotificationCompletely()
        mainHandler.removeCallbacksAndMessages(null)
        stopStreamingAudio()
        mainHandler.removeCallbacksAndMessages(null)
        cancelOverlayNotificationCompletely()
        if (::audioManager.isInitialized) abandonMicAudioFocus()
        boltAnimator?.cancel()
        pulseAnimator?.cancel()
        ringRotateAnimator?.cancel()

        networkSentinel.stopMonitoring()
        outboxExecutor.shutdown()
        if (::localBrain.isInitialized) localBrain.shutdown()

        synchronized(lock) {
            captureToken.incrementAndGet()
            preRoll.clear()
        }
        captureThread?.let {
            try { it.join(1000) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
        }
        powerGuard.releaseWakeLock()
        detector = null
        try { detectorModels?.close() } catch (e: Exception) {}
        detectorModels = null
        LivingPedestalDirector.detachFromService()
        if (::floatingView.isInitialized) {
            try { windowManager.removeView(floatingView) } catch (e: Exception) {}
        }
        locationCallback?.let {
            fusedLocationClient.removeLocationUpdates(it)
        }
        super.onDestroy()
    }
}
