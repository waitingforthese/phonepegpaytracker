package com.mahaesuvidha.upitracker

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Best-effort, read-only PhonePe UI capture.
 * It never clicks controls or interacts with payment/PIN screens.
 */
class PhonePeCaptureService : AccessibilityService() {

    private val prefs by lazy {
        getSharedPreferences("phonepe_live_capture_pending", MODE_PRIVATE)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() != PHONEPE_PACKAGE) return

        val root = rootInActiveWindow ?: return
        val lines = mutableListOf<String>()
        collectVisibleText(root, lines)

        val normalized = lines
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val allText = normalized.joinToString("\n")
        val lower = allText.lowercase(Locale.ROOT)

        // Never inspect text fields on PIN/OTP screens.
        if (PIN_OTP_TERMS.any { lower.contains(it) }) return

        if (FAILURE_TERMS.any { lower.contains(it) }) {
            clearPending()
            return
        }

        if (SUCCESS_TERMS.any { lower.contains(it) }) {
            // Require the amount to be visible on this success screen too. This avoids
            // accidentally saving an old pending candidate when browsing transaction history.
            val successScreenAmount = extractAmount(normalized)
            saveIfComplete(successScreenAmount)
            return
        }

        // Collect only visible candidate details. No payment is initiated by this service.
        val phone = extractPhone(normalized)
        val amount = extractAmount(normalized)
        val name = extractRecipientName(normalized)

        val editor = prefs.edit()
        if (!phone.isNullOrBlank()) editor.putString(KEY_PHONE, phone)
        if (!name.isNullOrBlank()) editor.putString(KEY_NAME, name)
        if (amount != null && amount > 0L) editor.putLong(KEY_AMOUNT, amount)

        val existingToken = prefs.getString(KEY_TOKEN, null)
        if (existingToken.isNullOrBlank() && (phone != null || name != null || amount != null)) {
            editor.putString(KEY_TOKEN, UUID.randomUUID().toString())
        }
        if (prefs.getLong(KEY_CAPTURED_AT, 0L) == 0L &&
            (phone != null || name != null || amount != null)
        ) {
            editor.putLong(KEY_CAPTURED_AT, System.currentTimeMillis())
        }
        editor.apply()
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        if (node.isPassword) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) {
            collectVisibleText(node.getChild(i), out)
        }
    }

    private fun extractPhone(lines: List<String>): String? {
        val exact = Regex("^(?:\\+91[ -]?)?([6-9][0-9]{9})$")
        val labelled = Regex("(?<![0-9])(?:\\+91[ -]?)?([6-9][0-9]{9})(?![0-9])")
        for (line in lines) {
            val trimmed = line.trim()
            val exactMatch = exact.matchEntire(trimmed)
            if (exactMatch != null) return exactMatch.groupValues[1]
            val lower = trimmed.lowercase(Locale.ROOT)
            if (listOf("mobile", "phone", "number", "pay to", "recipient").any { lower.contains(it) }) {
                val match = labelled.find(trimmed)
                if (match != null) return match.groupValues[1]
            }
        }
        return null
    }

    private fun extractAmount(lines: List<String>): Long? {
        val amountRegex = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        val candidates = linkedSetOf<Long>()
        for (line in lines) {
            val lower = line.lowercase(Locale.ROOT)
            val match = amountRegex.find(line)
            if (match != null && (line.contains("₹") || lower.contains("inr") || lower.contains("rs"))) {
                val value = match.groupValues[1].replace(",", "")
                try {
                    val paise = BigDecimal(value).movePointRight(2).longValueExact()
                    if (paise > 0L) candidates += paise
                } catch (_: Exception) {
                    // Ignore malformed or non-currency text.
                }
            } else if (lower.startsWith("amount")) {
                val number = Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)").find(line)
                if (number != null) {
                    try {
                        val paise = BigDecimal(number.groupValues[1].replace(",", ""))
                            .movePointRight(2).longValueExact()
                        if (paise > 0L) candidates += paise
                    } catch (_: Exception) {
                        // Ignore malformed amount.
                    }
                }
            }
        }
        return candidates.singleOrNull()
    }

    private fun extractRecipientName(lines: List<String>): String? {
        val labels = setOf("to", "pay to", "recipient", "send to", "paying", "paid to")
        for (i in lines.indices) {
            val current = lines[i].trim()
            val lower = current.lowercase(Locale.ROOT).trimEnd(':')
            if (lower in labels && i + 1 < lines.size) {
                val candidate = cleanName(lines[i + 1])
                if (candidate != null) return candidate
            }
            val inline = Regex(
                "(?i)^(?:pay to|send to|recipient|paying|paid to)\\s*[:\\-]?\\s*(.{3,})$"
            ).matchEntire(current)
            if (inline != null) {
                cleanName(inline.groupValues[1])?.let { return it }
            }
        }
        return null
    }

    private fun cleanName(raw: String): String? {
        val value = raw.trim().replace(Regex("\\s+"), " ")
        if (value.length !in 3..70) return null
        if (value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        val blocked = listOf(
            "payment", "amount", "enter", "continue", "cancel", "phonepe",
            "upi pin", "bank account", "available balance", "confirm"
        )
        if (blocked.any { lower.contains(it) }) return null
        if (value.count { it.isLetter() } < 3) return null
        return value
    }

    private fun saveIfComplete(successScreenAmount: Long?) {
        val capturedAt = prefs.getLong(KEY_CAPTURED_AT, 0L)
        val fresh = capturedAt > 0L &&
            System.currentTimeMillis() - capturedAt <= MAX_PENDING_AGE_MS
        val phone = prefs.getString(KEY_PHONE, null)
        val name = prefs.getString(KEY_NAME, null)
        val amount = prefs.getLong(KEY_AMOUNT, 0L)
        val token = prefs.getString(KEY_TOKEN, null)

        if (fresh && !phone.isNullOrBlank() && !name.isNullOrBlank() &&
            amount > 0L && successScreenAmount == amount && !token.isNullOrBlank()
        ) {
            val tx = Transaction(
                person = name,
                phoneNumber = phone,
                amountPaise = amount,
                type = "Debit",
                app = "PhonePe",
                date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
                note = "Live captured after PhonePe success"
            )
            TransactionDb(this).use { db -> db.insertCaptured(tx, token) }
        }
        clearPending()
    }

    private fun clearPending() {
        prefs.edit().clear().apply()
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val KEY_PHONE = "phone"
        private const val KEY_NAME = "name"
        private const val KEY_AMOUNT = "amount_paise"
        private const val KEY_TOKEN = "capture_token"
        private const val KEY_CAPTURED_AT = "captured_at"
        private const val MAX_PENDING_AGE_MS = 15 * 60 * 1000L

        private val SUCCESS_TERMS = listOf(
            "payment successful",
            "paid successfully",
            "transaction successful",
            "payment completed",
            "successfully paid",
            "sent successfully"
        )
        private val FAILURE_TERMS = listOf(
            "payment failed",
            "transaction failed",
            "payment declined",
            "payment cancelled",
            "payment canceled"
        )
        private val PIN_OTP_TERMS = listOf(
            "upi pin", "enter pin", "enter your pin", "enter otp",
            "one time password", "verification code"
        )
    }
}
