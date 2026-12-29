//
// Android app prototype to fetch PhonePe and Google Pay transaction history.
// This is a self‑contained example that you can copy into a new Android Studio project.
//
// MainActivity.kt
//

package com.example.phonepe.gpayhistory

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.ArrayList
import java.util.List

// Data class representing a single transaction
data class Transaction(
    val name: String,
    val amount: String,
    val source: String // "PhonePe" or "GooglePay"
)

// Adapter for the RecyclerView
class TransactionAdapter(
    private val transactions: List<Transaction>,
    private val onItemClick: (Transaction) -> Unit
) : androidx.recyclerview.widget.RecyclerView.Adapter<TransactionAdapter.ViewHolder>() {

    internal class ViewHolder(view: androidx.view.View) :
        androidx.recyclerview.widget.RecyclerView.ViewHolder(view) {
        val tvName: android.widget.TextView = view.findViewById(R.id.tvName)
        val tvAmount: android.widget.TextView = view.findViewById(R.id.tvAmount)
    }

    override fun onCreateViewHolder(parent: androidx.view.ViewGroup, viewType: Int): ViewHolder {
        val view = androidx.layoutinflater.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_transaction, parent, false)
        return ViewHolder(view)
    }

    override fun getItemCount(): Int = transactions.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val tx = transactions[position]
        holder.tvName.text = tx.name
        holder.tvAmount.text = tx.amount
        holder.itemView.setOnClickListener { onItemClick(tx) }
    }
}

// ---------------------------------------------------
// MainActivity – orchestrates fetching history and showing it
// ---------------------------------------------------
class MainActivity : AppCompatActivity() {

    private lateinit var rvTransactions: RecyclerView
    private lateinit var adapter: TransactionAdapter
    private val allTransactions = mutableListOf<Transaction>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rvTransactions = findViewById(R.id.rvTransactions)
        rvTransactions.layoutManager = LinearLayoutManager(this)
        adapter = TransactionAdapter(allTransactions) { tx ->
            // Handle click, e.g., show details dialog
            Toast.makeText(this, "Clicked: ${tx.name} – ${tx.amount}", Toast.LENGTH_SHORT).show()
        }
        rvTransactions.adapter = adapter

        // Request PhonePe & Google Pay transaction history
        fetchPhonePeHistory()
        fetchGooglePayHistory()
    }

    // ---- PhonePe ----
    private fun fetchPhonePeHistory() {
        // PhonePe does not expose a public API for transaction history from a third‑party app.
        // The typical approach is to launch the PhonePe app’s “Passbook”/“Transaction History”
        // intent and capture the result via onActivityResult.  The data returned is limited to
        // what the app shares via an Intent.
        val phonePeIntent = Intent("com.phonepe.android.action.VIEW_TRANSACTIONS")
        phonePeIntent.setPackage("com.phonepe.app") // Package name may vary by version
        if (phonePeIntent.resolveActivity(getPackageManager()) != null) {
            startActivityForResult(phonePeIntent, 1) // request code 1
        } else {
            Log.w("MainActivity", "PhonePe activity not found on device")
            Toast.makeText(this, "PhonePe not installed", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Google Pay ----
    private fun fetchGooglePayHistory() {
        // Google Pay can share a “payment summary” intent, but full history is not publicly
        // accessible.  We launch the “Transaction History” activity if present.
        val gpayIntent = Intent("com.google.android.payments.ui.VIEW_TRANSACTIONS")
        gpayIntent.setPackage("com.google.android.apps.wallet") // Package name may differ
        if (gpayIntent.resolveActivity(getPackageManager()) != null) {
            startActivityForResult(gpayIntent, 2) // request code 2
        } else {
            Log.w("MainActivity", "Google Pay activity not found on device")
            Toast.makeText(this, "Google Pay not installed", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------
    // onActivityResult – parse the intents returned by the payment apps
    // ---------------------------------------------------
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when {
            requestCode == 1 -> { // PhonePe
                if (resultCode == RESULT_OK && data != null) {
                    // Expected extras: "transactions" as a ParcelableArrayList or JSON string
                    // Here we illustrate a simple extraction pattern.
                    val txList = data.getStringArrayListExtra("transactions")
                    txList?.forEach { txJson ->
                        // In a real app you would parse JSON → Transaction(name, amount)
                        // For demo we add a dummy object.
                        allTransactions.add(Transaction(name = "PhonePe Tx", amount = "₹100", source = "PhonePe"))
                    }
                    adapter.notifyDataSetChanged()
                    Toast.makeText(this, "PhonePe history loaded", Toast.LENGTH_SHORT).show()
                }
            }
            requestCode == 2 -> { // Google Pay
                if (resultCode == RESULT_OK && data != null) {
                    // Similar handling for Google Pay extras.
                    val txList = data.getStringArrayListExtra("transactions")
                    txList?.forEach { _ ->
                        allTransactions.add(Transaction(name = "GPay Tx", amount = "₹250", source = "GooglePay"))
                    }
                    adapter.notifyDataSetChanged()
                    Toast.makeText(this, "GPay history loaded", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

// AndroidManifest.xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.phonepe.gpayhistory">

    <!-- Required to support older Android versions -->
    <uses-sdk
        android:minSdkVersion="21"
        android:targetSdkVersion="33" />

    <!-- Permissions if you need to read call logs or SMS (optional) -->
    <uses-permission android:name="android.permission.READ_SMS" />
    <uses-permission android:name="android.permission.READ_CALL_LOG" />

    <application
        android:allowBackup="true"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:theme="@style/Theme.PhonePeGooglePayHistory">

        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <!-- Optional: filter to launch PhonePe transaction view (if you want a shortcut) -->
        <intent-filter>
            <action android:name="com.phonepe.android.action.VIEW_TRANSACTIONS" />
            <category android:name="android.intent.category.DEFAULT" />
            <data android:scheme="phonepe" />
        </intent-filter>

        <!-- Optional: filter to launch Google Pay transaction view -->
        <intent-filter>
            <action android:name="com.google.android.payments.ui.VIEW_TRANSACTIONS" />
            <category android:name="android.intent.category.DEFAULT" />
            <data android:scheme="gpay" />
        </intent-filter>

    </application>

</manifest>

// Layout files (res/layout/activity_main.xml)
<?xml version="1.0" encoding="utf-8"?>
<androidx.constraintlayout.widget.ConstraintLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

    <androidx.recyclerview.widget.RecyclerView
        android:id="@+id/rvTransactions"
        android:layout_width="0dp"
        android:layout_height="0dp"
        app:layout_constraintBottom_toBottomOf="parent"
        app:layout_constraintTop_toTopOf="parent"
        app:layout_constraintStart_toStartOf="parent"
        app:layout_constraintEnd_toEndOf="parent" />

</androidx.constraintlayout.widget.ConstraintLayout>

// Layout for each transaction item (res/layout/item_transaction.xml)
<?xml version="1.0" encoding="utf-8"?>
<layout xmlns:android="http://schemas.android.com/apk/res/android">
    <data class TransactionItem />

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="horizontal"
        android:padding="8dp">

        <TextView
            android:id="@+id/tvName"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            android:text="Transaction"
            android:textSize="16sp" />

        <TextView
            android:id="@+id/tvAmount"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginStart="8dp"
            android:text="₹0"
            android:textSize="16sp" />

    </LinearLayout>
</layout>
