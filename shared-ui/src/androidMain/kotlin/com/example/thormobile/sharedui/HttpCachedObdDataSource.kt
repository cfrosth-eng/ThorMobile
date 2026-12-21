package com.example.thormobile.sharedui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class HttpCachedObdDataSource(
    private val baseUrl: String,
    private val sovereignToken: String,
    private val cacheFile: File,
) : ObdTelemetryDataSource {

    @Volatile
    private var lastPreflightRaw: String = ""

    override suspend fun loadCached(): ObdLiveSnapshot? = withContext(Dispatchers.IO) {
        try {
            if (!cacheFile.exists()) return@withContext null
            parseCombined(cacheFile.readText(Charsets.UTF_8), fromCache = true)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun fetchLive(includePreflight: Boolean): ObdLiveSnapshot = withContext(Dispatchers.IO) {
        try {
            val (codeLive, bodyLive) = httpGet("/api/obd-live?action=status")
            if (codeLive !in 200..299) {
                return@withContext ObdLiveSnapshot(errorMessage = "HTTP $codeLive from /api/obd-live")
            }
            if (includePreflight || lastPreflightRaw.isBlank()) {
                try {
                    val (codePf, bodyPf) = httpGet("/api/obd-preflight?days=30")
                    if (codePf in 200..299 && bodyPf.isNotBlank()) {
                        lastPreflightRaw = bodyPf
                    }
                } catch (_: Exception) {}
            }
            val combined = JSONObject().apply {
                put("live", JSONObject(bodyLive))
                put("preflight", if (lastPreflightRaw.isNotBlank()) JSONObject(lastPreflightRaw) else JSONObject())
            }.toString()
            try {
                cacheFile.parentFile?.mkdirs()
                cacheFile.writeText(combined, Charsets.UTF_8)
            } catch (_: Exception) {}
            parseCombined(combined, fromCache = false)
        } catch (e: Exception) {
            val cached = try {
                if (cacheFile.exists()) parseCombined(cacheFile.readText(Charsets.UTF_8), fromCache = true) else null
            } catch (_: Exception) { null }
            cached?.copy(errorMessage = e.message ?: "Offline")
                ?: ObdLiveSnapshot(errorMessage = e.message ?: "Network unreachable", fromOfflineCache = true)
        }
    }

    override suspend fun setMode(mode: String): ObdCommandResult = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/obd-live?action=set_mode&mode=${URLEncoder.encode(mode, "UTF-8")}")
            if (code !in 200..299) return@withContext ObdCommandResult(false, "Mode update failed (HTTP $code)")
            val root = JSONObject(body)
            val m = root.optJSONObject("live_state")?.optString("mode", mode) ?: mode
            ObdCommandResult(true, "OBD2 mode set to ${m.uppercase()}.")
        } catch (e: Exception) {
            ObdCommandResult(false, "Mode error: ${e.message}")
        }
    }

    override suspend fun queueCommand(action: String): ObdCommandResult = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/obd-live?action=${URLEncoder.encode(action, "UTF-8")}")
            val root = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
            val status = root.optString("status", "")
            val msg = root.optString("message", "").ifBlank {
                root.optJSONObject("live_state")?.optString("dtc_status", "") ?: ""
            }
            if (code == 409 || status == "bt_off") {
                return@withContext ObdCommandResult(
                    ok = false,
                    message = msg.ifBlank { "Phone Bluetooth is OFF — turn Bluetooth ON to reach OBDLink MX+." },
                    btOff = true,
                )
            }
            if (code !in 200..299) {
                return@withContext ObdCommandResult(false, msg.ifBlank { "Command failed (HTTP $code)" })
            }
            val queued = root.optString("queued", action.uppercase())
            ObdCommandResult(true, msg.ifBlank { "Queued $queued for OBDLink MX+." })
        } catch (e: Exception) {
            ObdCommandResult(false, "Command error: ${e.message}")
        }
    }

    override suspend fun decodeDtc(code: String): String = withContext(Dispatchers.IO) {
        try {
            val c = code.trim().uppercase()
            val (httpCode, body) = httpGet("/api/obd-live?action=decode_dtc&code=${URLEncoder.encode(c, "UTF-8")}")
            if (httpCode !in 200..299) return@withContext "$c: lookup failed (HTTP $httpCode)"
            val root = JSONObject(body)
            val dec = root.optJSONObject("decoded")
            if (dec != null) {
                val title = dec.optString("title", dec.optString("description", "")).trim()
                val sys = dec.optString("system", "").trim()
                val sev = dec.optString("severity", "").trim()
                return@withContext listOfNotNull(
                    c,
                    sev.takeIf { it.isNotBlank() }?.let { "[$it]" },
                    sys.takeIf { it.isNotBlank() },
                    title.takeIf { it.isNotBlank() },
                ).joinToString(" - ")
            }
            "$c: ${root.optString("decoded", "No decoder details")}"
        } catch (e: Exception) {
            "$code: ${e.message ?: "decode error"}"
        }
    }

    private fun httpGet(pathAndQuery: String): Pair<Int, String> {
        val cleanBase = baseUrl.trimEnd('/')
        val conn = (URI("$cleanBase$pathAndQuery").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorObdCompose/1.0")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to body
    }

    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN() || v.isInfinite()) null else v
    }

    private fun parseAnomalies(arr: JSONArray?): List<ObdAnomalyItem> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                ObdAnomalyItem(
                    code = o.optString("code", "NOTE"),
                    detail = o.optString("detail", ""),
                    severity = o.optString("severity", "INFO"),
                )
            )
        }
    }

    private fun parseCombined(raw: String, fromCache: Boolean): ObdLiveSnapshot {
        val root = JSONObject(raw)
        val liveWrap = root.optJSONObject("live") ?: JSONObject()
        val st = liveWrap.optJSONObject("live_state") ?: JSONObject()
        val mObj = st.optJSONObject("metrics") ?: JSONObject()

        val dtcs = buildList {
            val arr = st.optJSONArray("last_known_dtcs")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }

        val pfWrap = root.optJSONObject("preflight") ?: JSONObject()
        val vehObj = pfWrap.optJSONObject("vehicles") ?: JSONObject()
        val vehicles = buildList {
            val keys = vehObj.keys()
            while (keys.hasNext()) {
                val vk = keys.next()
                val vo = vehObj.optJSONObject(vk) ?: continue
                val scansArr = vo.optJSONArray("recent_scans")
                val scans = buildList {
                    if (scansArr != null) {
                        for (i in 0 until scansArr.length()) {
                            val so = scansArr.optJSONObject(i) ?: continue
                            add(
                                ObdPreflightScanItem(
                                    id = so.optInt("id", i),
                                    createdAt = so.optString("created_at", ""),
                                    scanKind = so.optString("scan_kind", "preflight"),
                                    status = so.optString("status", "OK"),
                                    battV = so.optNullableDouble("batt_v"),
                                    crankMinV = so.optNullableDouble("crank_min_v"),
                                    ltftB1 = so.optNullableDouble("ltft_b1"),
                                    ltftB2 = so.optNullableDouble("ltft_b2"),
                                    rpm = so.optNullableDouble("rpm"),
                                    summary = so.optString("summary", ""),
                                    anomalies = parseAnomalies(so.optJSONArray("anomalies")),
                                )
                            )
                        }
                    }
                }
                add(
                    ObdPreflightVehicleSummary(
                        vehicleKey = vo.optString("vehicle_key", vk),
                        vehicleLabel = vo.optString("vehicle_label", vk),
                        scans30d = vo.optInt("scans_30d", scans.size),
                        alerts30d = vo.optInt("alerts_30d", 0),
                        watches30d = vo.optInt("watches_30d", 0),
                        latestStatus = vo.optString("latest_status", "OK"),
                        latestSummary = vo.optString("latest_summary", ""),
                        latestCreatedAt = vo.optString("latest_created_at", ""),
                        avgRunningBattV = vo.optNullableDouble("avg_running_batt_v"),
                        minCrankV30d = vo.optNullableDouble("min_crank_v_30d"),
                        avgLtftB130d = vo.optNullableDouble("avg_ltft_b1_30d"),
                        avgLtftB230d = vo.optNullableDouble("avg_ltft_b2_30d"),
                        latestAnomalies = parseAnomalies(vo.optJSONArray("latest_anomalies")),
                        recentScans = scans,
                    )
                )
            }
        }

        return ObdLiveSnapshot(
            mode = st.optString("mode", "auto"),
            enabled = st.optBoolean("enabled", true),
            vehicle = st.optString("vehicle", "2015 Chevrolet Impala LT (3.6L V6 LFX)"),
            vin = st.optString("vin", ""),
            lastUpdatedEt = st.optString("last_updated_et", ""),
            lastFrameEt = st.optString("last_frame_et", ""),
            streamHz = st.optDouble("stream_hz", 0.0),
            ecuOnline = st.optBoolean("ecu_online", false),
            phoneBtState = st.optString("phone_bt_state", "UNKNOWN"),
            adapterStatus = st.optString("adapter_status", ""),
            dtcStatus = st.optString("dtc_status", ""),
            lastKnownScanSummary = st.optString("last_known_scan_summary", ""),
            lastKnownScanEt = st.optString("last_known_scan_et", ""),
            lastKnownDtcs = dtcs,
            pendingCmd = st.optString("pending_cmd", ""),
            metrics = ObdMetrics(
                rpm = mObj.optNullableDouble("rpm"),
                mph = mObj.optNullableDouble("mph"),
                coolantF = mObj.optNullableDouble("coolant"),
                oilF = mObj.optNullableDouble("oil"),
                iatF = mObj.optNullableDouble("iat"),
                transF = mObj.optNullableDouble("trans"),
                battV = mObj.optNullableDouble("batt"),
                crankV = mObj.optNullableDouble("crank_v"),
                stftB1 = mObj.optNullableDouble("st1"),
                ltftB1 = mObj.optNullableDouble("lt1"),
                stftB2 = mObj.optNullableDouble("st2"),
                ltftB2 = mObj.optNullableDouble("lt2"),
                maf = mObj.optNullableDouble("maf"),
                loadPct = mObj.optNullableDouble("load"),
                tpsPct = mObj.optNullableDouble("tps"),
                timingDeg = mObj.optNullableDouble("timing"),
                railPsi = mObj.optNullableDouble("rail"),
                krDeg = mObj.optNullableDouble("kr"),
            ),
            preflightVehicles = vehicles,
            fromOfflineCache = fromCache,
            errorMessage = null,
        )
    }
}
