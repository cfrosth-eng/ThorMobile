package com.example.thormobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * WO-139: Lightweight, zero-mic Raven Herald background sentinel.
 * Keeps VikingPopupOverlayManager reachable 24/7 even when Boss long-presses FloatingThorService off
 * or puts Thor in Red Standby, so background tasks and Ravens always arrive silently on screen
 * without ever touching the microphone or interrupting conversations.
 */
class RavenHeraldService : Service() {
    companion object {
        private const val TAG = "RavenHeraldService"
        private const val CHANNEL_ID = "ThorSilentRavenHeraldV1"
        const val RAVEN_NOTIFICATION_ID = 2
        private const val SERVER_URL = "https://api.thegodofthunder.com"

        fun ensureRunning(context: Context) {
            try {
                val app = context.applicationContext
                val intent = Intent(app, RavenHeraldService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "RavenHeraldService start note: ${e.message}")
            }
        }
    }

    private var networkSentinel: NetworkSentinel? = null
    private var fusedGpsClient: FusedLocationProviderClient? = null
    private var gpsCallback: LocationCallback? = null

    override fun onCreate() {
        super.onCreate()
        createSilentChannel()
        val notif = buildSilentNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    RAVEN_NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(RAVEN_NOTIFICATION_ID, notif)
            }
        } catch (e: Exception) {
            Log.w(TAG, "RavenHeraldService foreground fallback: ${e.message}")
            try { startForeground(RAVEN_NOTIFICATION_ID, notif) } catch (_: Exception) {}
        }
        VikingPopupOverlayManager.start(this, SERVER_URL)
        ObdLinkAutoWatchdog.attachContext(this)
        ObdLinkAutoWatchdog.startAutonomousWatchdog(SERVER_URL)
        val ns = NetworkSentinel(this)
        ns.onConnectionRestored = {
            RavenCenterActivity.flushOfflineQueueInBackground(this@RavenHeraldService)
        }
        ns.startMonitoring()
        networkSentinel = ns
        if (ns.isConnected) {
            RavenCenterActivity.flushOfflineQueueInBackground(this)
        }
        startBackgroundGpsSync()
        Log.i(TAG, "Silent Raven Herald active (0% mic, Ravens + 24/7 GPS Sync + Offline Outbox Auto-Flush).")
    }

    override fun onDestroy() {
        try { networkSentinel?.stopMonitoring() } catch (_: Exception) {}
        networkSentinel = null
        try { gpsCallback?.let { fusedGpsClient?.removeLocationUpdates(it) } } catch (_: Exception) {}
        gpsCallback = null
        fusedGpsClient = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        VikingPopupOverlayManager.start(this, SERVER_URL)
        ObdLinkAutoWatchdog.attachContext(this)
        ObdLinkAutoWatchdog.startAutonomousWatchdog(SERVER_URL)
        pushSingleFreshGpsFix(force = true)
        return START_STICKY
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun pushSingleFreshGpsFix(force: Boolean = false) {
        if (!hasLocationPermission()) return
        try {
            val client = fusedGpsClient ?: LocationServices.getFusedLocationProviderClient(this).also { fusedGpsClient = it }
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        VikingPopupOverlayManager.pushLiveGpsAsync(loc.latitude, loc.longitude, force = force)
                        Log.i(TAG, "Pushed live GPS fix to Sovereign VPS: ${loc.latitude}, ${loc.longitude}")
                    } else {
                        client.lastLocation.addOnSuccessListener { last ->
                            if (last != null) VikingPopupOverlayManager.pushLiveGpsAsync(last.latitude, last.longitude, force = force)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "GPS single fix note: ${e.message}")
        }
    }

    private fun startBackgroundGpsSync() {
        if (!hasLocationPermission()) return
        try {
            val client = LocationServices.getFusedLocationProviderClient(this)
            fusedGpsClient = client
            val cb = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    VikingPopupOverlayManager.pushLiveGpsAsync(loc.latitude, loc.longitude)
                }
            }
            gpsCallback = cb
            val req = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 600_000L)
                .setMinUpdateIntervalMillis(300_000L)
                .setMinUpdateDistanceMeters(300f)
                .build()
            client.requestLocationUpdates(req, cb, Looper.getMainLooper())
            pushSingleFreshGpsFix(force = true)
        } catch (e: Exception) {
            Log.w(TAG, "Background GPS sync note: ${e.message}")
        }
    }

    private fun createSilentChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Thor Raven Messenger Watch",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm?.createNotificationChannel(ch)
        }
    }

    private fun buildSilentNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Thor Raven Messenger")
            .setContentText("Silent watch active — Ravens can reach you anytime (Mic Off).")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setNumber(0)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
