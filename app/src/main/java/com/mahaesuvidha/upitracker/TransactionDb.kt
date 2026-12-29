package com.mahaesuvidha.upitracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class TransactionDb(context: Context) : SQLiteOpenHelper(context, "maha_upi_tracker.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE transactions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person TEXT NOT NULL,
            amount_paise INTEGER NOT NULL,
            type TEXT NOT NULL,
            app TEXT NOT NULL,
            date TEXT NOT NULL,
            note TEXT NOT NULL DEFAULT ''
        )""".trimIndent())
        db.execSQL("CREATE INDEX idx_transactions_date ON transactions(date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun insert(tx: Transaction): Long {
        val values = ContentValues().apply {
            put("person", tx.person); put("amount_paise", tx.amountPaise)
            put("type", tx.type); put("app", tx.app); put("date", tx.date); put("note", tx.note)
        }
        return writableDatabase.insert("transactions", null, values)
    }

    fun all(search: String = "", app: String = "All"): List<Transaction> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (search.isNotBlank()) { clauses += "(person LIKE ? OR note LIKE ? OR date LIKE ?)"; repeat(3) { args += "%$search%" } }
        if (app != "All") { clauses += "app = ?"; args += app }
        val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")
        val result = mutableListOf<Transaction>()
        readableDatabase.rawQuery("SELECT id,person,amount_paise,type,app,date,note FROM transactions$where ORDER BY date DESC, id DESC", args.toTypedArray()).use { c ->
            while (c.moveToNext()) result += Transaction(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6))
        }
        return result
    }

    fun delete(id: Long): Int = writableDatabase.delete("transactions", "id=?", arrayOf(id.toString()))

    fun totals(): Pair<Long, Long> {
        var income = 0L; var expense = 0L
        readableDatabase.rawQuery("SELECT type, COALESCE(SUM(amount_paise),0) FROM transactions GROUP BY type", null).use { c ->
            while (c.moveToNext()) if (c.getString(0) == "Credit") income = c.getLong(1) else expense = c.getLong(1)
        }
        return income to expense
    }
}
