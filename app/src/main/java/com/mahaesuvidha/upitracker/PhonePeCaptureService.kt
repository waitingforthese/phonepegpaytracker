package com.mahaesuvidha.upitracker

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.math.BigDecimal
import java.util.Locale

/** Read-only capture from PhonePe's first two pre-payment screens. */
class PhonePeCaptureService : AccessibilityService() {
    private val prefs by lazy { getSharedPreferences("capture_session", MODE_PRIVATE) }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() != PHONEPE_PACKAGE) return
        val root = rootInActiveWindow ?: return
        val lines = mutableListOf<String>()
        collectText(root, lines)
        val clean = lines.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        val allText = clean.joinToString(" ").lowercase(Locale.ROOT)

        // Do not read or retain credential-entry screens.
        if (CREDENTIAL_TERMS.any { allText.contains(it) }) return

        when {
            isContactScreen(allText) -> captureContactScreen(clean)
            isAmountScreen(allText) -> captureAmountScreen(clean)
            // All other PhonePe screens, including the later result screen, are ignored.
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

    /** Screen 2: Transfer Money to. Save only when banking name, amount and cached phone exist. */
    private fun captureAmountScreen(lines: List<String>) {
        if (!prefs.getBoolean(KEY_CONTACT_READY, false)) return
        val phone = prefs.getString(KEY_PHONE, null).orEmpty()
        if (!phone.matches(Regex("[6-9][0-9]{9}"))) return

        val bankingName = findBankingNameWithValueIndex(lines) ?: return
        // Start searching strictly AFTER the Banking Name VALUE node, not merely
        // after the "Banking name:" label. This prevents a currency value above
        // or alongside the name label from being selected accidentally.
        val amount = findAmountBelowBankingName(lines, bankingName.valueIndex) ?: return
        if (amount <= 0L) return

        // One save per Screen-1 -> Screen-2 session. Clearing the session prevents
        // repeated accessibility events from inserting the same screen repeatedly.
        val inserted = TransactionDb(this).use { it.insert(phone, bankingName.value, amount) }
        if (inserted > 0) {
            prefs.edit().clear().apply()
        }
    }

    private fun isContactScreen(text: String): Boolean =
        text.contains("select contact to pay")

    private fun isAmountScreen(text: String): Boolean =
        text.contains("transfer money to") && text.contains("banking name")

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

    /** Find the Banking Name and the Accessibility text index containing its value. */
    private data class BankingNameValue(val name: String, val valueIndex: Int)

    private fun findBankingNameWithValueIndex(lines: List<String>): BankingNameValue? {
        val labelIndex = lines.indexOfFirst { line ->
            Regex("^banking\\s*name\\s*:?\\s*.*$", RegexOption.IGNORE_CASE).matches(line.trim())
        }
        if (labelIndex < 0) return null

        val label = lines[labelIndex].trim()
        val inline = Regex("^banking\\s*name\\s*:?\\s*(.*)$", RegexOption.IGNORE_CASE)
            .find(label)?.groupValues?.get(1).orEmpty()
        cleanName(inline)?.let { return BankingNameValue(it, labelIndex) }

        for (i in (labelIndex + 1) until lines.size) {
            val candidate = cleanName(lines[i]) ?: continue
            return BankingNameValue(candidate, i)
        }
        return null
    }

    /**
     * Find the first currency amount after the Banking Name value, not anywhere
     * else on the screen. This uses Accessibility node traversal order as the
     * best available positional signal; it is not a pixel-coordinate guarantee.
     */
    private fun findAmountBelowBankingName(lines: List<String>, labelIndex: Int): Long? {
        val currency = Regex("(?:₹\\s*|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (i in (labelIndex + 1) until lines.size) {
            val value = currency.find(lines[i])?.groupValues?.get(1)?.replace(",", "") ?: continue
            try {
                val amount = BigDecimal(value).movePointRight(2).longValueExact()
                if (amount > 0L) return amount
            } catch (_: Exception) { /* continue to next text node */ }
        }
        return null
    }

    private fun cleanName(raw: String): String? {
        val value = raw.replace(Regex("\\s+"), " ").trim(' ', ':', '-')
        if (value.length !in 2..70 || value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        if (listOf("phonepe", "payment", "amount", "continue", "cancel", "upi pin").any { lower.contains(it) }) return null
        return value.takeIf { it.any(Char::isLetter) }
    }


    override fun onInterrupt() = Unit

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val KEY_PHONE = "mobile"
        private const val KEY_CONTACT_READY = "contact_ready"
        private const val KEY_NAME = "name"
        private const val KEY_AMOUNT = "amount"
        private val CREDENTIAL_TERMS = listOf("upi pin", "enter pin", "enter otp", "verification code", "one time password")
    }
}
