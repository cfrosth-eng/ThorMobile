package com.example.thormobile

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.round

/**
 * WO-283: Full-Capacity STN2255 / OBDLink MX+ Multi-Bus Shop Diagnostic Engine.
 *
 * Unlocks shop-grade capabilities on 2015 Chevrolet Impala LT (GM Global-A: HS-CAN 500k + SW-CAN 33.3k Pin 1)
 * and 2012 Ram 1500 (Chrysler HS-CAN 500k + MS-CAN 125k):
 *  1. Atomic multi-bus switching (STP 33 HS-CAN / STP 61 SW-CAN + STCSWM wake / STP 53 MS-CAN) with guaranteed HS-CAN restore.
 *  2. All-Module AutoScan (ECM, TCM, BCM, EBCM/ABS, EPS, SDM, IPC, HVAC, RCDLR/TPMS, Radio/HMI, Door Modules) via UDS $19 & GMLAN $A9.
 *  3. Full ISO-15031 / SAE J2012 P/B/C/U DTC + Failure Type Byte (FTB) + Active/Pending/History/MIL status decoder.
 *  4. GM SW-CAN HVAC & Body Mode $22 live telemetry + safe read-only VIN DID auto-discovery (DISCOVER_DIDS).
 *  5. Stationary-interlocked Bi-Directional Active Tests (UDS $2F / $31 / $14) with live CAN Speed/RPM verification & ReturnControlToECU.
 */
object ObdGmEnhancedScanner {
    private const val TAG = "ThorObdShopScanner"

    data class CanModuleSpec(
        val id: String,
        val name: String,
        val bus: String,      // "HS_CAN", "SW_CAN", "MS_CAN"
        val txId: String,     // 11-bit CAN request header (e.g., "7E0", "251")
        val rxId: String,     // 11-bit CAN response filter (e.g., "7E8", "651")
        val isHvac: Boolean = false
    )

    data class DecodedDtc(
        val code: String,
        val ftb: String,
        val statusHex: String,
        val flags: List<String>
    ) {
        fun formatted(): String {
            val tag = if (flags.isNotEmpty()) "[${flags.joinToString("/")}]" else ""
            val ftbStr = if (ftb.isNotEmpty() && ftb != "00") "-$ftb" else ""
            return "$code$ftbStr$tag"
        }
    }

    data class MultiBusScanOutput(
        val summaryLine: String,
        val freezeAugment: String,
        val reportJson: JSONObject,
        val totalFaults: Int
    )

    // GM Global-A (2015 Chevrolet Impala LT 10th Gen / Epsilon II) complete module map
    private val GM_GLOBAL_A_MODULES = listOf(
        // HS-CAN 500 kbps (Pins 6/14)
        CanModuleSpec("ECM",   "Engine Control (E39A 3.6L LFX)", "HS_CAN", "7E0", "7E8"),
        CanModuleSpec("TCM",   "Transmission Control (6T70)",    "HS_CAN", "7E2", "7EA"),
        CanModuleSpec("BCM_H", "Body Control (HS Gateway)",      "HS_CAN", "241", "641"),
        CanModuleSpec("EPS",   "Electric Power Steering",        "HS_CAN", "242", "642"),
        CanModuleSpec("EBCM",  "ABS / Traction / ESC (EBCM)",    "HS_CAN", "243", "643"),
        CanModuleSpec("SDM_H", "Airbag / Restraints (HS)",       "HS_CAN", "247", "647"),
        CanModuleSpec("IPC_H", "Instrument Cluster (HS)",        "HS_CAN", "24C", "64C"),
        // GM SW-CAN 33.3 kbps (Pin 1 — GMLAN Low-Speed Body/HVAC Network)
        CanModuleSpec("HVAC",  "HVAC Climate Control Module",    "SW_CAN", "251", "651", isHvac = true),
        CanModuleSpec("HVAC2", "HVAC Secondary Address",         "SW_CAN", "249", "649", isHvac = true),
        CanModuleSpec("BCM",   "Body Control Module (SW-CAN)",   "SW_CAN", "241", "641"),
        CanModuleSpec("RCDLR", "TPMS / Keyless (RCDLR)",         "SW_CAN", "244", "644"),
        CanModuleSpec("SDM",   "Airbag / Restraints (SW-CAN)",   "SW_CAN", "247", "647"),
        CanModuleSpec("RADIO", "Radio / Infotainment (HMI)",     "SW_CAN", "24A", "64A"),
        CanModuleSpec("DDM",   "Driver Door Module",             "SW_CAN", "24B", "64B"),
        CanModuleSpec("IPC",   "Instrument Panel Cluster",       "SW_CAN", "24C", "64C"),
        CanModuleSpec("PDM",   "Passenger Door Module",          "SW_CAN", "24D", "64D"),
        CanModuleSpec("AMP",   "Audio Amplifier / Chime",        "SW_CAN", "24F", "64F"),
        CanModuleSpec("SODL",  "Side Obstacle Detection Left (Blind Spot)", "SW_CAN", "24E", "64E")
        // WO-334 Note: Do not guess SODR (U0233) CAN header — verify on real 2015 Impala SW-CAN/Object Bus under WO-333.
    )

