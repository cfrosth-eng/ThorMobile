package com.example.thormobile.sharedui

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

data class ObdMetrics(
    val rpm: Double? = null,
    val mph: Double? = null,
    val coolantF: Double? = null,
    val oilF: Double? = null,
    val iatF: Double? = null,
    val transF: Double? = null,
    val battV: Double? = null,
    val crankV: Double? = null,
    val stftB1: Double? = null,
    val ltftB1: Double? = null,
    val stftB2: Double? = null,
    val ltftB2: Double? = null,
    val maf: Double? = null,
    val loadPct: Double? = null,
    val tpsPct: Double? = null,
    val timingDeg: Double? = null,
    val railPsi: Double? = null,
    val krDeg: Double? = null,
)

data class ObdAnomalyItem(
    val code: String,
    val detail: String,
    val severity: String,
)

data class ObdPreflightScanItem(
    val id: Int,
    val createdAt: String,
    val scanKind: String,
    val status: String,
    val battV: Double?,
    val crankMinV: Double?,
    val ltftB1: Double?,
    val ltftB2: Double?,
    val rpm: Double?,
    val summary: String,
    val anomalies: List<ObdAnomalyItem>,
)

data class ObdPreflightVehicleSummary(
    val vehicleKey: String = "",
    val vehicleLabel: String = "",
    val scans30d: Int = 0,
    val alerts30d: Int = 0,
    val watches30d: Int = 0,
    val latestStatus: String = "UNKNOWN",
    val latestSummary: String = "",
    val latestCreatedAt: String = "",
    val avgRunningBattV: Double? = null,
    val minCrankV30d: Double? = null,
    val avgLtftB130d: Double? = null,
    val avgLtftB230d: Double? = null,
    val latestAnomalies: List<ObdAnomalyItem> = emptyList(),
    val recentScans: List<ObdPreflightScanItem> = emptyList(),
)

data class ObdLiveSnapshot(
    val mode: String = "auto",
    val enabled: Boolean = true,
    val vehicle: String = "2015 Chevrolet Impala LT (3.6L V6 LFX)",
    val vin: String = "",
    val lastUpdatedEt: String = "",
    val lastFrameEt: String = "",
    val streamHz: Double = 0.0,
    val ecuOnline: Boolean = false,
    val phoneBtState: String = "UNKNOWN",
    val adapterStatus: String = "",
    val dtcStatus: String = "",
    val lastKnownScanSummary: String = "",
    val lastKnownScanEt: String = "",
    val lastKnownDtcs: List<String> = emptyList(),
    val pendingCmd: String = "",
    val metrics: ObdMetrics = ObdMetrics(),
    val preflightVehicles: List<ObdPreflightVehicleSummary> = emptyList(),
    val fromOfflineCache: Boolean = false,
    val errorMessage: String? = null,
)

data class ObdCommandResult(
    val ok: Boolean,
    val message: String,
    val btOff: Boolean = false,
)

interface ObdTelemetryDataSource {
    suspend fun loadCached(): ObdLiveSnapshot?
    suspend fun fetchLive(includePreflight: Boolean = true): ObdLiveSnapshot
    suspend fun setMode(mode: String): ObdCommandResult
    suspend fun queueCommand(action: String): ObdCommandResult
    suspend fun decodeDtc(code: String): String
}

fun formatObdNum(v: Double?, decimals: Int = 1, suffix: String = ""): String {
    if (v == null || v.isNaN() || v.isInfinite()) return "--"
    if (decimals <= 0) {
        val iv = round(v).toLong()
        return "$iv$suffix"
    }
    val factor = 10.0.pow(decimals)
    val scaled = round(abs(v) * factor).toLong()
    val fInt = factor.toLong()
    val whole = scaled / fInt
    val frac = (scaled % fInt).toString().padStart(decimals, '0')
    val sign = if (v < 0.0 && scaled != 0L) "-" else ""
    return "$sign$whole.$frac$suffix"
}
