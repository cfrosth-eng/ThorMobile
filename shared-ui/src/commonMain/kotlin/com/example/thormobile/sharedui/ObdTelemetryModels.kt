package com.example.thormobile.sharedui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round

data class ObdMetrics(
    val rpm: Double? = null,
    val mph: Double? = null,
    val coolant: Double? = null,
    val oil: Double? = null,
    val iat: Double? = null,
    val batt: Double? = null,
    val pcmV: Double? = null,
    val crankV: Double? = null,
    val st1: Double? = null,
    val lt1: Double? = null,
    val st2: Double? = null,
    val lt2: Double? = null,
    val maf: Double? = null,
    val mafGlitches: Double? = null,
    val map: Double? = null,
    val baro: Double? = null,
    val load: Double? = null,
    val tps: Double? = null,
    val tps2: Double? = null,
    val app1: Double? = null,
    val app2: Double? = null,
    val cmdThr: Double? = null,
    val timing: Double? = null,
    val rail: Double? = null,
    val evap: Double? = null,
    val trans: Double? = null,
    val tcc: Double? = null,
    val camErr: Double? = null,
    val kr: Double? = null,
)

data class ObdScopeSample(
    val rpm: Double? = null,
    val mph: Double? = null,
    val coolant: Double? = null,
    val trans: Double? = null,
    val batt: Double? = null,
    val pcmV: Double? = null,
    val st1: Double? = null,
    val lt1: Double? = null,
    val lt2: Double? = null,
)

data class ObdSessionPeaks(
    val rpm: Double? = null,
    val mph: Double? = null,
    val coolant: Double? = null,
    val trans: Double? = null,
    val battMin: Double? = null,
    val battMax: Double? = null,
    val maxAbsTrim: Double? = null,
) {
    fun merge(m: ObdMetrics): ObdSessionPeaks {
        fun hi(cur: Double?, v: Double?): Double? = when {
            v == null -> cur
            cur == null -> v
            else -> max(cur, v)
        }
        fun lo(cur: Double?, v: Double?): Double? = when {
            v == null -> cur
            cur == null -> v
            else -> if (v < cur) v else cur
        }
        val trimCand = listOfNotNull(m.st1, m.lt1, m.st2, m.lt2).maxOfOrNull { abs(it) }
        val validBatt = m.batt?.takeIf { it > 4.0 }
        return ObdSessionPeaks(
            rpm = hi(rpm, m.rpm),
            mph = hi(mph, m.mph),
            coolant = hi(coolant, m.coolant),
            trans = hi(trans, m.trans),
            battMin = lo(battMin, validBatt),
            battMax = hi(battMax, validBatt),
            maxAbsTrim = hi(maxAbsTrim, trimCand),
        )
    }
}

data class ObdDecodedDtc(
    val code: String,
    val baseCode: String,
    val title: String,
    val severity: String,
    val moduleBucket: String,
    val system: String,
    val statusFlags: String,
    val likelyCauses: String,
    val fleetNote: String,
    val oemHint: String,
    val limpModeSuspect: Boolean,
)

data class ObdFreezeFrame(
    val hasData: Boolean = false,
    val dtc: String = "",
    val updatedAtEt: String = "",
    val rpm: String = "--",
    val speedMph: String = "--",
    val coolantF: String = "--",
    val loadPct: String = "--",
    val tpsPct: String = "--",
    val mafGps: String = "--",
    val mapKpa: String = "--",
    val stftB1: String = "--",
    val ltftB1: String = "--",
    val stftB2: String = "--",
    val ltftB2: String = "--",
)

data class ObdImReadiness(
    val hasData: Boolean = false,
    val milOn: Boolean = false,
    val dtcCount: Int = 0,
    val milesSinceClear: String = "--",
    val warmupsSinceClear: String = "--",
    val milesWithMil: String = "--",
    val monitors: List<Pair<String, String>> = emptyList(),
)

data class ObdModuleNode(
    val id: String,
    val bus: String,
    val name: String,
    val dtcCount: Int,
    val dtcs: List<String>,
)

