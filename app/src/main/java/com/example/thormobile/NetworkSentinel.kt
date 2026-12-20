package com.example.thormobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.telephony.CellInfo
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import org.json.JSONObject

class NetworkSentinel(context: Context) {
    private val secAppContext: Context = context.applicationContext

    data class SignalSnapshot(
        val connected: Boolean = false,
        val validated: Boolean = false,
        val transport: String = "NONE",
        val networkType: String = "NONE",
        val dbm: Int = Int.MIN_VALUE,
        val level: Int = -1,
        val state: String = "DEAD_ZONE",
        val rsrq: Int? = null,
        val sinr: Int? = null,
        val wifiRssi: Int? = null,
        val downKbps: Int = 0,
        val upKbps: Int = 0,
        val notMetered: Boolean = false,
        val updatedAtMs: Long = 0L,
    ) {
        fun shortBadge(): String = when {
            !connected -> "DEAD ZONE"
            transport == "WIFI" -> "WIFI"
            dbm in -150..-30 -> "$networkType ${dbm}dBm"
            level in 0..4 -> "$networkType ${level}/4"
            else -> networkType
        }

        fun spokenSummary(): String = when {
            !connected -> "We're currently in a dead zone with no usable internet link."
            transport == "WIFI" -> "You're connected over Wi-Fi with a solid link."
            dbm in -150..-30 -> {
                val bars = if (level in 0..4) ", $level out of 4 bars" else ""
                val qual = when (state) {
                    "GREEN" -> "solid link"
                    "DEGRADED" -> "marginal rural signal"
                    else -> "nearly dead signal"
                }
                "Cellular signal is $networkType at $dbm dBm$bars — $qual."
            }
            else -> "Connected on $networkType ($state)."
        }

        fun toTelemetryJson(): JSONObject = JSONObject().apply {
            put("type", "signal_telemetry")
            put("connected", connected)
            put("validated", validated)
            put("transport", transport)
            put("network_type", networkType)
            if (dbm in -150..-30) put("dbm", dbm) else put("dbm", JSONObject.NULL)
            put("level", level)
            put("state", state)
            if (rsrq != null) put("rsrq", rsrq)
            if (sinr != null) put("sinr", sinr)
            if (wifiRssi != null && wifiRssi in -127..-1) put("wifi_rssi", wifiRssi)
            if (downKbps > 0) put("down_kbps", downKbps)
            if (upKbps > 0) put("up_kbps", upKbps)
            put("not_metered", notMetered)
            if (latestJitterMs >= 0.0) put("jitter_ms", kotlin.math.round(latestJitterMs * 10.0) / 10.0)
            if (latestSendFailures > 0) put("send_failures", latestSendFailures)
            if (latestUnderruns > 0) put("underruns", latestUnderruns)
            put("wifi_insecure", latestWifiInsecure)
            put("wifi_security", latestWifiSecurityLabel)
            put("private_dns_mode", latestPrivateDnsMode)
            put("updated_at_ms", updatedAtMs)
        }
    }

