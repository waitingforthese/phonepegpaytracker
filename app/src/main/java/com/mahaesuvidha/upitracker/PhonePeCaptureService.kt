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
 * Three-screen PhonePe capture:
 * 1) Recipient/contact screen: full mobile + optional visible recipient name.
 * 2) Transfer composer: Banking name + entered amount.
 * 3) Green Payment Successful receipt: final amount verification and one DB insert.
 *
 * Read-only: does not click, initiate payments, or inspect PIN/OTP/password fields.
 */
class PhonePeCaptureService : AccessibilityService() {

    private val cache by lazy {
        getSharedPreferences(CACHE_PREFS, MODE_PRIVATE)
    }

    private val diagnostics by lazy {
        getSharedPreferences(DIAG_PREFS, MODE_PRIVATE)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        log("SERVICE CONNECTED")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() != PHONEPE_PACKAGE) return

        // PhonePe may dispatch content-change events while rootInActiveWindow
        // is temporarily null. Try the active accessibility window, then the
        // event source as a fallback instead of dropping the event immediately.
        val root = try {
            rootInActiveWindow
                ?: windows.firstOrNull { it.isActive }?.root
                ?: event.source
        } catch (_: Exception) {
            event.source
        }

        if (root == null) {
            log("PhonePe event: no accessible root/source; eventType=${event.eventType}")
            return
        }