data class ObdMultiBusReport(
    val respondingModules: Int = 0,
    val totalFaults: Int = 0,
    val modules: List<ObdModuleNode> = emptyList(),
)

data class ObdHvacTelemetry(
    val evapTempF: Double? = null,
    val ambientTempF: Double? = null,
    val cabinTempF: Double? = null,
    val drvBlendPct: Double? = null,
    val passBlendPct: Double? = null,
    val blowerCmdPct: Double? = null,
    val acHighPsi: Double? = null,
) {
    val hasData: Boolean
        get() = listOf(evapTempF, ambientTempF, cabinTempF, drvBlendPct, passBlendPct, blowerCmdPct, acHighPsi).any { it != null }
}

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

data class ObdSavedScan(
    val scanId: String,
    val epoch: Double,
    val timestampEt: String,
    val vehicle: String,
    val trigger: String,
    val dtcCodes: List<String>,
    val scanAborted: Boolean,
    val coolant: Double?,
    val batt: Double?,
    val lt1: Double?,
    val lt2: Double?,
)

data class ObdGarageLedgerEntry(
    val category: String,
    val createdAt: String,
    val content: String,
    val isAlert: Boolean,
)

data class ObdLiveSnapshot(
    val mode: String = "auto",
    val enabled: Boolean = true,
    val vehicle: String = "2015 Chevrolet Impala LT (3.6L V6 LFX)",
    val vin: String = "",
    val lastUpdatedEt: String = "",
    val lastFrameEt: String = "",
    val lastFrameEpoch: Double = 0.0,
    val frameAgeSec: Double? = null,
    val pingAgeSec: Double? = null,
    val liveTickSeq: Long = 0L,
    val streamHz: Double = 0.0,
    val ecuOnline: Boolean = false,
    val phoneConfirmedMode: String = "",
    val phoneBtState: String = "UNKNOWN",
    val phoneBtStatus: String = "",
    val lastTrigger: String = "Standby",
    val rawFrame: String = "",
    val adapterStatus: String = "",
    val dtcStatus: String = "",
    val lastKnownScanSummary: String = "",
    val lastKnownScanEt: String = "",
    val lastKnownDtcs: List<String> = emptyList(),
    val decodedDtcs: List<ObdDecodedDtc> = emptyList(),
    val freezeFrame: ObdFreezeFrame = ObdFreezeFrame(),
    val imReadiness: ObdImReadiness = ObdImReadiness(),
    val misfireCounts: Map<Int, Int> = emptyMap(),
    val pendingCmd: String = "",
    val multiBus: ObdMultiBusReport = ObdMultiBusReport(),
    val hvac: ObdHvacTelemetry = ObdHvacTelemetry(),
    val discoveredDids: List<Pair<String, String>> = emptyList(),
    val lastActiveTest: String = "",
    val metrics: ObdMetrics = ObdMetrics(),
    val liveHistory: List<ObdScopeSample> = emptyList(),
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
    suspend fun clearHistory(): ObdCommandResult
    suspend fun queueCommand(action: String): ObdCommandResult
    suspend fun runActiveTest(testId: String): ObdCommandResult
    suspend fun decodeDtc(code: String): String
    suspend fun askThorDiagnose(vin: String, rawFrame: String, faultTrigger: String): Result<String>
    suspend fun addGarageLedgerNote(content: String): Result<Unit>
    suspend fun fetchScanHistory(limit: Int = 60): Result<List<ObdSavedScan>>
    suspend fun fetchExportText(format: String): Result<Pair<String, String>>
    suspend fun fetchGarageLedger(): Result<List<ObdGarageLedgerEntry>>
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

fun formatAgeSec(sec: Double?): String {
    if (sec == null || sec.isNaN() || sec < 0.0) return "--"
    val s = round(sec).toLong()
    return when {
        s < 60L -> "${s}s"
        s < 3600L -> "${s / 60L}m ${s % 60L}s"
        else -> "${s / 3600L}h ${(s % 3600L) / 60L}m"
    }
}