    companion object {
        private const val TAG = "NetworkSentinel"
        // Conservative East Tennessee rural thresholds: avoid false cutoffs on working Band 12/14 towers
        const val DEAD_ZONE_DBM = -122
        const val MARGINAL_DBM = -115

        @Volatile
        var latestSnapshot: SignalSnapshot = SignalSnapshot()
            private set

        // WO-309 + WO-332: Zero-Trust Wi-Fi Posture + Live Audio Jitter / Packet-Loss Counters
        @Volatile var latestWifiInsecure: Boolean = false
        @Volatile var latestWifiSecurityLabel: String = ""
        @Volatile var latestPrivateDnsMode: String = ""
        @Volatile var latestJitterMs: Double = -1.0
        @Volatile var latestSendFailures: Int = 0
        @Volatile var latestUnderruns: Int = 0
        @Volatile private var lastInsecureWifiAlertMs: Long = 0L

        fun refreshOneShotSnapshot(context: Context): SignalSnapshot {
            return try {
                val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                val hasNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                val hasVal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                val connected = hasNet && hasVal
                val transport = when {
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "WIFI"
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "CELLULAR"
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ETHERNET"
                    else -> "NONE"
                }
                val prev = latestSnapshot
                val dbm = if (transport == "CELLULAR") prev.dbm else Int.MIN_VALUE
                val lvl = if (transport == "CELLULAR") prev.level else -1
                val netType = when {
                    !connected -> "NONE"
                    transport == "WIFI" -> "WIFI"
                    transport == "ETHERNET" -> "ETHERNET"
                    prev.networkType in listOf("5G", "LTE", "4G", "3G") -> prev.networkType
                    else -> "CELL"
                }
                val st = computeHealthState(connected, transport, dbm, lvl)
                SignalSnapshot(
                    connected = connected,
                    validated = hasVal,
                    transport = transport,
                    networkType = netType,
                    dbm = dbm,
                    level = lvl,
                    state = st,
                    updatedAtMs = System.currentTimeMillis(),
                ).also { latestSnapshot = it }
            } catch (_: Exception) {
                latestSnapshot
            }
        }

        private fun computeHealthState(connected: Boolean, transport: String, dbm: Int, level: Int): String {
            if (!connected) return "DEAD_ZONE"
            if (transport == "WIFI" || transport == "ETHERNET") return "GREEN"
            if (level == 0 || (dbm in -150..DEAD_ZONE_DBM)) return "DEAD_ZONE"
            if (level == 1 || (dbm in (DEAD_ZONE_DBM + 1)..MARGINAL_DBM)) return "DEGRADED"
            return "GREEN"
        }
    }

    private val appCtx = context.applicationContext
    private val connectivityManager = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val telephonyManager = appCtx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var isConnected: Boolean = false
        private set

    @Volatile private var hasValidatedInternet: Boolean = false
    @Volatile private var activeTransport: String = "NONE"
    @Volatile private var cellularNetworkType: String = "CELL"
    @Volatile private var cellularDbm: Int = Int.MIN_VALUE
    @Volatile private var cellularLevel: Int = -1
    @Volatile private var monitoring: Boolean = false

    private var telephonyCallbackObj: Any? = null

    var onConnectionRestored: (() -> Unit)? = null
    var onConnectionLost: (() -> Unit)? = null
    var onSignalChanged: ((SignalSnapshot) -> Unit)? = null

    fun currentSnapshot(): SignalSnapshot = latestSnapshot

    fun shouldFastFailOffline(): Boolean {
        val snap = latestSnapshot
        if (!isConnected) return true
        return snap.transport == "CELLULAR" && snap.state == "DEAD_ZONE"
    }

    fun isMarginalSignal(): Boolean {
        val snap = latestSnapshot
        return snap.connected && snap.transport == "CELLULAR" && snap.state == "DEGRADED"
    }

    private fun publishSnapshot(triggerLostCheck: Boolean = false) {
        val netType = when {
            !isConnected -> "NONE"
            activeTransport == "WIFI" -> "WIFI"
            activeTransport == "ETHERNET" -> "ETHERNET"
            else -> cellularNetworkType
        }
        val dbmOut = if (activeTransport == "CELLULAR") cellularDbm else Int.MIN_VALUE
        val lvlOut = if (activeTransport == "CELLULAR") cellularLevel else -1
        val health = computeHealthState(isConnected, activeTransport, dbmOut, lvlOut)
        val prev = latestSnapshot
        val snap = SignalSnapshot(
            connected = isConnected,
            validated = hasValidatedInternet,
            transport = activeTransport,
            networkType = netType,
            dbm = dbmOut,
            level = lvlOut,
            state = health,
            rsrq = if (activeTransport == "CELLULAR") cellularRsrq else null,
            sinr = if (activeTransport == "CELLULAR") cellularSinr else null,
            wifiRssi = latestWifiRssi,
            downKbps = latestDownKbps,
            upKbps = latestUpKbps,
            notMetered = latestNotMetered,
            updatedAtMs = System.currentTimeMillis(),
        )
        latestSnapshot = snap
        mainHandler.post { onSignalChanged?.invoke(snap) }

        if (triggerLostCheck && prev.state != "DEAD_ZONE" && snap.state == "DEAD_ZONE") {
            Log.w(TAG, "WO-256 Proactive Dead-Zone Handover triggered (${snap.shortBadge()}).")
            mainHandler.post { onConnectionLost?.invoke() }
        }
    }

