package com.mahaesuvidha.upitracker

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.math.BigDecimal
import java.util.Locale

/** Read-only capture from PhonePe's first two transaction screens. */
class PhonePeCaptureService : AccessibilityService() {
    private val prefs by lazy { getSharedPreferences("capture_session", MODE_PRIVATE) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CaptureDiagnostics.record(this, "SERVICE_CONNECTED: Android called onServiceConnected()")
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit()
            .putLong(KEY_LAST_HEARTBEAT, System.currentTimeMillis())
            .apply()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() != PHONEPE_PACKAGE) return

        // Once a record is saved, ignore all further PhonePe content until a new
        // first-screen search result is detected. This ends the capture session
        // without disabling Android's Accessibility service itself.
        val root = rootInActiveWindow ?: return
        val lines = mutableListOf<String>()
        collectText(root, lines)
        val clean = lines.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return

        val allText = clean.joinToString(" ").lowercase(Locale.ROOT)
        if (THIRD_SCREEN_TERMS.any { allText.contains(it) }) return
        if (CREDENTIAL_TERMS.any { allText.contains(it) }) return

        val phone = findPhone(clean)
        val isFirstScreen = FIRST_SCREEN_TERMS.any { allText.contains(it) } && !phone.isNullOrBlank()
        val sessionActive = prefs.getBoolean(KEY_SESSION_ACTIVE, false)

        if (!sessionActive) {
            if (!isFirstScreen) return
            prefs.edit()
                .putBoolean(KEY_SESSION_ACTIVE, true)
                .putString(KEY_PHONE, phone)
                .remove(KEY_NAME)
                .apply()
        } else if (!phone.isNullOrBlank()) {
            prefs.edit().putString(KEY_PHONE, phone).apply()
        }

        val name = findName(clean)
        val amount = findAmount(clean)
        if (!name.isNullOrBlank()) prefs.edit().putString(KEY_NAME, name).apply()

        if (amount != null && amount > 0L) {
            val savedPhone = prefs.getString(KEY_PHONE, null).orEmpty()
            val savedName = prefs.getString(KEY_NAME, null).orEmpty()
            if (savedPhone.matches(Regex("[6-9][0-9]{9}")) && savedName.isNotBlank()) {
                val inserted = TransactionDb(this).use { it.insert(savedPhone, savedName, amount) }
                if (inserted > 0) {
                    // End the session immediately after successful local save.
                    prefs.edit()
                        .putBoolean(KEY_SESSION_ACTIVE, false)
                        .remove(KEY_PHONE)
                        .remove(KEY_NAME)
                        .apply()
                }
            }
        }
    }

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

    private fun findName(lines: List<String>): String? {
        // Zone 2 has priority: parse the beneficiary name after the explicit label.
        for (i in lines.indices) {
            val line = lines[i].replace(Regex("\\s+"), " ").trim()
            val match = Regex("(?i)banking\\s*name\\s*:\\s*(.*)$").find(line)
            if (match != null) {
                val parts = mutableListOf<String>()
                match.groupValues[1].trim().takeIf { it.isNotBlank() }?.let(parts::add)
                // PhonePe wraps long beneficiary names, e.g. "... JAGTAP" + "PATIL".
                var j = i + 1
                while (j < lines.size && parts.size < 3 && isNameContinuation(lines[j])) {
                    parts.add(lines[j].trim())
                    j++
                }
                cleanName(parts.joinToString(" "))?.let { return it }
            }
        }

        // Zone 1: the result row is the last occurrence of the searched mobile number.
        val phoneIndexes = lines.indices.filter { findPhone(listOf(lines[it])) != null }
        for (phoneIndex in phoneIndexes.asReversed()) {
            for (distance in 1..4) {
                val index = phoneIndex - distance
                if (index >= 0) cleanName(lines[index])?.let { return it }
            }
            for (distance in 1..2) {
                val index = phoneIndex + distance
                if (index < lines.size) cleanName(lines[index])?.let { return it }
            }
        }
        return null
    }

    private fun isNameContinuation(raw: String): Boolean {
        val value = raw.replace(Regex("\\s+"), " ").trim()
        if (value.isBlank() || value.length > 45 || value.any { it.isDigit() }) return false
        val lower = value.lowercase(Locale.ROOT)
        if (listOf("upi", "transfer money", "pay", "₹", "rs.", "amount", "banking name").any { lower.contains(it) }) return false
        return value.any(Char::isLetter)
    }

    private fun cleanName(raw: String): String? {
        val value = raw.replace(Regex("\\s+"), " ").trim(' ', ':', '-')
        if (value.length !in 2..70 || value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        val blocked = listOf("phonepe", "payment", "amount", "continue", "cancel", "successful",
            "failed", "upi pin", "all contacts", "search", "recent", "contacts", "see all",
            "enter mobile", "mobile number", "scan any", "bank account", "history",
            "select contact to pay", "new mobile number", "transfer money to", "pay",
            "send", "request", "upi", "verified")
        if (blocked.any { lower == it || lower.contains(it) }) return null
        return value.takeIf { it.any(Char::isLetter) }
    }

    private fun findAmount(lines: List<String>): Long? {
        val currency = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        // PhonePe transfer page can also show older ₹1 chat/payment cards above.
        // The current amount-entry field is lower on the screen, so select the
        // last currency value in Accessibility traversal order, not the first.
        val candidates = mutableListOf<Long>()
        for (line in lines) {
            currency.findAll(line).forEach { match ->
                val value = match.groupValues[1].replace(",", "")
                try {
                    BigDecimal(value).movePointRight(2).longValueExact()
                        .takeIf { it > 0L }?.let(candidates::add)
                } catch (_: Exception) { }
            }
        }
        return candidates.lastOrNull()
    }

    override fun onInterrupt() {
        CaptureDiagnostics.record(this, "SERVICE_INTERRUPTED: Android called onInterrupt()")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        CaptureDiagnostics.record(this, "SERVICE_UNBOUND: Android called onUnbind()")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        CaptureDiagnostics.record(this, "SERVICE_DESTROYED: Android called onDestroy()")
        super.onDestroy()
    }

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val KEY_PHONE = "mobile"
        private const val KEY_NAME = "name"
        private const val KEY_LAST_TOKEN = "last_saved_token"
        private const val KEY_SESSION_ACTIVE = "capture_session_active"
        private val FIRST_SCREEN_TERMS = listOf("select contact to pay", "new mobile number")
        private const val STATUS_PREFS = "capture_service_status"
        private const val KEY_LAST_HEARTBEAT = "last_heartbeat_ms"
        private val THIRD_SCREEN_TERMS = listOf("payment successful", "payment failed", "transaction successful", "payment completed", "paid successfully", "payment declined", "payment cancelled", "payment canceled", "view receipt", "share receipt")
        private val CREDENTIAL_TERMS = listOf("upi pin", "enter pin", "enter otp", "verification code", "one time password")
    }
}
