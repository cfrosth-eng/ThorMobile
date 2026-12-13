package com.example.thormobile

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * WO-233 + WO-232: Native Health Cam (Pictures/Thor_Food), Offline Batch Queue & CPAP BLE Scanner.
 * - Routes meal photos directly into Pictures/Thor_Food via MediaStore (keeps main camera roll clean).
 * - Supports Save-for-Later (discreet dinner mode), Analyze-Now (with dead-zone auto-retry),
 *   Gallery Pick, CPAP Screen / Med Bottle / Medical Doc scan modes, and live BLE CPAP GATT discovery.
 */
class ThorHealthCameraActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ThorHealthCam"
        private const val QUEUE_FILE = "thor_health_photo_queue.json"
        private const val CLOUD_URL = "https://api.thegodofthunder.com"
        private const val WS_LEDGER_URL = "wss://api.thegodofthunder.com/ws-ledger"
        private const val SOVEREIGN_TOKEN = "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"
        private val ioExec = Executors.newSingleThreadExecutor()
        private val wsClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(55, TimeUnit.SECONDS)
            .build()

        @Synchronized
        fun loadQueue(context: Context): JSONArray {
            val f = File(context.applicationContext.filesDir, QUEUE_FILE)
            if (!f.exists()) return JSONArray()
            return try { JSONArray(f.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONArray() }
        }

        @Synchronized
        fun saveQueue(context: Context, arr: JSONArray) {
            try {
                File(context.applicationContext.filesDir, QUEUE_FILE).writeText(arr.toString(), Charsets.UTF_8)
            } catch (_: Exception) {}
        }

        fun getPendingCount(context: Context): Int = loadQueue(context).length()

        fun enqueuePhotoItem(
            context: Context,
            uriStr: String,
            relPath: String,
            scanMode: String,
            caption: String,
            autoSync: Boolean,
        ) {
            val arr = loadQueue(context)
            arr.put(
                JSONObject()
                    .put("id", "HC_${System.currentTimeMillis()}")
                    .put("uri", uriStr)
                    .put("rel_path", relPath)
                    .put("scan_mode", scanMode)
                    .put("caption", caption)
                    .put("auto_sync", autoSync)
                    .put("ts", System.currentTimeMillis())
            )
            saveQueue(context, arr)
        }

        fun compressUriToJpegBase64(context: Context, uri: Uri, maxDim: Int = 1280): String? {
            return try {
                val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
                var sample = 1
                while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) sample *= 2
                val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, decOpts) ?: return null
                val scale = minOf(1.0f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat())
                val finalBmp = if (scale < 0.99f) {
                    Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
                } else bmp
                val bos = ByteArrayOutputStream()
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                if (finalBmp !== bmp) finalBmp.recycle()
                bmp.recycle()
                Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
            } catch (e: Exception) {
                Log.w(TAG, "Compress photo failed: ${e.message}")
                null
            }
        }

        fun sendHealthHubWsSync(payload: JSONObject): JSONObject? {
            val latch = CountDownLatch(1)
            var result: JSONObject? = null
            val req = Request.Builder()
                .url("$WS_LEDGER_URL?key=$SOVEREIGN_TOKEN")
                .addHeader("X-Thor-Key", SOVEREIGN_TOKEN)
                .build()
            val ws = wsClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(payload.toString())
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try { result = JSONObject(text) } catch (_: Exception) {}
                    webSocket.close(1000, "done")
                    latch.countDown()
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "WS health_hub failure: ${t.message}")
                    latch.countDown()
                }
            })
            latch.await(50, TimeUnit.SECONDS)
            try { ws.cancel() } catch (_: Exception) {}
            return result
        }

        /** Auto-flushes only auto_sync=true items (e.g., dead-zone Analyze-Now snaps) on signal restore. */
        fun flushAutoAnalyzeQueueInBackground(context: Context) {
            val appCtx = context.applicationContext
            ioExec.execute { flushQueueSync(appCtx, includeManualPending = false) }
        }

        fun flushQueueSync(appCtx: Context, includeManualPending: Boolean): Pair<Int, Int> {
            val arr = loadQueue(appCtx)
            if (arr.length() == 0) return Pair(0, 0)
            val remaining = JSONArray()
            var okCount = 0
            var failCount = 0
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val autoSync = item.optBoolean("auto_sync", false)
                if (!includeManualPending && !autoSync) {
                    remaining.put(item)
                    continue
                }
                val uriStr = item.optString("uri", "")
                val b64 = if (uriStr.isNotEmpty()) compressUriToJpegBase64(appCtx, Uri.parse(uriStr)) else null
                if (b64.isNullOrEmpty()) {
                    failCount++
                    continue
                }
                val payload = JSONObject()
                    .put("action", "health_hub")
                    .put("sub_action", "analyze_photo")
                    .put("scan_mode", item.optString("scan_mode", "meal"))
                    .put("caption", item.optString("caption", ""))
                    .put("photo_rel_path", item.optString("rel_path", ""))
                    .put("image_b64", b64)
                    .put("mime_type", "image/jpeg")
                    .put("dispatch_raven", true)
                val resp = sendHealthHubWsSync(payload)
                if (resp != null && resp.optBoolean("ok", false)) {
                    okCount++
                } else {
                    failCount++
                    remaining.put(item)
                }
            }
            saveQueue(appCtx, remaining)
            return Pair(okCount, failCount)
        }
    }

    private var selectedMode = "meal"
    private var pendingCaptureUri: Uri? = null
    private var pendingCaptureRelPath: String = ""
    private var pendingCaptureAnalyzeNow = false

    private lateinit var captionEt: EditText
    private lateinit var statusTv: TextView
    private lateinit var queueCountTv: TextView
    private lateinit var bleResultsBox: LinearLayout
    private val modeButtons = LinkedHashMap<String, TextView>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val discoveredBle = LinkedHashMap<String, Pair<BluetoothDevice, Int>>()
    private var activeBleCallback: ScanCallback? = null

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCaptureUri
        val rel = pendingCaptureRelPath
        val analyzeNow = pendingCaptureAnalyzeNow
        pendingCaptureUri = null
        if (!saved || uri == null) {
            if (uri != null) {
                try { contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            }
            statusTv.text = "Capture canceled — no empty file saved."
            return@registerForActivityResult
        }
        val cap = captionEt.text.toString().trim()
        captionEt.setText("")
        if (analyzeNow) {
            analyzeCapturedUri(uri, rel, selectedMode, cap)
        } else {
            enqueuePhotoItem(this, uri.toString(), rel, selectedMode, cap, autoSync = false)
            refreshQueueBadge()
            statusTv.text = "Saved discreetly to $rel (tagged Pending Review for later)."
            Toast.makeText(this, "Saved to Pictures/Thor_Food — review anytime!", Toast.LENGTH_SHORT).show()
        }
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val cap = captionEt.text.toString().trim()
        captionEt.setText("")
        analyzeCapturedUri(uri, "Gallery Pick", selectedMode, cap)
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun makeBtn(label: String, bgHex: String, strokeHex: String, txtHex: String = "#F8FAFC", onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(txtHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { onClick() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { actionBar?.hide() } catch (_: Throwable) {}
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#050811")

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#050811")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }

        val hdr = TextView(this).apply {
            text = "Thor Health Cam & CPAP Scanner"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sub = TextView(this).apply {
            text = "Saves directly to Pictures/Thor_Food • Main camera roll stays clean"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(14))
        }
        root.addView(hdr)
        root.addView(sub)

        // Mode chips row
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
        }
        listOf(
            "meal" to "Meal Plate",
            "cpap_screen" to "CPAP Screen",
            "med_bottle" to "Med Bottle",
            "medical_doc" to "Med Doc",
        ).forEach { (key, title) ->
            val chip = TextView(this).apply {
                text = title
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6), dp(9), dp(6), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                setOnClickListener {
                    selectedMode = key
                    paintModeChips()
                }
            }
            modeButtons[key] = chip
            modeRow.addView(chip)
        }
        root.addView(modeRow)
        paintModeChips()

        // Optional quick caption
        captionEt = EditText(this).apply {
            hint = "Optional note (e.g. 8oz ribeye, butter, ate half — or leave blank)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1324"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#23324D"))
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
        }
        root.addView(captionEt)

        // 3 primary capture buttons
        root.addView(makeBtn("Snap & Save for Later (Pictures/Thor_Food)", "#0B291C", "#22C55E", "#BBF7D0") {
            launchDirectThorFoodCapture(analyzeNow = false)
        })
        root.addView(makeBtn("Snap & Analyze Now (Instant Vision -> Postgres 17)", "#0C2B3B", "#22D3EE", "#CFFAFE") {
            launchDirectThorFoodCapture(analyzeNow = true)
        })
        root.addView(makeBtn("Pick Existing Photo or CPAP App Screenshot", "#172033", "#64748B", "#E2E8F0") {
            pickImageLauncher.launch("image/*")
        })

        // Status line
        statusTv = TextView(this).apply {
            text = "Ready. Choose a mode above or snap discreetly at dinner."
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        root.addView(statusTv)

        // Pending Batch Queue card
        queueCountTv = TextView(this).apply {
            setTextColor(Color.parseColor("#FDE68A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        root.addView(queueCountTv)
        root.addView(makeBtn("Batch Review All Pending Thor_Food Photos Now", "#3B2606", "#F59E0B", "#FEF08A") {
            runBatchReviewNow()
        })

        // CPAP Bluetooth (BLE) Scanner section
        val bleHdr = TextView(this).apply {
            text = "Sleep Apnea / CPAP Bluetooth (BLE) Probe"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(6))
        }
        root.addView(bleHdr)
        root.addView(makeBtn("Scan Nearby Bluetooth CPAP Devices (6 sec)", "#0F1D36", "#38BDF8", "#BAE6FD") {
            startCpapBleScan()
        })
        bleResultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(bleResultsBox)

        // Open Full Health Hub web room
        root.addView(makeBtn("Open Holistic Health Hub (/health-hub)", "#2D1126", "#EC4899", "#FBCFE8") {
            val url = "$CLOUD_URL/health-hub?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}"
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        })

        scroll.addView(root)
        setContentView(scroll)
        refreshQueueBadge()
    }

    private fun paintModeChips() {
        for ((k, tv) in modeButtons) {
            val active = (k == selectedMode)
            tv.setTextColor(Color.parseColor(if (active) "#04131C" else "#94A3B8"))
            tv.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (active) "#22D3EE" else "#0C1322"))
                cornerRadius = dp(9).toFloat()
                setStroke(dp(1), Color.parseColor(if (active) "#22D3EE" else "#23324D"))
            }
        }
    }

    private fun refreshQueueBadge() {
        val cnt = getPendingCount(this)
        queueCountTv.text = if (cnt > 0) "$cnt photo(s) waiting in Pictures/Thor_Food batch queue" else "Pending Thor_Food batch queue: 0"
    }

    private fun launchDirectThorFoodCapture(analyzeNow: Boolean) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = when (selectedMode) {
            "cpap_screen" -> "THOR_CPAP_"
            "med_bottle" -> "THOR_MED_"
            "medical_doc" -> "THOR_DOC_"
            else -> "THOR_FOOD_"
        }
        val dispName = "${prefix}${stamp}.jpg"
        val relFolder = Environment.DIRECTORY_PICTURES + "/Thor_Food"
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, dispName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relFolder)
            }
        }
        val uri = try { contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) } catch (e: Exception) {
            Log.e(TAG, "MediaStore insert failed", e)
            null
        }
        if (uri == null) {
            Toast.makeText(this, "Could not create Pictures/Thor_Food entry.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingCaptureUri = uri
        pendingCaptureRelPath = "$relFolder/$dispName"
        pendingCaptureAnalyzeNow = analyzeNow
        takePictureLauncher.launch(uri)
    }

    private fun analyzeCapturedUri(uri: Uri, relPath: String, mode: String, cap: String) {
        statusTv.text = "Compressing & analyzing ($mode) via Thor Sovereign VPS..."
        ioExec.execute {
            val b64 = compressUriToJpegBase64(applicationContext, uri)
            if (b64.isNullOrEmpty()) {
                uiHandler.post { statusTv.text = "Could not read photo bytes." }
                return@execute
            }
            val payload = JSONObject()
                .put("action", "health_hub")
                .put("sub_action", "analyze_photo")
                .put("scan_mode", mode)
                .put("caption", cap)
                .put("photo_rel_path", relPath)
                .put("image_b64", b64)
                .put("mime_type", "image/jpeg")
                .put("dispatch_raven", true)
            val resp = sendHealthHubWsSync(payload)
            if (resp != null && resp.optBoolean("ok", false)) {
                uiHandler.post {
                    statusTv.text = "Analyzed & logged to Postgres 17! Raven Card sent."
                    Toast.makeText(this, "Logged to Holistic Health Hub!", Toast.LENGTH_SHORT).show()
                }
            } else {
                enqueuePhotoItem(applicationContext, uri.toString(), relPath, mode, cap, autoSync = true)
                uiHandler.post {
                    refreshQueueBadge()
                    statusTv.text = "Offline or VPS busy — queued to auto-analyze on signal restore."
                    Toast.makeText(this, "Saved offline — will auto-analyze on reconnect.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun runBatchReviewNow() {
        val cnt = getPendingCount(this)
        if (cnt == 0) {
            Toast.makeText(this, "No pending photos in queue.", Toast.LENGTH_SHORT).show()
            return
        }
        statusTv.text = "Batch-analyzing $cnt queued photo(s) with Thor Vision..."
        ioExec.execute {
            val (okCnt, failCnt) = flushQueueSync(applicationContext, includeManualPending = true)
            uiHandler.post {
                refreshQueueBadge()
                statusTv.text = "Batch review finished: $okCnt logged to Postgres 17" + (if (failCnt > 0) " ($failCnt still queued)" else ".")
                Toast.makeText(this, "Batch review: $okCnt logged!", Toast.LENGTH_LONG).show()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startCpapBleScan() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val okScan = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            val okConn = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (!okScan || !okConn) {
                Toast.makeText(this, "Grant Nearby Devices (Bluetooth) permission first.", Toast.LENGTH_LONG).show()
                return
            }
        }
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bm?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            Toast.makeText(this, "Turn Bluetooth ON to scan for your CPAP machine.", Toast.LENGTH_LONG).show()
            return
        }
        discoveredBle.clear()
        bleResultsBox.removeAllViews()
        statusTv.text = "Scanning BLE for 6 seconds — stand near your CPAP machine..."

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val name = try { dev.name } catch (_: Exception) { null } ?: return
                if (name.isBlank()) return
                val mac = dev.address ?: return
                if (!discoveredBle.containsKey(mac)) {
                    discoveredBle[mac] = Pair(dev, result.rssi)
                    uiHandler.post { renderBleDeviceRow(dev, name, mac, result.rssi) }
                }
            }
        }
        activeBleCallback = cb
        try {
            scanner.startScan(cb)
            uiHandler.postDelayed({
                try { scanner.stopScan(cb) } catch (_: Exception) {}
                activeBleCallback = null
                statusTv.text = "BLE scan complete: found ${discoveredBle.size} named device(s). Tap your CPAP to probe & save."
            }, 6000L)
        } catch (e: Exception) {
            statusTv.text = "BLE scan error: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    private fun renderBleDeviceRow(dev: BluetoothDevice, name: String, mac: String, rssi: Int) {
        val isLikelyCpap = Regex("resmed|airsense|aircurve|airmini|dreamstation|philips|cpap|bipap|bmc|luna|fisher", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val label = (if (isLikelyCpap) "[CPAP MATCH] " else "") + "$name ($mac) • ${rssi}dBm — Tap to Probe & Save"
        bleResultsBox.addView(
            makeBtn(label, if (isLikelyCpap) "#0B3320" else "#101829", if (isLikelyCpap) "#22C55E" else "#334155") {
                probeAndSaveBleDevice(dev, name, mac)
            }
        )
    }

    @SuppressLint("MissingPermission")
    private fun probeAndSaveBleDevice(dev: BluetoothDevice, name: String, mac: String) {
        statusTv.text = "Probing GATT services on $name..."
        val svcUuids = ArrayList<String>()
        var saved = false
        val finishSave = {
            if (!saved) {
                saved = true
                ioExec.execute {
                    val jArr = JSONArray()
                    svcUuids.forEach { jArr.put(it) }
                    val resp = sendHealthHubWsSync(
                        JSONObject()
                            .put("action", "health_hub")
                            .put("sub_action", "save_cpap_device")
                            .put("cpap_bt_name", name)
                            .put("cpap_bt_mac", mac)
                            .put("cpap_ble_services", jArr)
                    )
                    uiHandler.post {
                        statusTv.text = if (resp?.optBoolean("ok") == true) {
                            "Saved CPAP BT '$name' ($mac) with ${svcUuids.size} GATT service(s) to Health Hub!"
                        } else {
                            "Probed ${svcUuids.size} GATT services on $name (offline — retry save when online)."
                        }
                    }
                }
            }
        }
        try {
            val gatt = dev.connectGatt(this, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        g.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        try { g.close() } catch (_: Exception) {}
                        finishSave()
                    }
                }
                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                    g.services?.forEach { s -> svcUuids.add(s.uuid.toString()) }
                    try { g.disconnect() } catch (_: Exception) {}
                    try { g.close() } catch (_: Exception) {}
                    finishSave()
                }
            })
            uiHandler.postDelayed({
                try { gatt?.close() } catch (_: Exception) {}
                finishSave()
            }, 7000L)
        } catch (_: Exception) {
            finishSave()
        }
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        val cb = activeBleCallback
        if (cb != null) {
            try {
                val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                bm?.adapter?.bluetoothLeScanner?.stopScan(cb)
            } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}
