package com.ninedroid.app.domain.router

import com.ninedroid.app.data.local.dao.ApiKeyDao
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.data.repository.RoutingLogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Health & Cooldown Manager: menghitung durasi cooldown dan secara periodik
 * mengembalikan key berstatus COOLDOWN menjadi ACTIVE setelah timer habis.
 */
class CooldownTracker(
    private val apiKeyDao: ApiKeyDao,
    private val logs: RoutingLogRepository,
    private val scope: CoroutineScope
) {
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                runCatching { sweep() }
                delay(SWEEP_INTERVAL_MS)
            }
        }
    }

    suspend fun sweep() {
        val now = System.currentTimeMillis()
        val expired = apiKeyDao.getExpiredCooldowns(now)
        if (expired.isEmpty()) return
        apiKeyDao.reactivateExpired(now)
        expired.forEach {
            logs.log(
                event = RoutingEvent.RECOVERED,
                message = "Cooldown selesai, key kembali ACTIVE",
                keyId = it.id,
                keyAlias = it.alias
            )
        }
    }

    /**
     * Menentukan status baru & waktu cooldown berdasarkan jenis kegagalan.
     * @return Pair(status, cooldownUntilMillis)
     */
    fun decide(failure: Failure, currentFailures: Int, groupCooldownSec: Int): Pair<KeyStatus, Long> {
        val now = System.currentTimeMillis()
        return when (failure.kind) {
            FailureKind.RATE_LIMIT -> {
                val sec = (failure.retryAfterSeconds ?: groupCooldownSec.toLong()).coerceIn(5, 3600)
                KeyStatus.COOLDOWN to now + sec * 1000
            }
            FailureKind.AUTH -> KeyStatus.ERROR to 0L
            FailureKind.QUOTA -> KeyStatus.ERROR to 0L
            FailureKind.SERVER, FailureKind.NETWORK -> {
                // Backoff eksponensial ringan: 15s, 30s, 60s ... maks 5 menit.
                if (currentFailures + 1 >= 2) {
                    val sec = (15L shl (currentFailures - 1).coerceIn(0, 4)).coerceAtMost(300)
                    KeyStatus.COOLDOWN to now + sec * 1000
                } else {
                    KeyStatus.ACTIVE to 0L
                }
            }
            FailureKind.BAD_REQUEST, FailureKind.UNKNOWN -> KeyStatus.ACTIVE to 0L
        }
    }

    companion object {
        private const val SWEEP_INTERVAL_MS = 3_000L
    }
}