    // Chrysler CAN (2012 Ram 1500 5.7L Hemi — CAN-C 500k + CAN-IHS 125k)
    private val CHRYSLER_RAM_MODULES = listOf(
        CanModuleSpec("PCM",   "Powertrain Control (5.7L Hemi)", "HS_CAN", "7E0", "7E8"),
        CanModuleSpec("TCM",   "Transmission Control",           "HS_CAN", "7E1", "7E9"),
        CanModuleSpec("ABS",   "Anti-Lock Brake Module",         "HS_CAN", "7E4", "7EC"),
        CanModuleSpec("TIPM",  "Totally Integrated Power (BCM)", "MS_CAN", "620", "520"),
        CanModuleSpec("CCN",   "Cabin Compartment / Cluster",    "MS_CAN", "621", "521"),
        CanModuleSpec("HVAC",  "HVAC Climate Control (Ram)",     "MS_CAN", "626", "526", isHvac = true),
        CanModuleSpec("ORC",   "Occupant Restraint (Airbag)",    "MS_CAN", "623", "523"),
        CanModuleSpec("WCM",   "Wireless Control / TPMS",        "MS_CAN", "625", "525")
    )

    private fun isNegativeOrNoResp(raw: String): Boolean {
        val u = raw.uppercase()
        if (u.isEmpty()) return true
        return u.contains("NO DATA") || u.contains("UNABLE") || u.contains("CAN ERROR") ||
            u.contains("BUS INIT") || u.contains("STOPPED") || u.contains("?") || u.contains("ERROR")
    }

    private fun cleanHexPayloadBytes(raw: String): List<Int> {
        val u = raw.uppercase().replace("\r", "\n")
        val sb = StringBuilder()
        for (rawLine in u.split("\n")) {
            val ln = rawLine.trim()
            if (ln.isEmpty() || ln.contains("SEARCHING") || ln.contains("BUS INIT") || ln.contains("STOPPED")) continue
            // Strip ISO-TP multi-frame index prefixes ("0:", "1:", "2:") or standalone 3-hex-char length headers ("014")
            var body = ln
            if (body.length >= 2 && body[1] == ':' && (body[0].isDigit() || body[0] in 'A'..'F')) {
                body = body.substring(2).trim()
            } else if (body.length == 3 && body.all { it.isDigit() || it in 'A'..'F' }) {
                continue
            }
            for (ch in body) {
                if (ch.isDigit() || ch in 'A'..'F') sb.append(ch)
            }
        }
        val hex = sb.toString()
        val out = ArrayList<Int>(hex.length / 2)
        var i = 0
        while (i + 1 < hex.length) {
            hex.substring(i, i + 2).toIntOrNull(16)?.let { out.add(it) }
            i += 2
        }
        return out
    }

    /**
     * Decodes a 2-byte ISO 15031 / SAE J2012 DTC + optional FTB & status byte into P/C/B/U notation.
     */
    fun decodeIsoDtcTriplet(b1: Int, b2: Int, ftbByte: Int = 0, statusByte: Int = 0): DecodedDtc? {
        if (b1 == 0 && b2 == 0) return null
        val prefix = when ((b1 shr 6) and 0x03) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val d2 = (b1 shr 4) and 0x03
        val d3 = b1 and 0x0F
        val d4 = (b2 shr 4) and 0x0F
        val d5 = b2 and 0x0F
        val code = "%c%X%X%X%X".format(prefix, d2, d3, d4, d5)
        val ftb = "%02X".format(ftbByte and 0xFF)
        val statusHex = "%02X".format(statusByte and 0xFF)
        val flags = ArrayList<String>()
        if ((statusByte and 0x01) != 0) flags.add("ACTIVE")
        if ((statusByte and 0x04) != 0) flags.add("PENDING")
        if ((statusByte and 0x08) != 0) flags.add("HISTORY")
        if ((statusByte and 0x80) != 0) flags.add("MIL")
        return DecodedDtc(code, ftb, statusHex, flags)
    }

