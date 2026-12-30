package com.mahaesuvidha.upitracker

import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.ComponentName
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.OutputStreamWriter
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var db: TransactionDb
    private lateinit var listContainer: LinearLayout
    private lateinit var totalsText: TextView
    private lateinit var searchInput: EditText
    private lateinit var appFilter: Spinner
    private lateinit var liveCaptureButton: Button
    private val currency = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
    private val ocrStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val screen = intent?.getStringExtra("screen") ?: return
            val lines = intent.getIntExtra("line_count", 0)
            Toast.makeText(this@MainActivity, "OCR detected: $screen ($lines lines)", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = TransactionDb(this)
        buildScreen()
        refresh()
        val filter = IntentFilter(PhonePeOcrCaptureService.ACTION_OCR_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(ocrStatusReceiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(ocrStatusReceiver, filter)
    }

    override fun onDestroy() {
        try { unregisterReceiver(ocrStatusReceiver) } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized) {
            refresh()
            updateLiveCaptureButton()
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(247, 245, 242))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            setBackgroundColor(Color.rgb(43, 27, 20))
        }
        header.addView(label("MAHA E SUVIDHA", 12, Color.rgb(255, 190, 130), true))
        header.addView(label("UPI Tracker", 27, Color.WHITE, true))
        header.addView(label("Your payments. One clear picture.", 13, Color.rgb(230, 216, 205), false))
        root.addView(header)

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            setBackgroundColor(Color.WHITE)
        }
        summary.addView(label("TRANSACTION SUMMARY", 11, Color.GRAY, true))
        totalsText = label("Credit ₹0.00     Debit ₹0.00", 18, Color.rgb(43, 27, 20), true)
        summary.addView(totalsText)
        root.addView(summary)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
        }
        searchInput = EditText(this).apply {
            hint = "Search name, mobile or date"
            setSingleLine(true)
            textSize = 14f
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(Color.WHITE)
        }
        controls.addView(searchInput, LinearLayout.LayoutParams(-1, dp(48)))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        appFilter = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("All", "PhonePe", "Google Pay", "Other UPI", "Cash", "Bank")
            )
        }
        row.addView(appFilter, LinearLayout.LayoutParams(0, dp(48), 1f))

        val export = Button(this).apply {
            text = "Export CSV"
            setTextColor(Color.rgb(135, 65, 25))
            isAllCaps = false
            setOnClickListener {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/csv"
                    putExtra(Intent.EXTRA_TITLE, "maha_upi_transactions.csv")
                }
                startActivityForResult(intent, 410)
            }
        }
        row.addView(export)
        controls.addView(row)

        liveCaptureButton = Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(43, 112, 83))
            setOnClickListener {
                if (isPhonePeCaptureEnabled()) {
                    Toast.makeText(
                        this@MainActivity,
                        "PhonePe Live Capture is already enabled.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }
        controls.addView(liveCaptureButton, LinearLayout.LayoutParams(-1, dp(48)))
        val ocrButton = Button(this).apply {
            text = "Start PhonePe OCR Prototype"
            isAllCaps = false
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(manager.createScreenCaptureIntent(), 7320)
            }
        }
        controls.addView(ocrButton, LinearLayout.LayoutParams(-1, dp(48)))
        val stopOcr = Button(this).apply {
            text = "Stop OCR Prototype"
            isAllCaps = false
            setOnClickListener {
                stopService(Intent(this@MainActivity, PhonePeOcrCaptureService::class.java))
                Toast.makeText(this@MainActivity, "OCR prototype stopped", Toast.LENGTH_SHORT).show()
            }
        }
        controls.addView(stopOcr, LinearLayout.LayoutParams(-1, dp(44)))
        controls.addView(
            label(
                "Auto-save happens only after a PhonePe success screen and only when name, mobile and amount are all detected.",
                11, Color.DKGRAY, false
            )
        )
        root.addView(controls)

        val scroll = ScrollView(this)
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(90))
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val add = Button(this).apply {
            text = "+  Add transaction"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(224, 105, 31))
            setOnClickListener { showAddDialog() }
        }
        val bottom = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(10))
            setBackgroundColor(Color.WHITE)
        }
        bottom.addView(add, FrameLayout.LayoutParams(-1, dp(52)))
        root.addView(bottom)
        setContentView(root)
        updateLiveCaptureButton()

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        appFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { refresh() }
        }
    }

    private fun isPhonePeCaptureEnabled(): Boolean {
        val expected = ComponentName(this, PhonePeCaptureService::class.java)
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabledServices.split(':').any { flattened ->
            ComponentName.unflattenFromString(flattened.trim()) == expected
        }
    }

    private fun updateLiveCaptureButton() {
        if (!::liveCaptureButton.isInitialized) return

        val enabled = isPhonePeCaptureEnabled()
        liveCaptureButton.text = if (enabled) {
            "✓ PhonePe Live Capture Active"
        } else {
            "Enable PhonePe Live Capture"
        }
        liveCaptureButton.setBackgroundColor(
            if (enabled) Color.rgb(35, 125, 78) else Color.rgb(43, 112, 83)
        )
    }

    private fun showAddDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        fun field(hintText: String): EditText = EditText(this).apply {
            hint = hintText
            textSize = 15f
            setSingleLine(true)
        }

        val person = field("Person / business name")
        val phone = field("Mobile number (optional)").apply {
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        val amount = field("Amount (₹)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val type = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Debit", "Credit"))
        }
        val app = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("PhonePe", "Google Pay", "Other UPI", "Cash", "Bank"))
        }

        val dateValue = TextView(this).apply {
            text = "Date: ${today()}"
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(12))
        }
        var selectedDate = today()
        dateValue.setOnClickListener {
            val cal = Calendar.getInstance()
            DatePickerDialog(this, { _, y, m, d ->
                selectedDate = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d)
                dateValue.text = "Date: $selectedDate"
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }

        val note = field("Note (optional)")
        form.addView(person)
        form.addView(phone)
        form.addView(amount)
        form.addView(label("Transaction type", 12, Color.GRAY, true))
        form.addView(type)
        form.addView(label("Payment source", 12, Color.GRAY, true))
        form.addView(app)
        form.addView(dateValue)
        form.addView(note)

        val dialog = AlertDialog.Builder(this)
            .setTitle("New transaction")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = person.text.toString().trim()
                val mobile = phone.text.toString().filter { it.isDigit() }.takeLast(10)
                val rawAmount = amount.text.toString().trim()
                val paise = try { BigDecimal(rawAmount).movePointRight(2).longValueExact() } catch (_: Exception) { -1L }

                if (name.isBlank()) {
                    person.error = "Enter a name"
                    return@setOnClickListener
                }
                if (mobile.isNotBlank() && !mobile.matches(Regex("[6-9][0-9]{9}"))) {
                    phone.error = "Enter a valid 10-digit mobile number"
                    return@setOnClickListener
                }
                if (paise <= 0) {
                    amount.error = "Enter a valid amount"
                    return@setOnClickListener
                }

                val result = db.insert(
                    Transaction(
                        person = name,
                        phoneNumber = mobile,
                        amountPaise = paise,
                        type = type.selectedItem.toString(),
                        app = app.selectedItem.toString(),
                        date = selectedDate,
                        note = note.text.toString().trim()
                    )
                )
                if (result > 0) {
                    dialog.dismiss()
                    refresh()
                    Toast.makeText(this, "Transaction saved", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Could not save transaction", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun refresh() {
        if (!::listContainer.isInitialized) return
        val selected = if (::appFilter.isInitialized) appFilter.selectedItem?.toString() ?: "All" else "All"
        val transactions = db.all(searchInput.text.toString().trim(), selected)
        val totals = db.totals()
        totalsText.text = "Credit  ${money(totals.first)}     Debit  ${money(totals.second)}"
        listContainer.removeAllViews()

        if (transactions.isEmpty()) {
            val empty = label("No transactions yet.\nTap ‘Add transaction’ to record your first payment.", 15, Color.GRAY, false)
            empty.gravity = Gravity.CENTER
            empty.setPadding(dp(20), dp(40), dp(20), dp(40))
            listContainer.addView(empty)
        }

        transactions.forEach { tx ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundColor(Color.WHITE)
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(label(tx.person, 16, Color.rgb(43, 27, 20), true))
            details.addView(label("Mobile: ${tx.phoneNumber.ifBlank { "Not Available" }}", 12, Color.DKGRAY, false))
            details.addView(label("${tx.app}  •  ${tx.date}", 12, Color.GRAY, false))
            top.addView(details, LinearLayout.LayoutParams(0, -2, 1f))

            val isCredit = tx.type == "Credit"
            top.addView(label(
                (if (isCredit) "+ " else "− ") + money(tx.amountPaise),
                16,
                if (isCredit) Color.rgb(31, 137, 87) else Color.rgb(190, 65, 54),
                true
            ))
            card.addView(top)

            card.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Transaction details")
                    .setMessage(
                        "Name: ${tx.person}\nMobile: ${tx.phoneNumber.ifBlank { "Not Available" }}\n" +
                            "${tx.type}: ${money(tx.amountPaise)}\n${tx.app}\n${tx.date}\n${tx.note}"
                    )
                    .setNegativeButton("Close", null)
                    .setNeutralButton("Delete") { _, _ ->
                        db.delete(tx.id)
                        refresh()
                        Toast.makeText(this, "Transaction deleted", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }

            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.bottomMargin = dp(9)
            listContainer.addView(card, lp)
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)

    if (requestCode == 7320) {
        if (resultCode == RESULT_OK && data != null) {
            Toast.makeText(
                this,
                "Screen capture permission received. Starting OCR...",
                Toast.LENGTH_LONG
            ).show()

            val serviceIntent = Intent(
                this,
                PhonePeOcrCaptureService::class.java
            ).apply {
                putExtra(
                    PhonePeOcrCaptureService.EXTRA_RESULT_CODE,
                    resultCode
                )
                putExtra(
                    PhonePeOcrCaptureService.EXTRA_DATA,
                    data
                )
            }

            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "OCR service start failed: ${e.javaClass.simpleName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            Toast.makeText(
                this,
                "Screen capture permission was not granted. Result=$resultCode",
                Toast.LENGTH_LONG
            ).show()
        }
    } else if (requestCode == 410 && resultCode == RESULT_OK) {
        data?.data?.let { exportCsv(it) }
    }
}

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun money(paise: Long): String = currency.format(paise / 100.0)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun label(text: String, size: Int, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }
    private fun exportCsv(uri: Uri) {
    try {
        contentResolver.openOutputStream(uri)?.use { stream ->
            OutputStreamWriter(stream, Charsets.UTF_8).use { writer ->

                writer.write("Date,Name,Mobile No,Type,Amount,Payment Source,Note\n")

                db.all().asReversed().forEach { tx ->

                    val cols = listOf(
                        tx.date,
                        tx.person,
                        tx.phoneNumber,
                        tx.type,
                        BigDecimal(tx.amountPaise)
                            .movePointLeft(2)
                            .toPlainString(),
                        tx.app,
                        tx.note
                    )

                    writer.write(
                        cols.joinToString(",") {
                            "\"${it.replace("\"", "\"\"")}\""
                        } + "\n"
                    )
                }
            }
        }

        Toast.makeText(this, "CSV exported", Toast.LENGTH_LONG).show()

    } catch (e: Exception) {
        Toast.makeText(
            this,
            "Export failed: ${e.localizedMessage}",
            Toast.LENGTH_LONG
        ).show()
    }
}
}
