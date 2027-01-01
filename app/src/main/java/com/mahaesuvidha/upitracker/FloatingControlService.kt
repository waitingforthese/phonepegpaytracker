package com.mahaesuvidha.upitracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.pm.ServiceInfo
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/** Independent foreground overlay: remains available even when Accessibility is disabled. */
class FloatingControlService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var accessibilityButton: TextView? = null
    private var monitoringButton: TextView? = null
    private lateinit var accessibilityParams: WindowManager.LayoutParams
    private lateinit var monitoringParams: WindowManager.LayoutParams
    private val prefs by lazy { getSharedPreferences("capture_session", MODE_PRIVATE) }
    private val uiPrefs by lazy { getSharedPreferences("floating_control", MODE_PRIVATE) }

    private val refreshTask = object : Runnable {
        override fun run() {
            renderState()
            handler.postDelayed(this, 700L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, buildNotification())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showButtons()
        handler.post(refreshTask)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.edit().clear().putBoolean("monitoring_enabled", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val channelId = "maha_upi_floating_control"
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Maha UPI floating control", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Maha UPI Tracker")
            .setContentText("Floating capture control is active")
            .setOngoing(true).build()
    }

    private fun showButtons() {
        if (!Settings.canDrawOverlays(this)) return
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        accessibilityParams = makeParams(type, 170)
        monitoringParams = makeParams(type, 230)
        accessibilityButton = makeButton("ACCESSIBILITY")
        monitoringButton = makeButton("MONITORING")
        attachButton(accessibilityButton!!, accessibilityParams, true)
        attachButton(monitoringButton!!, monitoringParams, false)
        renderState()
    }

    private fun makeParams(type: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = uiPrefs.getInt("x", 18)
        this.y = uiPrefs.getInt(if (y == 170) "accessibility_y" else "monitoring_y", y)
    }

    private fun makeButton(label: String) = TextView(this).apply {
        text = label
        textSize = 11f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(14, 11, 14, 11)
        elevation = 12f
    }

    private fun attachButton(view: TextView, lp: WindowManager.LayoutParams, isAccessibility: Boolean) {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = lp.x; startY = lp.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt(); val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    if (moved) {
                        lp.x = (startX - dx).coerceAtLeast(0)
                        lp.y = (startY + dy).coerceAtLeast(0)
                        try { wm.updateViewLayout(view, lp) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        uiPrefs.edit().putInt("x", lp.x)
                            .putInt(if (isAccessibility) "accessibility_y" else "monitoring_y", lp.y).apply()
                    } else if (isAccessibility) {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        val next = !prefs.getBoolean("monitoring_enabled", false)
                        prefs.edit().clear().putBoolean("monitoring_enabled", next).apply()
                        renderState()
                    }
                    true
                }
                else -> true
            }
        }
        try { wm.addView(view, lp) } catch (_: Exception) { }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val component = ComponentName(this, PhonePeCaptureService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == component }
    }

    private fun renderState() {
        val accessibilityOn = isAccessibilityEnabled()
        accessibilityButton?.apply {
            text = if (accessibilityOn) "● ACCESSIBILITY ON" else "● ACCESSIBILITY OFF"
            setBackgroundColor(if (accessibilityOn) Color.rgb(22, 140, 72) else Color.GRAY)
        }
        val monitoringOn = prefs.getBoolean("monitoring_enabled", false)
        monitoringButton?.apply {
            text = if (monitoringOn) "● MONITORING ON" else "● MONITORING OFF"
            setBackgroundColor(if (monitoringOn) Color.rgb(22, 140, 72) else Color.rgb(198, 40, 40))
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshTask)
        try { accessibilityButton?.let { wm.removeView(it) } } catch (_: Exception) { }
        try { monitoringButton?.let { wm.removeView(it) } } catch (_: Exception) { }
        accessibilityButton = null
        monitoringButton = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 4107
        const val ACTION_STOP = "com.mahaesuvidha.upitracker.STOP_FLOATING_CONTROLS"
        fun start(context: Context) {
            val intent = Intent(context, FloatingControlService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}
