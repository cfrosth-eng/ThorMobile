package com.example.thormobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * WO-218: NORSE THOR SOVEREIGN COCKPIT
 * - Chiseled gold serif Odin inscription ("Whosoever holds this hammer...") at top.
 * - Forged gold-beveled Mjolnir-on-Pedestal hero emblem directly below the inscription.
 * - Clean 2-column straight-down grid of 10 classic round floating Mjolnir orbs (minimal labels + live pills).
 * - Clean forged-iron Norse buttons for external platforms & cloud links (duplicate Google AI Studio removed).
 */
class MainActivity : AppCompatActivity() {

    private val CLOUD_URL = "https://api.thegodofthunder.com"
    private val SOVEREIGN_TOKEN = "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"
    private val uiIo = Executors.newSingleThreadExecutor()

    private data class OrbTileRefs(
        val ringFrame: FrameLayout,
        val statusPill: TextView,
        val card: LinearLayout,
    )

    private var voiceOrbRefs: OrbTileRefs? = null
    private var sagaOrbRefs: OrbTileRefs? = null
    private var displayShareOrbRefs: OrbTileRefs? = null
    private var torchOrbRefs: OrbTileRefs? = null
    private var rearCamOrbRefs: OrbTileRefs? = null
    private var ravenOrbRefs: OrbTileRefs? = null
    private var localReflexOrbRefs: OrbTileRefs? = null
    private var roadSignalOrbRefs: OrbTileRefs? = null
    private var lastSignalBadgeKey: String = ""
    private var ravenCenterBadgeTv: TextView? = null
    private var lastUiStateMask: Int = -1

