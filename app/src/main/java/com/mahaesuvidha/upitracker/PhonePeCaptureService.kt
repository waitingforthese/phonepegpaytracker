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

        findAmountInInputBox(root)?.let { amount ->
            prefs.edit().putLong(KEY_AMOUNT, amount).apply()
        }

        val amount = prefs.getLong(KEY_AMOUNT, 0L)
        if (amount <= 0L) return

        val bankingName = findBankingName(lines) ?: return
        val inserted = TransactionDb(this).use { it.insert(phone, bankingName, amount) }
        if (inserted > 0L) {
            // End this capture session. Accessibility service itself stays enabled
            // so the next PhonePe transaction can be captured without Settings.
            prefs.edit().clear().apply()
        }
    }

    private fun findAmountInInputBox(root: AccessibilityNodeInfo): Long? {
        val candidates = mutableListOf<String>()
        collectAmountInputTexts(root, candidates)
        val currency = Regex("(?:₹\\s*|\\bINR\\s*|\\bRs\\.?\\s*)?([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (candidate in candidates) {
            val match = currency.find(candidate) ?: continue
            val raw = match.groupValues[1].replace(",", "")
            try {
                val amount = BigDecimal(raw).movePointRight(2).longValueExact()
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