    /**
     * Parses UDS Service 0x19 subfunction 0x02 response (59 02 <availMask> [hi mid ftb status]...).
     */
    fun parseUds19Dtcs(raw: String): List<DecodedDtc> {
        if (isNegativeOrNoResp(raw)) return emptyList()
        val bytes = cleanHexPayloadBytes(raw)
        val idx = (0 until bytes.size - 2).firstOrNull { bytes[it] == 0x59 && bytes[it + 1] == 0x02 } ?: return emptyList()
        val out = ArrayList<DecodedDtc>()
        val seen = HashSet<String>()
        var pos = idx + 3 // skip 59 02 <availabilityMask>
        while (pos + 3 < bytes.size) {
            val d = decodeIsoDtcTriplet(bytes[pos], bytes[pos + 1], bytes[pos + 2], bytes[pos + 3])
            if (d != null && seen.add("${d.code}-${d.ftb}")) {
                out.add(d)
            }
            pos += 4
        }
        return out
    }

    /**
     * Parses GM GMLAN Service 0xA9 subfunction 0x81 response (81 [hi mid ftb status]...).
     */
    fun parseGmlanA9Dtcs(raw: String): List<DecodedDtc> {
        if (isNegativeOrNoResp(raw)) return emptyList()
        val bytes = cleanHexPayloadBytes(raw)
        val out = ArrayList<DecodedDtc>()
        val seen = HashSet<String>()
        var pos = 0
        while (pos + 4 < bytes.size) {
            if (bytes[pos] == 0x81) {
                val b1 = bytes[pos + 1]
                val b2 = bytes[pos + 2]
                val ftb = bytes[pos + 3]
                val st = bytes[pos + 4]
                if (b1 == 0 && b2 == 0) break // GMLAN end-of-DTCs sentinel 81 00 00 00 FF
                val d = decodeIsoDtcTriplet(b1, b2, ftb, st)
                if (d != null && seen.add("${d.code}-${d.ftb}")) {
                    out.add(d)
                }
                pos += 5
            } else {
                pos++
            }
        }
        return out
    }

    private fun extractMode22Bytes(raw: String, didHex: String): List<Int>? {
        if (isNegativeOrNoResp(raw)) return null
        val bytes = cleanHexPayloadBytes(raw)
        val dHi = didHex.substring(0, 2).toIntOrNull(16) ?: return null
        val dLo = didHex.substring(2, 4).toIntOrNull(16) ?: return null
        for (i in 0..bytes.size - 3) {
            if (bytes[i] == 0x62 && bytes[i + 1] == dHi && bytes[i + 2] == dLo) {
                return bytes.subList(i + 3, bytes.size)
            }
        }
        return null
    }

