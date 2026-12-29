package com.mahaesuvidha.upitracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class TransactionDb(context: Context) :
    SQLiteOpenHelper(context, "maha_upi_tracker.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                person TEXT NOT NULL,
                amount_paise INTEGER NOT NULL,
                type TEXT NOT NULL,
                app TEXT NOT NULL,
                date TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                phone_number TEXT NOT NULL DEFAULT '',
                capture_token TEXT UNIQUE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_transactions_date ON transactions(date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE transactions ADD COLUMN phone_number TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE transactions ADD COLUMN capture_token TEXT")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_transactions_capture_token ON transactions(capture_token)")
        }
    }

    fun insert(tx: Transaction): Long {
        val values = ContentValues().apply {
            put("person", tx.person)
            put("amount_paise", tx.amountPaise)
            put("type", tx.type)
            put("app", tx.app)
            put("date", tx.date)
            put("note", tx.note)
            put("phone_number", tx.phoneNumber)
        }
        return writableDatabase.insert("transactions", null, values)
    }

    /** Inserts one captured payment once. Repeated accessibility events reuse the same token. */
    fun insertCaptured(tx: Transaction, captureToken: String): Long {
        val values = ContentValues().apply {
            put("person", tx.person)
            put("amount_paise", tx.amountPaise)
            put("type", "Debit")
            put("app", "PhonePe")
            put("date", tx.date)
            put("note", "Captured after PhonePe success screen")
            put("phone_number", tx.phoneNumber)
            put("capture_token", captureToken)
        }
        return writableDatabase.insertWithOnConflict(
            "transactions", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    fun all(search: String = "", app: String = "All"): List<Transaction> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (search.isNotBlank()) {
            clauses += "(person LIKE ? OR phone_number LIKE ? OR note LIKE ? OR date LIKE ?)"
            repeat(4) { args += "%$search%" }
        }
        if (app != "All") {
            clauses += "app = ?"
            args += app
        }
        val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")
        val result = mutableListOf<Transaction>()
        readableDatabase.rawQuery(
            "SELECT id,person,amount_paise,type,app,date,note,phone_number " +
                "FROM transactions$where ORDER BY date DESC, id DESC",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                result += Transaction(
                    id = c.getLong(0),
                    person = c.getString(1),
                    amountPaise = c.getLong(2),
                    type = c.getString(3),
                    app = c.getString(4),
                    date = c.getString(5),
                    note = c.getString(6),
                    phoneNumber = c.getString(7)
                )
            }
        }
        return result
    }

    fun delete(id: Long): Int =
        writableDatabase.delete("transactions", "id=?", arrayOf(id.toString()))

    fun totals(): Pair<Long, Long> {
        var income = 0L
        var expense = 0L
        readableDatabase.rawQuery(
            "SELECT type, COALESCE(SUM(amount_paise),0) FROM transactions GROUP BY type",
            null
        ).use { c ->
            while (c.moveToNext()) {
                if (c.getString(0) == "Credit") income = c.getLong(1)
                else expense = c.getLong(1)
            }
        }
        return income to expense
    }
}