    @Volatile private var cellularRsrq: Int? = null
    @Volatile private var cellularSinr: Int? = null
    @Volatile private var latestWifiRssi: Int? = null
    @Volatile private var latestDownKbps: Int = 0
    @Volatile private var latestUpKbps: Int = 0
    @Volatile private var latestNotMetered: Boolean = false

    private fun updateFromCapabilities(caps: NetworkCapabilities?) {
        val wasConnected = isConnected
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val hasValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        hasValidatedInternet = hasValidated
        isConnected = hasInternet && hasValidated
        activeTransport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "WIFI"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "CELLULAR"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ETHERNET"
            else -> "NONE"
        }
        latestDownKbps = caps?.linkDownstreamBandwidthKbps ?: 0
        latestUpKbps = caps?.linkUpstreamBandwidthKbps ?: 0
        latestNotMetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        latestWifiRssi = if (activeTransport == "WIFI" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ss = caps?.signalStrength ?: Int.MIN_VALUE
            if (ss in -127..-1) ss else null
        } else null
        inspectMobileNetworkSecurity(caps)
        publishSnapshot(triggerLostCheck = wasConnected && !isConnected)
        if (!wasConnected && isConnected) {
            Log.i(TAG, "Connection Established (${latestSnapshot.shortBadge()}). Dead zone exited.")
            mainHandler.post { onConnectionRestored?.invoke() }
        }
    }

    private fun inspectMobileNetworkSecurity(caps: NetworkCapabilities?) {
        try {
            val dnsMode = try {
                Settings.Global.getString(secAppContext.contentResolver, "private_dns_mode") ?: "opportunistic"
            } catch (_: Exception) { "unknown" }
            val dnsHost = try {
                Settings.Global.getString(secAppContext.contentResolver, "private_dns_specifier") ?: ""
            } catch (_: Exception) { "" }
            latestPrivateDnsMode = if (dnsMode == "hostname" && dnsHost.isNotBlank()) "hostname:$dnsHost" else dnsMode

            if (activeTransport != "WIFI") {
                latestWifiInsecure = false
                latestWifiSecurityLabel = ""
                return
            }

            var insecure = false
            var secLabel = "WIFI"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wifiInfo = caps?.transportInfo as? WifiInfo
                if (wifiInfo != null) {
                    when (wifiInfo.currentSecurityType) {
                        WifiInfo.SECURITY_TYPE_OPEN -> {
                            insecure = true
                            secLabel = "OPEN (Unencrypted)"
                        }
                        WifiInfo.SECURITY_TYPE_WEP -> {
                            insecure = true
                            secLabel = "WEP (Weak)"
                        }
                        WifiInfo.SECURITY_TYPE_PSK -> secLabel = "WPA2-PSK"
                        WifiInfo.SECURITY_TYPE_EAP -> secLabel = "WPA2/3-Enterprise"
                        WifiInfo.SECURITY_TYPE_SAE -> secLabel = "WPA3-SAE"
                        WifiInfo.SECURITY_TYPE_OWE -> secLabel = "Enhanced Open (OWE)"
                        else -> secLabel = "Encrypted Wi-Fi"
                    }
                }
            }
            latestWifiInsecure = insecure
            latestWifiSecurityLabel = secLabel

            val nowMs = System.currentTimeMillis()
            if (insecure && (nowMs - lastInsecureWifiAlertMs) >= 30L * 60L * 1000L) {
                lastInsecureWifiAlertMs = nowMs
                Log.w(TAG, "WO-309 Open/Weak Wi-Fi detected: $secLabel (PrivateDNS=$latestPrivateDnsMode)")
                mainHandler.post {
                    try {
                        VikingPopupOverlayManager.showRavenCard(
                            context = secAppContext,
                            serverBaseUrl = "https://" + "api.thegodofthunder.com",
                            title = "[ASGARD MOBILE] Unencrypted Public Wi-Fi",
                            message = "Your Note 20 Ultra joined an unencrypted $secLabel network (Private DNS: $latestPrivateDnsMode). Switch to 5G or enable Tailscale before accessing sensitive accounts.",
                            linksJson = null
                        )
                    } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "WO-309 mobile security check note: ${e.message}")
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            super.onAvailable(network)
            val caps = try { connectivityManager.getNetworkCapabilities(network) } catch (_: Exception) { null }
            val wasConnected = isConnected
            if (caps != null) {
                updateFromCapabilities(caps)
            } else {
                isConnected = true
                publishSnapshot(triggerLostCheck = false)
                if (!wasConnected) {
                    mainHandler.post { onConnectionRestored?.invoke() }
                }
            }
        }

        override fun onLost(network: Network) {
            super.onLost(network)
            val fallbackCaps = try { connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork) } catch (_: Exception) { null }
            if (fallbackCaps != null &&
                fallbackCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                fallbackCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                updateFromCapabilities(fallbackCaps)
                return
            }
            val wasConnected = isConnected
            Log.w(TAG, "Connection Lost. Entering dead zone. Outbox active.")
            isConnected = false
            hasValidatedInternet = false
            activeTransport = "NONE"
            publishSnapshot(triggerLostCheck = wasConnected)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            super.onCapabilitiesChanged(network, networkCapabilities)
            updateFromCapabilities(networkCapabilities)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class ThorSignalCallback : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            handleSignalStrength(signalStrength)
        }
    }

    private fun handleSignalStrength(signalStrength: SignalStrength) {
        try {
            var parsedDbm = Int.MIN_VALUE
            var parsedType = "CELL"
            val parsedLevel = signalStrength.level.coerceIn(0, 4)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val strengths = signalStrength.cellSignalStrengths
                val nr = strengths.filterIsInstance<CellSignalStrengthNr>().firstOrNull()
                val lte = strengths.filterIsInstance<CellSignalStrengthLte>().firstOrNull()
                when {
                    nr != null -> {
                        parsedType = "5G"
                        val cand = if (nr.ssRsrp != CellInfo.UNAVAILABLE) nr.ssRsrp else nr.dbm
                        if (cand in -150..-30) parsedDbm = cand
                        cellularRsrq = if (nr.ssRsrq != CellInfo.UNAVAILABLE) nr.ssRsrq else null
                        cellularSinr = if (nr.ssSinr != CellInfo.UNAVAILABLE) nr.ssSinr else null
                    }
                    lte != null -> {
                        parsedType = "LTE"
                        val cand = if (lte.rsrp != CellInfo.UNAVAILABLE) lte.rsrp else lte.dbm
                        if (cand in -150..-30) parsedDbm = cand
                        cellularRsrq = if (lte.rsrq != CellInfo.UNAVAILABLE) lte.rsrq else null
                        cellularSinr = if (lte.rssnr != CellInfo.UNAVAILABLE) lte.rssnr else null
                    }
                    else -> {
                        val anyDbm = strengths.firstOrNull()?.dbm ?: Int.MIN_VALUE
                        if (anyDbm in -150..-30) parsedDbm = anyDbm
                        cellularRsrq = null
                        cellularSinr = null
                    }
                }
            }

            cellularNetworkType = parsedType
            cellularDbm = parsedDbm
            cellularLevel = parsedLevel
            publishSnapshot(triggerLostCheck = (activeTransport == "CELLULAR"))
        } catch (e: Exception) {
            Log.d(TAG, "SignalStrength parse note: ${e.message}")
        }
    }

    fun startMonitoring() {
        if (monitoring) return
        monitoring = true
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Error registering NetworkCallback", e)
        }

        try {
            val caps = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
            updateFromCapabilities(caps)
        } catch (_: Exception) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && telephonyManager != null) {
            try {
                val cb = ThorSignalCallback()
                telephonyManager.registerTelephonyCallback(appCtx.mainExecutor, cb)
                telephonyCallbackObj = cb
                telephonyManager.signalStrength?.let { handleSignalStrength(it) }
                Log.i(TAG, "WO-256 TelephonyCallback.SignalStrengthsListener active (0-cost dBm monitoring).")
            } catch (e: Throwable) {
                Log.w(TAG, "TelephonyCallback unavailable (non-fatal): ${e.message}")
            }
        }
    }

    fun stopMonitoring() {
        monitoring = false
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering NetworkCallback", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && telephonyManager != null) {
            val cb = telephonyCallbackObj as? TelephonyCallback
            if (cb != null) {
                try {
                    telephonyManager.unregisterTelephonyCallback(cb)
                } catch (_: Exception) {}
                telephonyCallbackObj = null
            }
        }
    }
}
