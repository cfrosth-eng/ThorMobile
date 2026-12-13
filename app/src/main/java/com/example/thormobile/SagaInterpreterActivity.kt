package com.example.thormobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * WO-296: Saga — Standalone Norse Universal Interpreter Console.
 * Runs completely independently of Floating Thor (never wakes Thor's normal persona/tools),
 * cleanly pauses/restores Floating Thor's mic if Thor happens to be running, and delivers
 * single-hop dynamic bilingual translation with certified 24kHz voice playback & split-screen cards.
 */
class SagaInterpreterActivity : AppCompatActivity() {

    companion object {
        @Volatile var isSagaSessionActive: Boolean = false
        private const val SAMPLE_RATE_IN = 16000
        private const val SAMPLE_RATE_OUT = 24000
        private const val MAX_RECORD_MS = 28_000L
        private const val MAX_BYTES = SAMPLE_RATE_IN * 2 * 28
        private const val REQ_AUDIO_PERM = 2961

        private val LANGUAGES = listOf(
            "Auto", "Spanish", "Swedish", "Arabic", "French",
            "German", "Mandarin", "Russian", "Portuguese", "Ukrainian",
        )
    }

    private data class SagaTurn(
        val detectedLang: String,
        val targetLang: String,
        val heardText: String,
        val translatedText: String,
        val pcm24: ByteArray?,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val recording = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)
    private val destroyed = AtomicBoolean(false)

    @Volatile private var selectedLanguage: String = "Auto"
    @Volatile private var lastForeignLanguage: String = ""
    @Volatile private var autoLoopEnabled: Boolean = false
    @Volatile private var activeRecorder: AudioRecord? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var lastTurn: SagaTurn? = null

    private val historyTurns = mutableListOf<SagaTurn>()
    private val chipViews = linkedMapOf<String, TextView>()

    private lateinit var statusPill: TextView
    private lateinit var dirLabel: TextView
    private lateinit var micBtn: TextView
    private lateinit var micSub: TextView
    private lateinit var autoLoopBtn: TextView
    private lateinit var latestCardBox: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var typeInput: EditText

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun roundedBox(fillHex: String, strokeHex: String, radiusDp: Int = 14, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isSagaSessionActive = true
        pauseThorMicIfRunning()
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO_PERM)
        }
    }

    override fun onDestroy() {
        destroyed.set(true)
        autoLoopEnabled = false
        stopRecordingOnly()
        stopAudioPlayback()
        isSagaSessionActive = false
        resumeThorMicIfPaused()
        super.onDestroy()
    }

    private fun pauseThorMicIfRunning() {
        if (FloatingThorService.isServiceRunning) {
            try {
                startService(Intent(this, FloatingThorService::class.java).apply {
                    action = FloatingThorService.ACTION_PAUSE_MIC_FOR_SAGA
                })
            } catch (_: Exception) {}
        }
    }

    private fun resumeThorMicIfPaused() {
        if (FloatingThorService.isServiceRunning && FloatingThorService.pausedForSaga) {
            try {
                startService(Intent(this, FloatingThorService::class.java).apply {
                    action = FloatingThorService.ACTION_RESUME_MIC_AFTER_SAGA
                })
            } catch (_: Exception) {}
        }
    }

    private fun shutdownSagaAndExit() {
        autoLoopEnabled = false
        stopRecordingOnly()
        stopAudioPlayback()
        isSagaSessionActive = false
        resumeThorMicIfPaused()
        Toast.makeText(this, "Saga Interpreter OFF", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#050811"))
            setPadding(dp(14), dp(36), dp(14), dp(14))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // 1. Header Bar with dedicated Turn Off Saga button
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "ᚫ  SAGA INTERPRETER"
            setTextColor(Color.parseColor("#FDE68A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
        }
        dirLabel = TextView(this).apply {
            text = "Auto-Detect (Any Language ↔ English)"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        titleCol.addView(titleTv)
        titleCol.addView(dirLabel)

        statusPill = TextView(this).apply {
            text = "READY"
            setTextColor(Color.parseColor("#86EFAC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundedBox("#052E16", "#22C55E", 12, 1)
        }

        val offBtn = TextView(this).apply {
            text = "OFF"
            setTextColor(Color.parseColor("#FECACA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(13), dp(7), dp(13), dp(7))
            background = roundedBox("#450A0A", "#EF4444", 12, 1)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(8)
            layoutParams = lp
            setOnClickListener { shutdownSagaAndExit() }
        }
        hdr.addView(titleCol)
        hdr.addView(statusPill)
        hdr.addView(offBtn)
        root.addView(hdr)

        // 2. Language Lock Chips Row
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (lang in LANGUAGES) {
            val chip = TextView(this).apply {
                text = lang
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(13), dp(7), dp(13), dp(7))
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = dp(7)
                layoutParams = lp
                setOnClickListener {
                    selectedLanguage = lang
                    if (lang != "Auto") lastForeignLanguage = lang
                    updateLanguageChipsUi()
                }
            }
            chipViews[lang] = chip
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)
        updateLanguageChipsUi()

        // 3. Primary Mic Control Card (Tap-to-Speak + Continuous Auto-Loop)
        val controlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBox("#0B1222", "#243554", 16, 1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }

        micBtn = TextView(this).apply {
            text = "TAP TO SPEAK"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FEF08A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.05f
            setPadding(dp(20), dp(15), dp(20), dp(15))
            background = roundedBox("#12263A", "#22D3EE", 28, 2)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { onMicButtonTapped() }
        }

        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        micSub = TextView(this).apply {
            text = "Auto-stops on silence • Isolated from Thor"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        autoLoopBtn = TextView(this).apply {
            text = "Auto-Loop: OFF"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundedBox("#111C33", "#334155", 10, 1)
            setOnClickListener {
                autoLoopEnabled = !autoLoopEnabled
                updateAutoLoopUi()
                if (autoLoopEnabled && !recording.get() && !busy.get()) {
                    startListeningTurn()
                }
            }
        }
        subRow.addView(micSub)
        subRow.addView(autoLoopBtn)
        controlCard.addView(micBtn)
        controlCard.addView(subRow)
        root.addView(controlCard)

        // 4. Split-Screen Bilingual Cards + History (Scrollable middle area)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val bodyCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        latestCardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        bodyCol.addView(latestCardBox)

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        bodyCol.addView(historyContainer)
        scroll.addView(bodyCol)
        root.addView(scroll)
        renderLatestAndHistory()

        // 5. Bottom Quick-Type Bar (Noisy highway / passenger typing backup)
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        typeInput = EditText(this).apply {
            hint = "Type a phrase to translate & speak..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBox("#0B1222", "#304770", 12, 1)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sendBtn = TextView(this).apply {
            text = "TRANSLATE"
            setTextColor(Color.parseColor("#FEF08A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(13), dp(11), dp(13), dp(11))
            background = roundedBox("#3B2A06", "#EAB308", 12, 1)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(8)
            layoutParams = lp
            setOnClickListener {
                val txt = typeInput.text.toString().trim()
                if (txt.isNotEmpty()) {
                    typeInput.setText("")
                    submitTextTranslation(txt)
                }
            }
        }
        inputRow.addView(typeInput)
        inputRow.addView(sendBtn)
        root.addView(inputRow)

        setContentView(root)
    }

    private fun updateLanguageChipsUi() {
        for ((lang, tv) in chipViews) {
            val sel = (lang == selectedLanguage)
            tv.setTextColor(Color.parseColor(if (sel) "#FEF08A" else "#CBD5E1"))
            tv.background = if (sel) roundedBox("#3B2A06", "#EAB308", 18, 1) else roundedBox("#0E172A", "#243554", 18, 1)
        }
        dirLabel.text = when {
            selectedLanguage != "Auto" -> "Locked Pair: English ↔ $selectedLanguage"
            lastForeignLanguage.isNotEmpty() -> "Auto-Detect (Active: English ↔ $lastForeignLanguage)"
            else -> "Auto-Detect (Any Language ↔ English)"
        }
    }

    private fun updateAutoLoopUi() {
        autoLoopBtn.text = if (autoLoopEnabled) "Auto-Loop: ON" else "Auto-Loop: OFF"
        autoLoopBtn.setTextColor(Color.parseColor(if (autoLoopEnabled) "#86EFAC" else "#CBD5E1"))
        autoLoopBtn.background = if (autoLoopEnabled) roundedBox("#052E16", "#22C55E", 10, 1) else roundedBox("#111C33", "#334155", 10, 1)
    }

    private fun setStatusUi(stateLabel: String, fill: String, stroke: String, textHex: String, btnText: String, btnFill: String, btnStroke: String) {
        mainHandler.post {
            statusPill.text = stateLabel
            statusPill.setTextColor(Color.parseColor(textHex))
            statusPill.background = roundedBox(fill, stroke, 12, 1)
            micBtn.text = btnText
            micBtn.background = roundedBox(btnFill, btnStroke, 28, 2)
        }
    }

    private fun onMicButtonTapped() {
        if (recording.get()) {
            recording.set(false)
            return
        }
        if (busy.get()) {
            stopAudioPlayback()
            return
        }
        startListeningTurn()
    }

    private fun stopRecordingOnly() {
        recording.set(false)
        try { activeRecorder?.stop() } catch (_: Exception) {}
        try { activeRecorder?.release() } catch (_: Exception) {}
        activeRecorder = null
    }

    private fun stopAudioPlayback() {
        try { activeTrack?.stop() } catch (_: Exception) {}
        try { activeTrack?.release() } catch (_: Exception) {}
        activeTrack = null
    }

    @SuppressLint("MissingPermission")
    private fun startListeningTurn() {
        if (destroyed.get() || recording.get() || busy.get()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO_PERM)
            return
        }
        stopAudioPlayback()
        pauseThorMicIfRunning()

        recording.set(true)
        setStatusUi("LISTENING", "#083344", "#22D3EE", "#A5F3FC", "LISTENING — TAP TO SEND NOW", "#0C3A4E", "#22D3EE")

        thread(start = true, isDaemon = true, name = "SagaMicTurn") {
            if (FloatingThorService.isServiceRunning) {
                try { Thread.sleep(220L) } catch (_: Exception) {}
            }
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) {
                recording.set(false)
                setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
                return@thread
            }
            val bufSize = maxOf(minBuf * 2, 6400)
            val ar = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            } catch (_: Exception) { null }

            if (ar == null || ar.state != AudioRecord.STATE_INITIALIZED) {
                try { ar?.release() } catch (_: Exception) {}
                recording.set(false)
                mainHandler.post { Toast.makeText(this, "Mic busy — tap again in a moment.", Toast.LENGTH_SHORT).show() }
                setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
                return@thread
            }

            activeRecorder = ar
            val out = ByteArrayOutputStream(65536)
            val chunk = ByteArray(3200) // 100ms
            val startedAt = System.currentTimeMillis()
            var heardVoice = false
            var lastVoiceAt = startedAt

            try {
                ar.startRecording()
                while (recording.get() && !destroyed.get()) {
                    val n = ar.read(chunk, 0, chunk.size)
                    if (n > 0) {
                        if (out.size() + n <= MAX_BYTES) out.write(chunk, 0, n) else break
                        val rms = computePcm16Rms(chunk, n)
                        val now = System.currentTimeMillis()
                        if (rms >= 420.0) {
                            heardVoice = true
                            lastVoiceAt = now
                        }
                        if (heardVoice && (now - lastVoiceAt) >= 1450L && (now - startedAt) >= 900L) {
                            break
                        }
                        if ((now - startedAt) >= MAX_RECORD_MS) break
                    } else if (n < 0) {
                        break
                    }
                }
            } catch (_: Exception) {
            } finally {
                recording.set(false)
                try { ar.stop() } catch (_: Exception) {}
                try { ar.release() } catch (_: Exception) {}
                if (activeRecorder === ar) activeRecorder = null
            }

            if (destroyed.get()) return@thread
            val rawPcm = out.toByteArray()
            if (rawPcm.size < 4800) {
                setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
                return@thread
            }

            busy.set(true)
            setStatusUi("TRANSLATING", "#3B2A06", "#EAB308", "#FEF08A", "SAGA IS TRANSLATING...", "#2D2105", "#EAB308")
            try {
                val req = JSONObject()
                    .put("action", "saga_interpreter")
                    .put("sub_action", "translate_audio")
                    .put("sample_rate", SAMPLE_RATE_IN)
                    .put("target_language", selectedLanguage)
                    .put("last_foreign_language", lastForeignLanguage)
                    .put("speak", true)
                    .put("pcm_b64", Base64.encodeToString(rawPcm, Base64.NO_WRAP))
                val resp = RavenCenterActivity.sendLedgerWsRpcSync(req, timeoutSec = 32L)
                handleTranslationResponse(resp)
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "Saga connection note: ${e.message}", Toast.LENGTH_SHORT).show() }
                busy.set(false)
                setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
            }
        }
    }

    private fun submitTextTranslation(phrase: String) {
        if (destroyed.get() || busy.get()) return
        stopRecordingOnly()
        busy.set(true)
        setStatusUi("TRANSLATING", "#3B2A06", "#EAB308", "#FEF08A", "SAGA IS TRANSLATING...", "#2D2105", "#EAB308")
        thread(start = true, isDaemon = true, name = "SagaTextTurn") {
            try {
                val req = JSONObject()
                    .put("action", "saga_interpreter")
                    .put("sub_action", "translate_text")
                    .put("text", phrase)
                    .put("target_language", selectedLanguage)
                    .put("last_foreign_language", lastForeignLanguage)
                    .put("speak", true)
                val resp = RavenCenterActivity.sendLedgerWsRpcSync(req, timeoutSec = 28L)
                handleTranslationResponse(resp)
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "Saga note: ${e.message}", Toast.LENGTH_SHORT).show() }
                busy.set(false)
                setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
            }
        }
    }

    private fun handleTranslationResponse(resp: JSONObject?) {
        if (destroyed.get()) {
            busy.set(false)
            return
        }
        val st = resp?.optString("status", "error") ?: "error"
        if (st == "no_speech") {
            busy.set(false)
            setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
            if (autoLoopEnabled && !destroyed.get()) {
                mainHandler.postDelayed({ if (autoLoopEnabled && !destroyed.get()) startListeningTurn() }, 450L)
            }
            return
        }
        if (st != "ok") {
            val msg = resp?.optString("message")?.ifBlank { null } ?: "Saga could not reach Thor VPS."
            mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
            busy.set(false)
            setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
            return
        }

        val det = resp!!.optString("detected_language", "Detected")
        val tgt = resp.optString("target_language", "English")
        val actFor = resp.optString("active_foreign_language", "")
        if (actFor.isNotBlank()) lastForeignLanguage = actFor
        val heard = resp.optString("heard_text", "")
        val translated = resp.optString("translated_text", "")
        val pcmB64 = resp.optString("pcm24_b64", "")
        val pcmBytes = if (pcmB64.isNotBlank()) try { Base64.decode(pcmB64, Base64.DEFAULT) } catch (_: Exception) { null } else null

        val turn = SagaTurn(det, tgt, heard, translated, pcmBytes)
        lastTurn = turn
        synchronized(historyTurns) {
            historyTurns.add(0, turn)
            if (historyTurns.size > 30) historyTurns.removeAt(historyTurns.lastIndex)
        }
        mainHandler.post {
            updateLanguageChipsUi()
            renderLatestAndHistory()
        }

        if (pcmBytes != null && pcmBytes.size > 400) {
            setStatusUi("SPEAKING", "#0B263B", "#38BDF8", "#BAE6FD", "SAGA SPEAKING (TAP TO STOP)", "#0C2F4A", "#38BDF8")
            playPcm24Blocking(pcmBytes)
        }
        busy.set(false)
        setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
        if (autoLoopEnabled && !destroyed.get()) {
            mainHandler.postDelayed({ if (autoLoopEnabled && !destroyed.get()) startListeningTurn() }, 550L)
        }
    }

    private fun playPcm24Blocking(pcmBytes: ByteArray) {
        stopAudioPlayback()
        try {
            val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE_OUT, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_OUT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 16384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            activeTrack = track
            track.play()
            var offset = 0
            while (offset < pcmBytes.size && !destroyed.get() && activeTrack === track) {
                val n = minOf(4800, pcmBytes.size - offset)
                val wrote = track.write(pcmBytes, offset, n)
                if (wrote <= 0) break
                offset += wrote
            }
            try { Thread.sleep(220L) } catch (_: Exception) {}
        } catch (_: Exception) {
        } finally {
            stopAudioPlayback()
        }
    }

    private fun computePcm16Rms(buf: ByteArray, len: Int): Double {
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < len) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumSq += sample.toDouble() * sample.toDouble()
            count++
            i += 2
        }
        return if (count > 0) sqrt(sumSq / count) else 0.0
    }

    private fun renderLatestAndHistory() {
        latestCardBox.removeAllViews()
        historyContainer.removeAllViews()

        val cur = lastTurn
        if (cur == null) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(18), dp(16), dp(18))
                background = roundedBox("#0B1222", "#1E2F4F", 14, 1)
            }
            emptyCard.addView(TextView(this).apply {
                text = "Saga is standing by."
                setTextColor(Color.parseColor("#FEF08A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
            })
            emptyCard.addView(TextView(this).apply {
                text = "Tap the button above and speak in any language — or choose a language chip to lock a two-way pair. Your personal Thor notes and tools stay completely private."
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(6), 0, 0)
            })
            latestCardBox.addView(emptyCard)
            return
        }

        val heardCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBox("#0B1426", "#2B4166", 14, 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        heardCard.addView(TextView(this).apply {
            text = "HEARD • ${cur.detectedLang.uppercase()}"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        })
        heardCard.addView(TextView(this).apply {
            text = cur.heardText
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setPadding(0, dp(4), 0, 0)
        })
        latestCardBox.addView(heardCard)

        val transCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBox("#121A12", "#EAB308", 14, 2)
        }
        transCard.addView(TextView(this).apply {
            text = "SAGA TRANSLATION • ${cur.targetLang.uppercase()}"
            setTextColor(Color.parseColor("#EAB308"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        })
        transCard.addView(TextView(this).apply {
            text = cur.translatedText
            setTextColor(Color.parseColor("#FFFBEB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(10))
        })

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (cur.pcm24 != null && cur.pcm24.size > 400) {
            actRow.addView(TextView(this).apply {
                text = "REPLAY VOICE"
                setTextColor(Color.parseColor("#CFFAFE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = roundedBox("#0B3444", "#22D3EE", 10, 1)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = dp(8)
                layoutParams = lp
                setOnClickListener {
                    if (!busy.get() && !recording.get()) {
                        busy.set(true)
                        thread(start = true, isDaemon = true) {
                            setStatusUi("SPEAKING", "#0B263B", "#38BDF8", "#BAE6FD", "REPLAYING SAGA...", "#0C2F4A", "#38BDF8")
                            playPcm24Blocking(cur.pcm24)
                            busy.set(false)
                            setStatusUi("READY", "#052E16", "#22C55E", "#86EFAC", "TAP TO SPEAK", "#12263A", "#22D3EE")
                        }
                    }
                }
            })
        }
        actRow.addView(TextView(this).apply {
            text = "COPY TEXT"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedBox("#14223D", "#304770", 10, 1)
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Saga Translation", cur.translatedText))
                Toast.makeText(this@SagaInterpreterActivity, "Copied translation", Toast.LENGTH_SHORT).show()
            }
        })
        transCard.addView(actRow)
        latestCardBox.addView(transCard)

        val prev = synchronized(historyTurns) { if (historyTurns.size > 1) historyTurns.subList(1, historyTurns.size).toList() else emptyList() }
        if (prev.isNotEmpty()) {
            historyContainer.addView(TextView(this).apply {
                text = "EARLIER IN THIS SESSION"
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(2), dp(6), 0, dp(6))
            })
            for (h in prev) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                    background = roundedBox("#09101F", "#1B2A47", 11, 1)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
                    }
                }
                card.addView(TextView(this).apply {
                    text = "${h.detectedLang} → ${h.targetLang}: ${h.heardText}"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
                card.addView(TextView(this).apply {
                    text = h.translatedText
                    setTextColor(Color.parseColor("#FDE68A"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(3), 0, 0)
                })
                historyContainer.addView(card)
            }
        }
    }
}
