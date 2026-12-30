package com.mahaesuvidha.upitracker

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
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
                if (isCaptureEnabled()) {
                    Toast.makeText(this@MainActivity, "PhonePe Capture is already enabled.", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }
        root.addView(captureButton)
        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,12,16,16) }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        refresh()
        updateCaptureButton()
    }

    override fun onResume() { super.onResume(); if (::list.isInitialized) { refresh(); updateCaptureButton() } }

    private fun isCaptureEnabled(): Boolean {
        val component = ComponentName(this, PhonePeCaptureService::class.java)
        return Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty().split(':').any {
            ComponentName.unflattenFromString(it.trim()) == component
        }
    }

    private fun updateCaptureButton() {
        val enabled = isCaptureEnabled()
        val heartbeat = getSharedPreferences("capture_service_status", MODE_PRIVATE)
            .getLong("last_heartbeat_ms", 0L)
        val recentlyActive = heartbeat > 0L && System.currentTimeMillis() - heartbeat < 120_000L
        captureButton.text = when {
            !enabled -> "Enable PhonePe Capture"
            recentlyActive -> "✓ PhonePe Capture Active"
            else -> "✓ PhonePe Capture Enabled"
        }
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
