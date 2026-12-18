package com.ninedroid.app.system

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pencatat crash: saat aplikasi tertutup tiba-tiba, penyebabnya disimpan di HP (tanpa dikirim ke mana pun).
 * Saat dibuka lagi, aplikasi menawarkan untuk menyalin atau melaporkannya.
 */
object CrashLog {
    private lateinit var file: File

    fun install(context: Context, version: String) {
        file = File(context.filesDir, "crash/last.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val text = buildString {
                    append("9droid ").append(version).append('\n')
                    append("Waktu: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
                    append("Perangkat: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                        .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                    append("Thread: ").append(thread.name).append("\n\n")
                    append(sw.toString().take(60_000))
                }
                file.parentFile?.mkdirs()
                file.writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pending(): String? = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear() {
        runCatching { file.delete() }
    }

    /** Ringkasan satu baris untuk judul laporan, mis. "IllegalArgumentException di ChatScreen.kt:1250". */
    fun headline(report: String): String {
        val lines = report.lines()
        val ex = lines.firstOrNull { it.contains("Exception") || it.contains("Error") }?.substringBefore(':')?.substringAfterLast('.')?.trim()
            ?: "Crash"
        val at = lines.firstOrNull { it.trim().startsWith("at com.ninedroid") }?.substringAfter('(')?.substringBefore(')')
        return if (at != null) "$ex di $at" else ex
    }
}
