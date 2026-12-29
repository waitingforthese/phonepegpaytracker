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
 * Read-only, best-effort PhonePe capture.
 *
 * It does not click buttons, initiate payments, read password fields,
 * or interact with UPI PIN/OTP screens.
 *
 * The successful receipt is the authority for the saved amount.
 * A previously typed amount is NOT used to reject the receipt amount.
 */
class PhonePeCaptureService : AccessibilityService() {

    private val prefs by lazy {
        getSharedPreferences("phonepe_live_capture_pending", MODE_PRIVATE)
    }

    private fun diagnostic(message: String) {
        // Diagnostics contain statuses only, never visible text or personal data.
        val p = getSharedPreferences(DIAG_PREFS, MODE_PRIVATE)
        val previous = p.getString(KEY_DIAG_LOG, "") ?: ""
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val lines = (previous.lines() + "$stamp  $message").filter { it.isNotBlank() }.takeLast(40)
        p.edit().putString(KEY_DIAG_LOG, lines.joinToString("\\n")).apply()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        diagnostic("SERVICE CONNECTED: Android started the accessibility service")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val sourcePackage = event.packageName?.toString().orEmpty()
        if (sourcePackage != PHONEPE_PACKAGE) {
            // Proves that the service is receiving Android accessibility events,
            // without recording which other app generated them.
            diagnostic("Non-PhonePe accessibility event received")
            return
        }

        diagnostic("PHONEPE EVENT RECEIVED: type=${event.eventType}")
        val root = rootInActiveWindow
        if (root == null) {
            diagnostic("PhonePe event but active window content unavailable")
            return
        }
        val lines = mutableListOf<String>()
        collectVisibleText(root, lines)

        val normalized = lines
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
            .distinct()

        diagnostic("PhonePe readable text nodes=${normalized.size}")
        if (normalized.isEmpty()) {
            diagnostic("PhonePe window has no readable text nodes")
            return
        }

        val allText = normalized.joinToString("\n")
        val lower = allText.lowercase(Locale.ROOT)

        // Do not inspect or process credential-entry screens.
        if (PIN_OTP_TERMS.any { lower.contains(it) }) {
            diagnostic("Credential screen skipped")
            return
        }

        if (FAILURE_TERMS.any { lower.contains(it) }) {
            diagnostic("Payment failure/cancel detected; pending cleared")
            clearPending()
            return
        }

        if (SUCCESS_TERMS.any { lower.contains(it) }) {
            // On the receipt, the displayed paid amount is authoritative.
            // This deliberately ignores an earlier amount typed on the composer
            // (which may be stale or belong to a different payment attempt).
            val receiptAmount = extractReceiptAmount(normalized)
            val receiptName = extractHeaderName(normalized)
                ?: extractRecipientName(normalized)
            val maskedSuffix = extractMaskedPhoneSuffix(normalized)

            diagnostic(
                "SUCCESS phrase detected; amountFound=${receiptAmount != null}; " +
                    "nameFound=${!receiptName.isNullOrBlank()}; maskedPhoneFound=${!maskedSuffix.isNullOrBlank()}"
            )
            saveSuccessfulReceipt(receiptAmount, receiptName, maskedSuffix)
            return
        }

        // Capture visible recipient details before the user completes payment.
        val phone = extractPhone(normalized)
        val name = extractHeaderName(normalized) ?: extractRecipientName(normalized)
        val amount = extractComposerAmount(normalized)

        val hasCandidate = !phone.isNullOrBlank() || !name.isNullOrBlank() || amount != null
        diagnostic(
            "Pre-payment scan: phoneFound=${!phone.isNullOrBlank()}; " +
                "nameFound=${!name.isNullOrBlank()}; amountFound=${amount != null}"
        )
        if (!hasCandidate) return

        val editor = prefs.edit()
        if (!phone.isNullOrBlank()) editor.putString(KEY_PHONE, phone)
        if (!name.isNullOrBlank()) editor.putString(KEY_NAME, name)
        // Keep composer amount only for diagnostics/context. It is not used
        // as the final saved amount; the successful receipt controls that.
        if (amount != null && amount > 0L) editor.putLong(KEY_TYPED_AMOUNT, amount)

        if (prefs.getString(KEY_TOKEN, null).isNullOrBlank()) {
            editor.putString(KEY_TOKEN, UUID.randomUUID().toString())
        }
        if (prefs.getLong(KEY_CAPTURED_AT, 0L) == 0L) {
            editor.putLong(KEY_CAPTURED_AT, System.currentTimeMillis())
        }
        editor.apply()
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || node.isPassword) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) {
            collectVisibleText(node.getChild(i), out)
        }
    }

    private fun extractPhone(lines: List<String>): String? {
        val exact = Regex("^(?:\\+91[ -]?)?([6-9][0-9]{9})$")
        val embedded = Regex("(?<![0-9])(?:\\+91[ -]?)?([6-9][0-9]{9})(?![0-9])")

        for (line in lines) {
            val value = line.trim()
            exact.matchEntire(value)?.let { return it.groupValues[1] }

            // A complete number may appear in a contact card without a label.
            if (value.matches(Regex("[+0-9() -]{10,18}"))) {
                embedded.find(value)?.let { return it.groupValues[1] }
            }

            val lower = value.lowercase(Locale.ROOT)
            if (PHONE_LABELS.any { lower.contains(it) }) {
                embedded.find(value)?.let { return it.groupValues[1] }
            }
        }
        return null
    }

    /**
     * The receipt may show only +91 ••••• •9899.
     * Return the visible final four digits for matching against the full
     * number captured on the preceding recipient/contact screen.
     */
    private fun extractMaskedPhoneSuffix(lines: List<String>): String? {
        val masked = Regex("(?i)(?:\\+91\\s*)?[•*xX.\\s-]{2,}([0-9]{4})")
        for (line in lines) {
            masked.find(line)?.let { return it.groupValues[1] }
        }
        return null
    }

    /**
     * PhonePe's header/receipt layout commonly places the recipient name
     * immediately before a masked +91 phone line.
     */
    private fun extractHeaderName(lines: List<String>): String? {
        val maskedPhoneLine = Regex("(?i).*(?:\\+91)?.*[•*xX].*[0-9]{2,4}.*")
        for (i in lines.indices) {
            if (maskedPhoneLine.matches(lines[i].trim()) && i > 0) {
                cleanName(lines[i - 1])?.let { return it }
            }
        }
        return null
    }

    private fun extractComposerAmount(lines: List<String>): Long? {
        // This is only a candidate from the pre-payment screen.
        // Do not require it to equal the receipt amount.
        val amountRegex = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (line in lines) {
            val match = amountRegex.find(line) ?: continue
            val value = match.groupValues[1].replace(",", "")
            parsePaise(value)?.let { if (it > 0L) return it }
        }
        return null
    }

    private fun extractReceiptAmount(lines: List<String>): Long? {
        // Prefer the first currency amount in the successful receipt's visible
        // text order. This avoids treating a later advertisement amount as the
        // transaction amount. The receipt screenshot places the paid amount
        // above the ad area.
        val amountRegex = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (line in lines) {
            val match = amountRegex.find(line) ?: continue
            val value = match.groupValues[1].replace(",", "")
            parsePaise(value)?.let { if (it > 0L) return it }
        }
        return null
    }

    private fun parsePaise(value: String): Long? {
        return try {
            BigDecimal(value).movePointRight(2).longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    private fun extractRecipientName(lines: List<String>): String? {
        val labels = setOf("to", "pay to", "recipient", "send to", "paying", "paid to")
        for (i in lines.indices) {
            val current = lines[i].trim()
            val lower = current.lowercase(Locale.ROOT).trimEnd(':')
            if (lower in labels && i + 1 < lines.size) {
                cleanName(lines[i + 1])?.let { return it }
            }

            val inline = Regex(
                "(?i)^(?:pay to|send to|recipient|paying|paid to)\\s*[:\\-]?\\s*(.{3,})$"
            ).matchEntire(current)
            if (inline != null) {
                cleanName(inline.groupValues[1])?.let { return it }
            }

            // PhonePe may label the legal/bank account holder name this way.
            val bankingName = Regex("(?i)^banking name\\s*:\\s*(.{3,})$")
                .matchEntire(current)
            if (bankingName != null) {
                cleanName(bankingName.groupValues[1])?.let { return it }
            }
        }
        return null
    }

    private fun cleanName(raw: String): String? {
        val value = raw.trim().replace(Regex("\\s+"), " ").trim(':', '-', ' ')
        if (value.length !in 3..70) return null
        if (value.any { it.isDigit() }) return null
        val lower = value.lowercase(Locale.ROOT)
        val blocked = listOf(
            "payment", "amount", "enter", "continue", "cancel", "phonepe",
            "upi pin", "bank account", "available balance", "confirm",
            "payment successful", "view details", "share receipt", "split expense"
        )
        if (blocked.any { lower.contains(it) }) return null
        if (value.count { it.isLetter() } < 3) return null
        return value
    }

    private fun saveSuccessfulReceipt(
        receiptAmount: Long?,
        receiptName: String?,
        maskedSuffix: String?
    ) {
        val capturedAt = prefs.getLong(KEY_CAPTURED_AT, 0L)
        val fresh = capturedAt > 0L &&
            System.currentTimeMillis() - capturedAt <= MAX_PENDING_AGE_MS

        val pendingPhone = prefs.getString(KEY_PHONE, null)
        val pendingName = prefs.getString(KEY_NAME, null)
        val token = prefs.getString(KEY_TOKEN, null)

        val finalName = receiptName ?: pendingName
        val phoneMatchesReceipt = maskedSuffix.isNullOrBlank() ||
            (!pendingPhone.isNullOrBlank() && pendingPhone.endsWith(maskedSuffix))

        diagnostic(
            "Save validation: fresh=$fresh; phoneFound=${!pendingPhone.isNullOrBlank()}; " +
                "nameFound=${!finalName.isNullOrBlank()}; suffixMatch=$phoneMatchesReceipt; " +
                "receiptAmountValid=${receiptAmount != null && receiptAmount > 0L}; tokenFound=${!token.isNullOrBlank()}"
        )

        if (fresh &&
            !pendingPhone.isNullOrBlank() &&
            !finalName.isNullOrBlank() &&
            phoneMatchesReceipt &&
            receiptAmount != null && receiptAmount > 0L &&
            !token.isNullOrBlank()
        ) {
            val tx = Transaction(
                person = finalName,
                phoneNumber = pendingPhone,
                amountPaise = receiptAmount,
                type = "Debit",
                app = "PhonePe",
                date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
                note = "Live captured from PhonePe successful receipt"
            )
            val rowId = TransactionDb(this).use { db -> db.insertCaptured(tx, token) }
            diagnostic("DATABASE INSERT RESULT: rowId=$rowId (0 means duplicate token or insert ignored)")
        } else {
            diagnostic("SAVE BLOCKED: validation condition failed")
        }

        // Always clear this attempt after a success receipt so old details
        // cannot be reused for a later payment.
        clearPending()
    }

    private fun clearPending() {
        prefs.edit().clear().apply()
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        const val DIAG_PREFS = "phonepe_capture_diagnostics"
        const val KEY_DIAG_LOG = "diagnostic_log"
        private const val KEY_PHONE = "phone"
        private const val KEY_NAME = "name"
        private const val KEY_TYPED_AMOUNT = "typed_amount_paise"
        private const val KEY_TOKEN = "capture_token"
        private const val KEY_CAPTURED_AT = "captured_at"
        private const val MAX_PENDING_AGE_MS = 15 * 60 * 1000L

        private val PHONE_LABELS = listOf("mobile", "phone", "number", "pay to", "recipient")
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
