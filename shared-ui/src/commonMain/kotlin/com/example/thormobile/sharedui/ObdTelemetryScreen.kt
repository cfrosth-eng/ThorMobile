package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ObdTelemetryScreen(
    dataSource: ObdTelemetryDataSource,
    platformLabel: String,
    onBack: (() -> Unit)? = null,
    onPingLocalWatchdog: (() -> Unit)? = null,
    onOpenWebFallback: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(ObdLiveSnapshot()) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Live Gauges, 1=DTCs & Anomalies, 2=30d History
    var isSyncing by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }
    var decodedDtcNote by remember { mutableStateOf<String?>(null) }
    var confirmClearDtcs by remember { mutableStateOf(false) }

    fun refresh(includePreflight: Boolean = true) {
        scope.launch {
            isSyncing = true
            snapshot = dataSource.fetchLive(includePreflight)
            isSyncing = false
        }
    }

    fun triggerAction(action: String, pingLocal: Boolean = true) {
        scope.launch {
            isBusy = true
            if (pingLocal) onPingLocalWatchdog?.invoke()
            val res = dataSource.queueCommand(action)
            bannerMsg = res.message
            snapshot = dataSource.fetchLive(includePreflight = false)
            isBusy = false
        }
    }

    LaunchedEffect(Unit) {
        val cached = dataSource.loadCached()
        if (cached != null) snapshot = cached
        isSyncing = true
        snapshot = dataSource.fetchLive(includePreflight = true)
        isSyncing = false
    }

    // Auto-poll telemetry: 3s in LIVE mode, 10s in AUTO mode
    LaunchedEffect(snapshot.mode) {
        while (true) {
            val waitMs = if (snapshot.mode.equals("live", ignoreCase = true)) 3000L else 10000L
            delay(waitMs)
            snapshot = dataSource.fetchLive(includePreflight = false)
        }
    }

    val primaryVeh = snapshot.preflightVehicles.firstOrNull()
    val statusColor = when {
        snapshot.ecuOnline -> ThorNorsePalette.EmeraldVerified
        snapshot.phoneBtState.contains("OFF", ignoreCase = true) -> ThorNorsePalette.CrimsonAlert
        else -> ThorNorsePalette.AmberReopened
    }

    ThorNorseTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ThorNorsePalette.ObsidianBg,
                            Color(0xFF101626),
                            ThorNorsePalette.ObsidianBg,
                        )
                    )
                )
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = ThorNorsePalette.ForgedIron,
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            if (onBack != null) {
                                OutlinedButton(
                                    onClick = onBack,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text("< BACK", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                            Column {
                                Text(
                                    text = "OBD2 LIVE TELEMETRY",
                                    color = ThorNorsePalette.GoldBright,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 16.sp,
                                    letterSpacing = 1.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${snapshot.vehicle}  |  $platformLabel",
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isSyncing || isBusy) {
                                CircularProgressIndicator(
                                    color = ThorNorsePalette.GoldChiseled,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (onOpenWebFallback != null) {
                                OutlinedButton(
                                    onClick = onOpenWebFallback,
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(8.dp),
                                ) { Text("WEB", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                            OutlinedButton(
                                onClick = { refresh(includePreflight = true) },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text("SYNC", color = ThorNorsePalette.BifrostCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }

                // Body
                LazyColumn(
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Connection & Mode Strip
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                            border = BorderStroke(1.dp, statusColor),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = if (snapshot.ecuOnline) "ECU ONLINE (${formatObdNum(snapshot.streamHz, 1, " Hz")})" else "ADAPTER: ${snapshot.phoneBtState}",
                                        color = statusColor,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("off", "auto", "live").forEach { m ->
                                            val sel = snapshot.mode.equals(m, ignoreCase = true)
                                            Surface(
                                                color = if (sel) ThorNorsePalette.GoldChiseled else ThorNorsePalette.ForgedIronElevated,
                                                border = BorderStroke(1.dp, if (sel) ThorNorsePalette.GoldBright else ThorNorsePalette.BorderRunic),
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier.clickable {
                                                    scope.launch {
                                                        isBusy = true
                                                        val r = dataSource.setMode(m)
                                                        bannerMsg = r.message
                                                        if (m != "off") onPingLocalWatchdog?.invoke()
                                                        snapshot = dataSource.fetchLive(includePreflight = false)
                                                        isBusy = false
                                                    }
                                                },
                                            ) {
                                                Text(
                                                    text = m.uppercase(),
                                                    color = if (sel) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = snapshot.adapterStatus.ifBlank { snapshot.lastFrameEt },
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 11.sp,
                                )
                                if (snapshot.pendingCmd.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Queued ECU Command: ${snapshot.pendingCmd}",
                                        color = ThorNorsePalette.BifrostCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    // Diagnostic Action Chips
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item { ObdActionChip("PING BT", ThorNorsePalette.BifrostCyan, !isBusy) { triggerAction("ping_watchdog", true) } }
                            item { ObdActionChip("FULL SCAN", ThorNorsePalette.GoldChiseled, !isBusy) { triggerAction("full_scan", true) } }
                            item { ObdActionChip("ALL MODULES", ThorNorsePalette.AmberReopened, !isBusy) { triggerAction("all_modules_scan", true) } }
                            item { ObdActionChip("SW-CAN HVAC", ThorNorsePalette.EmeraldVerified, !isBusy) { triggerAction("hvac_swcan_scan", true) } }
                            item { ObdActionChip("30s ROAD TEST", ThorNorsePalette.BifrostCyan, !isBusy) { triggerAction("road_test_30s", true) } }
                            item { ObdActionChip("CLEAR DTCs", ThorNorsePalette.CrimsonAlert, !isBusy) { confirmClearDtcs = true } }
                        }
                    }

                    // Status Banner
                    val activeMsg = bannerMsg ?: snapshot.errorMessage
                    if (!activeMsg.isNullOrBlank()) {
                        item {
                            Surface(
                                color = ThorNorsePalette.ForgedIronElevated,
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = activeMsg,
                                    color = ThorNorsePalette.BifrostCyan,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    // 3 Sub-Tabs
                    item {
                        val dtcCnt = snapshot.lastKnownDtcs.size
                        val histCnt = primaryVeh?.recentScans?.size ?: 0
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val tabs = listOf(
                                0 to "LIVE GAUGES",
                                1 to "DTCs & ALERTS ($dtcCnt)",
                                2 to "30-DAY HISTORY ($histCnt)",
                            )
                            items(tabs) { (idx, lbl) ->
                                val sel = selectedTab == idx
                                Surface(
                                    color = if (sel) ThorNorsePalette.GoldChiseled else ThorNorsePalette.ForgedIron,
                                    border = BorderStroke(1.dp, if (sel) ThorNorsePalette.GoldBright else ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.clickable { selectedTab = idx },
                                ) {
                                    Text(
                                        text = lbl,
                                        color = if (sel) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
                                        fontSize = 11.sp,
                                        fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }

                    // TAB 0: LIVE GAUGES GRID
                    if (selectedTab == 0) {
                        val m = snapshot.metrics
                        val rows = listOf(
                            Triple("ENGINE RPM", formatObdNum(m.rpm, 0, " rpm"), ThorNorsePalette.GoldBright) to
                                Triple("VEHICLE SPEED", formatObdNum(m.mph, 0, " mph"), ThorNorsePalette.BifrostCyan),
                            Triple("COOLANT TEMP", formatObdNum(m.coolantF, 0, " F"), ThorNorsePalette.EmeraldVerified) to
                                Triple("TRANS FLUID", formatObdNum(m.transF, 0, " F"), ThorNorsePalette.AmberReopened),
                            Triple("BATTERY VOLTS", formatObdNum(m.battV, 2, " V"), ThorNorsePalette.EmeraldVerified) to
                                Triple("CRANK MIN V", formatObdNum(m.crankV, 2, " V"), ThorNorsePalette.BifrostCyan),
                            Triple("BANK 1 LTFT", formatObdNum(m.ltftB1, 1, "%"), trimColor(m.ltftB1)) to
                                Triple("BANK 2 LTFT", formatObdNum(m.ltftB2, 1, "%"), trimColor(m.ltftB2)),
                            Triple("BANK 1 STFT", formatObdNum(m.stftB1, 1, "%"), trimColor(m.stftB1)) to
                                Triple("BANK 2 STFT", formatObdNum(m.stftB2, 1, "%"), trimColor(m.stftB2)),
                            Triple("MAF AIRFLOW", formatObdNum(m.maf, 2, " g/s"), ThorNorsePalette.FrostText) to
                                Triple("ENGINE LOAD", formatObdNum(m.loadPct, 1, "%"), ThorNorsePalette.FrostText),
                            Triple("INTAKE AIR", formatObdNum(m.iatF, 0, " F"), ThorNorsePalette.FrostText) to
                                Triple("TIMING ADV", formatObdNum(m.timingDeg, 1, " deg"), ThorNorsePalette.BifrostCyan),
                            Triple("FUEL RAIL", formatObdNum(m.railPsi, 0, " psi"), ThorNorsePalette.GoldChiseled) to
                                Triple("KNOCK RETARD", formatObdNum(m.krDeg, 1, " deg"), ThorNorsePalette.CrimsonAlert),
                        )
                        items(rows) { (left, right) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                ObdGaugeCard(left.first, left.second, left.third, Modifier.weight(1f))
                                ObdGaugeCard(right.first, right.second, right.third, Modifier.weight(1f))
                            }
                        }
                    }

                    // TAB 1: DTCs & PRE-FLIGHT ANOMALIES
                    if (selectedTab == 1) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                border = BorderStroke(1.dp, if (snapshot.lastKnownDtcs.isNotEmpty()) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.BorderRunic),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(13.dp)) {
                                    Text("ACTIVE / LAST-KNOWN DTC CODES", color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                                    Spacer(Modifier.height(6.dp))
                                    if (snapshot.lastKnownDtcs.isEmpty()) {
                                        Text("No active or pending DTC codes stored.", color = ThorNorsePalette.EmeraldVerified, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(snapshot.lastKnownDtcs) { code ->
                                                Button(
                                                    onClick = {
                                                        scope.launch {
                                                            decodedDtcNote = "Decoding $code..."
                                                            decodedDtcNote = dataSource.decodeDtc(code)
                                                        }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = Color(0xFF3A121C),
                                                        contentColor = ThorNorsePalette.CrimsonAlert,
                                                    ),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                                                    shape = RoundedCornerShape(8.dp),
                                                ) {
                                                    Text("$code  (DECODE)", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                                }
                                            }
                                        }
                                    }
                                    if (!decodedDtcNote.isNullOrBlank()) {
                                        Spacer(Modifier.height(8.dp))
                                        Surface(color = ThorNorsePalette.ForgedIronElevated, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            Text(decodedDtcNote!!, color = ThorNorsePalette.FrostText, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                                        }
                                    }
                                    if (snapshot.dtcStatus.isNotBlank()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(snapshot.dtcStatus, color = ThorNorsePalette.MutedSteel, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        val anomalies = primaryVeh?.latestAnomalies ?: emptyList()
                        if (anomalies.isNotEmpty()) {
                            items(anomalies) { a ->
                                val col = when (a.severity.uppercase()) {
                                    "ALERT", "CRITICAL", "HIGH" -> ThorNorsePalette.CrimsonAlert
                                    "WATCH", "WARN" -> ThorNorsePalette.AmberReopened
                                    else -> ThorNorsePalette.BifrostCyan
                                }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                    border = BorderStroke(1.dp, col),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${a.severity}  |  ${a.code}", color = col, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                        Spacer(Modifier.height(3.dp))
                                        Text(a.detail, color = ThorNorsePalette.FrostText, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }

                    // TAB 2: 30-DAY POSTGRES 17 PRE-FLIGHT TRENDS & HISTORY
                    if (selectedTab == 2) {
                        if (primaryVeh != null) {
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    ObdGaugeCard("30D AVG RUN BATT", formatObdNum(primaryVeh.avgRunningBattV, 2, " V"), ThorNorsePalette.EmeraldVerified, Modifier.weight(1f))
                                    ObdGaugeCard("30D MIN CRANK V", formatObdNum(primaryVeh.minCrankV30d, 2, " V"), ThorNorsePalette.BifrostCyan, Modifier.weight(1f))
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    ObdGaugeCard("30D AVG B1 LTFT", formatObdNum(primaryVeh.avgLtftB130d, 1, "%"), trimColor(primaryVeh.avgLtftB130d), Modifier.weight(1f))
                                    ObdGaugeCard("30D AVG B2 LTFT", formatObdNum(primaryVeh.avgLtftB230d, 1, "%"), trimColor(primaryVeh.avgLtftB230d), Modifier.weight(1f))
                                }
                            }
                            items(primaryVeh.recentScans, key = { it.id }) { sc ->
                                val scCol = when (sc.status.uppercase()) {
                                    "ALERT" -> ThorNorsePalette.CrimsonAlert
                                    "WATCH" -> ThorNorsePalette.AmberReopened
                                    else -> ThorNorsePalette.EmeraldVerified
                                }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(sc.createdAt.take(19).replace("T", " "), color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Surface(color = ThorNorsePalette.ForgedIronElevated, shape = RoundedCornerShape(6.dp)) {
                                                Text(sc.status, color = scCol, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                            }
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        Text(
                                            text = "Batt: ${formatObdNum(sc.battV, 1, "V")}  |  Crank: ${formatObdNum(sc.crankMinV, 1, "V")}  |  B1: ${formatObdNum(sc.ltftB1, 1, "%")}  |  B2: ${formatObdNum(sc.ltftB2, 1, "%")}  |  RPM: ${formatObdNum(sc.rpm, 0)}",
                                            color = ThorNorsePalette.BifrostCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (sc.summary.isNotBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(sc.summary, color = ThorNorsePalette.FrostText, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        } else {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "No 30-day Postgres pre-flight snapshots synced yet.",
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (snapshot.lastUpdatedEt.isNotBlank()) {
                        item {
                            Text(
                                text = "Last telemetry sync: ${snapshot.lastUpdatedEt}${if (snapshot.fromOfflineCache) " (OFFLINE CACHE)" else ""}",
                                color = ThorNorsePalette.MutedSteel,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
                            )
                        }
                    }
                }
            }
        }

        if (confirmClearDtcs) {
            AlertDialog(
                onDismissRequest = { confirmClearDtcs = false },
                containerColor = ThorNorsePalette.ForgedIron,
                title = { Text("Clear Vehicle DTCs (Mode $04)?", color = ThorNorsePalette.CrimsonAlert, fontWeight = FontWeight.ExtraBold) },
                text = {
                    Text(
                        "This queues a Mode 04 DTC clear on your OBDLink MX+ and resets emissions readiness monitors. Only run with ignition ON and engine safely stopped.",
                        color = ThorNorsePalette.FrostText,
                        fontSize = 13.sp,
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.CrimsonAlert, contentColor = Color.White),
                        onClick = {
                            confirmClearDtcs = false
                            triggerAction("clear_dtcs", true)
                        },
                    ) { Text("CLEAR DTCs", fontWeight = FontWeight.ExtraBold) }
                },
                dismissButton = {
                    OutlinedButton(onClick = { confirmClearDtcs = false }) {
                        Text("CANCEL", color = ThorNorsePalette.MutedSteel)
                    }
                },
            )
        }
    }
}

private fun trimColor(v: Double?): Color {
    if (v == null || v.isNaN()) return ThorNorsePalette.MutedSteel
    val a = kotlin.math.abs(v)
    return when {
        a >= 10.0 -> ThorNorsePalette.CrimsonAlert
        a >= 7.0 -> ThorNorsePalette.AmberReopened
        else -> ThorNorsePalette.EmeraldVerified
    }
}

@Composable
private fun ObdGaugeCard(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(11.dp)) {
            Text(label, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
            Spacer(Modifier.height(3.dp))
            Text(value, color = accent, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ObdActionChip(label: String, accent: Color, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        enabled = enabled,
        onClick = onClick,
        border = BorderStroke(1.dp, accent),
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(label, color = accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
    }
}
