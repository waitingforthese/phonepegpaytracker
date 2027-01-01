package com.mahaesuvidha.upitracker

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.widget.*
import java.text.NumberFormat
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var db: TransactionDb
    private lateinit var list: LinearLayout
    private lateinit var captureButton: Button
    private val currency = NumberFormat.getCurrencyInstance(Locale("en", "IN"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = TransactionDb(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(247,245,242)) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22,24,22,20); setBackgroundColor(Color.rgb(43,27,20)) }
        header.addView(text("MAHA E SUVIDHA", 13, Color.rgb(255,190,130), true))
        header.addView(text("UPI Tracker", 27, Color.WHITE, true))
        header.addView(text("Saved fields: Mobile Number • Name • Amount", 13, Color.LTGRAY, false))
        root.addView(header)
        captureButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    startActivity(intent)
                } else {
                    FloatingControlService.start(this@MainActivity)
                }
            }
        }
        root.addView(captureButton)
        val accessibilityButton = Button(this).apply {
            text = "Open Accessibility Settings"
            isAllCaps = false
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        root.addView(accessibilityButton)
        val stopAppButton = Button(this).apply {
            text = "APP STOP – Stop Monitoring & Floating Services"
            isAllCaps = false
            setOnClickListener {
                getSharedPreferences("capture_session", MODE_PRIVATE).edit().clear()
                    .putBoolean("monitoring_enabled", false).apply()
                stopService(Intent(this@MainActivity, FloatingControlService::class.java))
                // Android does not let an app disable its own Accessibility Service.
                // The service remains enabled in Settings, but capture is disarmed.
                Toast.makeText(this@MainActivity, "Monitoring and floating controls stopped. Turn Accessibility off in Android Settings if required.", Toast.LENGTH_LONG).show()
                finishAndRemoveTask()
            }
        }
        root.addView(stopAppButton)
        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,12,16,16) }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        refresh()
        updateCaptureButton()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) {
            refresh(); updateCaptureButton()
            if (Settings.canDrawOverlays(this)) FloatingControlService.start(this)
        }
    }

    private fun updateCaptureButton() {
        val component = ComponentName(this, PhonePeCaptureService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it.trim()) == component }
        captureButton.text = if (!Settings.canDrawOverlays(this)) "Grant Overlay Permission" else "✓ Floating Control Permission Granted"
    }

    private fun refresh() {
        list.removeAllViews()
        val records = db.all()
        if (records.isEmpty()) list.addView(text("No captured records yet.", 16, Color.GRAY, false))
        records.forEach { item ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,14,16,14); setBackgroundColor(Color.WHITE) }
            card.addView(text(item.name, 17, Color.rgb(43,27,20), true))
            card.addView(text("Mobile: ${item.mobileNumber}", 13, Color.DKGRAY, false))
            card.addView(text("Amount: ${currency.format(item.amountPaise / 100.0)}", 16, Color.rgb(31,137,87), true))
            card.setOnLongClickListener {
                android.app.AlertDialog.Builder(this).setMessage("Delete this record?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> db.delete(item.rowId); refresh() }.show()
                true
            }
            val params = LinearLayout.LayoutParams(-1,-2); params.bottomMargin = 10; list.addView(card, params)
        }
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); gravity = Gravity.CENTER_VERTICAL
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0,4,0,4)
    }
}
