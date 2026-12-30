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
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit()
            .putLong(KEY_LAST_HEARTBEAT, System.currentTimeMillis())
            .apply()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit()
            .putLong(KEY_LAST_HEARTBEAT, System.currentTimeMillis()).apply()
        if (event == null || event.packageName?.toString() != PHONEPE_PACKAGE) return
        val root = rootInActiveWindow ?: return
        val lines = mutableListOf<String>()
        collectText(root, lines)
        val clean = lines.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        val allText = clean.joinToString(" ").lowercase(Locale.ROOT)

        // The third/receipt/result screen is intentionally ignored in its entirety.
        if (THIRD_SCREEN_TERMS.any { allText.contains(it) }) return
        // Never inspect or retain credentials.
        if (CREDENTIAL_TERMS.any { allText.contains(it) }) return

        val phone = findPhone(clean)
        val name = findName(clean)
        val amount = findAmount(clean)

        // Screen 1: cache only name/mobile. Screen 2: add amount and save once.
        if (!phone.isNullOrBlank()) prefs.edit().putString(KEY_PHONE, phone).apply()
        if (!name.isNullOrBlank()) prefs.edit().putString(KEY_NAME, name).apply()
        if (amount != null && amount > 0L) {
            val savedPhone = prefs.getString(KEY_PHONE, null).orEmpty()
            val savedName = prefs.getString(KEY_NAME, null).orEmpty()
            if (savedPhone.matches(Regex("[6-9][0-9]{9}")) && savedName.isNotBlank()) {
                val token = "${savedPhone}_${savedName}_${amount}"
                if (prefs.getString(KEY_LAST_TOKEN, "") != token) {
                    val inserted = TransactionDb(this).use { it.insert(savedPhone, savedName, amount) }
                    if (inserted > 0) prefs.edit().putString(KEY_LAST_TOKEN, token).apply()
                }
                prefs.edit().remove(KEY_PHONE).remove(KEY_NAME).apply()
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
        // Search-result/contact layouts usually place a name close to its mobile number.
        val phoneIndexes = lines.indices.filter { findPhone(listOf(lines[it])) != null }
        for (phoneIndex in phoneIndexes) {
            for (distance in 1..3) {
                val index = phoneIndex - distance
                if (index >= 0) cleanName(lines[index])?.let { return it }
            }
            for (distance in 1..2) {
                val index = phoneIndex + distance
                if (index < lines.size) cleanName(lines[index])?.let { return it }
            }
        }
        val labels = listOf("pay to", "send to", "recipient", "banking name", "to:", "contact:")
        for (i in lines.indices) {
            val line = lines[i].trim()
            val lower = line.lowercase(Locale.ROOT)
            val label = labels.firstOrNull { lower.startsWith(it) } ?: continue
            cleanName(line.removePrefix(label).trim(' ', ':', '-'))?.let { return it }
            if (i + 1 < lines.size) cleanName(lines[i + 1])?.let { return it }
        }
        return null
    }

    private fun cleanName(raw: String): String? {
        val value = raw.replace(Regex("\\s+"), " ").trim(' ', ':', '-')
        if (value.length !in 2..70 || value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        val blocked = listOf("phonepe", "payment", "amount", "continue", "cancel", "successful",
            "failed", "upi pin", "all contacts", "search", "recent", "contacts", "see all",
            "enter mobile", "mobile number", "scan any", "bank account", "history")
        if (blocked.any { lower == it || lower.contains(it) }) return null
        return value.takeIf { it.any(Char::isLetter) }
    }

    private fun findAmount(lines: List<String>): Long? {
        val currency = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (line in lines) {
            currency.find(line)?.groupValues?.get(1)?.replace(",", "")?.let { value ->
                try { return BigDecimal(value).movePointRight(2).longValueExact() } catch (_: Exception) { }
            }
        }
        return null
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val KEY_PHONE = "mobile"
        private const val KEY_NAME = "name"
        private const val KEY_LAST_TOKEN = "last_saved_token"
        private const val STATUS_PREFS = "capture_service_status"
        private const val KEY_LAST_HEARTBEAT = "last_heartbeat_ms"
        private val THIRD_SCREEN_TERMS = listOf("payment successful", "payment failed", "transaction successful", "payment completed", "paid successfully", "payment declined", "payment cancelled", "payment canceled", "view receipt", "share receipt")
        private val CREDENTIAL_TERMS = listOf("upi pin", "enter pin", "enter otp", "verification code", "one time password")
    }
}
