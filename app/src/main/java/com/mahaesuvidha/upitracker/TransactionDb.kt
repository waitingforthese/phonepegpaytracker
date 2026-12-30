package com.mahaesuvidha.upitracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Stores exactly the three requested data fields. SQLite rowid is internal. */
class TransactionDb(context: Context) : SQLiteOpenHelper(context, "maha_upi_tracker.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE transactions (mobile_number TEXT NOT NULL, name TEXT NOT NULL, amount_paise INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Reset the previous schema so the new database contains only the three requested fields.
        db.execSQL("DROP TABLE IF EXISTS transactions")
        onCreate(db)
    }

    fun insert(mobile: String, name: String, amountPaise: Long): Long {
        val values = ContentValues().apply {
            put("mobile_number", mobile)
            put("name", name)
            put("amount_paise", amountPaise)
        }
        return writableDatabase.insert("transactions", null, values)
    }

    fun all(): List<Transaction> {
        val items = mutableListOf<Transaction>()
        readableDatabase.rawQuery(
            "SELECT rowid, mobile_number, name, amount_paise FROM transactions ORDER BY rowid DESC", null
        ).use { c ->
            while (c.moveToNext()) items += Transaction(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
        }
        return items
    }

    fun delete(rowId: Long) {
        writableDatabase.delete("transactions", "rowid=?", arrayOf(rowId.toString()))
    }
}
