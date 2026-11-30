package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.RoutingLogDao
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.RoutingEvent
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.atomic.AtomicInteger

class RoutingLogRepository(private val dao: RoutingLogDao) {

    private val insertCounter = AtomicInteger(0)

    fun recent(limit: Int = 200): Flow<List<RoutingLogEntity>> = dao.observeRecent(limit)

    suspend fun log(
        event: RoutingEvent,
        message: String,
        groupId: String? = null,
        keyId: String? = null,
        keyAlias: String? = null,
        providerName: String? = null,
        httpCode: Int? = null,
        latencyMs: Long = 0L
    ) {
        dao.insert(
            RoutingLogEntity(
                groupId = groupId,
                keyId = keyId,
                keyAlias = keyAlias,
                providerName = providerName,
                event = event,
                httpCode = httpCode,
                message = message.take(500),
                latencyMs = latencyMs
            )
        )
        if (insertCounter.incrementAndGet() % 50 == 0) dao.trim(MAX_LOGS)
    }

    suspend fun clear() = dao.clear()

    companion object {
        private const val MAX_LOGS = 1000
    }
}
