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
            val (code, body) = httpGet("/api/obd-live?action=set_mode&mode=${enc(mode)}")
            if (code !in 200..299) return@withContext ObdCommandResult(false, "Mode update failed (HTTP $code)")
            val root = JSONObject(body)
            val m = root.optJSONObject("live_state")?.optString("mode", mode) ?: mode
            ObdCommandResult(true, "OBD2 mode set to ${m.uppercase()}.")
        } catch (e: Exception) {
            ObdCommandResult(false, "Mode error: ${e.message}")
        }
    }

    override suspend fun clearHistory(): ObdCommandResult = withContext(Dispatchers.IO) {
        try {
            val (code, _) = httpGet("/api/obd-live?action=clear_history")
            if (code !in 200..299) ObdCommandResult(false, "Reset history failed (HTTP $code)")
            else ObdCommandResult(true, "Session peaks & rolling oscilloscope graphs reset.")
        } catch (e: Exception) {
            ObdCommandResult(false, "Reset error: ${e.message}")
        }
    }

    override suspend fun queueCommand(action: String): ObdCommandResult = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/obd-live?action=${enc(action)}")
            parseCommandResponse(code, body, action.uppercase())
        } catch (e: Exception) {
            ObdCommandResult(false, "Command error: ${e.message}")
        }
    }

    override suspend fun runActiveTest(testId: String): ObdCommandResult = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/obd-live?action=active_test&test=${enc(testId)}")
            parseCommandResponse(code, body, "ACTIVE_TEST:$testId")
        } catch (e: Exception) {
            ObdCommandResult(false, "Active test error: ${e.message}")
        }
    }

    override suspend fun decodeDtc(code: String): String = withContext(Dispatchers.IO) {
        try {
            val c = code.trim().uppercase()
            val (httpCode, body) = httpGet("/api/obd-live?action=decode_dtc&code=${enc(c)}")
            if (httpCode !in 200..299) return@withContext "$c: lookup failed (HTTP $httpCode)"
            val root = JSONObject(body)
            val dec = root.optJSONObject("decoded")
            if (dec != null) {
                val title = dec.optString("title", dec.optString("description", "")).trim()
                val sys = dec.optString("system", "").trim()
                val sev = dec.optString("severity", "").trim()
                val causes = dec.optString("likely_causes", "").trim()
                val hint = dec.optString("oem_hint", "").trim()
                return@withContext buildString {
                    append(c)
                    if (sev.isNotBlank()) append(" [$sev]")
                    if (sys.isNotBlank()) append(" ($sys)")
                    if (title.isNotBlank()) append(" - $title")
                    if (causes.isNotBlank()) append("\nCauses: $causes")
                    if (hint.isNotBlank()) append("\nOEM Hint: $hint")
                }
            }
            "$c: ${root.optString("decoded", "No decoder details")}"
        } catch (e: Exception) {
            "$code: ${e.message ?: "decode error"}"
        }
    }

    override suspend fun askThorDiagnose(vin: String, rawFrame: String, faultTrigger: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val q = "vin=${enc(vin.ifBlank { "1G11Z5SA_IMPALA_36L" })}" +
                "&fault_trigger=${enc(faultTrigger)}" +
                "&live_freeze_frame=${enc(rawFrame.ifBlank { "KOEO" })}" +
                "&save=1"
            val (code, body) = httpGet("/api/obd-telemetry?$q", readTimeoutMs = 45_000)
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            val txt = listOf("diagnosis", "analysis", "summary", "content")
                .firstNotNullOfOrNull { k -> j.optString(k, "").trim().takeIf { it.isNotBlank() } }
                ?: j.toString(2)
            Result.success(txt)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun addGarageLedgerNote(content: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val (code, _) = httpGet("/api/ledger?action=add&category=garage&content=${enc(content)}")
            if (code !in 200..299) Result.failure(IllegalStateException("HTTP $code"))
            else Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchScanHistory(limit: Int): Result<List<ObdSavedScan>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/obd-live?action=scan_history&limit=${limit.coerceIn(1, 100)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val root = JSONObject(body)
            val arr = root.optJSONArray("scans") ?: JSONArray()
            val out = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val dtcArr = o.optJSONArray("dtc_codes")
                    val codes = buildList {
                        if (dtcArr != null) {
                            for (j in 0 until dtcArr.length()) {
                                val s = dtcArr.optString(j, "").trim()
                                if (s.isNotBlank()) add(s)
                            }
                        }
                    }
                    val m = o.optJSONObject("metrics") ?: JSONObject()
                    add(
                        ObdSavedScan(
                            scanId = o.optString("scan_id", "scan_$i"),
                            epoch = o.optDouble("epoch", 0.0),
                            timestampEt = o.optString("timestamp_et", ""),
                            vehicle = o.optString("vehicle", "Vehicle"),
                            trigger = o.optString("trigger", ""),
                            dtcCodes = codes,
                            scanAborted = o.optBoolean("scan_aborted", false),
                            coolant = m.optNullableDouble("coolant"),
                            batt = m.optNullableDouble("batt"),
                            lt1 = m.optNullableDouble("lt1"),
                            lt2 = m.optNullableDouble("lt2"),
                        )
                    )
                }
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchExportText(format: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            val isCsv = format.equals("csv", ignoreCase = true)
            val act = if (isCsv) "export_csv" else "export_json"
            val fname = if (isCsv) "thor_obd_scan_history.csv" else "thor_obd_scan_report.json"
            val (code, body) = httpGet("/api/obd-live?action=$act")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("Export failed (HTTP $code)"))
            Result.success(fname to body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchGarageLedger(): Result<List<ObdGarageLedgerEntry>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/ledger")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            val arr = j.optJSONArray("garage") ?: j.optJSONArray("items") ?: j.optJSONArray("notes") ?: JSONArray()
            val garageRe = Regex("obd|impala|ram 1500|tpms|misfire|dtc|fuel trim", RegexOption.IGNORE_CASE)
            val alertRe = Regex("alert|warning|misfire|dtc|p0|p1|p2|u0", RegexOption.IGNORE_CASE)
            val out = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = o.optString("category", "GARAGE").trim()
                    val content = o.optString("content", "").trim()
                    if (content.isBlank()) continue
                    if (cat.equals("garage", ignoreCase = true) || garageRe.containsMatchIn(content)) {
                        add(
                            ObdGarageLedgerEntry(
                                category = cat.ifBlank { "GARAGE" }.uppercase(),
                                createdAt = o.optString("created_at", ""),
                                content = content,
                                isAlert = alertRe.containsMatchIn(content),
                            )
                        )
                    }
                }
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseCommandResponse(code: Int, body: String, fallbackName: String): ObdCommandResult {
        val root = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
        val status = root.optString("status", "")
        val msg = root.optString("message", "").ifBlank {
            root.optJSONObject("live_state")?.optString("dtc_status", "") ?: ""
        }
        if (code == 409 || status == "bt_off") {
            return ObdCommandResult(
                ok = false,
                message = msg.ifBlank { "Phone Bluetooth is OFF - turn Bluetooth ON to reach OBDLink MX+." },
                btOff = true,
            )
        }
        if (code !in 200..299) {
            return ObdCommandResult(false, msg.ifBlank { "Command failed (HTTP $code)" })
        }
        val queued = root.optString("queued", fallbackName)
        return ObdCommandResult(true, msg.ifBlank { "Queued $queued for OBDLink MX+." })
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun httpGet(pathAndQuery: String, readTimeoutMs: Int = 15_000): Pair<Int, String> {
        val cleanBase = baseUrl.trimEnd('/')
        val conn = (URI("$cleanBase$pathAndQuery").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorObdCompose/2.0")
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

    private fun rxFrameNum(raw: String, pattern: String): Double? {
        val m = Regex(pattern, RegexOption.IGNORE_CASE).find(raw) ?: return null
        return m.groupValues.getOrNull(1)?.toDoubleOrNull()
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
        val rawFrame = st.optString("raw_frame", "")

        val metrics = ObdMetrics(
            rpm = mObj.optNullableDouble("rpm") ?: rxFrameNum(rawFrame, """RPM:\s*([0-9.\-]+)"""),
            mph = mObj.optNullableDouble("mph") ?: rxFrameNum(rawFrame, """Speed:\s*([0-9.\-]+)"""),
            coolant = mObj.optNullableDouble("coolant") ?: rxFrameNum(rawFrame, """Coolant:\s*([0-9.\-]+)"""),
            oil = mObj.optNullableDouble("oil") ?: rxFrameNum(rawFrame, """Oil:\s*([0-9.\-]+)"""),
            iat = mObj.optNullableDouble("iat") ?: rxFrameNum(rawFrame, """IAT:\s*([0-9.\-]+)"""),
            batt = mObj.optNullableDouble("batt") ?: rxFrameNum(rawFrame, """Batt:\s*([0-9.\-]+)"""),
            pcmV = mObj.optNullableDouble("pcm_v") ?: rxFrameNum(rawFrame, """PCM:\s*([0-9.\-]+)"""),
            crankV = mObj.optNullableDouble("crank_v") ?: rxFrameNum(rawFrame, """Crank:\s*([0-9.\-]+)"""),
            st1 = mObj.optNullableDouble("st1") ?: rxFrameNum(rawFrame, """STFT1:\s*([0-9.\-]+)"""),
            lt1 = mObj.optNullableDouble("lt1") ?: rxFrameNum(rawFrame, """LTFT1:\s*([0-9.\-]+)"""),
            st2 = mObj.optNullableDouble("st2") ?: rxFrameNum(rawFrame, """STFT2:\s*([0-9.\-]+)"""),
            lt2 = mObj.optNullableDouble("lt2") ?: rxFrameNum(rawFrame, """LTFT2:\s*([0-9.\-]+)"""),
            maf = mObj.optNullableDouble("maf") ?: rxFrameNum(rawFrame, """MAF:\s*([0-9.\-]+)"""),
            mafGlitches = mObj.optNullableDouble("maf_glitches"),
            map = mObj.optNullableDouble("map") ?: rxFrameNum(rawFrame, """MAP:\s*([0-9.\-]+)"""),
            baro = mObj.optNullableDouble("baro") ?: rxFrameNum(rawFrame, """Baro:\s*([0-9.\-]+)"""),
            load = mObj.optNullableDouble("load") ?: rxFrameNum(rawFrame, """Load:\s*([0-9.\-]+)"""),
            tps = mObj.optNullableDouble("tps") ?: rxFrameNum(rawFrame, """TPS:\s*([0-9.\-]+)"""),
            tps2 = mObj.optNullableDouble("tps2") ?: rxFrameNum(rawFrame, """TPS2:\s*([0-9.\-]+)"""),
            app1 = mObj.optNullableDouble("app1") ?: rxFrameNum(rawFrame, """APP1:\s*([0-9.\-]+)"""),
            app2 = mObj.optNullableDouble("app2") ?: rxFrameNum(rawFrame, """APP2:\s*([0-9.\-]+)"""),
            cmdThr = mObj.optNullableDouble("cmd_thr") ?: rxFrameNum(rawFrame, """CmdThr:\s*([0-9.\-]+)"""),
            timing = mObj.optNullableDouble("timing") ?: rxFrameNum(rawFrame, """Timing:\s*([0-9.\-]+)"""),
            rail = mObj.optNullableDouble("rail") ?: rxFrameNum(rawFrame, """Rail:\s*([0-9.\-]+)"""),
            evap = mObj.optNullableDouble("evap") ?: rxFrameNum(rawFrame, """EVAP:\s*([0-9.\-]+)"""),
            trans = mObj.optNullableDouble("trans") ?: rxFrameNum(rawFrame, """Trans:\s*([0-9.\-]+)"""),
            tcc = mObj.optNullableDouble("tcc") ?: rxFrameNum(rawFrame, """TCC:\s*([0-9.\-]+)"""),
            camErr = mObj.optNullableDouble("cam_err") ?: rxFrameNum(rawFrame, """CamErr:\s*([0-9.\-]+)"""),
            kr = mObj.optNullableDouble("kr") ?: rxFrameNum(rawFrame, """KR:\s*([0-9.\-]+)"""),
        )

        val history = buildList {
            val arr = st.optJSONArray("live_history")
            if (arr != null) {
                val startIdx = (arr.length() - 120).coerceAtLeast(0)
                for (i in startIdx until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    add(
                        ObdScopeSample(
                            rpm = p.optNullableDouble("rpm"),
                            mph = p.optNullableDouble("mph"),
                            coolant = p.optNullableDouble("coolant"),
                            trans = p.optNullableDouble("trans"),
                            batt = p.optNullableDouble("batt"),
                            pcmV = p.optNullableDouble("pcm_v"),
                            st1 = p.optNullableDouble("st1"),
                            lt1 = p.optNullableDouble("lt1"),
                            lt2 = p.optNullableDouble("lt2"),
                        )
                    )
                }
            }
        }

        val lastDtcs = buildList {
            val arr = st.optJSONArray("last_known_dtcs")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }

        val decodedDtcs = buildList {
            val arr = st.optJSONArray("decoded_dtcs")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    add(
                        ObdDecodedDtc(
                            code = c.optString("code", ""),
                            baseCode = c.optString("base_code", c.optString("code", "")),
                            title = c.optString("title", ""),
                            severity = c.optString("severity", "MEDIUM"),
                            moduleBucket = c.optString("module_bucket", ""),
                            system = c.optString("system", ""),
                            statusFlags = "${c.optString("status_flags", "")} ${c.optString("flags", "")}".trim(),
                            likelyCauses = c.optString("likely_causes", ""),
                            fleetNote = c.optString("fleet_note", ""),
                            oemHint = c.optString("oem_hint", ""),
                            limpModeSuspect = c.optBoolean("limp_mode_suspect", false),
                        )
                    )
                }
            }
        }

        val ffObj = st.optJSONObject("freeze_frame_m02") ?: JSONObject()
        val hasFf = ffObj.optString("dtc", "").isNotBlank() || ffObj.has("rpm") || ffObj.has("coolant_f")
        fun ffVal(k: String, suffix: String = ""): String =
            if (ffObj.has(k) && !ffObj.isNull(k)) "${ffObj.opt(k)}$suffix" else "--"
        val freezeFrame = ObdFreezeFrame(
            hasData = hasFf,
            dtc = ffObj.optString("dtc", "None"),
            updatedAtEt = ffObj.optString("updated_at_et", "ECM Freeze Frame"),
            rpm = ffVal("rpm", " RPM"),
            speedMph = ffVal("speed_mph", " MPH"),
            coolantF = ffVal("coolant_f", " F"),
            loadPct = ffVal("load_pct", "%"),
            tpsPct = ffVal("tps_pct", "%"),
            mafGps = ffVal("maf_gps", " g/s"),
            mapKpa = ffVal("map_kpa", " kPa"),
            stftB1 = ffVal("stft_b1", "%"),
            ltftB1 = ffVal("ltft_b1", "%"),
            stftB2 = ffVal("stft_b2", "%"),
            ltftB2 = ffVal("ltft_b2", "%"),
        )

        val imObj = st.optJSONObject("im_readiness") ?: JSONObject()
        val monObj = imObj.optJSONObject("monitors") ?: JSONObject()
        val monitors = buildList {
            val ks = monObj.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val v = monObj.optString(k, "")
                if (v.isNotBlank() && !v.equals("N/A", ignoreCase = true)) {
                    add(k to v)
                }
            }
        }
        val imReadiness = ObdImReadiness(
            hasData = monitors.isNotEmpty() || imObj.has("mil_on"),
            milOn = imObj.optBoolean("mil_on", false),
            dtcCount = imObj.optInt("dtc_count", 0),
            milesSinceClear = if (imObj.has("miles_since_clear") && !imObj.isNull("miles_since_clear")) "${imObj.opt("miles_since_clear")} mi" else "--",
            warmupsSinceClear = if (imObj.has("warmups_since_clear") && !imObj.isNull("warmups_since_clear")) "${imObj.opt("warmups_since_clear")}" else "--",
            milesWithMil = if (imObj.has("miles_with_mil") && !imObj.isNull("miles_with_mil")) "${imObj.opt("miles_with_mil")} mi" else "--",
            monitors = monitors,
        )

        val mfObj = st.optJSONObject("misfire_counts") ?: JSONObject()
        val misfireCounts = buildMap {
            for (c in 1..8) {
                val v = mfObj.optInt("Cyl$c", -1)
                if (v >= 0) put(c, v)
            }
        }

        val mbObj = st.optJSONObject("multi_bus_report") ?: JSONObject()
        val modArr = mbObj.optJSONArray("modules")
        val modules = buildList {
            if (modArr != null) {
                for (i in 0 until modArr.length()) {
                    val mo = modArr.optJSONObject(i) ?: continue
                    val dArr = mo.optJSONArray("dtcs")
                    val mDtcs = buildList {
                        if (dArr != null) {
                            for (j in 0 until dArr.length()) {
                                val s = dArr.optString(j, "").trim()
                                if (s.isNotBlank()) add(s)
                            }
                        }
                    }
                    add(
                        ObdModuleNode(
                            id = mo.optString("id", "MOD"),
                            bus = mo.optString("bus", "CAN"),
                            name = mo.optString("name", ""),
                            dtcCount = mo.optInt("dtc_count", mDtcs.size),
                            dtcs = mDtcs,
                        )
                    )
                }
            }
        }
        val multiBus = ObdMultiBusReport(
            respondingModules = mbObj.optInt("responding_modules", modules.size),
            totalFaults = mbObj.optInt("total_faults", modules.sumOf { it.dtcCount }),
            modules = modules,
        )

        val hvObj = st.optJSONObject("hvac_telemetry")?.takeIf { it.length() > 0 }
            ?: mbObj.optJSONObject("hvac")
            ?: JSONObject()
        val hvac = ObdHvacTelemetry(
            evapTempF = hvObj.optNullableDouble("evap_temp_f"),
            ambientTempF = hvObj.optNullableDouble("ambient_temp_f"),
            cabinTempF = hvObj.optNullableDouble("cabin_temp_f"),
            drvBlendPct = hvObj.optNullableDouble("drv_blend_pct"),
            passBlendPct = hvObj.optNullableDouble("pass_blend_pct"),
            blowerCmdPct = hvObj.optNullableDouble("blower_cmd_pct"),
            acHighPsi = hvObj.optNullableDouble("ac_high_psi"),
        )

        val didObj = st.optJSONObject("discovered_dids") ?: JSONObject()
        val discoveredDids = buildList {
            val ks = didObj.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                add(k to (didObj.opt(k)?.toString() ?: ""))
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
            lastFrameEpoch = st.optDouble("last_frame_epoch", 0.0),
            frameAgeSec = st.optNullableDouble("frame_age_sec"),
            pingAgeSec = st.optNullableDouble("ping_age_sec"),
            liveTickSeq = st.optLong("live_tick_seq", 0L),
            streamHz = st.optDouble("stream_hz", 0.0),
            ecuOnline = st.optBoolean("ecu_online", false),
            phoneConfirmedMode = st.optString("phone_confirmed_mode", ""),
            phoneBtState = st.optString("phone_bt_state", "UNKNOWN"),
            phoneBtStatus = st.optString("phone_bt_status", ""),
            lastTrigger = st.optString("last_trigger", "Standby"),
            rawFrame = rawFrame,
            adapterStatus = st.optString("adapter_status", ""),
            dtcStatus = st.optString("dtc_status", ""),
            lastKnownScanSummary = st.optString("last_known_scan_summary", ""),
            lastKnownScanEt = st.optString("last_known_scan_et", ""),
            lastKnownDtcs = lastDtcs,
            decodedDtcs = decodedDtcs,
            freezeFrame = freezeFrame,
            imReadiness = imReadiness,
            misfireCounts = misfireCounts,
            pendingCmd = st.optString("pending_cmd", ""),
            multiBus = multiBus,
            hvac = hvac,
            discoveredDids = discoveredDids,
            lastActiveTest = st.optString("last_active_test", ""),
            metrics = metrics,
            liveHistory = history,
            preflightVehicles = vehicles,
            fromOfflineCache = fromCache,
            errorMessage = null,
        )
    }
}
