package com.ninedroid.app.system

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ninedroid.app.MainActivity
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.R
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.domain.router.KeyAlertSink
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Notifikasi status key router. */
class KeyNotifier(private val context: Context) : KeyAlertSink {

    private val counter = AtomicInteger(100)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Status API key", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Peringatan saat API key error atau health check gagal"
            }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun canNotify(): Boolean {
        val app = context.applicationContext as? NineDroidApplication ?: return false
        if (!app.container.settingsRepository.current.notifyKeyErrors) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    override fun onKeyError(keyAlias: String, providerName: String, reason: String) {
        show("$keyAlias bermasalah", "$providerName · $reason")
    }

    fun show(title: String, text: String) {
        if (!canNotify()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_ROUTER
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_router)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(counter.incrementAndGet(), n)
        } catch (e: SecurityException) {
            // Izin dicabut di tengah jalan — abaikan.
        }
    }

    companion object {
        const val CHANNEL = "key_status"
    }
}

/** Worker health check berkala: menguji semua key dan memberi tahu key yang baru gagal. */
class HealthCheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NineDroidApplication ?: return Result.failure()
        val container = app.container
        val before = container.providerRepository.getKeys().associate { it.id to it.status }
        val results = runCatching { container.routerEngine.testAllKeys() }.getOrElse { return Result.retry() }
        val newlyFailed = results.filter { !it.ok && before[it.keyId] != KeyStatus.ERROR && before[it.keyId] != null }
        when {
            newlyFailed.size == 1 -> newlyFailed.first().let {
                container.keyNotifier.show("${it.keyAlias} gagal health check", "${it.providerName} · ${it.message}")
            }
            newlyFailed.size > 1 -> container.keyNotifier.show(
                "${newlyFailed.size} key gagal health check",
                newlyFailed.joinToString(" · ") { it.keyAlias }
            )
        }
        return Result.success()
    }
}

object HealthScheduler {
    private const val WORK = "ninedroid-health-check"

    fun apply(context: Context, intervalMin: Int) {
        val wm = WorkManager.getInstance(context)
        if (intervalMin <= 0) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<HealthCheckWorker>(intervalMin.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