        val lines = mutableListOf<String>()
        collectVisibleText(root, lines)
        val screen = lines.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }.distinct()
        if (screen.isEmpty()) {
            log("PhonePe event: no readable nodes")
            return
        }

        val text = screen.joinToString("\n")
        val lower = text.lowercase(Locale.ROOT)

        // Credential screens are never parsed or cached.
        if (PIN_OTP_TERMS.any { lower.contains(it) }) {
            log("Credential screen ignored")
            return
        }

        // Screen 3: only a positive success receipt can trigger a database write.
        if (SUCCESS_TERMS.any { lower.contains(it) }) {
            handleSuccessScreen(screen)
            return
        }

        if (FAILURE_TERMS.any { lower.contains(it) }) {
            clearSession("Payment failed/cancelled; cache cleared")
            return
        }

        // Screen 1: recipient/contact screen. A full mobile number is the anchor.
        val phone = extractPhone(screen)
        if (!phone.isNullOrBlank()) {
            val currentPhone = cache.getString(KEY_PHONE, null)
            val startedAt = cache.getLong(KEY_STARTED_AT, 0L)
            val expired = startedAt == 0L || System.currentTimeMillis() - startedAt > SESSION_TTL_MS
            val newRecipient = !currentPhone.isNullOrBlank() && currentPhone != phone
            if (expired || newRecipient) clearSession("New recipient session")
            val recipientName = extractNameNearPhone(screen, phone)
                ?: extractLabeledRecipientName(screen)
            cache.edit()
                .putString(KEY_PHONE, phone)
                .putString(KEY_RECIPIENT_NAME, recipientName ?: cache.getString(KEY_RECIPIENT_NAME, null))
                .putLong(KEY_STARTED_AT, if (cache.getLong(KEY_STARTED_AT, 0L) == 0L) System.currentTimeMillis() else cache.getLong(KEY_STARTED_AT, 0L))
                .putString(KEY_SESSION_ID, cache.getString(KEY_SESSION_ID, null) ?: UUID.randomUUID().toString())
                .apply()
            log("SCREEN 1 recipient: phone=true; name=${!recipientName.isNullOrBlank()}")
        }

        // Screen 2: banking-name/amount composer. Store these only in the same
        // short-lived session anchored by Screen 1.
        val bankingName = extractBankingName(screen)
        val composerAmount = extractComposerAmount(screen)
        val hasSession = !cache.getString(KEY_PHONE, null).isNullOrBlank() &&
            cache.getLong(KEY_STARTED_AT, 0L) > 0L &&
            System.currentTimeMillis() - cache.getLong(KEY_STARTED_AT, 0L) <= SESSION_TTL_MS

        if (hasSession && (!bankingName.isNullOrBlank() || composerAmount != null)) {
            val editor = cache.edit()
            if (!bankingName.isNullOrBlank()) editor.putString(KEY_BANKING_NAME, bankingName)
            if (composerAmount != null && composerAmount > 0L) editor.putLong(KEY_COMPOSER_AMOUNT, composerAmount)
            editor.apply()
            log("SCREEN 2 composer: bankingName=${!bankingName.isNullOrBlank()}; amount=${composerAmount != null}")
        }
    }

    private fun handleSuccessScreen(lines: List<String>) {
        val now = System.currentTimeMillis()
        val startedAt = cache.getLong(KEY_STARTED_AT, 0L)
        val fresh = startedAt > 0L && now - startedAt <= SESSION_TTL_MS

        val phone = cache.getString(KEY_PHONE, null)
        val recipientName = cache.getString(KEY_RECIPIENT_NAME, null)
        val bankingName = cache.getString(KEY_BANKING_NAME, null)
        val composerAmount: Long? = if (cache.contains(KEY_COMPOSER_AMOUNT)) cache.getLong(KEY_COMPOSER_AMOUNT, 0L) else null
        val receiptAmount = extractAmount(lines)
        val receiptSuffix = extractMaskedPhoneSuffix(lines)
        val finalName = bankingName?.takeIf { it.isNotBlank() } ?: recipientName
        val phoneMatches = receiptSuffix.isNullOrBlank() ||
            (!phone.isNullOrBlank() && phone.endsWith(receiptSuffix))
        val amountMatches = composerAmount != null && receiptAmount != null && composerAmount == receiptAmount
        val sessionId = cache.getString(KEY_SESSION_ID, null)

        log("SCREEN 3 success: fresh=$fresh; phone=${!phone.isNullOrBlank()}; name=${!finalName.isNullOrBlank()}; composerAmount=${composerAmount != null}; receiptAmount=${receiptAmount != null}; amountMatch=$amountMatches; phoneMatch=$phoneMatches")

        if (!fresh || phone.isNullOrBlank() || finalName.isNullOrBlank() ||
            composerAmount == null || receiptAmount == null || !amountMatches ||
            !phoneMatches || sessionId.isNullOrBlank()
        ) {
            log("SAVE BLOCKED: three-screen verification incomplete")
            clearSession("Success receipt did not pass validation; cache cleared")
            return
        }

        val tx = Transaction(
            person = finalName,
            phoneNumber = phone,
            amountPaise = receiptAmount,
            type = "Debit",
            app = "PhonePe",
            date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
            note = if (!bankingName.isNullOrBlank()) "Recipient: ${recipientName.orEmpty()}; Banking name: $bankingName; 3-screen live capture" else "3-screen PhonePe live capture"
        )
        try {
            val rowId = TransactionDb(this).use { it.insertCaptured(tx, sessionId) }
            if (rowId > 0L) log("CAPTURE SAVED: rowId=$rowId; cache cleared")
            else log("DATABASE INSERT IGNORED: duplicate session token")
        } catch (e: Exception) {
            log("DATABASE SAVE ERROR: ${e.javaClass.simpleName}")
        } finally {
            clearSession("Session finished")
        }
    }

    private fun extractPhone(lines: List<String>): String? {
        val pattern = Regex("(?<!\\d)(?:\\+91[\\s-]?)?([6-9]\\d{9})(?!\\d)")
        for (line in lines) pattern.find(line)?.let { return it.groupValues[1] }
        return null
    }

    private fun extractNameNearPhone(lines: List<String>, phone: String): String? {
        val index = lines.indexOfFirst { it.contains(phone) }
        if (index < 0) return null
        for (i in (index - 1).coerceAtLeast(0) downTo 0) {
            val candidate = cleanName(lines[i]) ?: continue
            if (candidate.lowercase(Locale.ROOT) !in NON_NAME_LABELS) return candidate
        }
        return null
    }

    private fun extractLabeledRecipientName(lines: List<String>): String? {
        val labels = listOf("recipient", "pay to", "send to", "contact name")
        for (i in lines.indices) {
            val lower = lines[i].lowercase(Locale.ROOT).trim().trimEnd(':')
            if (lower in labels && i + 1 < lines.size) cleanName(lines[i + 1])?.let { return it }
        }
        return null
    }

    private fun extractBankingName(lines: List<String>): String? {
        for (i in lines.indices) {
            val line = lines[i].trim()
            val inline = Regex("(?i)^banking\\s+name\\s*:\\s*(.+)$").matchEntire(line)
            if (inline != null) cleanName(inline.groupValues[1])?.let { return it }
            if (line.equals("Banking name:", true) || line.equals("Banking name", true)) {
                if (i + 1 < lines.size) cleanName(lines[i + 1])?.let { return it }
            }
            if (line.startsWith("Transfer Money to", true) && i + 1 < lines.size) {
                val next = lines[i + 1]
                val embedded = Regex("(?i)Banking\\s+name\\s*:\\s*(.+)").find(next)
                if (embedded != null) cleanName(embedded.groupValues[1])?.let { return it }
                if (next.startsWith("Banking name", true) && i + 2 < lines.size) {
                    cleanName(lines[i + 2])?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractComposerAmount(lines: List<String>): Long? {
        // On the transfer composer, old chat/payment bubbles can contain older
        // rupee amounts above the current amount field. The current entry is
        // normally the last currency value in the visible text order.
        val currency = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        val values = mutableListOf<Long>()
        for (line in lines) {
            currency.findAll(line).forEach { match ->
                parsePaise(match.groupValues[1].replace(",", ""))?.let { if (it > 0L) values += it }
            }
        }
        return values.lastOrNull()
    }

    private fun extractAmount(lines: List<String>): Long? {
        val currency = Regex("(?:₹|\\bINR\\s*|\\bRs\\.?\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        for (line in lines) {
            val match = currency.find(line) ?: continue
            parsePaise(match.groupValues[1].replace(",", ""))?.let { if (it > 0L) return it }
        }
        return null
    }

    private fun extractMaskedPhoneSuffix(lines: List<String>): String? {
        val masked = Regex("(?i)(?:\\+91\\s*)?[•*xX.\\s-]{2,}([0-9]{4})")
        for (line in lines) masked.find(line)?.let { return it.groupValues[1] }
        return null
    }

    private fun parsePaise(value: String): Long? = try {
        BigDecimal(value).movePointRight(2).longValueExact()
    } catch (_: Exception) { null }

    private fun cleanName(raw: String): String? {
        val value = raw.trim().replace(Regex("\\s+"), " ").trim(':', '-', ' ')
        if (value.length !in 3..70 || value.any { it.isDigit() } || value.count { it.isLetter() } < 3) return null
        val lower = value.lowercase(Locale.ROOT)
        if (NON_NAME_LABELS.any { lower == it || lower.contains(it) }) return null
        return value
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || node.isPassword) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) collectVisibleText(node.getChild(i), out)
    }

    private fun clearSession(reason: String) {
        cache.edit().clear().apply()
        log("CACHE CLEARED: $reason")
    }

    private fun log(message: String) {
        val old = diagnostics.getString(KEY_DIAG_LOG, "") ?: ""
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val lines = (old.split('\n').filter { it.isNotBlank() } + "$stamp  $message").takeLast(50)
        diagnostics.edit().putString(KEY_DIAG_LOG, lines.joinToString("\n")).apply()
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val PHONEPE_PACKAGE = "com.phonepe.app"
        private const val CACHE_PREFS = "phonepe_three_screen_cache"
        private const val DIAG_PREFS = "phonepe_capture_diagnostics"
        private const val KEY_DIAG_LOG = "diagnostic_log"
        private const val KEY_PHONE = "phone"
        private const val KEY_RECIPIENT_NAME = "recipient_name"
        private const val KEY_BANKING_NAME = "banking_name"
        private const val KEY_COMPOSER_AMOUNT = "composer_amount_paise"
        private const val KEY_STARTED_AT = "session_started_at"
        private const val KEY_SESSION_ID = "session_id"
        private const val SESSION_TTL_MS = 5 * 60 * 1000L

        private val NON_NAME_LABELS = listOf(
            "contacts", "payment", "amount", "enter amount", "transfer money to",
            "banking name", "phonepe", "upi", "pay", "continue", "cancel",
            "payment successful", "view details", "share receipt", "split expense"
        )
        private val SUCCESS_TERMS = listOf("payment successful", "paid successfully", "transaction successful")
        private val FAILURE_TERMS = listOf("payment failed", "transaction failed", "payment declined", "payment cancelled", "payment canceled")
        private val PIN_OTP_TERMS = listOf("upi pin", "enter pin", "enter your pin", "enter otp", "one time password", "verification code")
    }
}