    private val toggleUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val toggleUiTicker = object : Runnable {
        override fun run() {
            updateVoiceToggleButtonAppearance()
            toggleUiHandler.postDelayed(this, 450L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { actionBar?.hide() } catch (_: Throwable) {}
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#04060D")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#04060D")

        requestNeededPermissions()
        ThorFlashlightAndLensService.ensureTorchListener(this)
        ObdLinkAutoWatchdog.attachContext(this)
        ObdLinkAutoWatchdog.startAutonomousWatchdog(CLOUD_URL)
        VikingPopupOverlayManager.start(this, CLOUD_URL)
        RavenHeraldService.ensureRunning(this)

        val outerFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#04060D"))
        }
        try {
            assets.open("norse_art/hall_backdrop.png").use { inp ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 2; inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
                val bmp = BitmapFactory.decodeStream(inp, null, opts)
                if (bmp != null) {
                    outerFrame.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        alpha = 0.16f
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        )
                    })
                }
            }
        } catch (_: Exception) {}

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(22), dp(16), dp(36))
        }

        // ====================================================================
        // 1. ODIN'S INSCRIPTION (CHISELED NORSE GOLD HEADER)
        // ====================================================================
        root.addView(buildRunicDivider("ᚦ  ·  ᛟ  ·  ᚱ"))

        val oathTv = TextView(this).apply {
            text = "“WHOSOEVER HOLDS THIS HAMMER,\nIF HE BE WORTHY,\nSHALL POSSESS THE POWER OF THOR”"
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            letterSpacing = 0.08f
            setLineSpacing(dp(4).toFloat(), 1.0f)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FDE68A"))
            setShadowLayer(10f, 0f, 3f, Color.parseColor("#CC000000"))
            setPadding(dp(8), dp(8), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val tv = v as TextView
                if (tv.height > 0) {
                    tv.paint.shader = LinearGradient(
                        0f, 0f, 0f, tv.height.toFloat(),
                        intArrayOf(
                            Color.parseColor("#FFFBEB"),
                            Color.parseColor("#FDE047"),
                            Color.parseColor("#CA8A04"),
                        ),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    tv.invalidate()
                }
            }
        }
        root.addView(oathTv)

        // ====================================================================
        // 2. MJOLNIR ON PEDESTAL HERO EMBLEM DIRECTLY UNDERNEATH INSCRIPTION
        // ====================================================================
        root.addView(buildMjolnirPedestalHero())

        // ====================================================================
        // 3. 5-SECTION NORSE COMMAND DECK (22 ORBS — WO-296 REORGANIZED)
        // ====================================================================
        val orbGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        // --- SECTION 1: VOICE & COMMS (Instant Road Access) ---
        orbGrid.addView(buildNorseSectionDivider("ᚫ   VOICE & COMMS   ᚫ"))

        // Row 1: Floating Thor + Saga Interpreter (Standalone ON/OFF without waking Thor)
        val (voiceCard, voiceRefs) = buildClassicOrbTile(
            label = "Floating Thor",
            iconRes = R.drawable.orb_classic_gold,
            accentHex = "#EAB308",
            initialStatus = "OFF",
        ) { toggleFloatingThorOverlay() }
        voiceOrbRefs = voiceRefs

        val (sagaCard, sagaRefs) = buildClassicOrbTile(
            label = "Saga Interpreter",
            iconRes = R.drawable.orb_classic_cyan,
            accentHex = "#22D3EE",
            initialStatus = if (SagaInterpreterActivity.isSagaSessionActive) "LIVE" else "OFF",
        ) {
            startActivity(Intent(this@MainActivity, SagaInterpreterActivity::class.java))
        }
        sagaOrbRefs = sagaRefs
        orbGrid.addView(buildTwoColRow(voiceCard, sagaCard))

        // Row 2: Raven Dispatch + Thor Chat
        val (ravenCard, ravenRefs) = buildClassicOrbTile(
            label = "Raven Dispatch",
            iconRes = R.drawable.orb_classic_crimson,
            accentHex = "#EF4444",
            initialStatus = "INBOX",
        ) { startActivity(Intent(this, RavenCenterActivity::class.java)) }
        ravenOrbRefs = ravenRefs
        ravenCenterBadgeTv = ravenRefs.statusPill

        val (chatCard, _) = buildClassicOrbTile(
            label = "Thor Chat",
            iconRes = R.drawable.orb_classic_sapphire,
            accentHex = "#3B82F6",
            initialStatus = null,
        ) {
            openInBrowser("$CLOUD_URL/chat?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        orbGrid.addView(buildTwoColRow(ravenCard, chatCard))

        // --- SECTION 2: LIVE HARDWARE & ROAD (Driving Tools) ---
        orbGrid.addView(buildNorseSectionDivider("ᚦ   LIVE HARDWARE & ROAD   ᚦ"))

        // Row 3: Display Share + Rear Camera
        val (dsCard, dsRefs) = buildClassicOrbTile(
            label = "Display Share",
            iconRes = R.drawable.orb_classic_cyan,
            accentHex = "#38BDF8",
            initialStatus = "OFF",
        ) {
            if (ThorDisplayShareService.isDisplayShareActive) {
                ThorDisplayShareService.stopSharing(this@MainActivity)
                Toast.makeText(this@MainActivity, "Display Share OFF", Toast.LENGTH_SHORT).show()
            } else {
                DisplayShareConsentActivity.launchConsent(this@MainActivity)
            }
            toggleUiHandler.postDelayed({ updateVoiceToggleButtonAppearance() }, 250L)
        }
        displayShareOrbRefs = dsRefs

        val (camCard, camRefs) = buildClassicOrbTile(
            label = "Rear Camera",
            iconRes = R.drawable.orb_classic_emerald,
            accentHex = "#10B981",
            initialStatus = "OFF",
        ) {
            if (ThorFlashlightAndLensService.isRearCameraActive) {
                ThorFlashlightAndLensService.stopRearCamera(this@MainActivity)
                Toast.makeText(this@MainActivity, "Rear Camera OFF", Toast.LENGTH_SHORT).show()
            } else {
                ThorFlashlightAndLensService.startRearCamera(
                    this@MainActivity,
                    ThorFlashlightAndLensService.isTorchOn,
                )
            }
            toggleUiHandler.postDelayed({ updateVoiceToggleButtonAppearance() }, 250L)
        }
        rearCamOrbRefs = camRefs
        orbGrid.addView(buildTwoColRow(dsCard, camCard))

        // Row 4: Flashlight + OBD Reader
        val (torchCard, torchRefs) = buildClassicOrbTile(
            label = "Flashlight",
            iconRes = R.drawable.orb_classic_amber,
            accentHex = "#FF7A00",
            initialStatus = "OFF",
        ) {
            val on = ThorFlashlightAndLensService.toggleTorch(this@MainActivity)
            Toast.makeText(this@MainActivity, if (on) "Flashlight ON" else "Flashlight OFF", Toast.LENGTH_SHORT).show()
            updateVoiceToggleButtonAppearance()
        }
        torchOrbRefs = torchRefs

        val (obdCard, _) = buildClassicOrbTile(
            label = "OBD Reader",
            iconRes = R.drawable.orb_classic_bronze,
            accentHex = "#D97706",
            initialStatus = "NATIVE",
        ) {
            startActivity(
                Intent(this@MainActivity, ObdTelemetryActivity::class.java).apply {
                    putExtra("cloud_url", CLOUD_URL)
                    putExtra("sovereign_token", SOVEREIGN_TOKEN)
                }
            )
        }
        orbGrid.addView(buildTwoColRow(torchCard, obdCard))

        // Row 5: Local Reflex + Road Signal
        val initReflexOn = ThorLocalReflexRouter.isLocalFirstEnabled(this)
        val (reflexCard, reflexRefs) = buildClassicOrbTile(
            label = "Local Reflex",
            iconRes = R.drawable.orb_classic_teal,
            accentHex = "#22D3EE",
            initialStatus = if (initReflexOn) "LOCAL" else "CLOUD",
        ) {
            val nowOn = ThorLocalReflexRouter.toggleLocalFirst(this@MainActivity)
            Toast.makeText(
                this@MainActivity,
                if (nowOn) "Local-First Reflex ON (0ms local toggles + Gemma; cloud auto-handoff)"
                else "Cloud Fast-Path ON (Sovereign VPS primary; Gemma dead-zone auto-failover)",
                Toast.LENGTH_SHORT
            ).show()
            updateVoiceToggleButtonAppearance(force = true)
        }
        localReflexOrbRefs = reflexRefs

        val initSig = NetworkSentinel.refreshOneShotSnapshot(this)
        val (signalCard, signalRefs) = buildClassicOrbTile(
            label = "Road Signal",
            iconRes = R.drawable.orb_classic_sapphire,
            accentHex = "#38BDF8",
            initialStatus = initSig.shortBadge(),
        ) {
            val snap = if (FloatingThorService.isServiceRunning) NetworkSentinel.latestSnapshot else NetworkSentinel.refreshOneShotSnapshot(this@MainActivity)
            Toast.makeText(this@MainActivity, snap.spokenSummary(), Toast.LENGTH_LONG).show()
            updateVoiceToggleButtonAppearance(force = true)
        }
        roadSignalOrbRefs = signalRefs
        orbGrid.addView(buildTwoColRow(reflexCard, signalCard))

        // --- SECTION 3: HEALTH & AUTOMATION (Daily Tracking) ---
        orbGrid.addView(buildNorseSectionDivider("ᛟ   HEALTH & AUTOMATION   ᛟ"))

        // Row 6: Health Cam + Health Hub
        val pendingHealthCnt = ThorHealthCameraActivity.getPendingCount(this)
        val (healthCamCard, _) = buildClassicOrbTile(
            label = "Health Cam",
            iconRes = R.drawable.orb_classic_lime,
            accentHex = "#22C55E",
            initialStatus = if (pendingHealthCnt > 0) "$pendingHealthCnt QUEUED" else "CAM",
        ) {
            startActivity(Intent(this@MainActivity, ThorHealthCameraActivity::class.java))
        }

        val (healthHubCard, _) = buildClassicOrbTile(
            label = "Health Hub",
            iconRes = R.drawable.orb_classic_coral,
            accentHex = "#FB7185",
            initialStatus = "VAULT",
        ) {
            openInBrowser("$CLOUD_URL/health-hub?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        orbGrid.addView(buildTwoColRow(healthCamCard, healthHubCard))

        // Row 7: Scheduled Tasks + Thought Process
        val (tasksCard, tasksRefs) = buildClassicOrbTile(
            label = "Scheduled Tasks",
            iconRes = R.drawable.orb_classic_orchid,
            accentHex = "#D946EF",
            initialStatus = "24/7",
        ) {
            openInBrowser("$CLOUD_URL/tasks?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }

        val (thoughtsCard, _) = buildClassicOrbTile(
            label = "Thought Process",
            iconRes = R.drawable.orb_classic_lime,
            accentHex = "#A3E635",
            initialStatus = "LIVE",
        ) {
            openInBrowser("$CLOUD_URL/thoughts?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        orbGrid.addView(buildTwoColRow(tasksCard, thoughtsCard))

        // Row 7B (WO-300): Asgard 360 — Pixel-Matched Orb Tile via buildTwoColRow
        val (tvNewsCard, tvNewsRefs) = buildClassicOrbTile(
            label = "Asgard 360",
            iconRes = R.drawable.orb_classic_bronze,
            accentHex = "#F59E0B",
            initialStatus = "ON AIR",
        ) {
            openInBrowser("$CLOUD_URL/digest?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        // WO-321 + WO-336: Dedicated Jukeboxi Classic Sound & Universal Tuner Orb
        val (musicCard, musicRefs) = buildClassicOrbTile(
            label = "Jukeboxi",
            iconRes = R.drawable.orb_classic_orchid,
            accentHex = "#F59E0B",
            initialStatus = "NATIVE",
        ) {
            startActivity(
                Intent(this@MainActivity, JukeboxiActivity::class.java).apply {
                    putExtra("cloud_url", CLOUD_URL)
                    putExtra("sovereign_token", SOVEREIGN_TOKEN)
                }
            )
        }
        orbGrid.addView(buildTwoColRow(tvNewsCard, musicCard))

        kotlin.concurrent.thread(start = true, isDaemon = true) {
            try {
                val conn = java.net.URL("$CLOUD_URL/api/music?action=status&key=$SOVEREIGN_TOKEN").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 6000
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val j = org.json.JSONObject(body)
                    val cnt = j.optInt("track_count", 0)
                    runOnUiThread {
                        musicRefs.statusPill.text = if (cnt > 0) "$cnt TRACKS" else "MUSIC"
                    }
                }
            } catch (_: Exception) {}
        }

        // Live badge refresh for Thor 360s TV News broadcast status
        kotlin.concurrent.thread(start = true, isDaemon = true) {
            try {
                val conn = java.net.URL("$CLOUD_URL/api/morning-digest?key=$SOVEREIGN_TOKEN").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 6000
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val j = org.json.JSONObject(body)
                    val audioReady = j.optBoolean("audio_ready", false)
                    val ed = j.optJSONObject("latest_edition")
                    val clipCnt = ed?.optJSONArray("video_clips")?.length() ?: 0
                    runOnUiThread {
                        tvNewsRefs.statusPill.text = when {
                            audioReady && clipCnt > 0 -> "ON AIR · ${clipCnt}V"
                            audioReady -> "ON AIR 360s"
                            ed != null -> "READY 360s"
                            else -> "TV STUDIO"
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        // --- SECTION 4: SECURITY & REALMS (System & Web Rooms) ---
        orbGrid.addView(buildNorseSectionDivider("ᛉ   SECURITY & REALMS   ᛉ"))

        // Row 8: Asgard Security + Security Scan
        val (asgardSecCard, asgardSecRefs) = buildClassicOrbTile(
            label = "Asgard Security",
            iconRes = R.drawable.orb_classic_indigo,
            accentHex = "#EAB308",
            initialStatus = "SHIELD",
        ) {
            openInBrowser("$CLOUD_URL/security?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }

        val refreshAsgardBadge: (Boolean) -> Unit = { showToast ->
            kotlin.concurrent.thread(start = true, isDaemon = true) {
                try {
                    val conn = java.net.URL("$CLOUD_URL/api/security-status?key=$SOVEREIGN_TOKEN").openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 5000
                    conn.readTimeout = 7000
                    if (conn.responseCode == 200) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val j = org.json.JSONObject(body)
                        val st = j.optString("shield_status", "INTACT")
                        val rebootDue = j.optBoolean("reboot_required", false)
                        val hostObj = j.optJSONObject("host")
                        val bans = hostObj?.optInt("crowdsec_ban_count", 0) ?: 0
                        val sealedCnt = hostObj?.optJSONObject("integrity")?.optInt("checked_files", 0) ?: 0
                        val lynisIdx = hostObj?.optJSONObject("lynis")?.optInt("hardening_index", 0) ?: 0
                        runOnUiThread {
                            asgardSecRefs.statusPill.text = when {
                                st == "ALERT" -> "ALERT!"
                                bans > 0 -> "$bans BANNED"
                                rebootDue -> "REBOOT DUE"
                                else -> "SHIELD OK"
                            }
                            val fillHex = when {
                                st == "ALERT" -> "#450A0A"
                                bans > 0 -> "#3B2606"
                                rebootDue -> "#451A03"
                                else -> "#052E16"
                            }
                            val strokeHex = when {
                                st == "ALERT" -> "#EF4444"
                                bans > 0 -> "#EAB308"
                                rebootDue -> "#F97316"
                                else -> "#22C55E"
                            }
                            val txtHex = when {
                                st == "ALERT" -> "#FECACA"
                                bans > 0 -> "#FEF08A"
                                rebootDue -> "#FDBA74"
                                else -> "#86EFAC"
                            }
                            asgardSecRefs.statusPill.setTextColor(Color.parseColor(txtHex))
                            asgardSecRefs.statusPill.background = GradientDrawable().apply {
                                setColor(Color.parseColor(fillHex))
                                cornerRadius = dp(10).toFloat()
                                setStroke(dp(1), Color.parseColor(strokeHex))
                            }
                            if (showToast) {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    "Asgard Shield $st • $sealedCnt files sealed • $bans ban(s) • Lynis $lynisIdx/100",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (showToast) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this@MainActivity, "Asgard Security scan offline.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        val (secScanCard, _) = buildClassicOrbTile(
            label = "Security Scan",
            iconRes = R.drawable.orb_classic_silver,
            accentHex = "#38BDF8",
            initialStatus = "SCAN",
        ) {
            android.widget.Toast.makeText(this@MainActivity, "Scanning Asgardian perimeter...", android.widget.Toast.LENGTH_SHORT).show()
            refreshAsgardBadge(true)
        }
        orbGrid.addView(buildTwoColRow(asgardSecCard, secScanCard))
        refreshAsgardBadge(false)

        // Row 9: 3D Sanctum + Runic Altar
        val (sanctumCard, _) = buildClassicOrbTile(
            label = "3D Sanctum",
            iconRes = R.drawable.orb_classic_magenta,
            accentHex = "#EC4899",
            initialStatus = null,
        ) {
            openInBrowser("$CLOUD_URL/notes?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }

        val (altarCard, _) = buildClassicOrbTile(
            label = "Runic Altar",
            iconRes = R.drawable.orb_classic_purple,
            accentHex = "#A855F7",
            initialStatus = null,
        ) {
            openInBrowser("$CLOUD_URL/observatory?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        orbGrid.addView(buildTwoColRow(sanctumCard, altarCard))

        // Row 10: Blueprint Room + Saga Logbook
        val (blueprintCard, _) = buildClassicOrbTile(
            label = "Blueprint Room",
            iconRes = R.drawable.orb_classic_teal,
            accentHex = "#14B8A6",
            initialStatus = null,
        ) {
            openInBrowser("$CLOUD_URL/blueprint?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }

        val (sagaLogCard, _) = buildClassicOrbTile(
            label = "Valhalla Logbook",
            iconRes = R.drawable.orb_classic_orchid,
            accentHex = "#22D3EE",
            initialStatus = "NATIVE",
        ) {
            startActivity(
                Intent(this@MainActivity, ValhallaLogbookActivity::class.java).apply {
                    putExtra("cloud_url", CLOUD_URL)
                    putExtra("sovereign_token", SOVEREIGN_TOKEN)
                }
            )
        }
        orbGrid.addView(buildTwoColRow(blueprintCard, sagaLogCard))

        // Row 10B (WO-349 / WO-350): Native Monthly Bills + Command Ledger
        val (billsCard, _) = buildClassicOrbTile(
            label = "Monthly Bills",
            iconRes = R.drawable.orb_classic_gold,
            accentHex = "#EAB308",
            initialStatus = "NATIVE",
        ) {
            startActivity(
                Intent(this@MainActivity, MonthlyExpensesActivity::class.java).apply {
                    putExtra("cloud_url", CLOUD_URL)
                    putExtra("sovereign_token", SOVEREIGN_TOKEN)
                }
            )
        }

        val (ledgerCard, _) = buildClassicOrbTile(
            label = "Command Ledger",
            iconRes = R.drawable.orb_classic_emerald,
            accentHex = "#10B981",
            initialStatus = "VAULT",
        ) {
            openInBrowser("$CLOUD_URL/notes?key=$SOVEREIGN_TOKEN&v=${System.currentTimeMillis()}")
        }
        orbGrid.addView(buildTwoColRow(billsCard, ledgerCard))

        // --- SECTION 5: DISPLAY & SETUP (Bottom Parked Controls) ---
        orbGrid.addView(buildNorseSectionDivider("ᛊ   DISPLAY & SETUP   ᛊ"))

        // Row 11: Screensaver + Saver Setup
        val (ssCard, _) = buildClassicOrbTile(
            label = "Screensaver",
            iconRes = R.drawable.orb_classic_silver,
            accentHex = "#F8FAFC",
            initialStatus = null,
        ) {
            startActivity(Intent(this@MainActivity, ThorScreensaverActivity::class.java))
        }

        val (setupCard, _) = buildClassicOrbTile(
            label = "Saver Setup",
            iconRes = R.drawable.orb_classic_coral,
            accentHex = "#FB7185",
            initialStatus = null,
        ) {
            try {
                startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            }
        }
        orbGrid.addView(buildTwoColRow(ssCard, setupCard))

        // WO-265: Live glowing active-task count / VPS reboot indicator on Scheduled Tasks orb
        kotlin.concurrent.thread(start = true, isDaemon = true) {
            try {
                val conn = java.net.URL("$CLOUD_URL/api/tasks?key=$SOVEREIGN_TOKEN").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 6000
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val j = org.json.JSONObject(body)
                    val activeCnt = j.optInt("active_count", 0)
                    val rebootDue = j.optBoolean("reboot_required", false)
                    runOnUiThread {
                        tasksRefs.statusPill.text = when {
                            rebootDue -> "REBOOT DUE"
                            activeCnt > 0 -> "$activeCnt ACTIVE"
                            else -> "24/7 READY"
                        }
                        val fillHex = if (rebootDue) "#451A03" else if (activeCnt > 0) "#3B0764" else "#182235"
                        val strokeHex = if (rebootDue) "#F97316" else if (activeCnt > 0) "#E879F9" else "#475569"
                        val txtHex = if (rebootDue) "#FDBA74" else if (activeCnt > 0) "#F5D0FE" else "#CBD5E1"
                        tasksRefs.statusPill.setTextColor(Color.parseColor(txtHex))
                        tasksRefs.statusPill.background = GradientDrawable().apply {
                            setColor(Color.parseColor(fillHex))
                            cornerRadius = dp(10).toFloat()
                            setStroke(dp(1), Color.parseColor(strokeHex))
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        root.addView(orbGrid)

        // ====================================================================
        // 4. FORGED NORSE LINK BUTTONS (CLEAN LABELS, DUPLICATE REMOVED)
        // ====================================================================
        root.addView(buildNorseSectionDivider("ᛟ   REALMS & CONSOLES   ᛟ"))

        // Grouped by purpose: AI Brains (left: Gemini -> Claude -> ChatGPT) paired with matching APIs (right),
        // followed by Sovereign Infrastructure & Thor Repo (Supabase retired under WO-238).
        val links = listOf(
            Triple("Gemini", "#60A5FA", "https://gemini.google.com/app"),
            Triple("Google AI Studio", "#FBBF24", "https://aistudio.google.com/app/apikey"),
            Triple("Claude", "#FB923C", "https://claude.ai"),
            Triple("Anthropic API", "#F97316", "https://console.anthropic.com"),
            Triple("ChatGPT", "#34D399", "https://chatgpt.com"),
            Triple("OpenAI API", "#10B981", "https://platform.openai.com"),
            Triple("Netcup Server CP", "#10B981", "https://www.servercontrolpanel.de"),
            Triple("Cloudflare DNS", "#F97316", "https://dash.cloudflare.com"),
            Triple("Tailscale Mesh", "#38BDF8", "https://login.tailscale.com/admin/machines"),
            Triple("GitHub  ·  Thor Repo", "#CBD5E1", "https://github.com/cfrosth-eng/Thor"),
        )

        var idx = 0
        while (idx < links.size) {
            val left = links[idx]
            val right = links[idx + 1]
            root.addView(
                buildTwoColRow(
                    buildNorseLinkButton(left.first, left.second) { openInBrowser(left.third) },
                    buildNorseLinkButton(right.first, right.second) { openInBrowser(right.third) },
                    bottomMarginDp = 9,
                )
            )
            idx += 2
        }

        scroll.addView(root)
        outerFrame.addView(scroll)
        setContentView(outerFrame)

        updateVoiceToggleButtonAppearance()
        refreshRavenFolderCountsBadge()
        routeIncomingAndroidShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        routeIncomingAndroidShareIntent(intent)
    }

    private fun routeIncomingAndroidShareIntent(src: Intent?) {
        val act = src?.action ?: return
        if (act != Intent.ACTION_SEND && act != Intent.ACTION_SEND_MULTIPLE) return
        val mime = src.type ?: ""
        val sharedText = src.getStringExtra(Intent.EXTRA_TEXT) ?: ""
        val sharedUris = ArrayList<String>()
        if (act == Intent.ACTION_SEND) {
            val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                src.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                src.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (streamUri != null) sharedUris.add(streamUri.toString())
        } else {
            val list: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                src.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                src.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            list?.take(6)?.forEach { sharedUris.add(it.toString()) }
        }
        // WO-259: 1-Tap Android Share->Thor YouTube Instant Breakdown (detached thread so finish() never cancels it)
        val ytUrlMatch = Regex(
            """https?://(?:www\.|m\.)?(?:youtube\.com/(?:watch\?[^\s]+|shorts/[A-Za-z0-9_-]{11}[^\s]*|live/[A-Za-z0-9_-]{11}[^\s]*)|youtu\.be/[A-Za-z0-9_-]{11}[^\s]*)""",
            RegexOption.IGNORE_CASE,
        ).find(sharedText)?.value
        if (ytUrlMatch != null && sharedUris.isEmpty()) {
            src.action = ""
            val appCtx = applicationContext
            Toast.makeText(appCtx, "⚡ Thor is breaking down that YouTube video...", Toast.LENGTH_SHORT).show()
            try {
                VikingPopupOverlayManager.start(appCtx, CLOUD_URL)
                VikingPopupOverlayManager.enableFastReplyWatchPoll(appCtx, CLOUD_URL, 45_000L)
            } catch (_: Exception) {}
            Thread {
                try {
                    val encUrl = java.net.URLEncoder.encode(ytUrlMatch, "UTF-8")
                    val conn = (java.net.URL("$CLOUD_URL/api/youtube-breakdown?url=$encUrl").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10_000
                        readTimeout = 45_000
                        setRequestProperty("X-Thor-Key", SOVEREIGN_TOKEN)
                        setRequestProperty("User-Agent", "ThorMobileYouTubeShare/259")
                    }
                    val code = conn.responseCode
                    conn.disconnect()
                    if (code in 200..299) {
                        VikingPopupOverlayManager.pollNow(appCtx, CLOUD_URL)
                    } else {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toast.makeText(appCtx, "Thor YouTube breakdown returned HTTP $code", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (_: Exception) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        Toast.makeText(appCtx, "Thor YouTube breakdown timed out — check Raven Center", Toast.LENGTH_SHORT).show()
                    }
                }
            }.apply { isDaemon = true; name = "ThorYouTubeShare"; start() }
            finish()
            return
        }
        if (sharedText.isNotEmpty() || sharedUris.isNotEmpty()) {
            val rcIntent = Intent(this, RavenCenterActivity::class.java).apply {
                putExtra(RavenCenterActivity.EXTRA_OPEN_COMPOSE, true)
                putExtra(RavenCenterActivity.EXTRA_SHARED_TEXT, sharedText)
                putExtra(RavenCenterActivity.EXTRA_SHARED_URI, sharedUris.firstOrNull() ?: "")
                putStringArrayListExtra(RavenCenterActivity.EXTRA_SHARED_URIS, sharedUris)
                putExtra(RavenCenterActivity.EXTRA_SHARED_MIME, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            src.action = ""
            startActivity(rcIntent)
        }
    }

    private fun updateRavenCountBadgeText(rawLabel: String) {
        val m = Regex("Received:\\s*(\\d+).*?Sent:\\s*(\\d+)").find(rawLabel)
        val compact = if (m != null) "${m.groupValues[1]} IN · ${m.groupValues[2]} OUT" else "INBOX"
        ravenOrbRefs?.let { refs ->
            val hasUnread = LivingPedestalDirector.hasUnreadRaven
            styleStatusPill(
                refs.statusPill,
                if (hasUnread) "NEW RAVEN" else compact,
                if (hasUnread) "#3B0A16" else "#182235",
                if (hasUnread) "#F43F5E" else "#64748B",
                if (hasUnread) "#FDA4AF" else "#CBD5E1",
            )
        }
    }

    private fun refreshRavenFolderCountsBadge() {
        uiIo.execute {
            try {
                val dao = ThorDatabase.getDatabase(applicationContext).ravenMessageDao()
                val recv = dao.getCountByFolder("RECEIVED")
                val unread = dao.getUnreadReceivedCount()
                val sent = dao.getCountByFolder("SENT")
                val label = if (unread > 0) {
                    "📥 Received: $recv ($unread NEW)  •  📤 Sent: $sent"
                } else {
                    "📥 Received: $recv  •  📤 Sent: $sent  •  ＋ New Message"
                }
                runOnUiThread { updateRavenCountBadgeText(label) }
            } catch (_: Exception) {}
        }
    }


    override fun onResume() {
        super.onResume()
        updateVoiceToggleButtonAppearance(force = true)
        refreshRavenFolderCountsBadge()
        toggleUiHandler.removeCallbacks(toggleUiTicker)
        toggleUiHandler.post(toggleUiTicker)
    }

    override fun onPause() {
        super.onPause()
        toggleUiHandler.removeCallbacks(toggleUiTicker)
    }

    override fun onDestroy() {
        toggleUiHandler.removeCallbacksAndMessages(null)
        try { uiIo.shutdownNow() } catch (_: Exception) {}
        voiceOrbRefs = null
        displayShareOrbRefs = null
        torchOrbRefs = null
        rearCamOrbRefs = null
        ravenOrbRefs = null
        localReflexOrbRefs = null
        roadSignalOrbRefs = null
        ravenCenterBadgeTv = null
        super.onDestroy()
    }

    private fun buildRunicDivider(runes: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }

            val lineL = View(this@MainActivity).apply {
                setBackgroundColor(Color.parseColor("#66CA8A04"))
                layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginEnd = dp(10) }
            }
            val tv = TextView(this@MainActivity).apply {
                text = runes
                setTextColor(Color.parseColor("#D4A234"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.SERIF
            }
            val lineR = View(this@MainActivity).apply {
                setBackgroundColor(Color.parseColor("#66CA8A04"))
                layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(10) }
            }
            addView(lineL); addView(tv); addView(lineR)
        }
    }

    private fun buildNorseSectionDivider(label: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(16)
                bottomMargin = dp(12)
            }

            val lineL = View(this@MainActivity).apply {
                setBackgroundColor(Color.parseColor("#55D4A234"))
                layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginEnd = dp(10) }
            }
            val tv = TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.parseColor("#EAB308"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                letterSpacing = 0.14f
            }
            val lineR = View(this@MainActivity).apply {
                setBackgroundColor(Color.parseColor("#55D4A234"))
                layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(10) }
            }
            addView(lineL); addView(tv); addView(lineR)
        }
    }

    private fun buildMjolnirPedestalHero(): FrameLayout {
        val heroW = dp(192)
        val heroH = dp(238)
        val outer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(heroW, heroH).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#FEF08A"),
                    Color.parseColor("#CA8A04"),
                    Color.parseColor("#5A3907"),
                    Color.parseColor("#EAB308"),
                ),
            ).apply {
                cornerRadius = dp(22).toFloat()
            }
            elevation = dp(10).toFloat()
        }

        val inner = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(19).toFloat())
                }
            }
            setBackgroundColor(Color.parseColor("#060A14"))
        }

        inner.addView(ImageView(this).apply {
            setImageResource(R.drawable.mjolnir_pedestal_base_hd)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        })

        inner.addView(View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.parseColor("#88FEF08A"))
                cornerRadius = dp(19).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        })
        outer.addView(inner)

        outer.setOnClickListener {
            startActivity(Intent(this@MainActivity, ThorScreensaverActivity::class.java))
        }
        return outer
    }

    private fun buildClassicOrbTile(
        label: String,
        iconRes: Int,
        accentHex: String,
        initialStatus: String?,
        onClick: () -> Unit,
    ): Pair<LinearLayout, OrbTileRefs> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(12), dp(8), dp(10))
            background = makeNorsePanelDrawable("#CC0A1120", "#3D" + accentHex.removePrefix("#"), 18)
            elevation = dp(4).toFloat()
            isClickable = true
            isFocusable = true
        }

        val orbSize = dp(82)
        val ringFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = makeOrbRingDrawable(accentHex, strokeDp = 2)
        }

        ringFrame.addView(ImageView(this).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        })
        card.addView(ringFrame)

        card.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
            maxLines = 1
        })

        val statusTv = TextView(this).apply {
            text = initialStatus ?: ""
            visibility = if (initialStatus != null) View.VISIBLE else View.GONE
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(2), dp(10), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#182235"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) }
        }
        card.addView(statusTv)
        card.setOnTouchListener { v, ev ->
            when (ev.action) {
                android.view.MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(130).start()
            }
            false
        }
        card.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }

        return card to OrbTileRefs(ringFrame, statusTv, card)
    }

    private fun buildNorseLinkButton(label: String, accentHex: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#E6111A2E"),
                    Color.parseColor("#E6090F1D"),
                ),
            ).apply {
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#66CA8A04"))
            }
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true

            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(accentHex))
                    cornerRadius = dp(3).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(dp(4), dp(18)).apply { marginEnd = dp(10) }
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.parseColor("#F1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                letterSpacing = 0.03f
                maxLines = 1
            })
            setOnClickListener { onClick() }
        }
    }

    private fun buildTwoColRow(leftView: View, rightView: View, bottomMarginDp: Int = 11): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(bottomMarginDp) }

            leftView.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            }
            rightView.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(6)
            }
            addView(leftView)
            addView(rightView)
        }
    }

    private fun makeNorsePanelDrawable(bgHex: String, borderHex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(borderHex))
        }
    }

    private fun makeOrbRingDrawable(strokeHex: String, strokeDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#060A14"))
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun styleStatusPill(tv: TextView, textVal: String, bgHex: String, strokeHex: String, textHex: String) {
        tv.visibility = View.VISIBLE
        tv.text = textVal
        tv.setTextColor(Color.parseColor(textHex))
        tv.background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun updateVoiceToggleButtonAppearance(force: Boolean = false) {
        val localReflexOn = ThorLocalReflexRouter.isLocalFirstEnabled(this)
        val sigSnap = if (FloatingThorService.isServiceRunning && NetworkSentinel.latestSnapshot.updatedAtMs > 0L) {
            NetworkSentinel.latestSnapshot
        } else {
            NetworkSentinel.refreshOneShotSnapshot(this)
        }
        val sigKey = "${sigSnap.state}|${sigSnap.shortBadge()}"
        val stateMask =
            (if (FloatingThorService.isServiceRunning) 1 else 0) or
            (if (ThorDisplayShareService.isDisplayShareActive) 2 else 0) or
            (if (ThorFlashlightAndLensService.isTorchOn) 4 else 0) or
            (if (ThorFlashlightAndLensService.isRearCameraActive) 8 else 0) or
            (if (localReflexOn) 16 else 0) or
            (if (SagaInterpreterActivity.isSagaSessionActive) 32 else 0)
        if (!force && stateMask == lastUiStateMask && sigKey == lastSignalBadgeKey) return
        lastUiStateMask = stateMask
        lastSignalBadgeKey = sigKey
        voiceOrbRefs?.let { refs ->
            val on = FloatingThorService.isServiceRunning
            refs.ringFrame.background = makeOrbRingDrawable(if (on) "#22C55E" else "#B45309", if (on) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (on) "#CC082315" else "#CC0A1120", if (on) "#6622C55E" else "#44EAB308", 18)
            styleStatusPill(
                refs.statusPill,
                if (on) "ON" else "OFF",
                if (on) "#0A2F1C" else "#2A1215",
                if (on) "#22C55E" else "#EF4444",
                if (on) "#86EFAC" else "#FCA5A5",
            )
        }

        sagaOrbRefs?.let { refs ->
            val on = SagaInterpreterActivity.isSagaSessionActive
            refs.ringFrame.background = makeOrbRingDrawable(if (on) "#22C55E" else "#22D3EE", if (on) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (on) "#CC082315" else "#CC0A1120", if (on) "#6622C55E" else "#4422D3EE", 18)
            styleStatusPill(
                refs.statusPill,
                if (on) "LIVE" else "OFF",
                if (on) "#0A2F1C" else "#0F172A",
                if (on) "#22C55E" else "#22D3EE",
                if (on) "#86EFAC" else "#A5F3FC",
            )
        }

        displayShareOrbRefs?.let { refs ->
            val on = ThorDisplayShareService.isDisplayShareActive
            refs.ringFrame.background = makeOrbRingDrawable(if (on) "#34D399" else "#38BDF8", if (on) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (on) "#CC06281E" else "#CC0A1120", if (on) "#6634D399" else "#3D38BDF8", 18)
            styleStatusPill(
                refs.statusPill,
                if (on) "LIVE" else "OFF",
                if (on) "#064E3B" else "#0F172A",
                if (on) "#34D399" else "#38BDF8",
                if (on) "#A7F3D0" else "#93C5FD",
            )
        }

        torchOrbRefs?.let { refs ->
            val on = ThorFlashlightAndLensService.isTorchOn
            refs.ringFrame.background = makeOrbRingDrawable(if (on) "#FACC15" else "#B45309", if (on) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (on) "#CC2B1904" else "#CC0A1120", if (on) "#88FACC15" else "#3DF59E0B", 18)
            styleStatusPill(
                refs.statusPill,
                if (on) "ON" else "OFF",
                if (on) "#422006" else "#172033",
                if (on) "#FACC15" else "#64748B",
                if (on) "#FEF08A" else "#CBD5E1",
            )
        }

        rearCamOrbRefs?.let { refs ->
            val on = ThorFlashlightAndLensService.isRearCameraActive
            refs.ringFrame.background = makeOrbRingDrawable(if (on) "#10B981" else "#059669", if (on) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (on) "#CC06281E" else "#CC0A1120", if (on) "#6610B981" else "#3D10B981", 18)
            styleStatusPill(
                refs.statusPill,
                if (on) "LIVE" else "OFF",
                if (on) "#064E3B" else "#0F172A",
                if (on) "#10B981" else "#64748B",
                if (on) "#6EE7B7" else "#CBD5E1",
            )
        }

        localReflexOrbRefs?.let { refs ->
            refs.ringFrame.background = makeOrbRingDrawable(if (localReflexOn) "#22D3EE" else "#334155", if (localReflexOn) 3 else 2)
            refs.card.background = makeNorsePanelDrawable(if (localReflexOn) "#CC082630" else "#CC0A1120", if (localReflexOn) "#6622D3EE" else "#3322D3EE", 18)
            styleStatusPill(
                refs.statusPill,
                if (localReflexOn) "LOCAL" else "CLOUD",
                if (localReflexOn) "#083344" else "#172033",
                if (localReflexOn) "#22D3EE" else "#64748B",
                if (localReflexOn) "#A5F3FC" else "#CBD5E1",
            )
        }

        roadSignalOrbRefs?.let { refs ->
            val st = sigSnap.state
            val ringHex = when (st) { "GREEN" -> "#22C55E"; "DEGRADED" -> "#F59E0B"; else -> "#EF4444" }
            val fillHex = when (st) { "GREEN" -> "#0A2F1C"; "DEGRADED" -> "#451A03"; else -> "#3B0A0A" }
            val txtHex = when (st) { "GREEN" -> "#86EFAC"; "DEGRADED" -> "#FDE68A"; else -> "#FCA5A5" }
            refs.ringFrame.background = makeOrbRingDrawable(ringHex, 2)
            styleStatusPill(refs.statusPill, sigSnap.shortBadge(), fillHex, ringHex, txtHex)
        }
    }

    private fun openInBrowser(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open link: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleFloatingThorOverlay() {
        if (FloatingThorService.isServiceRunning) {
            stopFloatingThorOverlay()
        } else {
            launchFloatingThorOverlay()
        }
        toggleUiHandler.postDelayed({ updateVoiceToggleButtonAppearance() }, 180L)
        toggleUiHandler.postDelayed({ updateVoiceToggleButtonAppearance() }, 500L)
    }

    private fun launchFloatingThorOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Please enable 'Appear on top' for ThorMobile", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        try {
            getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).edit().putBoolean("user_stopped", false).apply()
            FloatingThorService.userRequestedStop = false
            ContextCompat.startForegroundService(this, Intent(this, FloatingThorService::class.java))
            Toast.makeText(this, "Floating Thor ON", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Overlay error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopFloatingThorOverlay() {
        try {
            // WO-196 Safety Lock: guarantee Display Share & Rear Camera shut down with Floating Thor
            if (ThorDisplayShareService.isDisplayShareActive) {
                ThorDisplayShareService.stopSharing(this)
            }
            if (ThorFlashlightAndLensService.isRearCameraActive) {
                ThorFlashlightAndLensService.stopRearCamera(this)
            }
            getSharedPreferences("thor_overlay_prefs", MODE_PRIVATE).edit().putBoolean("user_stopped", true).apply()
            FloatingThorService.userRequestedStop = true
            val stopIntent = Intent(this, FloatingThorService::class.java).apply {
                action = FloatingThorService.ACTION_STOP
            }
            try {
                if (FloatingThorService.isServiceRunning) {
                    startService(stopIntent)
                }
            } catch (_: Exception) {}
            stopService(Intent(this, FloatingThorService::class.java))
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm?.cancel(1)
            toggleUiHandler.postDelayed({ updateVoiceToggleButtonAppearance() }, 250L)
            Toast.makeText(this, "Floating Thor OFF", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Stop note: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
