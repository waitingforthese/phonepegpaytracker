package com.mahaesuvidha.upitracker

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CaptureDiagnostics {
    private const val FILE_NAME = "accessibility_diagnostics.log"

    @Synchronized
    fun record(context: Context, message: String) {
        try {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            context.openFileOutput(FILE_NAME, Context.MODE_APPEND).bufferedWriter().use {
                it.append(stamp).append(" | ").append(message).append('\n')
            }
        } catch (_: Exception) { }
    }

    @Synchronized
    fun read(context: Context): String =
        try { context.openFileInput(FILE_NAME).bufferedReader().use { it.readText() } }
        catch (_: Exception) { "No diagnostic logs recorded yet." }

    @Synchronized
    fun clear(context: Context) {
        try { context.deleteFile(FILE_NAME) } catch (_: Exception) { }
        record(context, "LOG CLEARED BY USER")
    }
}
