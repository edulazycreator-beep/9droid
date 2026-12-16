package com.ninedroid.app.system

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ninedroid.app.MainActivity
import com.ninedroid.app.R

/** Status apakah UI aplikasi sedang terlihat (diisi MainActivity). */
object AppVisibility {
    @Volatile
    var foreground: Boolean = false
}

/**
 * Foreground service selama agent bekerja, supaya tugas panjang (mis. menunggu build 7 menit)
 * tidak dihentikan Android saat pengguna pindah aplikasi. Menampilkan progres di notifikasi.
 */
class AgentRunService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // Tombol "Hentikan" di notifikasi: hentikan pekerjaan agent.
            runCatching { onCancel?.invoke() }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Agent bekerja"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Memproses…"
        ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, PROGRESS_ID, progress(this, title, text), type) }
            .onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL_PROGRESS = "agent_progress"
        private const val CHANNEL_DONE = "agent_done"
        private const val PROGRESS_ID = 4201
        private const val DONE_ID = 4202
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val ACTION_STOP = "com.ninedroid.app.STOP_AGENT_SERVICE"
        private const val ACTION_CANCEL = "com.ninedroid.app.CANCEL_AGENT_RUN"

        /** Dipanggil saat pengguna menekan "Hentikan" di notifikasi progres. */
        @Volatile
        var onCancel: (() -> Unit)? = null

        @Volatile
        private var running = false
        @Volatile
        private var lastTitle = ""
        @Volatile
        private var lastUpdate = 0L

        /** Jumlah pekerjaan agent di HP yang sedang berjalan (beberapa chat bisa bekerja bersamaan). */
        private val active = java.util.concurrent.atomic.AtomicInteger(0)

        fun start(context: Context, title: String, text: String) {
            val n = active.incrementAndGet()
            if (n > 1) {
                lastTitle = "$n agent bekerja bersamaan"
                if (running && canNotify(context)) {
                    runCatching { NotificationManagerCompat.from(context).notify(PROGRESS_ID, progress(context, lastTitle, text)) }
                    return
                }
            } else lastTitle = title
            val intent = Intent(context, AgentRunService::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_TEXT, text)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
                running = true
            }
        }

        /** Perbarui teks progres (dibatasi ±1x per detik). */
        fun update(context: Context, text: String) {
            if (!running) return
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 1_000) return
            lastUpdate = now
            if (!canNotify(context)) return
            runCatching { NotificationManagerCompat.from(context).notify(PROGRESS_ID, progress(context, lastTitle, text)) }
        }

        fun stop(context: Context) {
            val left = active.decrementAndGet().coerceAtLeast(0)
            if (left > 0) {
                // Masih ada pekerjaan lain: notifikasi progres tetap, judulnya diperbarui.
                lastTitle = if (left == 1) "Agent bekerja" else "$left agent bekerja bersamaan"
                lastUpdate = 0
                update(context, "Satu tugas selesai")
                return
            }
            active.set(0)
            if (!running) return
            running = false
            runCatching { context.startService(Intent(context, AgentRunService::class.java).setAction(ACTION_STOP)) }
            runCatching { NotificationManagerCompat.from(context).cancel(PROGRESS_ID) }
        }

        /** Notifikasi "selesai" bila pengguna sedang tidak membuka aplikasi. */
        fun notifyDone(context: Context, title: String, text: String) {
            if (AppVisibility.foreground || !canNotify(context)) return
            ensureChannels(context)
            val n = NotificationCompat.Builder(context, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_stat_router)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(DONE_ID, n) }
        }

        /**
         * Notifikasi untuk satu chat (selesai / butuh izin / bertanya) — tiap chat punya notifikasinya sendiri
         * dan mengetuknya langsung membuka chat tersebut.
         */
        fun notifyChat(context: Context, sessionId: String, title: String, text: String, attention: Boolean = false) {
            if (!canNotify(context)) return
            ensureChannels(context)
            val open = PendingIntent.getActivity(
                context, sessionId.hashCode(),
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse("ninedroid://chat/$sessionId"), context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(context, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_stat_router)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(if (attention) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(5_000 + (sessionId.hashCode() and 0xFFF), n) }
        }

        fun notifyDone(context: Context, sessionId: String, title: String, text: String) = notifyChat(context, sessionId, title, text)

        fun notifyAttention(context: Context, sessionId: String, title: String, text: String) =
            notifyChat(context, sessionId, title, text, attention = true)

        private fun progress(context: Context, title: String, text: String) =
            NotificationCompat.Builder(context, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_stat_router)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setProgress(0, 0, true)
                .setContentIntent(openApp(context))
                .addAction(0, "Lihat", openApp(context))
                .addAction(0, "Hentikan", PendingIntent.getService(
                    context, 8, Intent(context, AgentRunService::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ))
                .build()

        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 7,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "Agent sedang bekerja", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progres tugas agent yang berjalan di latar belakang"
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Agent selesai", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Pemberitahuan saat tugas agent selesai"
                }
            )
        }
    }
}
