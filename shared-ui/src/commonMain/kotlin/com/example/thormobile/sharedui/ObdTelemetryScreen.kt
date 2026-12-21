package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private data class SensorTileSpec(
    val k: String,
    val v: String,
    val n: String,
    val sev: ObdCardSeverity = ObdCardSeverity.NORMAL,
)

private data class ActiveTestConfirmSpec(
    val testId: String,
    val label: String,
)

@Composable
fun ObdTelemetryScreen(
    dataSource: ObdTelemetryDataSource,
    platformLabel: String,
    onBack: (() -> Unit)? = null,
    onPingLocalWatchdog: (() -> Unit)? = null,
    onSaveExport: ((filename: String, content: String) -> String)? = null,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(ObdLiveSnapshot()) }
    var peaks by remember { mutableStateOf(ObdSessionPeaks()) }
    var localHistory by remember { mutableStateOf<List<ObdScopeSample>>(emptyList()) }
    var lastTickSeq by remember { mutableStateOf(-1L) }

    // Deck focus filter: 0=ALL (all 12 sections), 1=Gauges+Scopes+Sensors, 2=DTCs+Tools+WO-303, 3=Multi-Bus+Active+TPMS, 4=Trends+History+Ledger
    var deckFilter by remember { mutableIntStateOf(0) }
    var dtcFilter by remember { mutableStateOf("ALL") }
    var ledgerFilter by remember { mutableStateOf("all") }

    var isSyncing by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var isDiagnosing by remember { mutableStateOf(false) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }
    var diagOutput by remember { mutableStateOf<String?>(null) }

    var confirmClearDtcs by remember { mutableStateOf(false) }
    var confirmActiveTest by remember { mutableStateOf<ActiveTestConfirmSpec?>(null) }

    // TPMS 4-Corner Relearn Wizard state
    var showTpmsWizard by remember { mutableStateOf(false) }
    var tpmsStep by remember { mutableIntStateOf(-1) }

    // Saved Scan History & Before/After Compare state
    var savedScans by remember { mutableStateOf<List<ObdSavedScan>>(emptyList()) }
    var compareIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var compareReport by remember { mutableStateOf<String?>(null) }

    // Fleet Garage & OBD Ledger state
    var garageRows by remember { mutableStateOf<List<ObdGarageLedgerEntry>>(emptyList()) }

    fun ingestSnapshot(next: ObdLiveSnapshot) {
        snapshot = next
        peaks = peaks.merge(next.metrics)
        if (next.liveHistory.isNotEmpty()) {
            localHistory = next.liveHistory.takeLast(120)
        } else if (next.metrics.rpm != null || next.metrics.batt != null) {
            if (next.liveTickSeq != lastTickSeq || localHistory.isEmpty()) {
                lastTickSeq = next.liveTickSeq
                val sample = ObdScopeSample(
                    rpm = next.metrics.rpm,
                    mph = next.metrics.mph,
                    coolant = next.metrics.coolant,
                    trans = next.metrics.trans,
                    batt = next.metrics.batt,
                    pcmV = next.metrics.pcmV,
                    st1 = next.metrics.st1,
                    lt1 = next.metrics.lt1,
                    lt2 = next.metrics.lt2,
                )
                localHistory = (localHistory + sample).takeLast(120)
            }
        }
    }

    fun refreshAll(includePreflight: Boolean = true, includeHistoryAndLedger: Boolean = false) {
        scope.launch {
            isSyncing = true
            ingestSnapshot(dataSource.fetchLive(includePreflight))
            if (includeHistoryAndLedger) {
                dataSource.fetchScanHistory(60).onSuccess { savedScans = it }
                dataSource.fetchGarageLedger().onSuccess { garageRows = it }
            }
            isSyncing = false
        }
    }

    fun queueObdAction(action: String, label: String, pingLocal: Boolean = true) {
        scope.launch {
            isBusy = true
            if (pingLocal) onPingLocalWatchdog?.invoke()
            val res = dataSource.queueCommand(action)
            bannerMsg = if (res.ok) "Queued $label: ${res.message}" else res.message
            ingestSnapshot(dataSource.fetchLive(includePreflight = false))
            isBusy = false
        }
    }

    fun triggerActiveTest(spec: ActiveTestConfirmSpec) {
        scope.launch {
            isBusy = true
            onPingLocalWatchdog?.invoke()
            val res = dataSource.runActiveTest(spec.testId)
            bannerMsg = if (res.ok) "Queued Active Test (${spec.label}): ${res.message}" else res.message
            ingestSnapshot(dataSource.fetchLive(includePreflight = false))
            isBusy = false
        }
    }

    fun runAskThor(trigger: String, label: String) {
        scope.launch {
            isDiagnosing = true
            diagOutput = "Asking Thor Master Mechanic ($label)..."
            val res = dataSource.askThorDiagnose(snapshot.vin, snapshot.rawFrame, trigger)
            res.onSuccess {
                diagOutput = it
                bannerMsg = "Thor diagnosis ready & saved to Garage Ledger."
                dataSource.fetchGarageLedger().onSuccess { rows -> garageRows = rows }
            }.onFailure {
                diagOutput = "Diagnosis error: ${it.message}"
                bannerMsg = "Diagnosis error: ${it.message}"
            }
            isDiagnosing = false
        }
    }

    fun runExport(fmt: String) {
        scope.launch {
            isBusy = true
            val res = dataSource.fetchExportText(fmt)
            res.onSuccess { (fname, body) ->
                bannerMsg = if (onSaveExport != null) {
                    onSaveExport(fname, body)
                } else {
                    "Exported $fname (${body.length} bytes)."
                }
            }.onFailure {
                bannerMsg = "Export error: ${it.message}"
            }
            isBusy = false
        }
    }

    LaunchedEffect(Unit) {
        dataSource.loadCached()?.let { ingestSnapshot(it) }
        isSyncing = true
        ingestSnapshot(dataSource.fetchLive(includePreflight = true))
        dataSource.fetchScanHistory(60).onSuccess { savedScans = it }
        dataSource.fetchGarageLedger().onSuccess { garageRows = it }
        isSyncing = false
    }

    // Match thor_obd_room.html cadence: ~800ms in LIVE stream, 2500ms in AUTO/OFF
    LaunchedEffect(snapshot.mode) {
        while (true) {
            val waitMs = if (snapshot.mode.equals("live", ignoreCase = true)) 800L else 2500L
            delay(waitMs)
            ingestSnapshot(dataSource.fetchLive(includePreflight = false))
        }
    }

    val mode = snapshot.mode.lowercase()
    val btState = snapshot.phoneBtState.uppercase()
    val btOffline = btState == "BT_OFF" || btState == "NOT_PAIRED" || btState == "OFF_STANDBY"
    val frameAge = snapshot.frameAgeSec
    val isFreshLive = (frameAge != null && frameAge <= 10.0 && !btOffline)
    val pulseColor = when {
        mode == "off" || btState == "BT_OFF" -> ThorNorsePalette.CrimsonAlert
        mode == "live" && isFreshLive -> ThorNorsePalette.BifrostCyan
        !isFreshLive -> ThorNorsePalette.AmberReopened
        else -> ThorNorsePalette.EmeraldVerified
    }
    val streamStatusPair = when {
        mode == "off" -> "OFF • OBDLink App Free" to ThorNorsePalette.CrimsonAlert
        btState == "BT_OFF" -> "NOTE 20 BLUETOOTH OFF" to ThorNorsePalette.CrimsonAlert
        btState == "NOT_PAIRED" -> "ADAPTER NOT PAIRED" to ThorNorsePalette.CrimsonAlert
        mode == "live" && isFreshLive -> "LIVE STREAMING (${if (snapshot.streamHz > 0) formatObdNum(snapshot.streamHz, 1, " Hz") else "ACTIVE"})" to ThorNorsePalette.BifrostCyan
        snapshot.phoneConfirmedMode.isNotBlank() && !snapshot.phoneConfirmedMode.equals(mode, ignoreCase = true) ->
            "SYNCING ${mode.uppercase()} TO PHONE..." to ThorNorsePalette.AmberReopened
        isFreshLive -> "ECU ONLINE (${mode.uppercase()})" to ThorNorsePalette.EmeraldVerified
        else -> "STANDBY • LAST FRAME ${formatAgeSec(frameAge)}" to ThorNorsePalette.AmberReopened
    }

    val m = snapshot.metrics
    val primaryVeh = snapshot.preflightVehicles.firstOrNull()

    val showGaugesDeck = deckFilter == 0 || deckFilter == 1
    val showDtcDeck = deckFilter == 0 || deckFilter == 2
    val showMultiBusDeck = deckFilter == 0 || deckFilter == 3
    val showHistoryDeck = deckFilter == 0 || deckFilter == 4

    ThorNorseTheme {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ThorNorsePalette.ObsidianBg,
                            Color(0xFF0E1424),
                            ThorNorsePalette.ObsidianBg,
                        )
                    )
                )
        ) {
            val isWide = maxWidth >= 740.dp
            val gaugeCols = if (isWide) 3 else 2
            val sensorCols = if (isWide) 4 else 2

            Column(modifier = Modifier.fillMaxSize()) {
                // Top Native Header (Zero Web Crutch)
                Surface(
                    color = ThorNorsePalette.ForgedIron,
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            if (onBack != null) {
                                OutlinedButton(
                                    onClick = onBack,
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(8.dp),
                                ) { Text("< BACK", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                Spacer(Modifier.width(9.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(pulseColor, CircleShape)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "OBD2 DIAGNOSTIC COMMAND",
                                    color = ThorNorsePalette.GoldBright,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    letterSpacing = 0.8.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${snapshot.vehicle} • VIN: ${snapshot.vin.ifBlank { "--" }} • $platformLabel",
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isSyncing || isBusy || isDiagnosing) {
                                CircularProgressIndicator(
                                    color = ThorNorsePalette.GoldChiseled,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { refreshAll(includePreflight = true, includeHistoryAndLedger = true) },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text("SYNC ALL", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                        }
                    }
                }

                // Quick Deck Focus Strip
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF0C1220)),
                ) {
                    val decks = listOf(
                        0 to "ALL 12 DECKS",
                        1 to "GAUGES & SCOPES",
                        2 to "DTCs & WO-303",
                        3 to "MULTI-BUS & TPMS",
                        4 to "TRENDS & LEDGER",
                    )
                    items(decks) { (idx, lbl) ->
                        val sel = deckFilter == idx
                        Surface(
                            color = if (sel) ThorNorsePalette.GoldChiseled else ThorNorsePalette.ForgedIron,
                            border = BorderStroke(1.dp, if (sel) ThorNorsePalette.GoldBright else ThorNorsePalette.BorderRunic),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.clickable { deckFilter = idx },
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
                                fontSize = 10.sp,
                                fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Main Scrollable 12-Section Diagnostic Room
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // =======================================================
                    // SECTION 1: OBDLINK MX+ WATCHDOG CONTROL
                    // =======================================================
                    item {
                        SectionContainer {
                            ObdSectionHeader(
                                title = "1. OBDLink MX+ Watchdog Control",
                                badgeText = streamStatusPair.first,
                                badgeColor = streamStatusPair.second,
                            )
                            // Mode Buttons Row
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                ModeButton(
                                    label = "OFF (Free App)",
                                    selected = mode == "off",
                                    accent = ThorNorsePalette.CrimsonAlert,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    scope.launch {
                                        isBusy = true
                                        bannerMsg = dataSource.setMode("off").message
                                        ingestSnapshot(dataSource.fetchLive(false))
                                        isBusy = false
                                    }
                                }
                                ModeButton(
                                    label = "AUTO WATCHDOG",
                                    selected = mode == "auto",
                                    accent = ThorNorsePalette.EmeraldVerified,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    scope.launch {
                                        isBusy = true
                                        bannerMsg = dataSource.setMode("auto").message
                                        onPingLocalWatchdog?.invoke()
                                        ingestSnapshot(dataSource.fetchLive(false))
                                        isBusy = false
                                    }
                                }
                                ModeButton(
                                    label = "LIVE STREAM",
                                    selected = mode == "live",
                                    accent = ThorNorsePalette.BifrostCyan,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    scope.launch {
                                        isBusy = true
                                        bannerMsg = dataSource.setMode("live").message
                                        onPingLocalWatchdog?.invoke()
                                        ingestSnapshot(dataSource.fetchLive(false))
                                        isBusy = false
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            // Telemetry Status Badges
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    val pTxt = snapshot.phoneConfirmedMode.uppercase().ifBlank { "AWAITING" }
                                    val pCol = if (btState == "BT_OFF") ThorNorsePalette.CrimsonAlert
                                    else if (snapshot.phoneConfirmedMode.isBlank() || snapshot.phoneConfirmedMode.equals(mode, true)) ThorNorsePalette.EmeraldVerified
                                    else ThorNorsePalette.AmberReopened
                                    ObdStatusBadge("Phone: $pTxt (${formatAgeSec(snapshot.pingAgeSec)})", pCol)
                                }
                                item {
                                    val rCol = if (snapshot.streamHz >= 0.8) ThorNorsePalette.BifrostCyan else if (snapshot.streamHz > 0) ThorNorsePalette.EmeraldVerified else ThorNorsePalette.MutedSteel
                                    ObdStatusBadge("Rate: ${formatObdNum(snapshot.streamHz, 2, " Hz")}", rCol)
                                }
                                item {
                                    val aCol = if (frameAge != null && frameAge <= 10.0) ThorNorsePalette.EmeraldVerified else ThorNorsePalette.AmberReopened
                                    ObdStatusBadge("Frame Age: ${formatAgeSec(frameAge)}", aCol)
                                }
                                item {
                                    ObdStatusBadge("Frame: ${snapshot.lastFrameEt.ifBlank { snapshot.lastUpdatedEt }.ifBlank { "--" }}", ThorNorsePalette.MutedSteel)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            // Phone Watchdog Bluetooth Status Bar + Ping Button
                            val btBarTxt = snapshot.phoneBtStatus.ifBlank { snapshot.adapterStatus }.ifBlank { "Awaiting Note 20 Ultra Watchdog..." }
                            val btBarCol = when {
                                btOffline || btBarTxt.contains("BT_OFF", true) -> ThorNorsePalette.CrimsonAlert
                                btState == "CONNECTED" || btBarTxt.contains("CONNECTED", true) -> ThorNorsePalette.EmeraldVerified
                                else -> ThorNorsePalette.AmberReopened
                            }
                            Surface(
                                color = Color(0xFF0E1525),
                                border = BorderStroke(1.dp, btBarCol.copy(alpha = 0.7f)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = "Phone Watchdog: $btBarTxt",
                                        color = btBarCol,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = { queueObdAction("ping_watchdog", "Ping Note 20 Ultra Watchdog", pingLocal = true) },
                                        border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                                        shape = RoundedCornerShape(7.dp),
                                    ) { Text("PING PHONE", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                                }
                            }
                            val activeMsg = bannerMsg ?: snapshot.errorMessage
                            if (!activeMsg.isNullOrBlank()) {
                                Spacer(Modifier.height(7.dp))
                                Surface(
                                    color = ThorNorsePalette.ForgedIronElevated,
                                    border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = activeMsg,
                                        color = ThorNorsePalette.BifrostCyan,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    // =======================================================
                    // SECTION 2: LIVE ENGINE & 6T70 DRIVETRAIN ARC GAUGES + PEAKS
                    // =======================================================
                    if (showGaugesDeck) {
                        item {
                            val vDrop = if (m.batt != null && m.pcmV != null && m.pcmV > 6.0) abs(m.batt - m.pcmV) else 0.0
                            val vBad = m.batt != null && if ((m.rpm ?: 0.0) >= 500.0) (m.batt < 12.6 || m.batt > 15.2) else (m.batt < 11.9)
                            val cCol = when {
                                m.coolant == null -> ThorNorsePalette.EmeraldVerified
                                m.coolant >= 225.0 -> ThorNorsePalette.CrimsonAlert
                                m.coolant >= 214.0 -> ThorNorsePalette.AmberReopened
                                m.coolant < 165.0 -> ThorNorsePalette.BifrostCyan
                                else -> ThorNorsePalette.EmeraldVerified
                            }
                            val tCol = when {
                                m.trans == null -> Color(0xFF60A5FA)
                                m.trans >= 225.0 -> ThorNorsePalette.CrimsonAlert
                                m.trans >= 210.0 -> ThorNorsePalette.AmberReopened
                                else -> ThorNorsePalette.EmeraldVerified
                            }

                            val gauges = listOf(
                                Triple(
                                    Triple("Tachometer", formatObdNum(m.rpm, 0), "RPM"),
                                    Triple(
                                        "Timing: ${formatObdNum(m.timing, 1, "°")} • MAF: ${formatObdNum(m.maf, 1)}",
                                        ((m.rpm ?: 0.0) / 7000.0).toFloat(),
                                        if ((m.rpm ?: 0.0) >= 6000.0) ThorNorsePalette.CrimsonAlert else Color(0xFF38BDF8),
                                    ),
                                    if ((m.rpm ?: 0.0) >= 6000.0) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL,
                                ),
                                Triple(
                                    Triple("Vehicle Speed", formatObdNum(m.mph, 0), "MPH"),
                                    Triple(
                                        "Peak: ${formatObdNum(peaks.mph, 0, " MPH")}",
                                        ((m.mph ?: 0.0) / 130.0).toFloat(),
                                        if ((m.mph ?: 0.0) >= 80.0) ThorNorsePalette.AmberReopened else ThorNorsePalette.BifrostCyan,
                                    ),
                                    ObdCardSeverity.NORMAL,
                                ),
                                Triple(
                                    Triple("Engine Thermal", formatObdNum(m.coolant, 0, "°"), "°F COOLANT"),
                                    Triple(
                                        "Oil: ${formatObdNum(m.oil, 0, "°F")} • IAT: ${formatObdNum(m.iat, 0, "°F")}",
                                        if (m.coolant != null) ((m.coolant - 60.0) / 190.0).toFloat() else 0f,
                                        cCol,
                                    ),
                                    when {
                                        m.coolant != null && m.coolant >= 225.0 -> ObdCardSeverity.BAD
                                        m.coolant != null && m.coolant >= 214.0 -> ObdCardSeverity.WARN
                                        else -> ObdCardSeverity.NORMAL
                                    },
                                ),
                                Triple(
                                    Triple("6T70 Trans", formatObdNum(m.trans, 0, "°"), "°F TRANS"),
                                    Triple(
                                        "TCC Slip: ${if (m.tcc != null) formatObdNum(m.tcc, 0, " RPM") else "Mode \$22"}",
                                        if (m.trans != null) ((m.trans - 60.0) / 200.0).toFloat() else 0f,
                                        tCol,
                                    ),
                                    when {
                                        m.trans != null && m.trans >= 225.0 -> ObdCardSeverity.BAD
                                        (m.trans != null && m.trans >= 210.0) || abs(m.tcc ?: 0.0) >= 45.0 -> ObdCardSeverity.WARN
                                        else -> ObdCardSeverity.NORMAL
                                    },
                                ),
                                Triple(
                                    Triple("Charging / Bus", formatObdNum(m.batt, 1, "V"), "VOLTS"),
                                    Triple(
                                        "PCM: ${formatObdNum(m.pcmV, 1, "V")}${if (vDrop >= 0.5) " (Δ${formatObdNum(vDrop, 1, "V")}!)" else " • Crank: ${formatObdNum(m.crankV, 1, "V")}"}",
                                        if (m.batt != null) ((m.batt - 10.0) / 6.0).toFloat() else 0f,
                                        if (vBad) ThorNorsePalette.CrimsonAlert else if (vDrop >= 0.5) ThorNorsePalette.AmberReopened else ThorNorsePalette.GoldChiseled,
                                    ),
                                    when {
                                        vBad -> ObdCardSeverity.BAD
                                        vDrop >= 0.5 -> ObdCardSeverity.WARN
                                        else -> ObdCardSeverity.NORMAL
                                    },
                                ),
                                Triple(
                                    Triple("Engine Load", formatObdNum(m.load, 0, "%"), "% LOAD"),
                                    Triple(
                                        "TPS: ${formatObdNum(m.tps, 0, "%")} • MAP: ${formatObdNum(m.map, 0, " kPa")}",
                                        ((m.load ?: 0.0) / 100.0).toFloat(),
                                        if ((m.load ?: 0.0) >= 85.0) ThorNorsePalette.AmberReopened else Color(0xFFC084FC),
                                    ),
                                    ObdCardSeverity.NORMAL,
                                ),
                            )

                            SectionContainer {
                                ObdSectionHeader(
                                    title = "2. Live Engine & 6T70 Drivetrain Gauges",
                                    badgeText = snapshot.lastTrigger.ifBlank { "Standby" },
                                    badgeColor = ThorNorsePalette.BifrostCyan,
                                )
                                gauges.chunked(gaugeCols).forEach { rowItems ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                                        rowItems.forEach { (head, mid, sev) ->
                                            ObdArcGaugeCard(
                                                title = head.first,
                                                valueText = head.second,
                                                unitLabel = head.third,
                                                subText = mid.first,
                                                progress = mid.second,
                                                arcColor = mid.third,
                                                severity = sev,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(gaugeCols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                // Session Peak Bar + Reset Button
                                Surface(
                                    color = Color(0xFF0E1525),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "Peak RPM: ${formatObdNum(peaks.rpm, 0)}  •  Max MPH: ${formatObdNum(peaks.mph, 0)}  •  " +
                                                "Max Coolant: ${formatObdNum(peaks.coolant, 0, "°F")}  •  Max Trans: ${formatObdNum(peaks.trans, 0, "°F")}  •  " +
                                                "Batt Min/Max: ${formatObdNum(peaks.battMin, 1)}/${formatObdNum(peaks.battMax, 1, "V")}  •  Max |Trim|: ${formatObdNum(peaks.maxAbsTrim, 1, "%")}",
                                            color = ThorNorsePalette.FrostText,
                                            fontSize = 11.sp,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            onClick = {
                                                scope.launch {
                                                    isBusy = true
                                                    peaks = ObdSessionPeaks()
                                                    localHistory = emptyList()
                                                    bannerMsg = dataSource.clearHistory().message
                                                    isBusy = false
                                                }
                                            },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("RESET PEAKS & GRAPHS", color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 3: LIVE TELEMETRY OSCILLOSCOPE (120-SAMPLE)
                        // ===================================================
                        item {
                            val scopeCols = if (isWide) 2 else 1
                            val charts = listOf(
                                Triple(
                                    "RPM & VEHICLE SPEED",
                                    listOf(
                                        ObdScopeSeries("RPM", localHistory.map { it.rpm }, Color(0xFF38BDF8), 1.0, 2.0f, formatObdNum(m.rpm, 0)),
                                        ObdScopeSeries("MPH", localHistory.map { it.mph }, Color(0xFF22D3EE), 50.0, 1.7f, formatObdNum(m.mph, 0, "m")),
                                    ),
                                    Triple(0.0, 6500.0, null as Double?),
                                ),
                                Triple(
                                    "THERMAL (COOLANT & 6T70 TRANS °F)",
                                    listOf(
                                        ObdScopeSeries("Cool", localHistory.map { it.coolant }, Color(0xFF4ADE80), 1.0, 2.0f, formatObdNum(m.coolant, 0, "°")),
                                        ObdScopeSeries("Trans", localHistory.map { it.trans }, Color(0xFFFB923C), 1.0, 2.0f, formatObdNum(m.trans, 0, "°")),
                                    ),
                                    Triple(60.0, 245.0, 220.0),
                                ),
                                Triple(
                                    "VOLTAGE & HARNESS DROP (PIN16 vs PCM)",
                                    listOf(
                                        ObdScopeSeries("Batt", localHistory.map { it.batt }, Color(0xFFF5B942), 1.0, 2.0f, formatObdNum(m.batt, 1, "V")),
                                        ObdScopeSeries("PCM", localHistory.map { it.pcmV }, Color(0xFFC084FC), 1.0, 1.7f, formatObdNum(m.pcmV, 1, "V")),
                                    ),
                                    Triple(10.5, 15.6, 12.6),
                                ),
                                Triple(
                                    "FUEL TRIMS (BANK 1 vs BANK 2 %)",
                                    listOf(
                                        ObdScopeSeries("LT1", localHistory.map { it.lt1 }, Color(0xFF38BDF8), 1.0, 2.0f, formatObdNum(m.lt1, 1, "%")),
                                        ObdScopeSeries("LT2", localHistory.map { it.lt2 }, Color(0xFFFDE047), 1.0, 2.0f, formatObdNum(m.lt2, 1, "%")),
                                        ObdScopeSeries("ST1", localHistory.map { it.st1 }, Color(0xFF94A3B8), 1.0, 1.3f, formatObdNum(m.st1, 1, "%")),
                                    ),
                                    Triple(-20.0, 20.0, 0.0),
                                ),
                            )
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "3. Live Telemetry Oscilloscope (120-Sample Trace)",
                                    badgeText = "${localHistory.size} sample${if (localHistory.size == 1) "" else "s"}",
                                    badgeColor = ThorNorsePalette.BifrostCyan,
                                )
                                charts.chunked(scopeCols).forEach { rowCharts ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                                        rowCharts.forEach { (ttl, ser, rng) ->
                                            ObdOscilloscopeCard(
                                                title = ttl,
                                                series = ser,
                                                minY = rng.first,
                                                maxY = rng.second,
                                                refLine = rng.third,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(scopeCols - rowCharts.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 4: FUEL TRIM BALANCE (BANK 1 vs BANK 2)
                        // ===================================================
                        item {
                            val bankDelta = if (m.lt1 != null && m.lt2 != null) abs(m.lt1 - m.lt2) else null
                            val deltaCol = when {
                                bankDelta == null -> ThorNorsePalette.MutedSteel
                                bankDelta >= 7.5 -> ThorNorsePalette.CrimsonAlert
                                bankDelta >= 4.5 -> ThorNorsePalette.AmberReopened
                                else -> ThorNorsePalette.EmeraldVerified
                            }
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "4. Fuel Trim Balance (Bank 1 vs Bank 2)",
                                    badgeText = "Bank Δ: ${formatObdNum(bankDelta, 1, "%")}",
                                    badgeColor = deltaCol,
                                )
                                val trimBoxes = listOf(
                                    Triple("BANK 1 (CYL 1-3-5)", Color(0xFF7DD3FC), m.st1 to m.lt1),
                                    Triple("BANK 2 (CYL 2-4-6)", Color(0xFFFDE047), m.st2 to m.lt2),
                                )
                                if (isWide) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        trimBoxes.forEach { (hdr, col, vals) ->
                                            TrimBankBox(hdr, col, vals.first, vals.second, Modifier.weight(1f))
                                        }
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        trimBoxes.forEach { (hdr, col, vals) ->
                                            TrimBankBox(hdr, col, vals.first, vals.second, Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 5: ALL AIR, FUEL, IGNITION & DRIVETRAIN SENSORS + RAW FRAME
                        // ===================================================
                        item {
                            val sensors = listOf(
                                SensorTileSpec("MAF Airflow", formatObdNum(m.maf, 2, " g/s"), if ((m.mafGlitches ?: 0.0) > 0.0) "Glitches: ${formatObdNum(m.mafGlitches, 0)}" else "Clean signal", if ((m.mafGlitches ?: 0.0) > 0.0) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL),
                                SensorTileSpec("MAP Manifold", formatObdNum(m.map, 0, " kPa"), "Intake vacuum/boost"),
                                SensorTileSpec("Baro Pressure", formatObdNum(m.baro, 1, " psi"), "Ambient elevation"),
                                SensorTileSpec("Throttle (TPS)", formatObdNum(m.tps, 0, "%"), "Pedal/blade position"),
                                SensorTileSpec("Timing Adv", formatObdNum(m.timing, 1, "°"), "Spark advance"),
                                SensorTileSpec("GDI Fuel Rail", formatObdNum(m.rail, 0, " PSI"), "Direct injection rail"),
                                SensorTileSpec("EVAP Purge", formatObdNum(m.evap, 0, "%"), "Purge solenoid duty"),
                                SensorTileSpec("Oil Temp", formatObdNum(m.oil, 0, "°F"), "Engine oil", if ((m.oil ?: 0.0) >= 245.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                SensorTileSpec("Intake Air", formatObdNum(m.iat, 0, "°F"), "IAT sensor"),
                                SensorTileSpec("Trans Temp", formatObdNum(m.trans, 0, "°F"), "GM Mode \$22", if ((m.trans ?: 0.0) >= 215.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                SensorTileSpec("TCC Slip", formatObdNum(m.tcc, 0, " RPM"), "Torque converter", if (abs(m.tcc ?: 0.0) >= 45.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                SensorTileSpec("Cam Phase Err", formatObdNum(m.camErr, 1, "°"), "VVT actuator track"),
                                SensorTileSpec("Knock Retard", formatObdNum(m.kr, 1, "°"), "Detonation guard", if ((m.kr ?: 0.0) >= 3.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                SensorTileSpec("Crank Min V", formatObdNum(m.crankV, 1, "V"), "Starter load dip", if (m.crankV != null && m.crankV > 0.0 && m.crankV < 9.8) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL),
                            )
                            SectionContainer {
                                ObdSectionHeader(title = "5. Air, Fuel, Ignition & Drivetrain Sensors")
                                SensorTileGrid(sensors, sensorCols)
                                Spacer(Modifier.height(6.dp))
                                Surface(
                                    color = Color(0xFF080D18),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(7.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Raw frame: ${snapshot.rawFrame.ifBlank { "--" }}",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(8.dp),
                                    )
                                }
                            }
                        }
                    }

                    // =======================================================
                    // SECTION 6: FAULT CODES (DTCs) & FULL 11-ACTION MECHANIC DECK
                    // =======================================================
                    if (showDtcDeck) {
                        item {
                            val dCount = snapshot.decodedDtcs.size
                            val dtcStr = snapshot.dtcStatus.ifBlank { "Awaiting scan - connect OBDLink MX+ to read live codes" }
                            val isStaleQueued = dtcStr.startsWith("Queued ", ignoreCase = true) && btOffline
                            val isAwaiting = Regex("awaiting (?:live )?scan", RegexOption.IGNORE_CASE).containsMatchIn(dtcStr)
                            val dtcBannerText = when {
                                isStaleQueued -> "Bluetooth OFF (${if (frameAge != null) "Last frame ${formatAgeSec(frameAge)} ago" else "No recent frame"}) • ${if (dCount > 0) "$dCount decoded DTC(s) from last scan" else "Turn Bluetooth ON to run scan"}"
                                btOffline && frameAge != null && frameAge > 90.0 -> "STALE (${formatAgeSec(frameAge)} ago, BT OFF) - $dtcStr"
                                else -> dtcStr
                            }
                            val hasFault = dCount > 0 || (
                                Regex("alert|warning|misfire|P0|P1|P2|U0|C0|B0", RegexOption.IGNORE_CASE).containsMatchIn(dtcStr) &&
                                    !dtcStr.contains("0 Stored / 0 Pending / 0 Permanent", ignoreCase = true) && !isAwaiting
                                )
                            val filteredDecoded = snapshot.decodedDtcs.filter { c ->
                                when (dtcFilter) {
                                    "ALL" -> true
                                    "U" -> c.baseCode.uppercase().startsWith("U")
                                    "BC" -> c.baseCode.uppercase().startsWith("B") || c.baseCode.uppercase().startsWith("C")
                                    else -> "${c.moduleBucket} ${c.statusFlags} ${c.code}".uppercase().contains(dtcFilter)
                                }
                            }
                            val qBadgeText = if (snapshot.pendingCmd.isNotBlank()) {
                                "${if (btOffline) "Waiting for BT: " else "Queued: "}${snapshot.pendingCmd}"
                            } else "Queue: Idle"
                            val qBadgeCol = if (snapshot.pendingCmd.isNotBlank()) {
                                if (btOffline) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.AmberReopened
                            } else ThorNorsePalette.EmeraldVerified

                            SectionContainer {
                                ObdSectionHeader(
                                    title = "6. Fault Codes (DTCs) & Mechanic Tools",
                                    badgeText = qBadgeText,
                                    badgeColor = qBadgeCol,
                                )
                                // DTC Banner
                                Surface(
                                    color = if (hasFault || isStaleQueued) Color(0xFF2B1219) else Color(0xFF0E2A22),
                                    border = BorderStroke(1.dp, if (hasFault || isStaleQueued) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.EmeraldVerified),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = dtcBannerText,
                                        color = if (hasFault || isStaleQueued) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.EmeraldVerified,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }

                                // Last Saved Scan Banner (when offline/no live frame)
                                if (snapshot.lastKnownScanSummary.isNotBlank() && snapshot.lastFrameEpoch <= 0.0) {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        color = Color(0xFF0F172A),
                                        border = BorderStroke(1.dp, Color(0xFF334155)),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "Last saved scan (${snapshot.lastKnownScanEt.ifBlank { "Postgres 17" }}): ${snapshot.lastKnownScanSummary}" +
                                                if (snapshot.lastKnownDtcs.isNotEmpty()) " | Codes: ${snapshot.lastKnownDtcs.joinToString(", ")}" else "",
                                            color = ThorNorsePalette.MutedSteel,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))
                                // All 7 DTC Filter Chips
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val filters = listOf(
                                        "ALL" to "All Codes",
                                        "ACTIVE" to "ACTIVE",
                                        "PENDING" to "PENDING",
                                        "HISTORY" to "HISTORY",
                                        "MIL" to "MIL",
                                        "U" to "U-Network",
                                        "BC" to "B/C Body & Chassis",
                                    )
                                    items(filters) { (key, lbl) ->
                                        FilterChipPill(lbl, dtcFilter == key) { dtcFilter = key }
                                    }
                                }

                                // Rich Decoded DTC Cards
                                if (filteredDecoded.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        filteredDecoded.forEach { c ->
                                            val sevCol = if (c.severity.equals("CRITICAL", true) || c.severity.equals("HIGH", true)) {
                                                ThorNorsePalette.CrimsonAlert
                                            } else ThorNorsePalette.AmberReopened
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = Color(0xFF11192B)),
                                                border = BorderStroke(1.dp, sevCol),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(modifier = Modifier.padding(11.dp)) {
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(c.code, color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                                                        ObdStatusBadge("${c.severity} • ${c.moduleBucket.ifBlank { c.system }}", sevCol)
                                                        if (c.limpModeSuspect) {
                                                            ObdStatusBadge("LIMP-MODE SUSPECT", ThorNorsePalette.CrimsonAlert)
                                                        }
                                                    }
                                                    if (c.title.isNotBlank()) {
                                                        Spacer(Modifier.height(4.dp))
                                                        Text(c.title, color = ThorNorsePalette.FrostText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                    }
                                                    if (c.likelyCauses.isNotBlank()) {
                                                        Spacer(Modifier.height(3.dp))
                                                        Text("Causes: ${c.likelyCauses}", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                                    }
                                                    if (c.fleetNote.isNotBlank()) {
                                                        Text("Fleet Note: ${c.fleetNote}", color = ThorNorsePalette.BifrostCyan, fontSize = 11.sp)
                                                    }
                                                    if (c.oemHint.isNotBlank()) {
                                                        Text("OEM Hint: ${c.oemHint}", color = ThorNorsePalette.GoldChiseled, fontSize = 11.sp)
                                                    }
                                                    Spacer(Modifier.height(7.dp))
                                                    OutlinedButton(
                                                        enabled = !isDiagnosing,
                                                        onClick = {
                                                            runAskThor(
                                                                trigger = "ON-DEMAND CODE DIAGNOSIS: ${c.code} (${c.title})",
                                                                label = c.code,
                                                            )
                                                        },
                                                        border = BorderStroke(1.dp, ThorNorsePalette.GoldChiseled),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                                                        shape = RoundedCornerShape(7.dp),
                                                    ) { Text("ASK THOR PINPOINT TEST", color = ThorNorsePalette.GoldBright, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                                                }
                                            }
                                        }
                                    }
                                } else if (snapshot.decodedDtcs.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("No decoded DTCs match filter '$dtcFilter' (${snapshot.decodedDtcs.size} total).", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                } else if (snapshot.lastKnownDtcs.isNotEmpty()) {
                                    // Clickable last-known DTC pills with live decoder + pinpoint test
                                    Spacer(Modifier.height(8.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(snapshot.lastKnownDtcs) { code ->
                                            Button(
                                                onClick = {
                                                    scope.launch {
                                                        diagOutput = "Decoding $code..."
                                                        diagOutput = dataSource.decodeDtc(code)
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = Color(0xFF3A121C),
                                                    contentColor = ThorNorsePalette.CrimsonAlert,
                                                ),
                                                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp),
                                            ) { Text("$code  (DECODE)", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(10.dp))
                                // All 11 Mechanic Action Buttons in clean 2-column (or 3-column wide) grid
                                val mechBtns: List<Triple<String, Color, () -> Unit>> = listOf(
                                    Triple("Deep DTC & Mode \$06", ThorNorsePalette.BifrostCyan) { queueObdAction("full_scan", "Deep DTC & Mode \$06 Sweep") },
                                    Triple("30s Road Test", ThorNorsePalette.BifrostCyan) { queueObdAction("road_test_30s", "30s Road Test Flight Recorder") },
                                    Triple("Ask Thor Diagnose", ThorNorsePalette.GoldChiseled) { runAskThor("ON-DEMAND FULL SCAN (Native OBD Room)", "Full Live Frame") },
                                    Triple("Freeze Snapshot", ThorNorsePalette.EmeraldVerified) {
                                        scope.launch {
                                            isBusy = true
                                            val txt = "[OBD ROOM SNAPSHOT • ${snapshot.vehicle}] ${snapshot.dtcStatus} | ${snapshot.rawFrame}"
                                            val r = dataSource.addGarageLedgerNote(txt)
                                            bannerMsg = if (r.isSuccess) "Snapshot saved to Garage Ledger." else "Save error: ${r.exceptionOrNull()?.message}"
                                            dataSource.fetchGarageLedger().onSuccess { garageRows = it }
                                            isBusy = false
                                        }
                                    },
                                    Triple("All-Module Scan", ThorNorsePalette.BifrostCyan) { queueObdAction("all_modules_scan", "All-Module Multi-Bus Scan (HS + SW-CAN)") },
                                    Triple("SW-CAN HVAC Scan", ThorNorsePalette.BifrostCyan) { queueObdAction("hvac_swcan_scan", "GM SW-CAN HVAC & Mode \$22 Scan") },
                                    Triple("VIN DID Discovery", ThorNorsePalette.FrostText) { queueObdAction("discover_dids", "Read-Only VIN Mode \$22 DID Discovery") },
                                    Triple("Freeze Frame (\$02)", ThorNorsePalette.BifrostCyan) { queueObdAction("freeze_frame_scan", "Mode \$02 Freeze-Frame Capture") },
                                    Triple("I/M Readiness (\$01)", ThorNorsePalette.BifrostCyan) { queueObdAction("readiness_scan", "Emissions I/M Readiness (\$01)") },
                                    Triple("Clear Powertrain (\$04)", ThorNorsePalette.CrimsonAlert) { confirmClearDtcs = true },
                                    Triple("Clear All Modules (\$14)", ThorNorsePalette.CrimsonAlert) {
                                        confirmActiveTest = ActiveTestConfirmSpec("CLEAR_ALL_MODULES", "Clear ALL Modules (\$14 + \$04, KOEO)")
                                    },
                                )
                                val btnCols = if (isWide) 3 else 2
                                mechBtns.chunked(btnCols).forEach { rowBtns ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
                                        rowBtns.forEach { (lbl, col, fn) ->
                                            OutlinedButton(
                                                enabled = !isBusy && !isDiagnosing,
                                                onClick = fn,
                                                border = BorderStroke(1.dp, col.copy(alpha = 0.8f)),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text(lbl, color = col, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        }
                                        repeat(btnCols - rowBtns.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }

                                // Thor Diagnosis Output Panel
                                if (!diagOutput.isNullOrBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        color = Color(0xFF0A1120),
                                        border = BorderStroke(1.dp, ThorNorsePalette.GoldChiseled.copy(alpha = 0.7f)),
                                        shape = RoundedCornerShape(9.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                                Text("THOR MASTER MECHANIC OUTPUT", color = ThorNorsePalette.GoldBright, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                                Text("DISMISS", color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { diagOutput = null })
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            Text(diagOutput!!, color = ThorNorsePalette.FrostText, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 7: WO-303 THROTTLE/PEDAL, MISFIRES, FREEZE FRAME & I/M READINESS
                        // ===================================================
                        item {
                            val appDelta = if (m.app1 != null && m.app2 != null) abs(m.app1 - m.app2 * 2.0) else null
                            val thrTiles = listOf(
                                SensorTileSpec("TPS 1 (0111)", formatObdNum(m.tps, 1, "%"), "Primary throttle blade"),
                                SensorTileSpec("TPS 2 (0147)", formatObdNum(m.tps2, 1, "%"), "Redundant throttle track"),
                                SensorTileSpec("Cmd Throttle (014C)", formatObdNum(m.cmdThr, 1, "%"), "ECM commanded blade"),
                                SensorTileSpec("APP Pedal 1 (0149)", formatObdNum(m.app1, 1, "%"), "Gas pedal sensor D"),
                                SensorTileSpec("APP Pedal 2 (014A)", formatObdNum(m.app2, 1, "%"), "Gas pedal sensor E"),
                                SensorTileSpec(
                                    "APP 1/2 Ratio Δ",
                                    formatObdNum(appDelta, 1, "%"),
                                    if (appDelta != null && appDelta >= 9.0) "DRIFT DETECTED" else "GM 2:1 correlation OK",
                                    if (appDelta != null && appDelta >= 9.0) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL,
                                ),
                            )
                            val im = snapshot.imReadiness
                            val incCnt = im.monitors.count { it.second.equals("INCOMPLETE", ignoreCase = true) }
                            val imBadgeText = if (im.hasData) {
                                "MIL: ${if (im.milOn) "ON" else "OFF"} • $incCnt Incomplete • ${im.milesSinceClear}"
                            } else "I/M Readiness: Standby"
                            val imBadgeCol = when {
                                !im.hasData -> ThorNorsePalette.MutedSteel
                                im.milOn -> ThorNorsePalette.CrimsonAlert
                                incCnt > 0 -> ThorNorsePalette.AmberReopened
                                else -> ThorNorsePalette.EmeraldVerified
                            }

                            SectionContainer {
                                ObdSectionHeader(
                                    title = "7. Throttle/Pedal, Mode \$06 Misfires, Freeze Frame & I/M",
                                    badgeText = imBadgeText,
                                    badgeColor = imBadgeCol,
                                )
                                SensorTileGrid(thrTiles, sensorCols)

                                Spacer(Modifier.height(10.dp))
                                Text("MODE \$06 PER-CYLINDER MISFIRES (B1 REAR: 1-3-5 • B2 FRONT: 2-4-6)", color = Color(0xFF7DD3FC), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                Spacer(Modifier.height(6.dp))
                                MisfireBarChart(
                                    misfireCounts = snapshot.misfireCounts,
                                    isV8 = snapshot.vehicle.contains("RAM", ignoreCase = true),
                                )

                                Spacer(Modifier.height(10.dp))
                                Text("MODE \$02 FREEZE-FRAME SNAPSHOT (AT FAULT TRIGGER)", color = Color(0xFFFDE047), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                Spacer(Modifier.height(6.dp))
                                val ff = snapshot.freezeFrame
                                if (ff.hasData) {
                                    val ffTiles = listOf(
                                        SensorTileSpec("Trigger DTC (\$02)", ff.dtc, ff.updatedAtEt, if (ff.dtc.isNotBlank() && ff.dtc != "None") ObdCardSeverity.BAD else ObdCardSeverity.NORMAL),
                                        SensorTileSpec("Freeze RPM", ff.rpm, "At fault trigger"),
                                        SensorTileSpec("Freeze Speed", ff.speedMph, "Vehicle speed"),
                                        SensorTileSpec("Freeze Coolant", ff.coolantF, "Heat-soak check"),
                                        SensorTileSpec("Freeze Load / TPS", "${ff.loadPct} / ${ff.tpsPct}", "Throttle & load"),
                                        SensorTileSpec("Freeze MAF / MAP", "${ff.mafGps} / ${ff.mapKpa}", "Airflow snapshot"),
                                        SensorTileSpec("Freeze B1 Trims", "${ff.stftB1} / ${ff.ltftB1}", "STFT / LTFT B1"),
                                        SensorTileSpec("Freeze B2 Trims", "${ff.stftB2} / ${ff.ltftB2}", "STFT / LTFT B2"),
                                    )
                                    SensorTileGrid(ffTiles, sensorCols)
                                } else {
                                    ObdSensorTile("Mode \$02 Freeze Frame", "None Stored", "Tap Freeze Frame (\$02) or Deep Sweep", modifier = Modifier.fillMaxWidth())
                                }

                                Spacer(Modifier.height(10.dp))
                                Text("EMISSIONS I/M READINESS MONITORS & CLEAR HISTORY", color = ThorNorsePalette.EmeraldVerified, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                Spacer(Modifier.height(6.dp))
                                if (im.hasData) {
                                    val mTiles = buildList {
                                        add(SensorTileSpec("MIL Lamp", if (im.milOn) "ON" else "OFF", "${im.dtcCount} Emission DTCs", if (im.milOn) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL))
                                        add(SensorTileSpec("Miles Since Clear", im.milesSinceClear, "Warmups: ${im.warmupsSinceClear}"))
                                        add(SensorTileSpec("Miles w/ MIL On", im.milesWithMil, "PID 0121"))
                                        im.monitors.forEach { (mk, mv) ->
                                            add(SensorTileSpec(mk, mv, "Mode \$01 Monitor", if (mv.equals("INCOMPLETE", true)) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL))
                                        }
                                    }
                                    SensorTileGrid(mTiles, sensorCols)
                                } else {
                                    ObdSensorTile("I/M Readiness", "Standby", "Tap I/M Readiness (\$01) or Deep Sweep", modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    // =======================================================
                    // SECTION 8: MULTI-BUS MODULE TREE, SW-CAN HVAC & BI-DIRECTIONAL ACTIVE TESTS
                    // =======================================================
                    if (showMultiBusDeck) {
                        item {
                            val mb = snapshot.multiBus
                            val mbBadgeText = when {
                                mb.modules.isNotEmpty() -> "${mb.respondingModules} Modules Online • ${mb.totalFaults} Fault(s)"
                                snapshot.lastActiveTest.isNotBlank() -> snapshot.lastActiveTest
                                else -> "HS-CAN + GM SW-CAN + MS-CAN Ready"
                            }
                            val mbBadgeCol = when {
                                mb.modules.isNotEmpty() && mb.totalFaults > 0 -> ThorNorsePalette.CrimsonAlert
                                mb.modules.isNotEmpty() -> ThorNorsePalette.EmeraldVerified
                                snapshot.lastActiveTest.isNotBlank() -> ThorNorsePalette.AmberReopened
                                else -> ThorNorsePalette.BifrostCyan
                            }
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "8. Multi-Bus Module Tree & Bi-Directional Shop Deck",
                                    badgeText = mbBadgeText,
                                    badgeColor = mbBadgeCol,
                                )
                                if (mb.modules.isNotEmpty()) {
                                    val modTiles = mb.modules.map { mod ->
                                        val hasF = mod.dtcCount > 0
                                        val dtcTxt = if (hasF) mod.dtcs.take(3).joinToString(", ") else "0 Faults"
                                        SensorTileSpec(
                                            k = "${mod.id} (${mod.bus})",
                                            v = if (hasF) "${mod.dtcCount} DTC" else "OK",
                                            n = "${mod.name} • $dtcTxt",
                                            sev = if (hasF) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL,
                                        )
                                    }
                                    SensorTileGrid(modTiles, sensorCols)
                                } else {
                                    ObdSensorTile("All-Module Status", "Standby", "Tap All-Module Scan or SW-CAN HVAC Scan", modifier = Modifier.fillMaxWidth())
                                }

                                // SW-CAN HVAC Telemetry Grid
                                val hv = snapshot.hvac
                                if (hv.hasData) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("GM SW-CAN HVAC TELEMETRY (MODE \$22)", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                    Spacer(Modifier.height(5.dp))
                                    val hvTiles = buildList {
                                        hv.evapTempF?.let { add(SensorTileSpec("HVAC Evap Core", "${formatObdNum(it, 1)}°F", "SW-CAN Mode \$22", if (it <= 29.0) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL)) }
                                        hv.ambientTempF?.let { add(SensorTileSpec("Ambient Temp", "${formatObdNum(it, 1)}°F", "SW-CAN HVAC")) }
                                        hv.cabinTempF?.let { add(SensorTileSpec("In-Car Temp", "${formatObdNum(it, 1)}°F", "SW-CAN HVAC")) }
                                        hv.drvBlendPct?.let { add(SensorTileSpec("Driver Blend", "${formatObdNum(it, 0)}%", "Actuator pos")) }
                                        hv.passBlendPct?.let { add(SensorTileSpec("Pass Blend", "${formatObdNum(it, 0)}%", "Actuator pos")) }
                                        hv.blowerCmdPct?.let { add(SensorTileSpec("Blower Cmd", "${formatObdNum(it, 0)}%", "Fan duty")) }
                                        hv.acHighPsi?.let { add(SensorTileSpec("A/C High Side", "${formatObdNum(it, 0)} PSI", "Refrigerant", if (it > 340.0) ObdCardSeverity.BAD else ObdCardSeverity.NORMAL)) }
                                    }
                                    SensorTileGrid(hvTiles, sensorCols)
                                }

                                // Discovered Mode $22 DIDs
                                if (snapshot.discoveredDids.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("DISCOVERED VIN MODE \$22 DIDs (${snapshot.discoveredDids.size})", color = ThorNorsePalette.GoldChiseled, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                    Spacer(Modifier.height(4.dp))
                                    val didTiles = snapshot.discoveredDids.take(12).map { (dk, dv) ->
                                        SensorTileSpec(dk, dv.take(24), "VIN Mode \$22")
                                    }
                                    SensorTileGrid(didTiles, sensorCols)
                                }

                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Stationary Safety Interlock: Vehicle must be at 0 MPH in Park (KOEO for recalibration / purge / all-module clear).",
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 11.sp,
                                )
                                Spacer(Modifier.height(7.dp))
                                val activeTests = listOf(
                                    ActiveTestConfirmSpec("HVAC_RECAL", "HVAC Blend/Mode Door Recal (KOEO)") to ThorNorsePalette.GoldChiseled,
                                    ActiveTestConfirmSpec("HVAC_BLOWER_TEST", "Blower Motor 75% Step Pulse") to ThorNorsePalette.GoldChiseled,
                                    ActiveTestConfirmSpec("COOLING_FAN_TEST", "Cooling Fan Relay 2.5s Test") to ThorNorsePalette.GoldChiseled,
                                    ActiveTestConfirmSpec("EVAP_PURGE_TEST", "EVAP Purge Solenoid (KOEO)") to ThorNorsePalette.GoldChiseled,
                                    ActiveTestConfirmSpec("CLEAR_ALL_MODULES", "Clear ALL Modules (\$14+\$04)") to ThorNorsePalette.CrimsonAlert,
                                )
                                val atCols = if (isWide) 3 else 2
                                activeTests.chunked(atCols).forEach { rowTests ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
                                        rowTests.forEach { (spec, col) ->
                                            OutlinedButton(
                                                enabled = !isBusy,
                                                onClick = { confirmActiveTest = spec },
                                                border = BorderStroke(1.dp, col),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text(spec.label, color = col, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        }
                                        repeat(atCols - rowTests.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 9: 2015 IMPALA LT 4-CORNER TPMS RELEARN WIZARD
                        // ===================================================
                        item {
                            val wheelNames = listOf("1. Left-Front (LF)", "2. Right-Front (RF)", "3. Right-Rear (RR)", "4. Left-Rear (LR)")
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "9. 2015 Impala LT - 4-Corner TPMS Relearn Wizard",
                                    trailing = {
                                        OutlinedButton(
                                            onClick = { showTpmsWizard = !showTpmsWizard },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text(if (showTpmsWizard) "HIDE" else "SHOW WIZARD", color = ThorNorsePalette.FrostText, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    },
                                )
                                if (showTpmsWizard) {
                                    Text(
                                        text = "Hold Set/Reset on DIC -> Tire Learn until horn chirps twice. Trigger each sensor in clockwise order:",
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 11.sp,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    wheelNames.chunked(2).forEachIndexed { rIdx, pair ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
                                            pair.forEachIndexed { cIdx, wName ->
                                                val wIdx = rIdx * 2 + cIdx
                                                val done = wIdx < tpmsStep
                                                val active = wIdx == tpmsStep
                                                val col = when {
                                                    done -> ThorNorsePalette.EmeraldVerified
                                                    active -> ThorNorsePalette.GoldBright
                                                    else -> ThorNorsePalette.BorderRunic
                                                }
                                                Surface(
                                                    color = when {
                                                        done -> Color(0xFF0E2A22)
                                                        active -> Color(0xFF2A210B)
                                                        else -> Color(0xFF0E1525)
                                                    },
                                                    border = BorderStroke(1.dp, col),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    Text(
                                                        text = "${if (done) "[OK] " else if (active) "[ACTIVE] " else ""}$wName",
                                                        color = if (done || active) col else ThorNorsePalette.FrostText,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(10.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    val stepBtnLabel = when {
                                        tpmsStep < 0 -> "Start Step 1: Left-Front (LF)"
                                        tpmsStep < 3 -> "Horn Chirped - Next: ${wheelNames[tpmsStep + 1]}"
                                        tpmsStep == 3 -> "Final Horn Chirp (Complete)"
                                        else -> "All 4 Corners Relearned!"
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Button(
                                            onClick = { tpmsStep = (tpmsStep + 1).coerceAtMost(4) },
                                            colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.GoldChiseled, contentColor = Color(0xFF0A0D14)),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1.4f),
                                        ) { Text(stepBtnLabel, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        OutlinedButton(
                                            onClick = { tpmsStep = -1 },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                                            shape = RoundedCornerShape(8.dp),
                                        ) { Text("RESET", color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                isBusy = true
                                                val note = "[IMPALA TPMS RELEARN] Completed 4-corner TPMS relearn sequence (LF -> RF -> RR -> LR) on 2015 Chevrolet Impala LT."
                                                val r = dataSource.addGarageLedgerNote(note)
                                                bannerMsg = if (r.isSuccess) "Logged TPMS relearn to Garage Ledger." else "TPMS log error: ${r.exceptionOrNull()?.message}"
                                                dataSource.fetchGarageLedger().onSuccess { garageRows = it }
                                                isBusy = false
                                            }
                                        },
                                        border = BorderStroke(1.dp, ThorNorsePalette.EmeraldVerified),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("LOG TPMS RELEARN TO GARAGE LEDGER", color = ThorNorsePalette.EmeraldVerified, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                } else {
                                    Text("Tap SHOW WIZARD for step-by-step LF -> RF -> RR -> LR horn-chirp relearn tracking & ledger logging.", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    // =======================================================
                    // SECTION 10: PRE-FLIGHT FLEET HEALTH & 30-DAY TRENDS (POSTGRES 17)
                    // =======================================================
                    if (showHistoryDeck) {
                        item {
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "10. Pre-Flight Fleet Health & 30-Day Trends (Postgres 17)",
                                    trailing = {
                                        OutlinedButton(
                                            onClick = { refreshAll(includePreflight = true) },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("REFRESH", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    },
                                )
                                if (primaryVeh != null) {
                                    val pfTiles = listOf(
                                        SensorTileSpec("30d Scans / Alerts", "${primaryVeh.scans30d} / ${primaryVeh.alerts30d}", primaryVeh.latestStatus, if (primaryVeh.alerts30d > 0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                        SensorTileSpec("Avg Run Batt", formatObdNum(primaryVeh.avgRunningBattV, 2, " V"), "Min Crank: ${formatObdNum(primaryVeh.minCrankV30d, 2, " V")}"),
                                        SensorTileSpec("30d Avg B1 LTFT", formatObdNum(primaryVeh.avgLtftB130d, 1, "%"), "Bank 1 baseline", if (abs(primaryVeh.avgLtftB130d ?: 0.0) >= 8.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                        SensorTileSpec("30d Avg B2 LTFT", formatObdNum(primaryVeh.avgLtftB230d, 1, "%"), "Bank 2 baseline", if (abs(primaryVeh.avgLtftB230d ?: 0.0) >= 8.0) ObdCardSeverity.WARN else ObdCardSeverity.NORMAL),
                                    )
                                    SensorTileGrid(pfTiles, sensorCols)
                                    if (primaryVeh.latestAnomalies.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            primaryVeh.latestAnomalies.forEach { a ->
                                                val col = when (a.severity.uppercase()) {
                                                    "ALERT", "CRITICAL", "HIGH" -> ThorNorsePalette.CrimsonAlert
                                                    "WATCH", "WARN" -> ThorNorsePalette.AmberReopened
                                                    else -> ThorNorsePalette.BifrostCyan
                                                }
                                                Surface(
                                                    color = Color(0xFF0E1525),
                                                    border = BorderStroke(1.dp, col),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Column(modifier = Modifier.padding(9.dp)) {
                                                        Text("${a.severity} • ${a.code}", color = col, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                                        Text(a.detail, color = ThorNorsePalette.FrostText, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (primaryVeh.recentScans.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            primaryVeh.recentScans.take(6).forEach { sc ->
                                                Surface(
                                                    color = Color(0xFF0E1525),
                                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Column(modifier = Modifier.padding(9.dp)) {
                                                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                            Text(sc.createdAt.take(19).replace("T", " "), color = ThorNorsePalette.GoldBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                            ObdStatusBadge(sc.status, if (sc.status.equals("ALERT", true)) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.EmeraldVerified)
                                                        }
                                                        Text(
                                                            "Batt ${formatObdNum(sc.battV, 1, "V")} • Crank ${formatObdNum(sc.crankMinV, 1, "V")} • B1 ${formatObdNum(sc.ltftB1, 1, "%")} • B2 ${formatObdNum(sc.ltftB2, 1, "%")} • RPM ${formatObdNum(sc.rpm, 0)}",
                                                            color = ThorNorsePalette.BifrostCyan,
                                                            fontSize = 10.sp,
                                                        )
                                                        if (sc.summary.isNotBlank()) {
                                                            Text(sc.summary, color = ThorNorsePalette.FrostText, fontSize = 11.sp)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Text("No 30-day Postgres pre-flight snapshots synced yet.", color = ThorNorsePalette.MutedSteel, fontSize = 12.sp)
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 11: SAVED SCAN HISTORY, COMPARE A vs B & NATIVE EXPORT
                        // ===================================================
                        item {
                            SectionContainer {
                                ObdSectionHeader(
                                    title = "11. Saved Scan History, Compare A vs B & Export",
                                    badgeText = "${savedScans.size} scans",
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    item {
                                        OutlinedButton(
                                            onClick = { scope.launch { dataSource.fetchScanHistory(60).onSuccess { savedScans = it } } },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("REFRESH SCANS", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                    item {
                                        Button(
                                            onClick = {
                                                if (compareIds.size < 2) {
                                                    compareReport = "Select 2 saved scans below (checkboxes) to compare Before (A) vs After (B)."
                                                } else {
                                                    val sA = savedScans.firstOrNull { it.scanId == compareIds[0] }
                                                    val sB = savedScans.firstOrNull { it.scanId == compareIds[1] }
                                                    if (sA != null && sB != null) {
                                                        val (oldS, newS) = if (sA.epoch <= sB.epoch) sA to sB else sB to sA
                                                        val setOld = oldS.dtcCodes.toSet()
                                                        val setNew = newS.dtcCodes.toSet()
                                                        val cleared = setOld.filter { it !in setNew }
                                                        val added = setNew.filter { it !in setOld }
                                                        val persisting = setNew.filter { it in setOld }
                                                        fun dStr(a: Double?, b: Double?, u: String): String =
                                                            if (a != null && b != null) "${if (b - a >= 0) "+" else ""}${formatObdNum(b - a, 1, u)}" else "--"
                                                        compareReport = buildString {
                                                            appendLine("Before (A): ${oldS.timestampEt} - ${oldS.trigger}")
                                                            appendLine("After  (B): ${newS.timestampEt} - ${newS.trigger}")
                                                            appendLine("Cleared (${cleared.size}): ${cleared.joinToString(", ").ifBlank { "None" }}")
                                                            appendLine("New (${added.size}): ${added.joinToString(", ").ifBlank { "None" }}")
                                                            appendLine("Still Present (${persisting.size}): ${persisting.joinToString(", ").ifBlank { "None" }}")
                                                            append("Deltas (B-A): Coolant ${dStr(oldS.coolant, newS.coolant, "F")} | Batt ${dStr(oldS.batt, newS.batt, "V")} | LTFT B1 ${dStr(oldS.lt1, newS.lt1, "%")} | LTFT B2 ${dStr(oldS.lt2, newS.lt2, "%")}")
                                                        }
                                                    }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.GoldChiseled, contentColor = Color(0xFF0A0D14)),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("COMPARE A vs B (${compareIds.size}/2)", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                                    }
                                    item {
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            onClick = { runExport("json") },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("EXPORT JSON", color = ThorNorsePalette.FrostText, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                    item {
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            onClick = { runExport("csv") },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("EXPORT CSV", color = ThorNorsePalette.FrostText, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                                if (!compareReport.isNullOrBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        color = Color(0xFF0A1120),
                                        border = BorderStroke(1.dp, ThorNorsePalette.GoldChiseled),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(compareReport!!, color = ThorNorsePalette.FrostText, fontSize = 11.sp, modifier = Modifier.padding(10.dp))
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (savedScans.isEmpty()) {
                                    Text("No saved diagnostic scans yet - connect OBDLink MX+ to capture automatic KOEO scans.", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        savedScans.take(30).forEach { sc ->
                                            val sel = sc.scanId in compareIds
                                            val isAlert = sc.dtcCodes.isNotEmpty() || sc.scanAborted
                                            Surface(
                                                color = Color(0xFF0E1525),
                                                border = BorderStroke(1.dp, if (isAlert) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.BorderRunic),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                                                    Checkbox(
                                                        checked = sel,
                                                        onCheckedChange = {
                                                            compareIds = if (sel) compareIds.filter { it != sc.scanId }
                                                            else (compareIds.takeLast(1) + sc.scanId)
                                                        },
                                                        colors = CheckboxDefaults.colors(checkedColor = ThorNorsePalette.GoldChiseled, checkmarkColor = Color(0xFF0A0D14)),
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                            Text(sc.vehicle, color = ThorNorsePalette.FrostText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                            Text(sc.timestampEt, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp)
                                                        }
                                                        Text(sc.trigger, color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                                        Text(
                                                            "Codes (${sc.dtcCodes.size}): ${sc.dtcCodes.joinToString(", ").ifBlank { "None" }}${if (sc.scanAborted) " [ABORTED]" else ""}",
                                                            color = if (isAlert) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.EmeraldVerified,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ===================================================
                        // SECTION 12: FLEET GARAGE & OBD SCAN HISTORY LEDGER
                        // ===================================================
                        item {
                            val impalaRe = Regex("impala|3\\.6|lfx|1g11", RegexOption.IGNORE_CASE)
                            val ramRe = Regex("ram|hemi|5\\.7", RegexOption.IGNORE_CASE)
                            val alertRe = Regex("alert|dtc|warning|misfire|fault|p0|p1|p2|u0", RegexOption.IGNORE_CASE)
                            val visibleLedger = garageRows.filter { it ->
                                when (ledgerFilter) {
                                    "impala" -> impalaRe.containsMatchIn(it.content)
                                    "ram" -> ramRe.containsMatchIn(it.content)
                                    "alerts" -> alertRe.containsMatchIn(it.content)
                                    else -> true
                                }
                            }.take(35)

                            SectionContainer {
                                ObdSectionHeader(
                                    title = "12. Fleet Garage & OBD Scan History Ledger",
                                    trailing = {
                                        OutlinedButton(
                                            onClick = { scope.launch { dataSource.fetchGarageLedger().onSuccess { garageRows = it } } },
                                            border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                                            shape = RoundedCornerShape(7.dp),
                                        ) { Text("SYNC LEDGER", color = ThorNorsePalette.BifrostCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    },
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val lFilters = listOf(
                                        "all" to "All Fleet",
                                        "impala" to "2015 Impala LT",
                                        "ram" to "2012 Ram 1500",
                                        "alerts" to "Alerts & DTCs",
                                    )
                                    items(lFilters) { (fk, fl) ->
                                        FilterChipPill(fl, ledgerFilter == fk) { ledgerFilter = fk }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (visibleLedger.isEmpty()) {
                                    Text("No Garage / OBD records match this filter yet.", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        visibleLedger.forEach { entry ->
                                            Surface(
                                                color = Color(0xFF0E1525),
                                                border = BorderStroke(1.dp, if (entry.isAlert) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.BorderRunic),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(modifier = Modifier.padding(9.dp)) {
                                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                        Text(entry.category, color = ThorNorsePalette.GoldChiseled, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                                        Text(entry.createdAt, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp)
                                                    }
                                                    Spacer(Modifier.height(3.dp))
                                                    Text(entry.content, color = ThorNorsePalette.FrostText, fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Footer sync timestamp
                    if (snapshot.lastUpdatedEt.isNotBlank()) {
                        item {
                            Text(
                                text = "Sovereign VPS synced: ${snapshot.lastUpdatedEt}${if (snapshot.fromOfflineCache) " (OFFLINE CACHE)" else ""}",
                                color = ThorNorsePalette.MutedSteel,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(bottom = 18.dp),
                            )
                        }
                    }
                }
            }
        }

        // Guarded Clear Powertrain DTCs Dialog
        if (confirmClearDtcs) {
            AlertDialog(
                onDismissRequest = { confirmClearDtcs = false },
                containerColor = ThorNorsePalette.ForgedIron,
                title = { Text("Clear Powertrain DTCs (Mode \$04)?", color = ThorNorsePalette.CrimsonAlert, fontWeight = FontWeight.ExtraBold) },
                text = {
                    Text(
                        "This queues Mode \$04 DTC clear on your OBDLink MX+ and resets emissions readiness monitors. Confirm vehicle is safely stopped with ignition ON (KOEO).",
                        color = ThorNorsePalette.FrostText,
                        fontSize = 13.sp,
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.CrimsonAlert, contentColor = Color.White),
                        onClick = {
                            confirmClearDtcs = false
                            queueObdAction("clear_dtcs", "Clear Powertrain DTCs (\$04)")
                        },
                    ) { Text("CLEAR DTCs", fontWeight = FontWeight.ExtraBold) }
                },
                dismissButton = {
                    OutlinedButton(onClick = { confirmClearDtcs = false }) { Text("CANCEL", color = ThorNorsePalette.MutedSteel) }
                },
            )
        }

        // Guarded Bi-Directional Active Test Dialog
        val activeSpec = confirmActiveTest
        if (activeSpec != null) {
            AlertDialog(
                onDismissRequest = { confirmActiveTest = null },
                containerColor = ThorNorsePalette.ForgedIron,
                title = { Text("Run Stationary-Safe Active Test?", color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.ExtraBold) },
                text = {
                    Text(
                        "Test: ${activeSpec.label}\n\nConfirm vehicle is parked at 0 MPH in Park (Key-On Engine-Off for recalibration, EVAP purge, or all-module clear).",
                        color = ThorNorsePalette.FrostText,
                        fontSize = 13.sp,
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activeSpec.testId == "CLEAR_ALL_MODULES") ThorNorsePalette.CrimsonAlert else ThorNorsePalette.GoldChiseled,
                            contentColor = if (activeSpec.testId == "CLEAR_ALL_MODULES") Color.White else Color(0xFF0A0D14),
                        ),
                        onClick = {
                            val s = activeSpec
                            confirmActiveTest = null
                            triggerActiveTest(s)
                        },
                    ) { Text("RUN TEST", fontWeight = FontWeight.ExtraBold) }
                },
                dismissButton = {
                    OutlinedButton(onClick = { confirmActiveTest = null }) { Text("CANCEL", color = ThorNorsePalette.MutedSteel) }
                },
            )
        }
    }
}

@Composable
private fun SectionContainer(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            content()
        }
    }
}

@Composable
private fun ModeButton(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) accent else Color(0xFF0E1525),
        border = BorderStroke(1.dp, if (selected) accent else ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)) {
            Text(
                text = label,
                color = if (selected) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FilterChipPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) ThorNorsePalette.BifrostCyan else Color(0xFF0E1525),
        border = BorderStroke(1.dp, if (selected) ThorNorsePalette.BifrostCyan else ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFF06131A) else ThorNorsePalette.FrostText,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun TrimBankBox(title: String, titleColor: Color, stft: Double?, ltft: Double?, modifier: Modifier = Modifier) {
    Surface(
        color = Color(0xFF0E1525),
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, color = titleColor, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(4.dp))
            FuelTrimBarRow("Short-Term (STFT)", stft)
            FuelTrimBarRow("Long-Term (LTFT)", ltft)
        }
    }
}

@Composable
private fun SensorTileGrid(tiles: List<SensorTileSpec>, cols: Int) {
    tiles.chunked(cols).forEach { rowTiles ->
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
            rowTiles.forEach { t ->
                ObdSensorTile(t.k, t.v, t.n, t.sev, Modifier.weight(1f))
            }
            repeat(cols - rowTiles.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
