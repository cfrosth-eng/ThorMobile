package com.example.thormobile

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.text.TextUtils
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class RavenCenterActivity : AppCompatActivity() {
    private var activeCategoryFilter: String = "ALL"
    private var searchQuery: String = ""
    private var searchInput: EditText? = null
    private var filterChipButtons: MutableMap<String, Button> = mutableMapOf()
    private var btnMarkAllRead: Button? = null
    private var composeMicBtn: Button? = null
    private var composeDictationHelper: RavenGeminiDictationHelper? = null
    private var composeMicListening: Boolean = false

    companion object {
        const val EXTRA_INITIAL_FOLDER = "initial_folder"
        const val EXTRA_OPEN_COMPOSE = "open_compose"
        const val EXTRA_SHARED_TEXT = "shared_text"
        const val EXTRA_SHARED_URI = "shared_uri"
        const val EXTRA_SHARED_URIS = "shared_uris"
        const val EXTRA_SHARED_MIME = "shared_mime"
        const val EXTRA_REPLY_SUBJECT = "reply_subject"
        const val EXTRA_AUTO_PICK_ATTACHMENT = "auto_pick_attachment"

        private const val CLOUD_URL = "https://api.thegodofthunder.com"
        private const val SOVEREIGN_TOKEN = "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"
        private val bgIo = Executors.newCachedThreadPool()
        private val replayLock = Any()
        private val replaySeq = AtomicLong(0L)
        @Volatile private var activeReplayPlayer: MediaPlayer? = null
        @Volatile private var activeReplayFile: File? = null
        @Volatile private var offlinePocketCaine: ThorPocketCaineEngine? = null
        @Volatile private var lastReplayTapMs: Long = 0L
        @Volatile private var lastReplayTextHash: Int = 0

        fun stopActiveCloudVoiceReplay() {
            replaySeq.incrementAndGet()
            synchronized(replayLock) {
                try { activeReplayPlayer?.stop() } catch (_: Exception) {}
                try { activeReplayPlayer?.release() } catch (_: Exception) {}
                activeReplayPlayer = null
                try { activeReplayFile?.delete() } catch (_: Exception) {}
                activeReplayFile = null
            }
        }

        fun formatEtNow(ms: Long = System.currentTimeMillis()): String {
            val sdf = SimpleDateFormat("MMM dd, hh:mm a 'ET'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("America/New_York")
            return sdf.format(Date(ms))
        }

        private fun normTitleForDedup(raw: String): String {
            return raw.trim()
                .removeSuffix("...")
                .removeSuffix("\u2026")
                .trim()
                .lowercase()
                .replace(Regex("\\s+"), " ")
        }

        private fun normBodyForDedup(raw: String): String {
            return raw.trim().replace("\r\n", "\n")
        }

        private fun isPopupShadowId(id: String): Boolean {
            return id.startsWith("REPLY-") && id.endsWith("_REPLY")
        }

        private fun areDuplicateMessages(a: RavenMessageEntity, b: RavenMessageEntity): Boolean {
            if (a.folder != b.folder) return false
            val ta = normTitleForDedup(a.title)
            val tb = normTitleForDedup(b.title)
            val titleMatch = ta == tb ||
                (ta.length >= 16 && tb.startsWith(ta)) ||
                (tb.length >= 16 && ta.startsWith(tb))
            if (!titleMatch) return false

            val ba = normBodyForDedup(a.body)
            val bb = normBodyForDedup(b.body)
            if (ba == bb) return true

            val shorterRaw = if (ba.length <= bb.length) ba else bb
            val longer = if (ba.length <= bb.length) bb else ba
            val shorter = shorterRaw.removeSuffix("...").removeSuffix("\u2026").trimEnd()
            if (shorter.length >= 60 && longer.startsWith(shorter)) return true

            val closeInTime = kotlin.math.abs(a.timestampMs - b.timestampMs) <= 5L * 60L * 1000L
            if (closeInTime && (isPopupShadowId(a.msgId) || isPopupShadowId(b.msgId)) &&
                shorter.length >= 120 &&
                longer.startsWith(shorter.take(120))
            ) {
                return true
            }
            return false
        }

        fun deduplicateLocalRavenVault(dao: RavenMessageDao): Int {
            return try {
                val all = dao.getAllMessages()
                if (all.size < 2) return 0
                val kept = mutableListOf<RavenMessageEntity>()
                val toDelete = mutableListOf<String>()
                var removed = 0

                for (cand in all) {
                    val matchIdx = kept.indexOfFirst { areDuplicateMessages(it, cand) }
                    if (matchIdx < 0) {
                        kept.add(cand)
                    } else {
                        val existing = kept[matchIdx]
                        val candWins = when {
                            cand.body.length != existing.body.length -> cand.body.length > existing.body.length
                            isPopupShadowId(existing.msgId) != isPopupShadowId(cand.msgId) -> isPopupShadowId(existing.msgId)
                            else -> cand.timestampMs < existing.timestampMs
                        }
                        val winnerBase = if (candWins) cand else existing
                        val loser = if (candWins) existing else cand
                        val merged = winnerBase.copy(
                            isPinned = winnerBase.isPinned || loser.isPinned,
                            isRead = winnerBase.isRead || loser.isRead,
                            linksJson = if (winnerBase.linksJson.length > 4) winnerBase.linksJson else loser.linksJson,
                            attachmentUri = winnerBase.attachmentUri.ifEmpty { loser.attachmentUri },
                            attachmentName = winnerBase.attachmentName.ifEmpty { loser.attachmentName },
                            attachmentMime = winnerBase.attachmentMime.ifEmpty { loser.attachmentMime },
                            attachmentsJson = if (winnerBase.attachmentsJson.length > 4) winnerBase.attachmentsJson else loser.attachmentsJson,
                        )
                        kept[matchIdx] = merged
                        dao.upsert(merged)
                        toDelete.add(loser.msgId)
                        removed++
                    }
                }
                for (delId in toDelete) {
                    try { dao.deleteById(delId) } catch (_: Exception) {}
                }
                if (removed > 0) {
                    Log.i("RavenDedup", "WO-289: Automatically swept $removed duplicate/truncated Raven dispatch(es).")
                }
                removed
            } catch (e: Exception) {
                Log.w("RavenDedup", "Deduplication note: ${e.message}")
                0
            }
        }

        fun recordIncomingRavenCardAsync(
            context: Context,
            msgId: String,
            title: String,
            body: String,
            linksJson: JSONArray?
        ) {
            val app = context.applicationContext
            bgIo.execute {
                try {
                    val dao = ThorDatabase.getDatabase(app).ravenMessageDao()
                    val cleanId = msgId.ifBlank { "RAVEN_${System.currentTimeMillis()}" }
                    val incoming = RavenMessageEntity(
                        msgId = cleanId,
                        folder = "RECEIVED",
                        sender = "Thor",
                        title = title.ifBlank { "Raven Dispatch" },
                        body = body,
                        linksJson = linksJson?.toString() ?: "[]",
                        timestampMs = System.currentTimeMillis(),
                        timestampEt = formatEtNow(),
                        isRead = false,
                        syncStatus = "SYNCED"
                    )
                    val existing = dao.getMessagesByFolder("RECEIVED").firstOrNull { areDuplicateMessages(it, incoming) }
                    if (existing != null && existing.msgId != cleanId) {
                        val incomingBetter = incoming.body.length > existing.body.length ||
                            (isPopupShadowId(existing.msgId) && !isPopupShadowId(cleanId) && incoming.body.length >= existing.body.length)
                        if (incomingBetter) {
                            dao.upsert(
                                incoming.copy(
                                    isPinned = existing.isPinned,
                                    isRead = existing.isRead,
                                    linksJson = if (incoming.linksJson.length > 4) incoming.linksJson else existing.linksJson,
                                    attachmentsJson = if (existing.attachmentsJson.length > 4) existing.attachmentsJson else incoming.attachmentsJson,
                                )
                            )
                            dao.deleteById(existing.msgId)
                        } else {
                            return@execute
                        }
                    } else {
                        dao.upsert(incoming)
                    }
                } catch (_: Exception) {}
            }
        }

        fun requestCloudVoiceReplay(context: Context, textToSpeak: String, fallbackTts: TextToSpeech? = null) {
            val cleanText = textToSpeak.trim()
            if (cleanText.isEmpty()) return
            val nowMs = System.currentTimeMillis()
            val textHash = cleanText.hashCode()
            synchronized(replayLock) {
                if (textHash == lastReplayTextHash && (nowMs - lastReplayTapMs) < 1200L) {
                    Log.d("RavenReplay", "Debounced duplicate Replay tap (<1200ms)")
                    return
                }
                lastReplayTapMs = nowMs
                lastReplayTextHash = textHash
                try { activeReplayPlayer?.stop() } catch (_: Exception) {}
                try { activeReplayPlayer?.release() } catch (_: Exception) {}
                activeReplayPlayer = null
                try { activeReplayFile?.delete() } catch (_: Exception) {}
                activeReplayFile = null
            }
            try { fallbackTts?.stop() } catch (_: Exception) {}
            try { offlinePocketCaine?.stopPlayback() } catch (_: Exception) {}

            val mySeq = replaySeq.incrementAndGet()
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, "Replaying Raven briefing...", Toast.LENGTH_SHORT).show()
            }
            bgIo.execute {
                val payload = JSONObject()
                    .put("action", "raven_center")
                    .put("sub_action", "tts_replay")
                    .put("text", cleanText.take(1300))
                val resp = sendLedgerWsRpcSync(payload, 25L)
                if (replaySeq.get() != mySeq) {
                    Log.d("RavenReplay", "Discarding superseded replay #$mySeq")
                    return@execute
                }
                val wavB64 = resp?.optString("wav_b64", "") ?: ""
                if (wavB64.isNotEmpty()) {
                    var tmp: File? = null
                    var mp: MediaPlayer? = null
                    try {
                        val bytes = Base64.decode(wavB64, Base64.DEFAULT)
                        tmp = File(app.cacheDir, "raven_replay_${mySeq}_${System.currentTimeMillis()}.wav")
                        tmp.writeBytes(bytes)
                        val player = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            setDataSource(tmp.absolutePath)
                            prepare()
                        }
                        mp = player
                        val wavFile = tmp
                        player.setOnCompletionListener { finished ->
                            synchronized(replayLock) {
                                if (activeReplayPlayer === finished) {
                                    activeReplayPlayer = null
                                    activeReplayFile = null
                                }
                            }
                            try { finished.release() } catch (_: Exception) {}
                            try { wavFile.delete() } catch (_: Exception) {}
                        }
                        player.setOnErrorListener { failed, _, _ ->
                            synchronized(replayLock) {
                                if (activeReplayPlayer === failed) {
                                    activeReplayPlayer = null
                                    activeReplayFile = null
                                }
                            }
                            try { failed.release() } catch (_: Exception) {}
                            try { wavFile.delete() } catch (_: Exception) {}
                            true
                        }
                        synchronized(replayLock) {
                            if (replaySeq.get() != mySeq) {
                                try { player.release() } catch (_: Exception) {}
                                try { wavFile.delete() } catch (_: Exception) {}
                                return@execute
                            }
                            try { activeReplayPlayer?.stop() } catch (_: Exception) {}
                            try { activeReplayPlayer?.release() } catch (_: Exception) {}
                            try { activeReplayFile?.delete() } catch (_: Exception) {}
                            activeReplayPlayer = player
                            activeReplayFile = wavFile
                            player.start()
                        }
                        return@execute
                    } catch (e: Exception) {
                        Log.w("RavenReplay", "Cloud WAV replay error: ${e.message}")
                        try { mp?.release() } catch (_: Exception) {}
                        try { tmp?.delete() } catch (_: Exception) {}
                    }
                }
                // WO-223 Voice Lock: Route offline/choppy-signal Raven replays to on-device Michael Caine Pocket-TTS INT8;
                // NEVER fall back to Android robotic system Locale.UK male voice.
                if (replaySeq.get() == mySeq) {
                    try {
                        val caine = synchronized(replayLock) {
                            offlinePocketCaine ?: ThorPocketCaineEngine(app).also { offlinePocketCaine = it }
                        }
                        if (caine.isModelAvailable()) {
                            caine.speakBlocking(cleanText.take(900))
                        } else {
                            Log.w("RavenReplay", "WO-223 Voice Lock: Cloud WAV & on-device Pocket-TTS unavailable; skipping system UK TTS.")
                        }
                    } catch (e: Exception) {
                        Log.w("RavenReplay", "On-device Pocket-TTS replay note: ${e.message}")
                    }
                }
            }
        }

        fun sendLedgerWsRpcSync(reqJson: JSONObject, timeoutSec: Long = 55L): JSONObject? {
            return try {
                val wsUrl = CLOUD_URL.replaceFirst("http://", "https://").replaceFirst("https://", "wss://") +
                    "/ws-ledger"
                val client = OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(timeoutSec, TimeUnit.SECONDS)
                    .build()
                val latch = CountDownLatch(1)
                val ref = AtomicReference<JSONObject?>(null)
                val req = Request.Builder()
                    .url(wsUrl)
                    .addHeader("X-Thor-Key", SOVEREIGN_TOKEN)
                    .build()
                val ws = client.newWebSocket(req, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(reqJson.toString())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        try {
                            ref.set(JSONObject(text))
                        } catch (_: Exception) {}
                        webSocket.close(1000, "done")
                        latch.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        latch.countDown()
                    }
                })
                latch.await(timeoutSec, TimeUnit.SECONDS)
                try { ws.cancel() } catch (_: Exception) {}
                ref.get()
            } catch (_: Exception) {
                null
            }
        }

        fun formatReplySubject(origTitle: String): String {
            val cleanBase = origTitle
                .replace(Regex("""^(?:\s*re:\s*)+""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { "Raven Message" }
            return "Re: ${cleanBase.take(42)}"
        }

        private val flushLock = Any()

        fun encodeAttachmentBase64Static(context: Context, uri: Uri, mime: String): Pair<String, String> {
            val cr = context.applicationContext.contentResolver
            if (mime.startsWith("image/")) {
                try {
                    val rawBytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return Pair("", mime)
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                    val maxDim = maxOf(opts.outWidth, opts.outHeight)
                    if (maxDim > 1600 || rawBytes.size > 650_000) {
                        var sample = 1
                        while ((maxDim / sample) > 1600) sample *= 2
                        val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decOpts)
                        if (bmp != null) {
                            val bos = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                            bmp.recycle()
                            return Pair(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP), "image/jpeg")
                        }
                    }
                    return Pair(Base64.encodeToString(rawBytes, Base64.NO_WRAP), mime)
                } catch (_: Exception) {}
            }
            val maxBytes = 18 * 1024 * 1024
            val bytes = cr.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16384)
                var total = 0
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    if (total + r > maxBytes) break
                    out.write(buf, 0, r)
                    total += r
                }
                out.toByteArray()
            } ?: ByteArray(0)
            return Pair(Base64.encodeToString(bytes, Base64.NO_WRAP), mime)
        }

        fun jsonToEntityStatic(o: JSONObject): RavenMessageEntity {
            val folder = if (o.optString("folder", "RECEIVED").equals("SENT", true)) "SENT" else "RECEIVED"
            val linksArr = o.optJSONArray("links") ?: JSONArray()
            val attsArr = o.optJSONArray("attachments") ?: JSONArray()
            return RavenMessageEntity(
                msgId = o.optString("msg_id", "RAVEN_${System.currentTimeMillis()}"),
                folder = folder,
                sender = o.optString("sender", if (folder == "SENT") "Boss" else "Thor"),
                title = o.optString("title", "Raven Dispatch"),
                body = o.optString("body", ""),
                linksJson = linksArr.toString(),
                attachmentUri = "",
                attachmentName = o.optString("attachment_name", ""),
                attachmentMime = o.optString("attachment_mime", ""),
                stagedMediaId = o.optString("staged_media_id", ""),
                stagedExpiresUnix = o.optLong("staged_expires_unix", 0L),
                timestampMs = o.optLong("timestamp_ms", System.currentTimeMillis()),
                timestampEt = o.optString("timestamp_et", formatEtNow()),
                isRead = (folder == "SENT"),
                syncStatus = "SYNCED",
                attachmentsJson = attsArr.toString(),
                isPinned = false
            )
        }

        fun flushPendingOfflineSync(context: Context, showOverlayOnReply: Boolean): Int {
            val app = context.applicationContext
            synchronized(flushLock) {
                val dao = ThorDatabase.getDatabase(app).ravenMessageDao()
                val pending = try { dao.getPendingOfflineMessages() } catch (_: Exception) { emptyList() }
                if (pending.isEmpty()) return 0
                Log.i("RavenCenterFlush", "WO-152: Flushing ${pending.size} QUEUED_OFFLINE Raven message(s) on signal restore...")
                var flushed = 0
                for (pm in pending) {
                    try {
                        val attPayloadArr = JSONArray()
                        try {
                            val storedArr = JSONArray(pm.attachmentsJson)
                            for (ai in 0 until minOf(storedArr.length(), 6)) {
                                val ao = storedArr.optJSONObject(ai) ?: continue
                                val aUriStr = ao.optString("uri", "")
                                val aName = ao.optString("name", "attachment_${ai + 1}")
                                val aMime = ao.optString("mime_type", "application/octet-stream")
                                if (aUriStr.isNotEmpty()) {
                                    val enc = encodeAttachmentBase64Static(app, Uri.parse(aUriStr), aMime)
                                    if (enc.first.isNotEmpty()) {
                                        attPayloadArr.put(JSONObject().put("name", aName).put("mime_type", enc.second).put("data_b64", enc.first))
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                        var b64 = ""
                        var mime = pm.attachmentMime
                        if (attPayloadArr.length() == 0 && pm.attachmentUri.isNotEmpty()) {
                            try {
                                val enc = encodeAttachmentBase64Static(app, Uri.parse(pm.attachmentUri), pm.attachmentMime)
                                b64 = enc.first
                                mime = enc.second
                            } catch (_: Exception) {}
                        } else if (attPayloadArr.length() > 0) {
                            val firstAtt = attPayloadArr.optJSONObject(0)
                            b64 = firstAtt?.optString("data_b64", "") ?: ""
                            mime = firstAtt?.optString("mime_type", pm.attachmentMime) ?: pm.attachmentMime
                        }
                        val req = JSONObject()
                            .put("action", "raven_center")
                            .put("sub_action", "send")
                            .put("client_msg_id", pm.msgId)
                            .put("title", pm.title)
                            .put("message", pm.body)
                            .put("attachment_b64", b64)
                            .put("attachment_mime", mime)
                            .put("attachment_name", pm.attachmentName)
                            .put("attachments", attPayloadArr)
                        val r = sendLedgerWsRpcSync(req, 65L)
                        if (r != null && r.optString("status") == "ok") {
                            val sentObj = r.optJSONObject("sent_entry")
                            dao.upsert(
                                pm.copy(
                                    stagedMediaId = sentObj?.optString("staged_media_id", pm.stagedMediaId) ?: pm.stagedMediaId,
                                    stagedExpiresUnix = sentObj?.optLong("staged_expires_unix", pm.stagedExpiresUnix) ?: pm.stagedExpiresUnix,
                                    syncStatus = "SYNCED"
                                )
                            )
                            val recvObj = r.optJSONObject("received_entry")
                            if (recvObj != null) {
                                val recvEnt = jsonToEntityStatic(recvObj)
                                dao.upsert(recvEnt)
                                if (showOverlayOnReply) {
                                    val linksArr = try { JSONArray(recvEnt.linksJson) } catch (_: Exception) { null }
                                    Handler(Looper.getMainLooper()).post {
                                        VikingPopupOverlayManager.showRavenCard(
                                            context = app,
                                            serverBaseUrl = CLOUD_URL,
                                            title = recvEnt.title,
                                            message = recvEnt.body,
                                            linksJson = linksArr,
                                            eventKeyOverride = recvEnt.msgId
                                        )
                                    }
                                }
                            }
                            flushed++
                        }
                    } catch (e: Exception) {
                        Log.w("RavenCenterFlush", "Deferred offline Raven ${pm.msgId}: ${e.message}")
                    }
                }
                return flushed
            }
        }

        fun flushOfflineQueueInBackground(context: Context) {
            val app = context.applicationContext
            bgIo.execute {
                try {
                    flushPendingOfflineSync(app, showOverlayOnReply = true)
                } catch (_: Exception) {}
            }
        }
    }

    private data class PendingAttachment(val uri: Uri, val name: String, val mime: String)

    private var activeFolder: String = "ALL"
    private val selectedAttachments: MutableList<PendingAttachment> = mutableListOf()

    private lateinit var btnTabAll: Button
    private lateinit var btnTabReceived: Button
    private lateinit var btnTabSent: Button
    private lateinit var statusSubTv: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var composeDrawer: LinearLayout
    private lateinit var composeSubjectInput: EditText
    private lateinit var composeBodyInput: EditText
    private lateinit var attachmentStripScroll: HorizontalScrollView
    private lateinit var attachmentStripRow: LinearLayout
    private lateinit var attachmentCountTv: TextView
    private lateinit var btnSendRaven: Button
    private var ravenFlightBanner: RavenDispatchUiUtils.FlyingRavenBannerView? = null
    private var pedestalImgView: ImageView? = null
    private var perchedBadgeBmp: android.graphics.Bitmap? = null
    private var emptyBadgeBmp: android.graphics.Bitmap? = null
    private var localTts: TextToSpeech? = null

    private val pickAttachmentsLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            var added = 0
            for (u in uris) {
                if (selectedAttachments.size >= 6) break
                try {
                    contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                if (addAttachmentUriToComposer(u, contentResolver.getType(u) ?: "application/octet-stream")) {
                    added++
                }
            }
            if (uris.size > added && selectedAttachments.size >= 6) {
                Toast.makeText(this, "Max 6 attachments per Raven Dispatch (first 6 attached).", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { actionBar?.hide() } catch (_: Throwable) {}
        window.statusBarColor = Color.parseColor("#040812")
        window.navigationBarColor = Color.parseColor("#040812")

        localTts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                try { localTts?.language = Locale.UK } catch (_: Exception) {}
            }
        }

        activeFolder = intent?.getStringExtra(EXTRA_INITIAL_FOLDER) ?: "ALL"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#040812"))
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }

        val topNavRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val backBtn = Button(this).apply {
            text = "\u2190 Hub"
            isAllCaps = false
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#E6131E34"), Color.parseColor("#E6090F1D"))
            ).apply {
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#88CA8A04"))
            }
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(36))
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener { finish() }
        }
        topNavRow.addView(backBtn)

        statusSubTv = TextView(this).apply {
            text = "\u25CF Sovereign Vault \u2022 Ready"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topNavRow.addView(statusSubTv)

        val newMsgBtn = Button(this).apply {
            text = "\u2709 New"
            isAllCaps = false
            setTextColor(Color.parseColor("#04120A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg("#4ADE80", "#FDE047", 2, 99)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(dp(78), dp(36))
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener { toggleComposeDrawer(forceOpen = null) }
        }
        topNavRow.addView(newMsgBtn)
        root.addView(topNavRow)

        val topBannerFrame = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#E6101D36"), Color.parseColor("#F2070C18"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#AAD4A234"))
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(18).toFloat())
                }
            }
            elevation = dp(6).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(88)
            ).apply { bottomMargin = dp(10) }
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(14), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val pedestalBadge = buildRavenPedestalBadge().apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(72)).apply { marginEnd = dp(14) }
            RavenDispatchUiUtils.applySpringPress(this, 0.95f)
            setOnClickListener { ravenFlightBanner?.triggerSwoop() }
        }
        topBar.addView(pedestalBadge)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "RAVEN DISPATCH"
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20.5f)
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#FDE68A"))
            setShadowLayer(8f, 0f, 2f, Color.parseColor("#CC000000"))
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val tv = v as TextView
                if (tv.height > 0) {
                    tv.paint.shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, tv.height.toFloat(),
                        intArrayOf(
                            Color.parseColor("#FFFBEB"),
                            Color.parseColor("#FDE047"),
                            Color.parseColor("#CA8A04"),
                        ),
                        floatArrayOf(0f, 0.52f, 1f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                    tv.invalidate()
                }
            }
        })
        topBar.addView(titleCol)
        topBannerFrame.addView(topBar)

        // WO-289: Single-Raven Takeoff & Return synced 0ms-instantly to pre-decoded pedestal bitmaps
        ravenFlightBanner = RavenDispatchUiUtils.FlyingRavenBannerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            onPerchedChanged = { isPerched ->
                val bmp = if (isPerched) perchedBadgeBmp else emptyBadgeBmp
                if (bmp != null) {
                    pedestalImgView?.setImageBitmap(bmp)
                } else {
                    pedestalImgView?.setImageResource(
                        if (isPerched) R.drawable.raven_storm_base_hd else R.drawable.empty_pedestal_base_hd
                    )
                }
            }
        }
        pedestalBadge.addOnLayoutChangeListener { b, _, _, _, _, _, _, _, _ ->
            if (b.width > 0 && b.height > 0) {
                val ox = topBar.left + b.left + b.width * 0.50f
                val oy = topBar.top + b.top + b.height * 0.36f
                ravenFlightBanner?.setPerchOrigin(ox, oy)
            }
        }
        topBannerFrame.addView(ravenFlightBanner)
        root.addView(topBannerFrame)

        composeDrawer = buildComposeDrawer()
        root.addView(composeDrawer)

        val folderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        btnTabAll = Button(this).apply {
            text = "All"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 0.85f).apply { marginEnd = dp(5) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                activeFolder = "ALL"
                refreshLocalFolderView()
            }
        }
        folderRow.addView(btnTabAll)

        btnTabReceived = Button(this).apply {
            text = "Inbox"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.15f).apply { marginEnd = dp(5) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                activeFolder = "RECEIVED"
                refreshLocalFolderView()
            }
        }
        folderRow.addView(btnTabReceived)

        btnTabSent = Button(this).apply {
            text = "Sent"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 0.9f).apply { marginEnd = dp(5) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                activeFolder = "SENT"
                refreshLocalFolderView()
            }
        }
        folderRow.addView(btnTabSent)

        val btnSync = Button(this).apply {
            text = "\u27F3"
            isAllCaps = false
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg("#0F172A", "#38BDF8", 1, 14)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                ravenFlightBanner?.triggerSwoop()
                syncWithCloudAndFlushOfflineQueue(showToast = true)
            }
        }
        folderRow.addView(btnSync)
        root.addView(folderRow)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#0B1324", "#334155", 1, 14)
            setPadding(dp(10), dp(3), dp(6), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        searchInput = EditText(this).apply {
            hint = "\uD83D\uDD0D Search Dispatches (title, text, links, files)..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = null
            setSingleLine(true)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshLocalFolderView()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        searchRow.addView(searchInput)
        val btnClearSearch = Button(this).apply {
            text = "\u2715"
            isAllCaps = false
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, 0)
            background = pillBg("#1E293B", "#475569", 1, 99)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                searchInput?.setText("")
                searchQuery = ""
                refreshLocalFolderView()
            }
        }
        searchRow.addView(btnClearSearch)
        root.addView(searchRow)

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipDefs = listOf(
            "ALL" to "All",
            "PINNED" to "\u2605 Pinned",
            "UNREAD" to "\u25CF Unread",
            "ALERTS" to "\uD83D\uDD27 Alerts/OBD",
            "LINKS" to "\uD83D\uDD17 Links",
            "FILES" to "\uD83D\uDCCE Files"
        )
        filterChipButtons.clear()
        for ((key, lbl) in chipDefs) {
            val cb = Button(this).apply {
                text = lbl
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(4), dp(12), dp(4))
                minimumWidth = 0
                minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(32)
                ).apply { marginEnd = dp(6) }
                RavenDispatchUiUtils.applySpringPress(this)
                setOnClickListener {
                    activeCategoryFilter = key
                    refreshLocalFolderView()
                }
            }
            filterChipButtons[key] = cb
            chipRow.addView(cb)
        }
        btnMarkAllRead = Button(this).apply {
            text = "\u2713 Read All"
            isAllCaps = false
            setTextColor(Color.parseColor("#86EFAC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(4), dp(12), dp(4))
            minimumWidth = 0
            minimumHeight = 0
            background = pillBg("#082E1A", "#4ADE80", 1, 99)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            )
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                bgIo.execute {
                    val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
                    for (m in dao.getMessagesByFolder("RECEIVED")) {
                        if (!m.isRead) dao.markRead(m.msgId)
                    }
                    runOnUiThread {
                        refreshLocalFolderView()
                        Toast.makeText(this@RavenCenterActivity, "All Dispatches marked read.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        chipRow.addView(btnMarkAllRead)
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        val listScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(24))
        }
        listScroll.addView(listContainer)
        root.addView(listScroll)

        root.setBackgroundColor(Color.TRANSPARENT)
        val outerBackdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#04060D"))
        }
        try {
            assets.open("norse_art/hall_backdrop.png").use { inp ->
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = 2
                    inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                }
                val bmp = BitmapFactory.decodeStream(inp, null, opts)
                if (bmp != null) {
                    outerBackdrop.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        alpha = 0.11f
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        )
                    })
                }
            }
        } catch (_: Exception) {}
        outerBackdrop.addView(root, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        setContentView(outerBackdrop)

        handleIncomingShareExtras(intent)
        bgIo.execute {
            val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
            val swept = deduplicateLocalRavenVault(dao)
            runOnUiThread {
                refreshLocalFolderView()
                if (swept > 0) {
                    Toast.makeText(
                        this@RavenCenterActivity,
                        "Swept $swept duplicate dispatch${if (swept == 1) "" else "es"} — full messages restored.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        syncWithCloudAndFlushOfflineQueue(showToast = false)
        topBannerFrame.postDelayed({ ravenFlightBanner?.triggerSwoop() }, 450L)
    }

    override fun onDestroy() {
        stopComposeMic()
        try { localTts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun stopComposeMic() {
        composeMicListening = false
        try {
            composeDictationHelper?.cancel()
        } catch (_: Exception) {}
        runOnUiThread {
            composeMicBtn?.text = "🎤"
            composeMicBtn?.background = pillBg("#13203B", "#F5B942", 1, 14)
        }
    }

    private fun toggleComposeMic() {
        val helper = composeDictationHelper ?: RavenGeminiDictationHelper(
            context = this,
            onStateChanged = { st ->
                composeMicListening = (st == RavenGeminiDictationHelper.State.RECORDING)
                when (st) {
                    RavenGeminiDictationHelper.State.IDLE -> {
                        composeMicBtn?.text = "🎤"
                        composeMicBtn?.background = pillBg("#13203B", "#F5B942", 1, 14)
                    }
                    RavenGeminiDictationHelper.State.RECORDING -> {
                        composeMicBtn?.text = "🔴"
                        composeMicBtn?.background = pillBg("#7F1D1D", "#FCA5A5", 2, 14)
                    }
                    RavenGeminiDictationHelper.State.TRANSCRIBING -> {
                        composeMicBtn?.text = "⏳"
                        composeMicBtn?.background = pillBg("#1E3A5F", "#38BDF8", 2, 14)
                    }
                }
            },
            onTranscript = { spoken ->
                val cur = composeBodyInput.text?.toString()?.trim() ?: ""
                val merged = if (cur.isEmpty()) spoken else "$cur $spoken"
                composeBodyInput.setText(merged)
                composeBodyInput.setSelection(merged.length)
            },
            onNotice = { msg ->
                Toast.makeText(this@RavenCenterActivity, msg, Toast.LENGTH_SHORT).show()
            },
        ).also { composeDictationHelper = it }
        helper.toggle()
    }

    private fun handleIncomingShareExtras(srcIntent: Intent?) {
        if (srcIntent == null) return
        val forceCompose = srcIntent.getBooleanExtra(EXTRA_OPEN_COMPOSE, false)
        val sharedTxt = srcIntent.getStringExtra(EXTRA_SHARED_TEXT) ?: ""
        val sharedUriStr = srcIntent.getStringExtra(EXTRA_SHARED_URI) ?: ""
        val sharedUris = srcIntent.getStringArrayListExtra(EXTRA_SHARED_URIS) ?: arrayListOf()
        val sharedMime = srcIntent.getStringExtra(EXTRA_SHARED_MIME) ?: ""
        val replySubj = srcIntent.getStringExtra(EXTRA_REPLY_SUBJECT) ?: ""
        val autoPickAtt = srcIntent.getBooleanExtra(EXTRA_AUTO_PICK_ATTACHMENT, false)
        if (forceCompose || sharedTxt.isNotEmpty() || sharedUriStr.isNotEmpty() || sharedUris.isNotEmpty() || replySubj.isNotEmpty() || autoPickAtt) {
            toggleComposeDrawer(forceOpen = true)
            if (replySubj.isNotBlank()) composeSubjectInput.setText(replySubj)
            if (autoPickAtt) {
                composeDrawer.postDelayed({
                    try { pickAttachmentsLauncher.launch(arrayOf("*/*")) } catch (_: Exception) {}
                }, 220L)
            }
            if (sharedTxt.isNotEmpty()) {
                composeBodyInput.setText(sharedTxt)
            }
            val mergedUris = LinkedHashSet<String>()
            if (sharedUriStr.isNotEmpty()) mergedUris.add(sharedUriStr)
            mergedUris.addAll(sharedUris)
            for (uStr in mergedUris.take(6)) {
                try {
                    addAttachmentUriToComposer(Uri.parse(uStr), sharedMime.ifBlank { "image/*" })
                } catch (_: Exception) {}
            }
        }
    }

    private fun buildComposeDrawer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = pillBg("#0E1A2F", "#38BDF8", 2, 18)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            val hdr = LinearLayout(this@RavenCenterActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(this@RavenCenterActivity).apply {
                text = "NEW RAVEN DISPATCH TO THOR"
                setTextColor(Color.parseColor("#38BDF8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(Button(this@RavenCenterActivity).apply {
                text = "\u2715"
                isAllCaps = false
                setTextColor(Color.parseColor("#FDA4AF"))
                background = pillBg("#311018", "#FB7185", 1, 99)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(32))
                RavenDispatchUiUtils.applySpringPress(this)
                setOnClickListener { toggleComposeDrawer(forceOpen = false) }
            })
            addView(hdr)

            composeSubjectInput = EditText(this@RavenCenterActivity).apply {
                hint = "Subject (optional)"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                background = pillBg("#070D19", "#334155", 1, 12)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            addView(composeSubjectInput)

            composeBodyInput = EditText(this@RavenCenterActivity).apply {
                hint = "Write a message, question, or instructions for Thor..."
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                minLines = 3
                maxLines = 6
                gravity = Gravity.TOP or Gravity.START
                background = pillBg("#070D19", "#334155", 1, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            addView(composeBodyInput)

            attachmentCountTv = TextView(this@RavenCenterActivity).apply {
                visibility = View.GONE
                setTextColor(Color.parseColor("#FDE047"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(2), dp(8), dp(2), dp(2))
            }
            addView(attachmentCountTv)

            attachmentStripScroll = HorizontalScrollView(this@RavenCenterActivity).apply {
                visibility = View.GONE
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            attachmentStripRow = LinearLayout(this@RavenCenterActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            attachmentStripScroll.addView(attachmentStripRow)
            addView(attachmentStripScroll)

            val actionBarRow = LinearLayout(this@RavenCenterActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }

            val plusAttachBtn = Button(this@RavenCenterActivity).apply {
                text = "+ Add Files (Up to 6)"
                isAllCaps = false
                setTextColor(Color.parseColor("#FDE047"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                background = pillBg("#172554", "#F5B942", 2, 99)
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.18f).apply { marginEnd = dp(6) }
                RavenDispatchUiUtils.applySpringPress(this)
                setOnClickListener {
                    if (selectedAttachments.size >= 6) {
                        Toast.makeText(this@RavenCenterActivity, "Already at 6 attachments max - tap X on a thumbnail to swap.", Toast.LENGTH_SHORT).show()
                    } else {
                        pickAttachmentsLauncher.launch(arrayOf("*/*"))
                    }
                }
            }
            actionBarRow.addView(plusAttachBtn)

            composeMicBtn = Button(this@RavenCenterActivity).apply {
                text = "\uD83C\uDFA4"
                isAllCaps = false
                setTextColor(Color.parseColor("#FDE047"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(0, 0, 0, 0)
                background = pillBg("#13203B", "#F5B942", 1, 14)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginEnd = dp(6) }
                RavenDispatchUiUtils.applySpringPress(this)
                setOnClickListener { toggleComposeMic() }
            }
            actionBarRow.addView(composeMicBtn)

            btnSendRaven = Button(this@RavenCenterActivity).apply {
                text = "\uD83E\uDD85 Dispatch"
                isAllCaps = false
                setTextColor(Color.parseColor("#04120A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                background = pillBg("#4ADE80", "#FDE047", 2, 99)
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.95f)
                RavenDispatchUiUtils.applySpringPress(this)
                setOnClickListener { dispatchComposedMessage() }
            }
            actionBarRow.addView(btnSendRaven)
            addView(actionBarRow)
        }
    }

    private fun toggleComposeDrawer(forceOpen: Boolean?) {
        val show = forceOpen ?: (composeDrawer.visibility != View.VISIBLE)
        composeDrawer.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun resolveDisplayName(uri: Uri): String {
        var dispName = "attachment"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    dispName = cursor.getString(idx) ?: dispName
                }
            }
        } catch (_: Exception) {}
        return dispName
    }

    private fun addAttachmentUriToComposer(uri: Uri, fallbackMime: String): Boolean {
        if (selectedAttachments.size >= 6) return false
        if (selectedAttachments.any { it.uri == uri }) return false
        val mime = contentResolver.getType(uri) ?: fallbackMime
        val dispName = resolveDisplayName(uri)
        selectedAttachments.add(PendingAttachment(uri, dispName, mime))
        renderComposerAttachmentStrip()
        return true
    }

    private fun clearComposerAttachments() {
        selectedAttachments.clear()
        renderComposerAttachmentStrip()
    }

    private fun decodeSmallThumbnail(uri: Uri, targetPx: Int): android.graphics.Bitmap? {
        return try {
            val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            var sample = 1
            val maxD = maxOf(opts.outWidth, opts.outHeight)
            while ((maxD / sample) > targetPx * 2) sample *= 2
            BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) { null }
    }

    private fun renderComposerAttachmentStrip() {
        attachmentStripRow.removeAllViews()
        if (selectedAttachments.isEmpty()) {
            attachmentCountTv.visibility = View.GONE
            attachmentStripScroll.visibility = View.GONE
            return
        }
        attachmentCountTv.text = "\uD83D\uDCCE ${selectedAttachments.size} / 6 Attached (tap \u2715 to remove)"
        attachmentCountTv.visibility = View.VISIBLE
        attachmentStripScroll.visibility = View.VISIBLE

        for (idx in selectedAttachments.indices) {
            val att = selectedAttachments[idx]
            val card = FrameLayout(this).apply {
                background = pillBg("#091326", "#F5B942", 1, 12)
                layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { marginEnd = dp(8) }
            }
            if (att.mime.startsWith("image/")) {
                val bmp = decodeSmallThumbnail(att.uri, dp(80))
                if (bmp != null) {
                    card.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) {
                                outline.setRoundRect(0, 0, view.width, view.height, dp(11).toFloat())
                            }
                        }
                        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    })
                }
            }
            if (!att.mime.startsWith("image/") || card.childCount == 0) {
                val iconTxt = when {
                    att.mime.startsWith("video/") -> "\uD83C\uDFAC"
                    att.mime.contains("pdf") -> "\uD83D\uDCC4"
                    else -> "\uD83D\uDCCE"
                }
                val fileCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                }
                fileCol.addView(TextView(this).apply {
                    text = iconTxt
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                    gravity = Gravity.CENTER
                })
                fileCol.addView(TextView(this).apply {
                    text = att.name.take(12)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                })
                card.addView(fileCol)
            }
            val rmBtn = TextView(this).apply {
                text = "\u2715"
                setTextColor(Color.parseColor("#FFFFFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = pillBg("#B91C1C", "#FCA5A5", 1, 99)
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    selectedAttachments.removeAll { it.uri == att.uri }
                    renderComposerAttachmentStrip()
                }
            }
            card.addView(rmBtn)
            attachmentStripRow.addView(card)
        }
    }

    private fun encodeAttachmentBase64(uri: Uri, mime: String): Pair<String, String> =
        encodeAttachmentBase64Static(applicationContext, uri, mime)

    private fun dispatchComposedMessage() {
        val subjRaw = composeSubjectInput.text?.toString()?.trim() ?: ""
        val bodyRaw = composeBodyInput.text?.toString()?.trim() ?: ""
        val batch = selectedAttachments.toList()

        if (bodyRaw.isEmpty() && batch.isEmpty()) {
            Toast.makeText(this, "Enter a message or tap + Add Files first, Boss.", Toast.LENGTH_SHORT).show()
            return
        }

        val msgId = "SENT_${System.currentTimeMillis()}"
        val namesJoined = batch.joinToString(", ") { it.name }
        val firstAtt = batch.firstOrNull()
        val effectiveTitle = when {
            subjRaw.isNotEmpty() -> subjRaw
            batch.size > 1 && bodyRaw.isEmpty() -> "Attachments (${batch.size}): ${namesJoined.take(38)}"
            firstAtt != null && bodyRaw.isEmpty() -> "Attachment: ${firstAtt.name}"
            else -> bodyRaw.take(48)
        }

        val storedMetaArr = JSONArray()
        for (a in batch) {
            storedMetaArr.put(
                JSONObject()
                    .put("uri", a.uri.toString())
                    .put("name", a.name)
                    .put("mime_type", a.mime)
            )
        }

        btnSendRaven.isEnabled = false
        btnSendRaven.text = "Flying..."
        ravenFlightBanner?.triggerSwoop()

        composeSubjectInput.setText("")
        composeBodyInput.setText("")
        clearComposerAttachments()
        toggleComposeDrawer(forceOpen = false)

        bgIo.execute {
            val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
            val localSent = RavenMessageEntity(
                msgId = msgId,
                folder = "SENT",
                sender = "Boss",
                title = effectiveTitle,
                body = if (bodyRaw.isNotEmpty()) bodyRaw else "[Attached ${batch.size} file(s): $namesJoined]",
                attachmentUri = firstAtt?.uri?.toString() ?: "",
                attachmentName = namesJoined,
                attachmentMime = firstAtt?.mime ?: "",
                timestampMs = System.currentTimeMillis(),
                timestampEt = formatEtNow(),
                isRead = true,
                syncStatus = "QUEUED_OFFLINE",
                attachmentsJson = storedMetaArr.toString(),
                isPinned = false
            )
            dao.upsert(localSent)

            runOnUiThread {
                if (activeFolder == "RECEIVED") activeFolder = "ALL"
                refreshLocalFolderView()
            }

            val wireAtts = JSONArray()
            var firstB64 = ""
            var firstMime = firstAtt?.mime ?: ""
            for ((idx, att) in batch.withIndex()) {
                try {
                    val enc = encodeAttachmentBase64(att.uri, att.mime)
                    if (enc.first.isNotEmpty()) {
                        wireAtts.put(
                            JSONObject()
                                .put("name", att.name)
                                .put("mime_type", enc.second)
                                .put("data_b64", enc.first)
                        )
                        if (idx == 0) {
                            firstB64 = enc.first
                            firstMime = enc.second
                        }
                    }
                } catch (_: Exception) {}
            }

            val req = JSONObject()
                .put("action", "raven_center")
                .put("sub_action", "send")
                .put("client_msg_id", msgId)
                .put("title", effectiveTitle)
                .put("message", bodyRaw)
                .put("attachment_b64", firstB64)
                .put("attachment_mime", firstMime)
                .put("attachment_name", namesJoined)
                .put("attachments", wireAtts)

            val resp = sendLedgerWsRpcSync(req, 75L)
            if (resp != null && resp.optString("status") == "ok") {
                val sentObj = resp.optJSONObject("sent_entry")
                dao.upsert(
                    localSent.copy(
                        stagedMediaId = sentObj?.optString("staged_media_id", "") ?: "",
                        stagedExpiresUnix = sentObj?.optLong("staged_expires_unix", 0L) ?: 0L,
                        syncStatus = "SYNCED"
                    )
                )
                val recvObj = resp.optJSONObject("received_entry")
                if (recvObj != null) {
                    dao.upsert(jsonToEntity(recvObj))
                }
                runOnUiThread {
                    btnSendRaven.isEnabled = true
                    btnSendRaven.text = "\uD83E\uDD85 Dispatch"
                    ravenFlightBanner?.triggerSwoop()
                    refreshLocalFolderView()
                    Toast.makeText(this, "Raven Dispatch reply received from Thor!", Toast.LENGTH_SHORT).show()
                }
            } else {
                runOnUiThread {
                    btnSendRaven.isEnabled = true
                    btnSendRaven.text = "\uD83E\uDD85 Dispatch"
                    refreshLocalFolderView()
                    Toast.makeText(this, "Saved offline - will auto-dispatch when signal returns.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun jsonToEntity(o: JSONObject): RavenMessageEntity = jsonToEntityStatic(o)

    private fun syncWithCloudAndFlushOfflineQueue(showToast: Boolean) {
        bgIo.execute {
            flushPendingOfflineSync(applicationContext, showOverlayOnReply = false)
            val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
            val syncResp = sendLedgerWsRpcSync(
                JSONObject().put("action", "raven_center").put("sub_action", "sync"),
                15L
            )
            if (syncResp != null && syncResp.optString("status") == "ok") {
                val existingById = dao.getAllMessages().associateBy { it.msgId }
                val arr = syncResp.optJSONArray("messages") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val incoming = jsonToEntity(obj)
                    val prev = existingById[incoming.msgId]
                    val merged = if (prev != null) {
                        incoming.copy(
                            isRead = prev.isRead || incoming.isRead,
                            isPinned = prev.isPinned,
                            attachmentUri = prev.attachmentUri.ifEmpty { incoming.attachmentUri },
                            attachmentsJson = if (prev.attachmentsJson.length > 4) prev.attachmentsJson else incoming.attachmentsJson
                        )
                    } else {
                        incoming
                    }
                    dao.upsert(merged)
                }
                deduplicateLocalRavenVault(dao)
                runOnUiThread {
                    statusSubTv.text = "\u25CF Sovereign Vault Live"
                    refreshLocalFolderView()
                    if (showToast) Toast.makeText(this, "Raven Dispatch synced!", Toast.LENGTH_SHORT).show()
                }
            } else if (showToast) {
                runOnUiThread {
                    statusSubTv.text = "Offline Dead-Zone \u2022 Cached Vault"
                    Toast.makeText(this, "Offline - showing cached Raven Dispatch vault.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun refreshLocalFolderView() {
        bgIo.execute {
            val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
            val recvCount = dao.getCountByFolder("RECEIVED")
            val unreadCount = dao.getUnreadReceivedCount()
            val sentCount = dao.getCountByFolder("SENT")
            val totalCount = recvCount + sentCount
            val allFolderItems = when (activeFolder) {
                "RECEIVED" -> dao.getMessagesByFolder("RECEIVED")
                "SENT" -> dao.getMessagesByFolder("SENT")
                else -> dao.getAllMessages()
            }
            val alertRx = Regex("\\b(obd|dtc|alert|warning|fault|battery|tpms|brake|engine|guard|backup|error|fail|check engine)\\b", RegexOption.IGNORE_CASE)
            val qLow = searchQuery.lowercase()
            val items = allFolderItems.filter { it ->
                val catOk = when (activeCategoryFilter) {
                    "PINNED" -> it.isPinned
                    "UNREAD" -> !it.isRead
                    "ALERTS" -> alertRx.containsMatchIn(it.title) || alertRx.containsMatchIn(it.body)
                    "LINKS" -> it.linksJson.length > 4 || it.body.contains("http://", true) || it.body.contains("https://", true)
                    "FILES" -> it.attachmentName.isNotBlank() || it.attachmentsJson.length > 4
                    else -> true
                }
                val qOk = qLow.isEmpty() ||
                    it.title.lowercase().contains(qLow) ||
                    it.body.lowercase().contains(qLow) ||
                    it.sender.lowercase().contains(qLow) ||
                    it.attachmentName.lowercase().contains(qLow)
                catOk && qOk
            }

            runOnUiThread {
                btnTabAll.text = "All ($totalCount)"
                btnTabReceived.text = if (unreadCount > 0) "Inbox ($unreadCount new)" else "Inbox ($recvCount)"
                btnTabSent.text = "Sent ($sentCount)"

                val isAll = (activeFolder == "ALL")
                val isRecv = (activeFolder == "RECEIVED")
                val isSent = (activeFolder == "SENT")

                btnTabAll.background = pillBg(if (isAll) "#A855F7" else "#0F172A", "#C084FC", if (isAll) 2 else 1, 14)
                btnTabAll.setTextColor(Color.parseColor(if (isAll) "#FFFFFF" else "#D8B4FE"))

                btnTabReceived.background = pillBg(if (isRecv) "#F5B942" else "#0F172A", "#F5B942", if (isRecv) 2 else 1, 14)
                btnTabReceived.setTextColor(Color.parseColor(if (isRecv) "#050811" else "#FDE047"))

                btnTabSent.background = pillBg(if (isSent) "#38BDF8" else "#0F172A", "#38BDF8", if (isSent) 2 else 1, 14)
                btnTabSent.setTextColor(Color.parseColor(if (isSent) "#050811" else "#7DD3FC"))

                for ((k, btn) in filterChipButtons) {
                    val active = (k == activeCategoryFilter)
                    btn.background = pillBg(if (active) "#F5B942" else "#0F172A", if (active) "#FDE047" else "#334155", if (active) 2 else 1, 99)
                    btn.setTextColor(Color.parseColor(if (active) "#050811" else "#CBD5E1"))
                }
                btnMarkAllRead?.visibility = if (unreadCount > 0) View.VISIBLE else View.GONE

                listContainer.removeAllViews()
                if (items.isEmpty()) {
                    listContainer.addView(TextView(this).apply {
                        text = if (qLow.isNotEmpty() || activeCategoryFilter != "ALL") {
                            "No Dispatches match your current search/filter.\nTap 'All' or clear search to view all ${allFolderItems.size} messages."
                        } else {
                            "No Raven Dispatches yet.\nAsk Thor by voice to send a Raven or tap \u2709 New above to message Thor."
                        }
                        setTextColor(Color.parseColor("#94A3B8"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        gravity = Gravity.CENTER
                        setPadding(dp(20), dp(42), dp(20), dp(42))
                    })
                } else {
                    for (item in items) {
                        listContainer.addView(buildMessageRowCard(item))
                    }
                }
            }
        }
    }

    private fun countItemAttachments(item: RavenMessageEntity): Int {
        try {
            val arr = JSONArray(item.attachmentsJson)
            if (arr.length() > 0) return arr.length()
        } catch (_: Exception) {}
        return if (item.attachmentName.isNotBlank()) 1 else 0
    }

    private fun buildMessageRowCard(item: RavenMessageEntity): LinearLayout {
        val isUnread = (item.folder == "RECEIVED" && !item.isRead)
        val isLiveCall = item.title.contains("LIVE CALL", true) || item.body.contains("[LIVE CALL]", true)
        val accentHex = when {
            isLiveCall -> "#10B981"
            item.syncStatus == "QUEUED_OFFLINE" -> "#FB923C"
            item.isPinned -> "#F59E0B"
            isUnread -> "#FDE047"
            item.folder == "SENT" -> "#38BDF8"
            else -> "#334155"
        }
        val bgHex = if (isUnread) "#11203B" else "#0A1222"

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillBg(bgHex, accentHex, if (isUnread || item.isPinned || isLiveCall) 2 else 1, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { openMessageDetailModal(item) }
        }

        outer.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(accentHex))
            layoutParams = LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
                marginStart = dp(4)
            }
        })

        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(13), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(TextView(this).apply {
            val badges = buildString {
                if (isLiveCall) append("\uD83D\uDCDE LIVE CALL \u2022 ")
                if (item.isPinned) append("\u2605 ")
                if (item.syncStatus == "QUEUED_OFFLINE") append("\u23F3 QUEUED \u2022 ")
                else if (isUnread) append("\u25CF NEW \u2022 ")
            }
            text = "$badges${if (item.folder == "SENT") "You \u2192 Thor" else "Thor \u2192 You"}"
            setTextColor(Color.parseColor(if (item.folder == "SENT") "#7DD3FC" else "#FDE047"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        metaRow.addView(TextView(this).apply {
            text = item.timestampEt.ifBlank { formatEtNow(item.timestampMs) }
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        contentCol.addView(metaRow)

        contentCol.addView(TextView(this).apply {
            text = item.title
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, dp(3))
        })

        val attCount = countItemAttachments(item)
        if (attCount > 0) {
            contentCol.addView(TextView(this).apply {
                val lbl = if (attCount > 1) "\uD83D\uDCCE $attCount Attachments: ${item.attachmentName}" else "\uD83D\uDCCE ${item.attachmentName}"
                text = lbl + (if (item.stagedMediaId.isNotEmpty()) " (48h Cloud Staged)" else "")
                setTextColor(Color.parseColor("#FBBF24"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, 0, dp(3))
            })
        }

        contentCol.addView(TextView(this).apply {
            text = RavenDispatchUiUtils.formatRavenMarkdown(item.body)
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(1).toFloat(), 1.06f)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        })

        if (item.body.length > 220 || item.body.count { it == '\n' } >= 4) {
            contentCol.addView(TextView(this).apply {
                text = "Tap to read full dispatch \u203A"
                setTextColor(Color.parseColor("#38BDF8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4), 0, 0)
            })
        }

        val pillsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val pillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        populateTacticalActionPills(pillsRow, item, includeReplyPill = true)
        pillsScroll.addView(pillsRow)
        contentCol.addView(pillsScroll)

        outer.addView(contentCol)
        return outer
    }

    private fun shareDispatchExternally(item: RavenMessageEntity) {
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, item.title)
                putExtra(Intent.EXTRA_TEXT, "${item.title}\n\n${item.body}")
            }
            startActivity(Intent.createChooser(sendIntent, "Share Raven Dispatch"))
        } catch (e: Exception) {
            Toast.makeText(this, "Share error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun togglePinItem(item: RavenMessageEntity, onDone: (() -> Unit)? = null) {
        val nextPin = !item.isPinned
        bgIo.execute {
            ThorDatabase.getDatabase(applicationContext).ravenMessageDao().setPinned(item.msgId, nextPin)
            runOnUiThread {
                refreshLocalFolderView()
                Toast.makeText(this, if (nextPin) "\u2605 Pinned to Keepers" else "Unpinned", Toast.LENGTH_SHORT).show()
                onDone?.invoke()
            }
        }
    }

    private fun showFullScreenImageDialog(uriStr: String, name: String) {
        val uri = try { Uri.parse(uriStr) } catch (_: Exception) { return }
        val bmp = decodeSmallThumbnail(uri, 1200)
        if (bmp == null) {
            Toast.makeText(this, "Preview unavailable for $name (permission expired or moved).", Toast.LENGTH_SHORT).show()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg("#040812", "#F5B942", 2, 16)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        box.addView(TextView(this).apply {
            text = name
            setTextColor(Color.parseColor("#FDE047"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), dp(8))
        })
        box.addView(ImageView(this).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(440))
        })
        AlertDialog.Builder(this)
            .setView(box)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun populateTacticalActionPills(row: LinearLayout, item: RavenMessageEntity, includeReplyPill: Boolean = true) {
        val seenUrls = mutableSetOf<String>()
        try {
            val arr = JSONArray(item.linksJson)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val u = o?.optString("url", "")?.trim() ?: ""
                val lbl = o?.optString("label", "")?.trim() ?: ""
                if (u.startsWith("http", true) && seenUrls.add(u)) {
                    val host = Uri.parse(u).host?.removePrefix("www.") ?: "Link"
                    row.addView(makeActionPill(if (lbl.isNotEmpty()) "\uD83D\uDD17 ${lbl.take(22)}" else "\uD83D\uDD17 $host", "#0F233D", "#F5B942") {
                        launchExternalUrl(u)
                    })
                }
            }
        } catch (_: Exception) {}
        for (m in Regex("https?://[^\\s<>()\\[\\]]+").findAll(item.body)) {
            val u = m.value.trim('.', ',', ';', ':', ')')
            if (u.isNotEmpty() && seenUrls.add(u)) {
                val host = try { Uri.parse(u).host?.removePrefix("www.") ?: "Link" } catch (_: Exception) { "Link" }
                row.addView(makeActionPill("\uD83D\uDD17 $host", "#0F233D", "#F5B942") { launchExternalUrl(u) })
            }
        }

        val phoneMatch = Regex("(?:\\+?1[-.\\s]?)?\\(?\\d{3}\\)?[-.\\s]\\d{3}[-.\\s]\\d{4}").find(item.body)
        if (phoneMatch != null) {
            val dialDigits = phoneMatch.value.filter { it.isDigit() || it == '+' }
            row.addView(makeActionPill("\uD83D\uDCDE Call $dialDigits", "#082E1A", "#4ADE80") {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialDigits")))
            })
        }

        val addrMatch = Regex(
            "\\b\\d{1,6}\\s+[A-Za-z0-9.'\\-\\s]{2,38}\\b(?:Road|Rd|Street|St|Avenue|Ave|Boulevard|Blvd|Pike|Highway|Hwy|Drive|Dr|Lane|Ln|Way|Parkway|Pkwy)\\b(?:[,\\s]+[A-Za-z\\s]{2,24})?",
            RegexOption.IGNORE_CASE
        ).find(item.body)
        if (addrMatch != null) {
            val navTarget = addrMatch.value.trim()
            row.addView(makeActionPill("\uD83E\uDDED Navigate", "#0B2545", "#38BDF8") {
                val gmm = Uri.parse("google.navigation:q=${Uri.encode(navTarget)}")
                val mapIntent = Intent(Intent.ACTION_VIEW, gmm).apply { setPackage("com.google.android.apps.maps") }
                try {
                    startActivity(mapIntent)
                } catch (_: Exception) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(navTarget)}")))
                }
            })
        }

        row.addView(makeActionPill(if (item.isPinned) "\u2605 Pinned" else "\u2606 Pin", if (item.isPinned) "#451A03" else "#1E293B", "#F59E0B") {
            togglePinItem(item)
        })

        if (item.body.isNotBlank()) {
            row.addView(makeActionPill("\uD83D\uDD0A Replay", "#1E1B4B", "#A78BFA") {
                requestCloudVoiceReplay(this, item.body, localTts)
            })
            row.addView(makeActionPill("\uD83D\uDCE4 Share", "#0B2545", "#38BDF8") {
                shareDispatchExternally(item)
            })
            if (includeReplyPill) {
                row.addView(makeActionPill("\u21A9 Reply", "#082E1A", "#4ADE80") {
                    toggleComposeDrawer(forceOpen = true)
                    composeSubjectInput.setText(formatReplySubject(item.title))
                    composeBodyInput.requestFocus()
                })
            }
        }
    }

    private fun openMessageDetailModal(item: RavenMessageEntity) {
        bgIo.execute {
            ThorDatabase.getDatabase(applicationContext).ravenMessageDao().markRead(item.msgId)
            runOnUiThread { refreshLocalFolderView() }
        }

        var dialogRef: AlertDialog? = null
        val maxReaderScrollPx = (resources.displayMetrics.heightPixels * 0.50f).toInt().coerceAtLeast(dp(220))

        val outerSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg("#070D19", "#D4A234", 2, 20)
            setPadding(dp(16), dp(16), dp(16), dp(14))
        }

        outerSheet.addView(TextView(this).apply {
            val pinLbl = if (item.isPinned) "\u2605 PINNED \u2022 " else ""
            text = "$pinLbl${if (item.folder == "SENT") "SENT TO THOR" else "RECEIVED FROM THOR"} \u2022 ${item.timestampEt.ifBlank { formatEtNow(item.timestampMs) }}"
            setTextColor(Color.parseColor("#F5B942"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
        })
        outerSheet.addView(TextView(this).apply {
            text = item.title
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(8))
        })

        val attMetaList = mutableListOf<Triple<String, String, String>>()
        try {
            val arr = JSONArray(item.attachmentsJson)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                attMetaList.add(Triple(o.optString("uri", ""), o.optString("name", "Attachment ${i + 1}"), o.optString("mime_type", "")))
            }
        } catch (_: Exception) {}
        if (attMetaList.isEmpty() && item.attachmentName.isNotEmpty()) {
            attMetaList.add(Triple(item.attachmentUri, item.attachmentName, item.attachmentMime))
        }
        if (attMetaList.isNotEmpty()) {
            val attScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            }
            val attRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((uStr, aName, aMime) in attMetaList) {
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pillBg("#111C33", "#F5B942", 1, 12)
                    setPadding(dp(8), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
                }
                if (uStr.isNotEmpty() && aMime.startsWith("image/")) {
                    val bmp = decodeSmallThumbnail(Uri.parse(uStr), dp(42))
                    if (bmp != null) {
                        chip.addView(ImageView(this).apply {
                            setImageBitmap(bmp)
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(6) }
                        })
                    }
                    chip.setOnClickListener { showFullScreenImageDialog(uStr, aName) }
                }
                chip.addView(TextView(this).apply {
                    text = "\uD83D\uDCCE ${aName.take(24)}"
                    setTextColor(Color.parseColor("#FDE047"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
                attRow.addView(chip)
            }
            attScroll.addView(attRow)
            outerSheet.addView(attScroll)
        }

        // WO-289 Scroll Fix: Dedicated non-selectable body TextView inside a strictly bounded ScrollView
        // (eliminates Android/OneUI setTextIsSelectable + SpannableStringBuilder touch-steal freeze).
        val scrollMoreHint = TextView(this).apply {
            text = "\u2713 Full dispatch shown"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.VISIBLE
            setPadding(0, dp(2), 0, dp(6))
        }

        fun refreshScrollCue(sv: View) {
            when {
                sv.canScrollVertically(1) -> {
                    scrollMoreHint.text = "\u2193 Swipe up to read more"
                    scrollMoreHint.setTextColor(Color.parseColor("#F5B942"))
                }
                sv.canScrollVertically(-1) -> {
                    scrollMoreHint.text = "\u2713 End of dispatch"
                    scrollMoreHint.setTextColor(Color.parseColor("#64748B"))
                }
                else -> {
                    scrollMoreHint.text = "\u2713 Full dispatch shown"
                    scrollMoreHint.setTextColor(Color.parseColor("#64748B"))
                }
            }
        }

        val detailWrap = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val parentMode = View.MeasureSpec.getMode(heightMeasureSpec)
                val parentSize = View.MeasureSpec.getSize(heightMeasureSpec)
                val cap = if (parentMode != View.MeasureSpec.UNSPECIFIED && parentSize > 0) {
                    minOf(parentSize, maxReaderScrollPx)
                } else {
                    maxReaderScrollPx
                }
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            isSmoothScrollingEnabled = true
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            background = pillBg("#0B1324", "#1E293B", 1, 14)
            setPadding(dp(12), dp(10), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnTouchListener { v, ev ->
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN || ev.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
            setOnScrollChangeListener { v, _, _, _, _ ->
                refreshScrollCue(v)
            }
        }

        val bodyTv = TextView(this).apply {
            text = RavenDispatchUiUtils.formatRavenMarkdown(item.body)
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(dp(2).toFloat(), 1.14f)
            movementMethod = null
            setTextIsSelectable(false)
            isClickable = false
            isFocusable = false
            isLongClickable = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        detailWrap.addView(bodyTv)
        outerSheet.addView(detailWrap)
        outerSheet.addView(scrollMoreHint)

        detailWrap.post { refreshScrollCue(detailWrap) }

        val modalPillsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val modalPillsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        populateTacticalActionPills(modalPillsRow, item, includeReplyPill = false)
        modalPillsScroll.addView(modalPillsRow)
        outerSheet.addView(modalPillsScroll)

        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        actionBar.addView(Button(this).apply {
            text = "\uD83D\uDCCB Copy"
            isAllCaps = false
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg("#1E293B", "#475569", 1, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Raven Dispatch", item.body))
                Toast.makeText(this@RavenCenterActivity, "Copied full dispatch to clipboard.", Toast.LENGTH_SHORT).show()
            }
        })
        actionBar.addView(Button(this).apply {
            text = "\u21A9 Reply"
            isAllCaps = false
            setTextColor(Color.parseColor("#04120A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg("#4ADE80", "#FDE047", 1, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.1f).apply { marginEnd = dp(6) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                dialogRef?.dismiss()
                toggleComposeDrawer(forceOpen = true)
                composeSubjectInput.setText(formatReplySubject(item.title))
                composeBodyInput.requestFocus()
            }
        })
        actionBar.addView(Button(this).apply {
            text = "\uD83D\uDDD1"
            isAllCaps = false
            setTextColor(Color.parseColor("#FECDD3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = pillBg("#4C1D24", "#FB7185", 1, 14)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40)).apply { marginEnd = dp(6) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener {
                AlertDialog.Builder(this@RavenCenterActivity)
                    .setTitle("Delete Raven Dispatch?")
                    .setMessage("Remove \"${item.title.take(60)}\" from your phone and Sovereign Vault?")
                    .setPositiveButton("Delete") { _, _ ->
                        dialogRef?.dismiss()
                        bgIo.execute {
                            ThorDatabase.getDatabase(applicationContext).ravenMessageDao().deleteById(item.msgId)
                            sendLedgerWsRpcSync(
                                JSONObject().put("action", "raven_center").put("sub_action", "delete").put("msg_id", item.msgId),
                                10L
                            )
                            runOnUiThread { refreshLocalFolderView() }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        actionBar.addView(Button(this).apply {
            text = "\u2715"
            isAllCaps = false
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg("#0F172A", "#64748B", 1, 14)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener { dialogRef?.dismiss() }
        })
        outerSheet.addView(actionBar)

        dialogRef = AlertDialog.Builder(this)
            .setView(outerSheet)
            .create()
        dialogRef.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialogRef.show()
        dialogRef.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun makeActionPill(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBg(bgHex, strokeHex, 1, 99)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            minHeight = dp(34)
            minimumHeight = dp(34)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginEnd = dp(6) }
            RavenDispatchUiUtils.applySpringPress(this)
            setOnClickListener { onClick() }
        }
    }

    private fun launchExternalUrl(rawUrl: String) {
        try {
            val clean = if (rawUrl.startsWith("http", true)) rawUrl else "https://$rawUrl"
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            Toast.makeText(this, "Link error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildRavenPedestalBadge(): FrameLayout {
        val innerRad = dp(11).toFloat()
        return FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#FEF08A"),
                    Color.parseColor("#CA8A04"),
                    Color.parseColor("#5A3907"),
                    Color.parseColor("#EAB308"),
                )
            ).apply {
                cornerRadius = dp(13).toFloat()
            }
            setPadding(dp(2), dp(2), dp(2), dp(2))
            elevation = dp(6).toFloat()

            val inner = FrameLayout(this@RavenCenterActivity).apply {
                setBackgroundColor(Color.parseColor("#060A14"))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, innerRad)
                    }
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val bOpts = BitmapFactory.Options().apply {
                inSampleSize = 4
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            perchedBadgeBmp = try { BitmapFactory.decodeResource(resources, R.drawable.raven_storm_base_hd, bOpts) } catch (_: Exception) { null }
            emptyBadgeBmp = try { BitmapFactory.decodeResource(resources, R.drawable.empty_pedestal_base_hd, bOpts) } catch (_: Exception) { null }
            val pImg = ImageView(this@RavenCenterActivity).apply {
                val initBmp = perchedBadgeBmp
                if (initBmp != null) setImageBitmap(initBmp) else setImageResource(R.drawable.raven_storm_base_hd)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            pedestalImgView = pImg
            inner.addView(pImg)
            inner.addView(View(this@RavenCenterActivity).apply {
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(1), Color.parseColor("#66FEF08A"))
                    cornerRadius = innerRad
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
            addView(inner)
        }
    }

    private fun pillBg(fillHex: String, strokeHex: String, strokeDp: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
