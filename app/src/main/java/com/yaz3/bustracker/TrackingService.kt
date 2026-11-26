package com.yaz3.bustracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

class TrackingService : Service() {
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("bus_tracker", MODE_PRIVATE) }
    private val channelId = "bus_tracker_location"

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("جاري تشغيل GPS..."))
        fused = LocationServices.getFusedLocationProviderClient(this)
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { loc ->
                    postJson(JSONObject().apply {
                        put("bus_id", prefs.getString("bus_id", "BUS-UNKNOWN"))
                        put("latitude", loc.latitude)
                        put("longitude", loc.longitude)
                        put("accuracy", loc.accuracy.toDouble())
                        put("speed", loc.speed.toDouble())
                        put("timestamp", utcNow())
                    }) { text -> updateNotification(text) }
                }
            }
        }
        requestUpdates()
    }

    private fun requestUpdates() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) { stopSelf(); return }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 60_000L)
            .setMinUpdateIntervalMillis(30_000L)
            .setWaitForAccurateLocation(false)
            .build()
        try { fused.requestLocationUpdates(request, locationCallback, Looper.getMainLooper()) }
        catch (_: SecurityException) { stopSelf() }
    }

    private fun postJson(body: JSONObject, callback: (String) -> Unit) {
        worker.execute {
            var conn: HttpURLConnection? = null
            try {
                val endpoint = prefs.getString("api_url", "") ?: ""
                val key = prefs.getString("api_key", "") ?: ""
                if (endpoint.isBlank()) { callback("رابط API غير مضبوط"); return@execute }
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("X-API-Key", key)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) callback("تم الإرسال بنجاح — HTTP $code")
                else callback("فشل API — HTTP $code")
            } catch (_: Exception) {
                callback("تعذر الإرسال؛ تحقق من الإنترنت والخادم")
            } finally { conn?.disconnect() }
        }
    }

    private fun utcNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "تتبع الحافلة", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification =
        NotificationCompat.Builder(this, channelId)
            .setContentTitle("Bus GPS Tracker")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    override fun onDestroy() {
        if (::fused.isInitialized && ::locationCallback.isInitialized) fused.removeLocationUpdates(locationCallback)
        worker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 41

        fun sendNoteNow(context: Context, note: String, result: (String) -> Unit) {
            val prefs = context.getSharedPreferences("bus_tracker", Context.MODE_PRIVATE)
            val body = JSONObject().apply {
                put("bus_id", prefs.getString("bus_id", "BUS-UNKNOWN"))
                put("note", note)
                put("note_timestamp", utcNow())
            }
            val executor = Executors.newSingleThreadExecutor()
            executor.execute {
                var conn: HttpURLConnection? = null
                try {
                    val endpoint = prefs.getString("api_url", "") ?: ""
                    val key = prefs.getString("api_key", "") ?: ""
                    conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 15_000
                        readTimeout = 15_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("X-API-Key", key)
                    }
                    conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    result(if (code in 200..299) "تم إرسال الملاحظة بنجاح" else "فشل إرسال الملاحظة: HTTP $code")
                } catch (_: Exception) { result("تعذر إرسال الملاحظة؛ تحقق من الاتصال") }
                finally { conn?.disconnect(); executor.shutdown() }
            }
        }
    }
}
