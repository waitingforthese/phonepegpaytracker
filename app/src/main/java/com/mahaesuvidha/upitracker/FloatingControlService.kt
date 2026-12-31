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
    private var button: TextView? = null
    private lateinit var params: WindowManager.LayoutParams
    private val prefs by lazy { getSharedPreferences("capture_session", MODE_PRIVATE) }
    private val uiPrefs by lazy { getSharedPreferences("floating_control", MODE_PRIVATE) }

    private val refreshTask = object : Runnable {
        override fun run() {
            syncOverlayForAccessibilityState()
            renderState()
            handler.postDelayed(this, 700L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, buildNotification())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showButton()
        handler.post(refreshTask)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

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

    private fun showButton() {
        if (button != null || !Settings.canDrawOverlays(this)) return
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = uiPrefs.getInt("x", 18)
            y = uiPrefs.getInt("y", 220)
        }
        val view = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 12)
            elevation = 12f
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = params.x; startY = params.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt(); val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    if (moved) {
                        params.x = (startX - dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        try { wm.updateViewLayout(view, params) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) uiPrefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    else onButtonTap()
                    true
                }
                else -> true
            }
        }
        try { wm.addView(view, params); button = view; renderState() } catch (_: Exception) { button = null }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val component = ComponentName(this, PhonePeCaptureService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == component }
    }

    // When Accessibility is enabled, PhonePe is controlled by the
    // TYPE_ACCESSIBILITY_OVERLAY in PhonePeCaptureService. Keep this
    // independent TYPE_APPLICATION_OVERLAY only for the grey disabled state.
    private fun syncOverlayForAccessibilityState() {
        if (isAccessibilityEnabled()) {
            try { button?.let { wm.removeView(it) } } catch (_: Exception) { }
            button = null
        } else if (button == null && Settings.canDrawOverlays(this)) {
            showButton()
        }
    }

    private fun renderState() {
        val view = button ?: return
        val accessibilityOn = isAccessibilityEnabled()
        // This service owns only the grey fallback button. Red/green states
        // are rendered by the AccessibilityService overlay above PhonePe.
        if (!accessibilityOn) {
            view.text = "● ACCESSIBILITY OFF"
            view.setBackgroundColor(Color.GRAY)
        }
    }

    private fun onButtonTap() {
        if (!isAccessibilityEnabled()) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val next = !prefs.getBoolean("monitoring_enabled", false)
        // A new ON session must never reuse partially captured details.
        prefs.edit().clear().putBoolean("monitoring_enabled", next).apply()
        renderState()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshTask)
        try { button?.let { wm.removeView(it) } } catch (_: Exception) { }
        button = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 4107
        fun start(context: Context) {
            val intent = Intent(context, FloatingControlService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}