    private fun switchBus(
        outs: OutputStream,
        ins: InputStream,
        bus: String,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ): Boolean {
        return try {
            when (bus) {
                "SW_CAN" -> {
                    val r = sendAt(outs, ins, "STP 61", 800L) // STN2255 ISO 15765 11-bit SW-CAN 33.3 kbps (Pin 1)
                    if (r.contains("?")) {
                        Log.w(TAG, "Adapter rejected STP 61 (non-STN2255?): $r")
                        return false
                    }
                    sendAt(outs, ins, "ATCAF1", 300L)
                    sendAt(outs, ins, "ATST 7D", 300L) // 500ms wait for slower 33.3 kbps SW-CAN frames
                    // WO-304: True STN2255 High-Voltage Wake-Up (HVWU): transmit wake frame WHILE in STCSWM 2, then switch to STCSWM 3 + GMLAN TesterPresent
                    sendAt(outs, ins, "ATCRA", 250L)
                    sendAt(outs, ins, "STCSWM 2", 350L)
                    sendAt(outs, ins, "ATSH 100", 250L)
                    sendAt(outs, ins, "00", 400L)
                    Thread.sleep(120)
                    sendAt(outs, ins, "STCSWM 3", 350L)
                    sendAt(outs, ins, "ATSH 101", 250L)
                    sendAt(outs, ins, "FE013E", 450L)
                    Thread.sleep(150)
                    true
                }
                "MS_CAN" -> {
                    val r = sendAt(outs, ins, "STP 53", 800L) // STN2255 ISO 15765 11-bit MS-CAN 125 kbps
                    if (r.contains("?")) return false
                    sendAt(outs, ins, "ATCAF1", 300L)
                    sendAt(outs, ins, "ATST 50", 300L)
                    true
                }
                else -> {
                    val r = sendAt(outs, ins, "STP 33", 800L) // STN2255 ISO 15765 11-bit HS-CAN 500 kbps
                    if (r.contains("?")) {
                        sendAt(outs, ins, "ATSP6", 800L)
                    }
                    sendAt(outs, ins, "ATCAF1", 300L)
                    sendAt(outs, ins, "ATST 32", 300L)
                    true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Bus switch to $bus failed: ${e.message}")
            false
        }
    }

    private fun restoreHsCanDefault(
        outs: OutputStream,
        ins: InputStream,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ) {
        try {
            sendAt(outs, ins, "ATCRA", 300L)
            sendAt(outs, ins, "ATSH 7DF", 300L)
            val r = sendAt(outs, ins, "STP 33", 650L)
            if (r.contains("?")) sendAt(outs, ins, "ATSP0", 700L)
            sendAt(outs, ins, "ATCAF1", 250L)
            sendAt(outs, ins, "ATH0", 250L)
            sendAt(outs, ins, "ATS1", 250L)
            sendAt(outs, ins, "0100", 800L)
        } catch (_: Exception) {}
    }

    private fun targetModule(
        outs: OutputStream,
        ins: InputStream,
        mod: CanModuleSpec,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ) {
        sendAt(outs, ins, "ATSH ${mod.txId}", 280L)
        sendAt(outs, ins, "ATCRA ${mod.rxId}", 280L)
    }

    private fun queryModuleDtcs(
        outs: OutputStream,
        ins: InputStream,
        mod: CanModuleSpec,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ): Pair<Boolean, List<DecodedDtc>> {
        targetModule(outs, ins, mod, sendAt)
        // Quick TesterPresent (3E 00) or direct UDS 19 02 FF probe
        val raw19 = sendAt(outs, ins, "1902FF", 1100L)
        if (!isNegativeOrNoResp(raw19)) {
            val u = raw19.uppercase()
            if (u.contains("59 02") || u.contains("5902")) {
                return Pair(true, parseUds19Dtcs(raw19))
            }
            if (u.contains("7F 19") || u.contains("7F19")) {
                // Module responded on bus, try sub-mask 8F or GM GMLAN A9 81 12
                val raw8f = sendAt(outs, ins, "19028F", 950L)
                if (raw8f.uppercase().contains("59 02") || raw8f.uppercase().contains("5902")) {
                    return Pair(true, parseUds19Dtcs(raw8f))
                }
                val rawA9 = sendAt(outs, ins, "A98112", 1100L)
                if (!isNegativeOrNoResp(rawA9) && rawA9.uppercase().contains("81")) {
                    return Pair(true, parseGmlanA9Dtcs(rawA9))
                }
                return Pair(true, emptyList())
            }
        }
        // WO-304: GM GMLAN $A9 81 streams DTCs on 0x5xx (rxId - 0x100 for 0x6xx modules) — unlock ATCRA to 0x5xx so frames aren't dropped!
        val rxInt = mod.rxId.toIntOrNull(16) ?: 0
        if (rxInt in 0x600..0x6FF) {
            val gmlanRx = "%03X".format(rxInt - 0x100)
            sendAt(outs, ins, "ATCRA $gmlanRx", 250L)
            val rawA9 = sendAt(outs, ins, "A98112", 1200L)
            sendAt(outs, ins, "ATCRA ${mod.rxId}", 250L)
            if (!isNegativeOrNoResp(rawA9)) {
                val u = rawA9.uppercase()
                if (u.contains("81")) return Pair(true, parseGmlanA9Dtcs(rawA9))
                if (u.contains("7F")) return Pair(true, emptyList())
            }
        }
        // Final presence check via UDS/GMLAN TesterPresent (3E 00)
        val rawId = sendAt(outs, ins, "3E00", 550L)
        if (!isNegativeOrNoResp(rawId) && (rawId.uppercase().contains("7E") || rawId.uppercase().contains("7F"))) {
            return Pair(true, emptyList())
        }
        return Pair(false, emptyList())
    }

    /**
     * Reads curated GM Global-A Mode $22 HVAC & Body live sensor telemetry on SW-CAN / HS-CAN.
     * Every DID is negative-response safe and range-validated so zero garbage values leak.
     */
    private fun pollGmHvacAndBodyMode22(
        outs: OutputStream,
        ins: InputStream,
        hvacMod: CanModuleSpec,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ): JSONObject {
        val hvac = JSONObject()
        hvac.put("module", "${hvacMod.id} (${hvacMod.bus} ${hvacMod.txId}->${hvacMod.rxId})")
        targetModule(outs, ins, hvacMod, sendAt)

        // Probe common GM Global-A HVAC Mode $22 DIDs (Evap Temp, Ambient, In-Car, Blend Doors, Blower, AC Pressure)
        // Formula notes: standard GM 1-byte temp = (A - 40) C -> F; pct = A * 100 / 255; pressure = A * 4 kPa -> PSI
        data class CandidateDid(val key: String, val dids: List<String>, val kind: String)
        val probes = listOf(
            CandidateDid("evap_temp_f",      listOf("419E", "41A0", "4133", "2815", "0046"), "temp_c40"),
            CandidateDid("ambient_temp_f",   listOf("4132", "419D", "0046", "2811"),         "temp_c40"),
            CandidateDid("cabin_temp_f",     listOf("4134", "419F", "2813"),                 "temp_c40"),
            CandidateDid("drv_blend_pct",    listOf("4135", "41A4", "2821"),                 "pct_255"),
            CandidateDid("pass_blend_pct",   listOf("4136", "41A5", "2822"),                 "pct_255"),
            CandidateDid("mode_door_pct",    listOf("4137", "41A6", "2823"),                 "pct_255"),
            CandidateDid("blower_cmd_pct",   listOf("4138", "41A2", "2820"),                 "pct_255"),
            CandidateDid("ac_high_psi",      listOf("4139", "41A8", "2818"),                 "psi_kpa")
        )
        val matchedDids = JSONObject()
        for (p in probes) {
            for (did in p.dids) {
                val raw = sendAt(outs, ins, "22$did", 550L)
                val b = extractMode22Bytes(raw, did)
                if (b != null && b.isNotEmpty()) {
                    val a = b[0]
                    val validVal: Double? = when (p.kind) {
                        "temp_c40" -> {
                            val f = round((((a - 40) * 9.0 / 5.0) + 32.0) * 10.0) / 10.0
                            if (f in -30.0..185.0) f else null
                        }
                        "pct_255" -> round((a * 100.0 / 255.0) * 10.0) / 10.0
                        "psi_kpa" -> {
                            val psi = round((a * 4.0 * 0.145038) * 10.0) / 10.0
                            if (psi in 0.0..500.0) psi else null
                        }
                        else -> null
                    }
                    if (validVal != null) {
                        hvac.put(p.key, validVal)
                        matchedDids.put(p.key, "22$did=${b.take(4).joinToString("") { "%02X".format(it) }}")
                        break
                    }
                }
            }
        }
        hvac.put("matched_dids", matchedDids)
        return hvac
    }

    /**
     * Runs either FULL ALL-MODULE MULTI-BUS AUTOSCAN ("ALL_MODULES_SCAN") or focused GM SW-CAN HVAC DEEP SCAN ("HVAC_SWCAN_SCAN").
     */
    fun executeMultiBusScan(
        outs: OutputStream,
        ins: InputStream,
        isHemiV8: Boolean,
        hvacOnly: Boolean,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ): MultiBusScanOutput {
        val report = JSONObject()
        val modulesArr = JSONArray()
        val allFaults = ArrayList<String>()
        var activeBus = ""
        var hvacObj = JSONObject()
        var respondingCount = 0

        val targetSpecs = if (isHemiV8) {
            if (hvacOnly) CHRYSLER_RAM_MODULES.filter { it.isHvac || it.id == "TIPM" } else CHRYSLER_RAM_MODULES
        } else {
            if (hvacOnly) GM_GLOBAL_A_MODULES.filter { it.isHvac || it.id == "BCM" || it.id == "RCDLR" } else GM_GLOBAL_A_MODULES
        }

        val seenHvacFound = BooleanArray(1) { false }
        var scanAbortedReason = ""
        try {
            // Query STN firmware / adapter identity once
            val sti = sendAt(outs, ins, "STI", 500L)
            val stiUp = sti.uppercase()
            if (stiUp.contains("STOPPED") || stiUp.contains("UNABLE") || stiUp.contains("CAN ERROR")) {
                scanAbortedReason = "ADAPTER_${stiUp.trim().take(24)}"
                report.put("scan_aborted", true)
                report.put("abort_reason", scanAbortedReason)
            }
            report.put("adapter_fw", sti.ifBlank { "OBDLink MX+" })
            report.put("scan_type", if (hvacOnly) "HVAC_SWCAN_SCAN" else "ALL_MODULES_SCAN")
            report.put("platform", if (isHemiV8) "CHRYSLER_RAM_CAN" else "GM_GLOBAL_A_HS_SW_CAN")

            for (mod in targetSpecs) {
                if (mod.id == "HVAC2" && seenHvacFound[0]) continue
                if (mod.bus != activeBus) {
                    val okBus = switchBus(outs, ins, mod.bus, sendAt)
                    if (!okBus) {
                        Log.w(TAG, "Skipping ${mod.id}: bus ${mod.bus} unavailable")
                        continue
                    }
                    activeBus = mod.bus
                }

                val (responded, dtcs) = queryModuleDtcs(outs, ins, mod, sendAt)
                if (!responded) continue

                respondingCount++
                if (mod.isHvac) seenHvacFound[0] = true

                val dtcJsonArr = JSONArray()
                for (d in dtcs) {
                    dtcJsonArr.put(d.formatted())
                    allFaults.add("${mod.id}:${d.formatted()}")
                }
                val modJson = JSONObject()
                    .put("id", mod.id)
                    .put("name", mod.name)
                    .put("bus", mod.bus)
                    .put("tx", mod.txId)
                    .put("rx", mod.rxId)
                    .put("status", if (dtcs.isEmpty()) "OK" else "FAULT")
                    .put("dtc_count", dtcs.size)
                    .put("dtcs", dtcJsonArr)
                modulesArr.put(modJson)

                if (mod.isHvac && !isHemiV8 && hvacObj.length() == 0) {
                    hvacObj = pollGmHvacAndBodyMode22(outs, ins, mod, sendAt)
                }
            }
        } finally {
            restoreHsCanDefault(outs, ins, sendAt)
        }

        report.put("responding_modules", respondingCount)
        report.put("total_faults", allFaults.size)
        report.put("modules", modulesArr)
        if (hvacObj.length() > 0) report.put("hvac", hvacObj)

        val hvacBits = ArrayList<String>()
        if (hvacObj.has("evap_temp_f")) hvacBits.add("EvapTemp:${hvacObj.getDouble("evap_temp_f")}F")
        if (hvacObj.has("ambient_temp_f")) hvacBits.add("Amb:${hvacObj.getDouble("ambient_temp_f")}F")
        if (hvacObj.has("cabin_temp_f")) hvacBits.add("Cabin:${hvacObj.getDouble("cabin_temp_f")}F")
        if (hvacObj.has("drv_blend_pct")) hvacBits.add("DrvBlend:${hvacObj.getDouble("drv_blend_pct")}%")
        if (hvacObj.has("pass_blend_pct")) hvacBits.add("PassBlend:${hvacObj.getDouble("pass_blend_pct")}%")
        if (hvacObj.has("blower_cmd_pct")) hvacBits.add("Blower:${hvacObj.getDouble("blower_cmd_pct")}%")
        if (hvacObj.has("ac_high_psi")) hvacBits.add("ACPsi:${hvacObj.getDouble("ac_high_psi")}PSI")

        // WO-334: Never report "0 Module Faults" if adapter returned STOPPED or 0 modules responded!
        val scanIncomplete = scanAbortedReason.isNotEmpty() || respondingCount == 0
        if (scanIncomplete) {
            report.put("scan_aborted", true)
            if (scanAbortedReason.isEmpty()) scanAbortedReason = "NO_MODULES_RESPONDED"
            report.put("abort_reason", scanAbortedReason)
        }
        val faultDigest = if (scanIncomplete) {
            "INCOMPLETE / ABORTED ($scanAbortedReason — check KOEO & BT link)"
        } else if (allFaults.isEmpty()) {
            "0 Module Faults"
        } else {
            "Faults(${allFaults.size}): ${allFaults.take(10).joinToString(", ")}"
        }
        val scanLabel = if (hvacOnly) "GM SW-CAN HVAC Scan" else "All-Module Multi-Bus Scan"
        val summary = "$scanLabel — $respondingCount Modules Online | $faultDigest" +
            (if (hvacBits.isNotEmpty()) " | HVAC[${hvacBits.joinToString(" ")}]" else "")
        val freezeAug = if (hvacBits.isNotEmpty()) " | " + hvacBits.joinToString(" | ") else ""

        return MultiBusScanOutput(summary, freezeAug, report, allFaults.size)
    }

    /**
     * Safe Read-Only VIN-Specific Mode $22 DID Auto-Discovery ("DISCOVER_DIDS").
     * Only sends Service $22 ReadDataByIdentifier (0% write risk) across HVAC/BCM/EBCM/RCDLR to map exact live DIDs.
     */
    fun executeReadOnlyDidDiscovery(
        outs: OutputStream,
        ins: InputStream,
        isHemiV8: Boolean,
        sendAt: (OutputStream, InputStream, String, Long) -> String
    ): MultiBusScanOutput {
        val discovered = JSONObject()
        val probes = if (isHemiV8) {
            listOf(
                Pair(CanModuleSpec("HVAC", "Ram HVAC", "MS_CAN", "626", "526"), listOf("F190", "F187", "0100", "0101", "0102", "1001", "1002")),
                Pair(CanModuleSpec("TIPM", "Ram TIPM", "MS_CAN", "620", "520"), listOf("F190", "F187", "0100", "0101", "2001", "2002"))
            )
        } else {
            val hvacRange = (0x4128..0x4144).map { "%04X".format(it) } + (0x4198..0x41AE).map { "%04X".format(it) } + listOf("F190", "F180", "F1A0", "2811", "2815", "2820", "2821", "2822")
            val bcmRange = listOf("F190", "F1A0", "4010", "4011", "4012", "4020", "4021", "4100", "4105", "4110", "4300", "4301")
            val ebcmRange = listOf("F190", "2201", "2202", "2203", "2204", "4001", "4002", "4050", "4051")
            listOf(
                Pair(CanModuleSpec("HVAC", "Impala HVAC", "SW_CAN", "251", "651"), hvacRange),
                Pair(CanModuleSpec("BCM",  "Impala BCM",  "SW_CAN", "241", "641"), bcmRange),
                Pair(CanModuleSpec("EBCM", "Impala ABS",  "HS_CAN", "243", "643"), ebcmRange)
            )
        }

        var activeBus = ""
        var totalHits = 0
        try {
            for ((mod, dids) in probes) {
                if (mod.bus != activeBus) {
                    if (!switchBus(outs, ins, mod.bus, sendAt)) continue
                    activeBus = mod.bus
                }
                targetModule(outs, ins, mod, sendAt)
                val hitsObj = JSONObject()
                for (did in dids) {
                    val raw = sendAt(outs, ins, "22$did", 420L)
                    val b = extractMode22Bytes(raw, did)
                    if (b != null && b.isNotEmpty()) {
                        hitsObj.put("22$did", b.take(8).joinToString("") { "%02X".format(it) })
                        totalHits++
                    }
                }
                if (hitsObj.length() > 0) {
                    discovered.put(mod.id, hitsObj)
                }
            }
        } finally {
            restoreHsCanDefault(outs, ins, sendAt)
        }

        val report = JSONObject()
            .put("scan_type", "DISCOVER_DIDS")
            .put("total_dids_discovered", totalHits)
            .put("discovered_dids", discovered)

        val summary = "VIN Mode $22 DID Discovery Complete — Mapped $totalHits live DIDs across ${discovered.length()} module(s)"
        return MultiBusScanOutput(summary, "", report, 0)
    }

    /**
     * Stationary-Interlocked Bi-Directional Active Tests (UDS $2F / $31 / $14).
     * Hard-checks live CAN Speed == 0 MPH (and RPM == 0 for KOEO tests) before transmitting ANY actuation frame.
     */
    fun executeGuardedActiveTest(
        outs: OutputStream,
        ins: InputStream,
        isHemiV8: Boolean,
        testNameRaw: String,
        sendAt: (OutputStream, InputStream, String, Long) -> String,
        readLiveRpm: () -> Double,
        readLiveMph: () -> Int
    ): MultiBusScanOutput {
        val testName = testNameRaw.uppercase().trim()
        val liveMph = readLiveMph()
        val liveRpm = readLiveRpm()

        // Hard Safety Gate #1: Vehicle MUST be completely stationary (0 MPH) for ALL active tests
        if (liveMph > 0) {
            val msg = "SAFETY BLOCK ($testName): Vehicle is moving ($liveMph MPH). Stop in Park before running bi-directional active tests."
            val rep = JSONObject().put("scan_type", "ACTIVE_TEST").put("test", testName).put("status", "SAFETY_BLOCKED").put("detail", msg)
            return MultiBusScanOutput(msg, "", rep, 0)
        }

        val koeoRequired = testName in setOf("HVAC_RECAL", "CLEAR_ALL_MODULES", "EVAP_PURGE_TEST")
        if (koeoRequired && liveRpm > 50.0) {
            val msg = "SAFETY BLOCK ($testName): Engine is running (${liveRpm.toInt()} RPM). Switch to Key-ON Engine-OFF (KOEO) first."
            val rep = JSONObject().put("scan_type", "ACTIVE_TEST").put("test", testName).put("status", "SAFETY_BLOCKED").put("detail", msg)
            return MultiBusScanOutput(msg, "", rep, 0)
        }

        val trace = ArrayList<String>()
        var status = "EXECUTED"
        try {
            when (testName) {
                "CLEAR_ALL_MODULES" -> {
                    val specs = if (isHemiV8) CHRYSLER_RAM_MODULES else GM_GLOBAL_A_MODULES
                    var activeBus = ""
                    var cleared = 0
                    for (mod in specs) {
                        if (mod.bus != activeBus) {
                            if (!switchBus(outs, ins, mod.bus, sendAt)) continue
                            activeBus = mod.bus
                        }
                        targetModule(outs, ins, mod, sendAt)
                        // WO-304: Enter Extended Session (10 03), try UDS $14 FF FF FF, then fallback to GM GMLAN $04 (reply 44)
                        sendAt(outs, ins, "1003", 350L)
                        val r14 = sendAt(outs, ins, "14FFFFFF", 750L)
                        if (!isNegativeOrNoResp(r14) && r14.uppercase().contains("54")) {
                            cleared++
                            trace.add("${mod.id}:54_OK")
                        } else {
                            val rGm04 = sendAt(outs, ins, "04", 750L)
                            if (!isNegativeOrNoResp(rGm04) && rGm04.uppercase().contains("44")) {
                                cleared++
                                trace.add("${mod.id}:44_OK")
                            }
                        }
                    }
                    if (!isHemiV8 && switchBus(outs, ins, "SW_CAN", sendAt)) {
                        sendAt(outs, ins, "ATCRA", 250L)
                        sendAt(outs, ins, "ATSH 101", 250L)
                        val rSw04 = sendAt(outs, ins, "04", 900L)
                        trace.add("SWCAN_04:${rSw04.take(20)}")
                    }
                    // Also clear standard Mode $04 emissions DTCs on HS-CAN
                    restoreHsCanDefault(outs, ins, sendAt)
                    val r04 = sendAt(outs, ins, "04", 1800L)
                    trace.add("OBD_M04:${r04.take(24)}")
                    status = "CLEARED_${cleared}_MODULES"
                }
                "HVAC_RECAL" -> {
                    if (switchBus(outs, ins, "SW_CAN", sendAt)) {
                        val hvac = CanModuleSpec("HVAC", "HVAC", "SW_CAN", "251", "651")
                        targetModule(outs, ins, hvac, sendAt)
                        // Enter Extended Diagnostic Session (10 03), run HVAC actuator recalibration routine / GMLAN device control
                        val rSess = sendAt(outs, ins, "1003", 700L)
                        trace.add("1003:${rSess.take(24)}")
                        val rRecal = sendAt(outs, ins, "31010202", 1400L) // GM Global-A HVAC Actuator Calibration Routine
                        trace.add("31010202:${rRecal.take(28)}")
                        if (rRecal.uppercase().contains("7F")) {
                            // Fallback GMLAN $AE Device Control actuator reset
                            val rAe = sendAt(outs, ins, "AE3101", 1200L)
                            trace.add("AE3101:${rAe.take(28)}")
                        }
                    } else {
                        status = "SW_CAN_UNAVAILABLE"
                    }
                }
                "HVAC_BLOWER_TEST" -> {
                    if (switchBus(outs, ins, "SW_CAN", sendAt)) {
                        val hvac = CanModuleSpec("HVAC", "HVAC", "SW_CAN", "251", "651")
                        targetModule(outs, ins, hvac, sendAt)
                        sendAt(outs, ins, "1003", 600L)
                        val rHi = sendAt(outs, ins, "2F41A203C0", 900L) // ShortTermAdjust blower ~75%
                        trace.add("Blower75:${rHi.take(24)}")
                        Thread.sleep(2200)
                        val rRet = sendAt(outs, ins, "2F41A200", 700L)  // ReturnControlToECU
                        trace.add("ReturnECU:${rRet.take(24)}")
                    } else {
                        status = "SW_CAN_UNAVAILABLE"
                    }
                }
                "COOLING_FAN_TEST" -> {
                    switchBus(outs, ins, "HS_CAN", sendAt)
                    val ecm = CanModuleSpec("ECM", "ECM", "HS_CAN", "7E0", "7E8")
                    targetModule(outs, ins, ecm, sendAt)
                    sendAt(outs, ins, "1003", 600L)
                    val rOn = sendAt(outs, ins, "2F04010364", 900L) // Cooling Fan Relay command
                    trace.add("FanPulse:${rOn.take(24)}")
                    Thread.sleep(2500)
                    val rOff = sendAt(outs, ins, "2F040100", 700L)  // ReturnControlToECU
                    trace.add("ReturnECU:${rOff.take(24)}")
                }
                "EVAP_PURGE_TEST" -> {
                    switchBus(outs, ins, "HS_CAN", sendAt)
                    val ecm = CanModuleSpec("ECM", "ECM", "HS_CAN", "7E0", "7E8")
                    targetModule(outs, ins, ecm, sendAt)
                    sendAt(outs, ins, "1003", 600L)
                    val rOn = sendAt(outs, ins, "2F03010350", 900L) // EVAP Purge Solenoid pulse
                    trace.add("PurgePulse:${rOn.take(24)}")
                    Thread.sleep(2000)
                    val rOff = sendAt(outs, ins, "2F030100", 700L)  // ReturnControlToECU
                    trace.add("ReturnECU:${rOff.take(24)}")
                }
                else -> {
                    status = "UNKNOWN_TEST"
                    trace.add("Unsupported active test: $testName")
                }
            }
        } catch (e: Exception) {
            status = "ERROR"
            trace.add("Exception: ${e.message}")
        } finally {
            restoreHsCanDefault(outs, ins, sendAt)
        }

        val rep = JSONObject()
            .put("scan_type", "ACTIVE_TEST")
            .put("test", testName)
            .put("status", status)
            .put("rpm_at_check", liveRpm.toInt())
            .put("mph_at_check", liveMph)
            .put("trace", trace.joinToString(" | "))
        val summary = "Active Test [$testName] ($status) — ${trace.joinToString(" | ")}"
        return MultiBusScanOutput(summary, "", rep, 0)
    }
}
