package com.example.thormobile

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * WO-258: Proactive Local-First Reflex Router.
 * - Opt-in toggle (default OFF = Cloud fast-path).
 * - Executes zero-latency device actions (flashlight, rear camera, battery, live signal, quick notes, apps).
 * - Auto-syncs offline quick notes to Sovereign VPS /api/ledger on signal restore.
 */
object ThorLocalReflexRouter {

    private const val TAG = "ThorLocalReflex"
    private const val PREFS_NAME = "thor_overlay_v2"
    private const val KEY_LOCAL_FIRST = "wo258_local_first_reflex_enabled"
    private const val QUICK_NOTES_FILE = "thor_offline_quick_notes.jsonl"
    private const val CLOUD_URL = "https://api.thegodofthunder.com"
    private const val SOVEREIGN_TOKEN = "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"

    private val syncExecutor = Executors.newSingleThreadExecutor()

    fun isLocalFirstEnabled(context: Context): Boolean {
        return try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_LOCAL_FIRST, false)
        } catch (_: Exception) {
            false
        }
    }

    fun setLocalFirstEnabled(context: Context, enabled: Boolean): Boolean {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LOCAL_FIRST, enabled)
                .apply()
        } catch (_: Exception) {}
        Log.i(TAG, "WO-258 Local-First Reflex mode set to: $enabled")
        return enabled
    }

    fun toggleLocalFirst(context: Context): Boolean {
        return setLocalFirstEnabled(context, !isLocalFirstEnabled(context))
    }

    fun readBatteryStatus(context: Context): Pair<Int, Boolean> {
        return try {
            val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val statusIntent = context.applicationContext.registerReceiver(null, ifilter)
            val level = statusIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = statusIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
            val st = statusIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = (st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
            Pair(pct, charging)
        } catch (_: Exception) {
            Pair(-1, false)
        }
    }

    fun buildLocalDeviceContext(context: Context): String {
        val (battPct, charging) = readBatteryStatus(context)
        val sig = NetworkSentinel.latestSnapshot
        val timeStr = SimpleDateFormat("h:mm a, EEEE MMM d", Locale.US).format(Date())
        val battTxt = if (battPct >= 0) "$battPct% (${if (charging) "charging" else "on battery"})" else "unknown"
        val torchTxt = if (ThorFlashlightAndLensService.isTorchOn) "ON" else "OFF"
        val camTxt = if (ThorFlashlightAndLensService.isRearCameraActive) "ON" else "OFF"
        return "Live Note 20 Ultra telemetry: Time=$timeStr | Battery=$battTxt | Signal=${sig.shortBadge()} (${sig.state}) | Flashlight=$torchTxt | RearCamera=$camTxt."
    }

    fun executeActionTag(context: Context, tagName: String, payload: String = ""): String? {
        val appCtx = context.applicationContext
        return when (tagName.uppercase(Locale.US)) {
            "TORCH_ON" -> {
                ThorFlashlightAndLensService.setTorch(appCtx, true)
                "Flashlight is on, Boss."
            }
            "TORCH_OFF" -> {
                ThorFlashlightAndLensService.setTorch(appCtx, false)
                "Flashlight is off, Boss."
            }
            "REAR_CAM_ON" -> {
                ThorFlashlightAndLensService.startRearCamera(appCtx, ThorFlashlightAndLensService.isTorchOn)
                "Rear camera lens is live, Boss."
            }
            "REAR_CAM_OFF" -> {
                ThorFlashlightAndLensService.stopRearCamera(appCtx)
                "Rear camera closed, Boss."
            }
            "BATTERY_STATUS" -> {
                val (pct, charging) = readBatteryStatus(appCtx)
                if (pct >= 0) {
                    "Your Note 20 Ultra battery is at $pct percent${if (charging) " and charging" else ""}, Boss."
                } else {
                    "I couldn't read the battery level right now, Boss."
                }
            }
            "SIGNAL_STATUS" -> {
                NetworkSentinel.latestSnapshot.spokenSummary()
            }
            "OPEN_RAVEN" -> {
                try {
                    val i = Intent(appCtx, RavenCenterActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appCtx.startActivity(i)
                } catch (_: Exception) {}
                "Opening Raven Center, Boss."
            }
            "OPEN_OBD" -> {
                try {
                    val i = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("$CLOUD_URL/obd?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    appCtx.startActivity(i)
                } catch (_: Exception) {}
                "Opening the OBD Shop Console, Boss."
            }
            "QUICK_NOTE" -> {
                val cleanNote = payload.trim()
                if (cleanNote.isNotEmpty()) {
                    queueQuickNote(appCtx, cleanNote)
                    "Saved that quick note locally, Boss — it'll sync to your vault automatically."
                } else {
                    null
                }
            }
            else -> null
        }
    }

    fun queueQuickNote(context: Context, noteText: String) {
        val appCtx = context.applicationContext
        syncExecutor.execute {
            try {
                val f = File(appCtx.filesDir, QUICK_NOTES_FILE)
                val row = JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("note", noteText.take(600))
                    .toString()
                f.appendText(row + "\n", Charsets.UTF_8)
                Log.i(TAG, "Queued WO-258 local quick note (${noteText.length} chars).")
                if (NetworkSentinel.latestSnapshot.connected) {
                    flushQueuedQuickNotesSync(appCtx)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to queue quick note: ${e.message}")
            }
        }
    }

    fun flushQueuedQuickNotesInBackground(context: Context) {
        val appCtx = context.applicationContext
        syncExecutor.execute { flushQueuedQuickNotesSync(appCtx) }
    }

    private fun flushQueuedQuickNotesSync(appCtx: Context) {
        val f = File(appCtx.filesDir, QUICK_NOTES_FILE)
        if (!f.exists() || f.length() == 0L) return
        val lines = try { f.readLines(Charsets.UTF_8).filter { it.isNotBlank() } } catch (_: Exception) { return }
        if (lines.isEmpty()) return
        val remaining = ArrayList<String>()
        var synced = 0
        for (ln in lines) {
            try {
                val j = JSONObject(ln)
                val note = j.optString("note", "").trim()
                if (note.isEmpty()) continue
                val q = URLEncoder.encode("[LOCAL QUICK NOTE] $note", "UTF-8")
                val conn = URL("$CLOUD_URL/api/ledger?action=add&category=note&content=$q&key=$SOVEREIGN_TOKEN")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                val code = conn.responseCode
                conn.disconnect()
                if (code == 200) {
                    synced++
                } else {
                    remaining.add(ln)
                }
            } catch (_: Exception) {
                remaining.add(ln)
            }
        }
        try {
            if (remaining.isEmpty()) {
                f.delete()
            } else {
                f.writeText(remaining.joinToString("\n") + "\n", Charsets.UTF_8)
            }
        } catch (_: Exception) {}
        if (synced > 0) {
            Log.i(TAG, "WO-258 synced $synced queued local quick note(s) to Sovereign VPS ledger.")
        }
    }
}
