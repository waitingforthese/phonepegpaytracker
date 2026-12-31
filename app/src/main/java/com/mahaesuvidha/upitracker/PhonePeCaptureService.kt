package com.mahaesuvidha.upitracker

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import java.math.BigDecimal
import java.util.Locale

/** Read-only capture from PhonePe's first two pre-payment screens. */
class PhonePeCaptureService : AccessibilityService() {
    private val captureHandler = Handler(Looper.getMainLooper())
    private var pendingAmountCheck: Runnable? = null
    private val prefs by lazy { getSharedPreferences("capture_session", MODE_PRIVATE) }
    // Window and view references must be class properties because the overlay
    // is created, updated and removed from multiple service lifecycle methods.
    private var overlayWm: WindowManager? = null
    private var accessibilityButton: TextView? = null
    private var accessibilityParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        // This overlay uses TYPE_ACCESSIBILITY_OVERLAY, matching the version
        // that was visible over PhonePe. The independent service is reserved
        // for the grey state when Accessibility is disabled.
        overlayWm = getSystemService(WINDOW_SERVICE) as WindowManager
        if (!prefs.contains(KEY_MONITORING)) prefs.edit().putBoolean(KEY_MONITORING, true).apply()
        showAccessibilityOverlay()
        updateAccessibilityOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!prefs.getBoolean(KEY_MONITORING, true)) return
        if (event == null || event.packageName?.toString() != PHONEPE_PACKAGE) return
        val root = rootInActiveWindow ?: return
        val lines = mutableListOf<String>()
        collectText(root, lines)
        val clean = lines.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        val allText = clean.joinToString(" ").lowercase(Locale.ROOT)

        // Never inspect credential-entry screens.
        if (CREDENTIAL_TERMS.any { allText.contains(it) }) return

        when {
            isContactScreen(allText) -> captureContactScreen(clean)
            isAmountScreen(allText) -> captureAmountScreen(root, clean)
            else -> Unit
        }
    }

    /** Screen 1: Select contact to pay. Cache only the mobile number. */
    private fun captureContactScreen(lines: List<String>) {
        val phone = findPhone(lines) ?: return
        prefs.edit()
            .putString(KEY_PHONE, phone)
            .putBoolean(KEY_CONTACT_READY, true)
            .remove(KEY_NAME)
            .remove(KEY_AMOUNT)
            .apply()
    }

    /**
     * Screen 2: cache the amount from the editable "ENTER AMOUNT OR CHAT"
     * input node, then wait until Banking Name is exposed by PhonePe.
     * Save only after phone + input amount + banking name are all available.
     */
    private fun captureAmountScreen(root: AccessibilityNodeInfo, lines: List<String>) {
        if (!prefs.getBoolean(KEY_CONTACT_READY, false)) return
        val phone = prefs.getString(KEY_PHONE, null).orEmpty()
        if (!phone.matches(Regex("[6-9][0-9]{9}"))) return

        // Each text-change event restarts the quiet-period timer. This prevents
        // saving a partial value while the user is still typing the amount.
        val bankingName = findBankingName(lines)
        val currentAmount = findAmountInInputBox(root)
        if (currentAmount != null) {
            prefs.edit().putLong(KEY_AMOUNT, currentAmount).apply()
        }
        if (bankingName == null || currentAmount == null) return

        pendingAmountCheck?.let(captureHandler::removeCallbacks)
        val stablePhone = phone
        val stableBankingName = bankingName
        val check = Runnable {
            val latestRoot = rootInActiveWindow ?: return@Runnable
            val latestLines = mutableListOf<String>()
            collectText(latestRoot, latestLines)
            val latestClean = latestLines.map { it.replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotBlank() }.distinct()
            val latestText = latestClean.joinToString(" ").lowercase(Locale.ROOT)
            if (!isAmountScreen(latestText)) return@Runnable
            val latestName = findBankingName(latestClean) ?: return@Runnable
            val latestAmount = findAmountInInputBox(latestRoot) ?: return@Runnable
            if (latestName != stableBankingName) return@Runnable
            val inserted = TransactionDb(this).use { it.insert(stablePhone, latestName, latestAmount) }
            if (inserted > 0L) {
                // Stop capture monitoring, not Android's Accessibility Service.
                pendingAmountCheck = null
                prefs.edit().clear().putBoolean(KEY_MONITORING, false).apply()
                updateAccessibilityOverlay()
            }
        }
        pendingAmountCheck = check
        captureHandler.postDelayed(check, AMOUNT_STABLE_DELAY_MS)
    }

    /** Accept only a 1-6 digit amount from the designated editable input box. */
    private fun findAmountInInputBox(root: AccessibilityNodeInfo): Long? {
        val candidates = mutableListOf<String>()
        collectAmountInputTexts(root, candidates)
        val amountPattern = Regex("^\\s*(?:₹\\s*|INR\\s*|Rs\\.?\\s*)?([0-9][0-9,]{0,7})(?:\\.([0-9]{1,2}))?\\s*$", RegexOption.IGNORE_CASE)
        for (candidate in candidates) {
            val match = amountPattern.matchEntire(candidate) ?: continue
            val wholeDigits = match.groupValues[1].filter(Char::isDigit)
            val decimalDigits = match.groupValues[2]
            if (wholeDigits.length !in 1..6) continue
            val normalized = wholeDigits + if (decimalDigits.isNotEmpty()) "." + decimalDigits else ""
            try {
                val amount = BigDecimal(normalized).movePointRight(2).longValueExact()
                if (amount > 0L) return amount
            } catch (_: Exception) { }
        }
        return null
    }

    private fun collectAmountInputTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || node.isPassword) return
        val hint = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
        val desc = node.contentDescription?.toString().orEmpty()
        val text = node.text?.toString().orEmpty()
        val inputBox = node.isEditable ||
            hint.contains("enter amount or chat", ignoreCase = true) ||
            desc.contains("enter amount or chat", ignoreCase = true)
        if (inputBox) {
            if (text.isNotBlank()) out += text
            if (desc.isNotBlank()) out += desc
        }
        for (i in 0 until node.childCount) collectAmountInputTexts(node.getChild(i), out)
    }

    private fun findBankingName(lines: List<String>): String? {
        val labelIndex = lines.indexOfFirst { it.trim().contains("banking name", ignoreCase = true) }
        if (labelIndex < 0) return null
        val inline = Regex("banking\\s*name\\s*:?\\s*(.+)$", RegexOption.IGNORE_CASE)
            .find(lines[labelIndex])?.groupValues?.get(1).orEmpty()
        cleanName(inline)?.let { return it }
        for (i in labelIndex + 1 until lines.size) {
            cleanName(lines[i])?.let { return it }
        }
        return null
    }

    private fun isContactScreen(text: String): Boolean =
        text.contains("select contact to pay")

    private fun isAmountScreen(text: String): Boolean =
        text.contains("transfer money to") && (text.contains("enter amount or chat") || text.contains("banking name"))

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || node.isPassword) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) collectText(node.getChild(i), out)
    }

    private fun findPhone(lines: List<String>): String? {
        val pattern = Regex("(?<![0-9])(?:\\+91[ -]?)?([6-9][0-9]{9})(?![0-9])")
        for (line in lines) pattern.find(line)?.let { return it.groupValues[1] }
        return null
    }

    private fun cleanName(raw: String): String? {
        val value = raw.replace(Regex("\\s+"), " ").trim(' ', ':', '-')
        if (value.length !in 2..70 || value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        if (listOf("phonepe", "payment", "amount", "continue", "cancel", "upi pin").any { lower.contains(it) }) return null
        return value.takeIf { it.any(Char::isLetter) }
    }



    /** Use the Accessibility-specific overlay type so it can remain visible over PhonePe. */
    private fun showAccessibilityOverlay() {
        if (accessibilityButton != null) return
        val wm = overlayWm ?: return
        val button = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(18, 12, 18, 12)
            elevation = 12f
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 18
            y = 220
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        button.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = params.x; startY = params.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) moved = true
                    if (moved) {
                        params.x = (startX - dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        try { wm.updateViewLayout(button, params) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleMonitoringFromOverlay()
                    true
                }
                else -> true
            }
        }
        try {
            wm.addView(button, params)
            accessibilityButton = button
            accessibilityParams = params
        } catch (_: Exception) {
            accessibilityButton = null
            accessibilityParams = null
        }
    }

    private fun toggleMonitoringFromOverlay() {
        pendingAmountCheck?.let(captureHandler::removeCallbacks)
        pendingAmountCheck = null
        val next = !prefs.getBoolean(KEY_MONITORING, false)
        prefs.edit().clear().putBoolean(KEY_MONITORING, next).apply()
        updateAccessibilityOverlay()
    }

    private fun updateAccessibilityOverlay() {
        val button = accessibilityButton ?: return
        val on = prefs.getBoolean(KEY_MONITORING, false)
        button.text = if (on) "● CAPTURE ON" else "● CAPTURE OFF"
        button.setBackgroundColor(if (on) Color.rgb(22, 140, 72) else Color.rgb(198, 40, 40))
    }

    private fun removeAccessibilityOverlay() {
        try { accessibilityButton?.let { overlayWm?.removeView(it) } } catch (_: Exception) { }
        accessibilityButton = null
        accessibilityParams = null
    }

    override fun onInterrupt() {
        pendingAmountCheck?.let(captureHandler::removeCallbacks)
        pendingAmountCheck = null
    }

    override fun onDestroy() {
        pendingAmountCheck?.let(captureHandler::removeCallbacks)
        pendingAmountCheck = null
        removeAccessibilityOverlay()
        super.onDestroy()
    }

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val KEY_PHONE = "mobile"
        private const val KEY_CONTACT_READY = "contact_ready"
        private const val KEY_NAME = "name"
        private const val KEY_AMOUNT = "amount"
        private const val KEY_MONITORING = "monitoring_enabled"
        private const val AMOUNT_STABLE_DELAY_MS = 800L
        private val CREDENTIAL_TERMS = listOf("upi pin", "enter pin", "enter otp", "verification code", "one time password")
    }
}
