package com.yaz3.bustracker

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("bus_tracker", MODE_PRIVATE) }
    private lateinit var busId: EditText
    private lateinit var apiUrl: EditText
    private lateinit var apiKey: EditText
    private lateinit var customNote: EditText
    private lateinit var status: TextView
    private val permissionRequest = 210

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
        }
        root.addView(TextView(this).apply {
            text = "Bus GPS Tracker"
            textSize = 25f
            setPadding(0, 0, 0, 18)
        })
        root.addView(label("رقم تعريف الحافلة"))
        busId = EditText(this).apply {
            hint = "BUS-01"
            setSingleLine(true)
            setText(prefs.getString("bus_id", "BUS-01"))
        }
        root.addView(busId, match())

        root.addView(label("رابط API"))
        apiUrl = EditText(this).apply {
            hint = "https://yaz3.com/bus/phpapi.php"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("api_url", "https://yaz3.com/bus/phpapi.php"))
        }
        root.addView(apiUrl, match())

        root.addView(label("مفتاح API (يجب أن يطابق المفتاح في phpapi.php)"))
        apiKey = EditText(this).apply {
            hint = "ضع المفتاح السري نفسه الموجود في PHP"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("api_key", "CHANGE_THIS_TO_A_LONG_RANDOM_SECRET"))
        }
        root.addView(apiKey, match())

        root.addView(TextView(this).apply {
            text = "إرسال الموقع تلقائياً كل 60 ثانية تقريباً"
            textSize = 15f
            setPadding(0, 16, 0, 10)
        })
        root.addView(Button(this).apply {
            text = "بدء التتبع وإرسال GPS"
            setOnClickListener { saveAndStart() }
        }, match())
        root.addView(Button(this).apply {
            text = "إيقاف التتبع"
            setOnClickListener {
                stopService(Intent(this@MainActivity, TrackingService::class.java))
                status.text = "تم إيقاف خدمة التتبع"
            }
        }, match())

        root.addView(label("ملاحظات السائق"))
        val presets = listOf(
            "الحافلة في الطريق", "الحافلة متوقفة", "عطل ميكانيكي",
            "انتظار الركاب", "استراحة", "عطلة اليوم"
        )
        presets.forEach { note ->
            root.addView(Button(this).apply {
                text = note
                setOnClickListener { sendNote(note) }
            }, match())
        }
        customNote = EditText(this).apply {
            hint = "اكتب ملاحظة أخرى..."
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText("")
        }
        root.addView(customNote, match())
        root.addView(Button(this).apply {
            text = "إرسال الملاحظة المكتوبة"
            setOnClickListener {
                val note = customNote.text.toString().trim()
                if (note.isBlank()) customNote.error = "اكتب الملاحظة أولاً" else sendNote(note)
            }
        }, match())

        status = TextView(this).apply {
            text = "جاهز — أدخل بيانات API ثم ابدأ التتبع"
            textSize = 14f
            setPadding(0, 18, 0, 10)
        }
        root.addView(status, match())
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        setPadding(0, 12, 0, 2)
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun saveAndStart() {
        val id = busId.text.toString().trim()
        val url = apiUrl.text.toString().trim()
        val key = apiKey.text.toString().trim()
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,30}"))) {
            busId.error = "استخدم أحرفاً وأرقاماً وشرطة فقط"; return
        }
        if (!url.startsWith("https://")) { apiUrl.error = "يجب استخدام HTTPS"; return }
        if (key.isBlank()) { apiKey.error = "أدخل مفتاح API"; return }
        prefs.edit().putString("bus_id", id).putString("api_url", url)
            .putString("api_key", key).apply()

        val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), permissionRequest)
        } else startTracking()
    }

    private fun startTracking() {
        ContextCompat.startForegroundService(this, Intent(this, TrackingService::class.java))
        status.text = "بدأ التتبع للحافلة ${busId.text} — أترك إشعار التطبيق ظاهراً"
    }

    private fun sendNote(note: String) {
        if (prefs.getString("bus_id", null).isNullOrBlank() ||
            prefs.getString("api_url", null).isNullOrBlank() ||
            prefs.getString("api_key", null).isNullOrBlank()) {
            status.text = "أدخل بيانات الحافلة وAPI واضغط بدء التتبع أولاً"
            return
        }
        TrackingService.sendNoteNow(this, note) { message -> runOnUiThread { status.text = message } }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest) {
            val locationGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (locationGranted) startTracking()
            else status.text = "يجب السماح بالوصول إلى الموقع لتشغيل التتبع"
        }
    }
}
