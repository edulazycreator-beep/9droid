package com.ninedroid.app.domain.router

import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.local.dao.ApiKeyDao
import com.ninedroid.app.data.local.dao.ProviderDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.data.model.WireFormat
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.RoutingLogRepository
import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.domain.llm.KeyTestResult
import com.ninedroid.app.domain.llm.LlmMessage
import com.ninedroid.app.domain.llm.LlmRequest
import com.ninedroid.app.domain.llm.ResolvedEndpoint
import com.ninedroid.app.domain.llm.StreamEvent
import com.ninedroid.app.domain.llm.StreamingLlmClient
import com.ninedroid.app.domain.pricing.PricingCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class Candidate(val key: ApiKeyEntity, val provider: ProviderEntity)

data class RouteInfo(
    val keyId: String,
    val keyAlias: String,
    val providerName: String,
    val model: String,
    val attempt: Int
)

data class RoutedResult(
    val route: RouteInfo,
    val promptTokens: Int,
    val completionTokens: Int,
    val latencyMs: Long,
    val costMicros: Long = 0L
)

/** Penerima peringatan saat key berubah menjadi ERROR (notifikasi). */
fun interface KeyAlertSink {
    fun onKeyError(keyAlias: String, providerName: String, reason: String)
}

class AllRoutesFailedException(message: String, val failures: List<String>) : IOException(message)

/**
 * 9Router-style engine: memilih key berdasarkan strategi (Round-Robin / Priority / Least-Used),
 * melakukan auto-fallback saat 429/401/402/5xx/timeout, dan memperbarui status kesehatan key.
 */
class ApiRouterEngine(
    private val providerDao: ProviderDao,
    private val apiKeyDao: ApiKeyDao,
    private val groupDao: RouterGroupDao,
    private val vault: KeyVault,
    private val client: StreamingLlmClient,
    private val logs: RoutingLogRepository,
    private val cooldown: CooldownTracker,
    /** Dibaca tiap request: izinkan fallback lintas provider. */
    private val crossProviderFallback: () -> Boolean = { false },
    /** Grup cadangan (mis. "Umum"): dipinjam bila semua key di grup agent gagal/habis. */
    private val fallbackGroupId: () -> String? = { null },
    /** "Utamakan yang tercepat": semua grup diurutkan menurut latensi terukur. */
    private val preferFast: () -> Boolean = { false }
) {
    private val roundRobin = ConcurrentHashMap<String, AtomicInteger>()

    /** Diset oleh AppContainer untuk notifikasi key ERROR. */
    @Volatile
    var alertSink: KeyAlertSink? = null

    interface Listener {
        fun onAttempt(route: RouteInfo) {}
        fun onFallback(from: RouteInfo, reason: String) {}
        suspend fun onEvent(event: StreamEvent)
    }

    /** Menghasilkan daftar kandidat berurutan sesuai strategi group. */
    enum class Kind { CHAT, IMAGE }

    fun candidateModel(c: Candidate): String = Clean.token(
        c.key.modelOverride?.takeIf { it.isNotBlank() }
            ?: c.provider.defaultModel.ifBlank { c.provider.type.defaultModel }
    )

    /** Ada key model gambar (OpenAI-compatible) yang bisa dipakai? */
    suspend fun hasImageModel(): Boolean = orderedCandidates(null, Kind.IMAGE).second.isNotEmpty()

    suspend fun orderedCandidates(groupId: String?, kind: Kind = Kind.CHAT): Pair<RouterGroupEntity?, List<Candidate>> {
        // Pengguna memilih provider + model untuk chat ini: semua key provider itu, dengan model pilihannya.
        val pick = if (kind == Kind.CHAT) ModelPick.parse(groupId) else null
        val group = if (pick != null) null else groupId?.let { groupDao.getById(it) }
        val providers = providerDao.getAll().filter { it.enabled }.associateBy { it.id }
        val allKeys = apiKeyDao.getAll().let { all ->
            if (pick == null) all else all.filter { it.providerId == pick.providerId }.map { it.copy(modelOverride = pick.model) }
        }
        val members = group?.let { groupDao.getMembers(it.id) }.orEmpty()

        val pool: List<ApiKeyEntity> = if (members.isNotEmpty()) {
            val byId = allKeys.associateBy { it.id }
            members.sortedBy { it.position }.mapNotNull { byId[it.keyId] }
        } else {
            // Group kosong / tidak ada -> pakai seluruh key berdasarkan prioritas.
            allKeys.sortedWith(compareBy({ it.priority }, { it.createdAt }))
        }

        val now = System.currentTimeMillis()
        val month = PricingCatalog.currentMonth(now)
        val usable = pool.filter { k ->
            providers.containsKey(k.providerId) && k.status != KeyStatus.DISABLED && !k.budgetExceeded(month)
        }
        val healthy = usable.filter {
            it.status == KeyStatus.ACTIVE || (it.status == KeyStatus.COOLDOWN && it.cooldownUntil <= now)
        }
        val errored = usable.filter { it.status == KeyStatus.ERROR }

        val strategy = if (preferFast()) RoutingStrategy.FASTEST else group?.strategy ?: RoutingStrategy.PRIORITY
        val ordered = when (strategy) {
            RoutingStrategy.PRIORITY -> healthy
            RoutingStrategy.ROUND_ROBIN -> {
                if (healthy.isEmpty()) healthy else {
                    val counter = roundRobin.getOrPut(group?.id ?: pick?.groupId ?: "__all__") { AtomicInteger(0) }
                    val start = Math.floorMod(counter.getAndIncrement(), healthy.size)
                    healthy.drop(start) + healthy.take(start)
                }
            }
            RoutingStrategy.LEAST_USED -> healthy.sortedWith(
                compareBy({ it.requestCount }, { it.tokenCount }, { it.lastUsedAt })
            )
            // Latensi belum diketahui (0) ditaruh setelah yang terukur agar tetap dicoba.
            RoutingStrategy.FASTEST -> healthy.sortedWith(
                compareBy({ if (it.avgLatencyMs <= 0) Long.MAX_VALUE else it.avgLatencyMs }, { it.priority })
            )
        }
        // Key berstatus ERROR hanya dipakai sebagai upaya terakhir.
        val finalList = ordered + errored
        return group to finalList
            .mapNotNull { k -> providers[k.providerId]?.let { Candidate(k, it) } }
            .filter { c ->
                val image = PricingCatalog.isImageModel(candidateModel(c))
                when (kind) {
                    Kind.CHAT -> !image
                    Kind.IMAGE -> image && c.provider.type.wireFormat == WireFormat.OPENAI
                }
            }
    }

    fun resolve(candidate: Candidate): ResolvedEndpoint? {
        val secret = vault.get(candidate.key.id) ?: return null
        val p = candidate.provider
        return ResolvedEndpoint(
            keyId = candidate.key.id,
            keyAlias = candidate.key.alias,
            providerId = p.id,
            providerName = p.name,
            providerType = p.type,
            baseUrl = Clean.secret(p.baseUrl).ifBlank { p.type.defaultBaseUrl },
            apiKey = Clean.secret(secret),
            model = Clean.token(
                candidate.key.modelOverride?.takeIf { it.isNotBlank() }
                    ?: p.defaultModel.ifBlank { p.type.defaultModel }
            ),
            headers = ProviderRepository.decodeHeaders(p.customHeadersJson)
                .mapKeys { Clean.headerName(it.key) }.mapValues { Clean.headerValue(it.value) }
        )
    }

    /**
     * Menjalankan request streaming dengan routing & fallback otomatis.
     * Fallback hanya dilakukan bila belum ada konten yang dikirim ke listener.
     */
    suspend fun stream(groupId: String?, request: LlmRequest, listener: Listener): RoutedResult {
        val (group, groupCandidates) = orderedCandidates(groupId)
        val fb = fallbackGroupId()?.takeIf { it != groupId && groupId != null }
        // Grup kosong/semua cooldown: pinjam grup cadangan dulu, lalu (bila diizinkan) key chat lain.
        val fbStart = if (groupCandidates.isEmpty() && fb != null) orderedCandidates(fb).second else emptyList()
        if (fbStart.isNotEmpty()) logs.log(RoutingEvent.FALLBACK, "Grup agent tidak punya key siap → pakai grup cadangan", group?.id)
        val candidates = if (fbStart.isNotEmpty()) fbStart else if (groupCandidates.isEmpty() && groupId != null && crossProviderFallback()) {
            orderedCandidates(null).second
        } else groupCandidates
        if (candidates.isEmpty()) {
            val all = apiKeyDao.getAll()
            val imageOnly = orderedCandidates(groupId, Kind.IMAGE).second.isNotEmpty()
            val soonest = all.filter { it.status == KeyStatus.COOLDOWN }.minOfOrNull { it.cooldownUntil }
            val msg = when {
                all.isEmpty() -> "Belum ada API Key. Tambahkan provider & key di tab Keys."
                imageOnly -> "Router Group ini hanya berisi model gambar. Tambahkan key model chat (mis. gpt-4o-mini, " +
                    "deepseek, gemini) untuk percakapan; model gambar otomatis dipakai lewat tool generate_image."
                soonest != null -> {
                    val sec = ((soonest - System.currentTimeMillis()) / 1000).coerceAtLeast(1)
                    "Semua key sedang COOLDOWN. Coba lagi dalam ${sec} detik."
                }
                ModelPick.parse(groupId) != null -> "Provider yang dipilih untuk chat ini tidak punya key aktif. Pilih model lain atau Otomatis lewat ⋯ → Model chat ini."
                else -> "Tidak ada key aktif di Router Group ini."
            }
            throw AllRoutesFailedException(msg, emptyList())
        }

        val maxAttempts = ((group?.maxRetries ?: 3) + 1).coerceIn(1, candidates.size)
        val cooldownSec = group?.cooldownSeconds ?: 60
        val failures = mutableListOf<String>()
        var previous: RouteInfo? = null

        val queue = candidates.take(maxAttempts).toMutableList()
        var allCrossable = true
        var extended = false
        var fbAdded = fbStart.isNotEmpty()
        var index = -1
        while (true) {
            index++
            if (index >= queue.size) {
                // Semua key grup agent gagal → pinjam grup cadangan supaya agent tidak macet.
                if (!fbAdded && fb != null && failures.isNotEmpty()) {
                    fbAdded = true
                    val tried = queue.map { it.key.id }.toSet()
                    val extra = orderedCandidates(fb).second.filter { it.key.id !in tried && it.key.status != KeyStatus.ERROR }.take(3)
                    if (extra.isNotEmpty()) {
                        logs.log(RoutingEvent.FALLBACK, "Semua key grup agent gagal → pinjam grup cadangan: ${extra.joinToString { it.key.alias }}", group?.id)
                        queue += extra
                    }
                }
                if (index >= queue.size && !extended && allCrossable && failures.isNotEmpty() && crossProviderFallback()) {
                    extended = true
                    val triedKeys = queue.map { it.key.id }.toSet()
                    val triedProviders = queue.map { it.provider.id }.toSet()
                    val extra = orderedCandidates(null).second
                        .filter { it.key.id !in triedKeys && it.provider.id !in triedProviders && it.key.status != KeyStatus.ERROR }
                        .distinctBy { it.provider.id }
                        .take(CROSS_PROVIDER_MAX)
                    if (extra.isNotEmpty()) {
                        logs.log(
                            RoutingEvent.FALLBACK,
                            "Semua key grup gagal → coba provider lain: ${extra.joinToString { it.provider.name }}",
                            group?.id
                        )
                        queue += extra
                    }
                }
                if (index >= queue.size) break
            }
            val candidate = queue[index]
            val endpoint = resolve(candidate)
            if (endpoint == null) {
                apiKeyDao.setHealth(candidate.key.id, KeyStatus.ERROR, 0L, "Secret tidak ditemukan di vault", null, 0)
                failures += "${candidate.key.alias}: secret hilang"
                continue
            }
            val route = RouteInfo(endpoint.keyId, endpoint.keyAlias, endpoint.providerName, endpoint.model, index + 1)
            previous?.let { listener.onFallback(it, failures.lastOrNull() ?: "gagal") }
            listener.onAttempt(route)

            learnLimits(endpoint)
            var sameKeyRetries = 0
            var tokenCap: Int? = null
            attempt@ while (true) {
            val effective = PricingCatalog.effectiveMaxTokens(endpoint.model, request.maxTokens, estimatePromptTokens(request))
                .let { v -> tokenCap?.let { minOf(it, v) } ?: v }
            val attemptRequest = request.copy(maxTokens = effective)
            val started = System.currentTimeMillis()
            var emittedContent = false
            var prompt = 0
            var completion = 0
            var outChars = 0
            try {
                client.stream(endpoint, attemptRequest).collect { ev ->
                    when (ev) {
                        is StreamEvent.TextDelta -> { emittedContent = true; outChars += ev.text.length }
                        is StreamEvent.ReasoningDelta -> { emittedContent = true; outChars += ev.text.length }
                        is StreamEvent.ToolCalls -> { emittedContent = true; outChars += ev.calls.sumOf { it.arguments.length } }
                        is StreamEvent.Usage -> {
                            prompt = ev.promptTokens; completion = ev.completionTokens
                            // Catat token yang terbaca dari cache untuk statistik hemat per chat.
                            kotlin.coroutines.coroutineContext[com.ninedroid.app.domain.agent.tools.ChatSessionScope]?.sessionId
                                ?.let { sid -> com.ninedroid.app.data.repository.UsageStats.addCached(sid, ev.cachedTokens) }
                        }
                        is StreamEvent.Finished -> Unit
                    }
                    listener.onEvent(ev)
                }
                val latency = System.currentTimeMillis() - started
                if (prompt == 0 && completion == 0) {
                    prompt = estimatePromptTokens(request)
                    completion = (outChars / 4).coerceAtLeast(1)
                }
                val cost = PricingCatalog.costMicros(endpoint.model, candidate.provider, prompt, completion)
                apiKeyDao.recordSuccess(
                    id = endpoint.keyId,
                    tokens = (prompt + completion).toLong(),
                    costMicros = cost,
                    month = PricingCatalog.currentMonth(),
                    now = System.currentTimeMillis(),
                    latency = latency
                )
                logs.log(
                    event = RoutingEvent.SUCCESS,
                    message = "${endpoint.model} · ${prompt + completion} token",
                    groupId = group?.id,
                    keyId = endpoint.keyId,
                    keyAlias = endpoint.keyAlias,
                    providerName = endpoint.providerName,
                    httpCode = 200,
                    latencyMs = latency
                )
                return RoutedResult(route, prompt, completion, latency, cost)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latency = System.currentTimeMillis() - started
                val failure = FailureClassifier.classify(e)
                // max_tokens terlalu besar untuk model ini: turunkan lalu ulangi key yang sama.
                if (!emittedContent && tokenCap == null && isTokenLimitError(failure.message) && effective > 1_024) {
                    tokenCap = suggestedCap(failure.message, effective)
                    // Batas asli dari pesan penyedia diingat supaya permintaan berikutnya langsung pas.
                    if (!failure.message.contains("context", true) && tokenCap != effective / 4) {
                        PricingCatalog.learn(endpoint.model, null, tokenCap)
                        PricingCatalog.saveLearned()
                    }
                    logs.log(
                        RoutingEvent.FALLBACK,
                        "max_tokens $effective ditolak model ${endpoint.model} → coba $tokenCap",
                        group?.id, endpoint.keyId, endpoint.keyAlias, endpoint.providerName, failure.httpCode, latency
                    )
                    continue@attempt
                }
                // Server sibuk / jaringan putus & tidak ada key lain: ulangi key yang sama dengan jeda.
                val transient = failure.kind == FailureKind.SERVER || failure.kind == FailureKind.NETWORK
                if (transient && !emittedContent && index + 1 >= queue.size && sameKeyRetries < SAME_KEY_RETRIES) {
                    sameKeyRetries++
                    logs.log(
                        RoutingEvent.FALLBACK,
                        "Ulangi ${endpoint.keyAlias} ($sameKeyRetries/$SAME_KEY_RETRIES) → ${failure.kind.label}: ${failure.message}",
                        group?.id, endpoint.keyId, endpoint.keyAlias, endpoint.providerName, failure.httpCode, latency
                    )
                    delay(SAME_KEY_DELAY_MS * sameKeyRetries)
                    continue@attempt
                }
                val (status, until) = cooldown.decide(failure, candidate.key.failureCount, cooldownSec)
                // Model pilihan ditolak/dibatasi provider ≠ key rusak: jangan matikan key itu untuk chat lain (kecuali 401).
                val modelOnly = candidate.key.modelOverride == ModelPick.parse(groupId)?.model && failure.httpCode in setOf(402, 403, 429)
                if (failure.penalizesKey && !modelOnly) {
                    apiKeyDao.markFailure(endpoint.keyId, status, until, failure.message, failure.httpCode)
                    if (status == KeyStatus.ERROR && candidate.key.status != KeyStatus.ERROR) {
                        alertSink?.onKeyError(endpoint.keyAlias, endpoint.providerName, failure.message)
                    }
                } else {
                    apiKeyDao.setHealth(endpoint.keyId, candidate.key.status.let {
                        if (it == KeyStatus.ERROR) KeyStatus.ERROR else KeyStatus.ACTIVE
                    }, 0L, failure.message, failure.httpCode, latency)
                }
                if (status == KeyStatus.COOLDOWN && !modelOnly) {
                    logs.log(
                        RoutingEvent.COOLDOWN,
                        "${failure.kind.label}: cooldown ${((until - System.currentTimeMillis()) / 1000).coerceAtLeast(1)}s",
                        group?.id, endpoint.keyId, endpoint.keyAlias, endpoint.providerName, failure.httpCode, latency
                    )
                }
                val reason = "${failure.kind.label}: ${failure.message}"
                failures += "${endpoint.keyAlias}: $reason"

                // Jika konten sudah tampil ke user, tidak bisa fallback secara transparan.
                if (emittedContent) {
                    logs.log(RoutingEvent.ERROR, "Stream terputus: $reason", group?.id, endpoint.keyId,
                        endpoint.keyAlias, endpoint.providerName, failure.httpCode, latency)
                    throw e
                }
                if (!failure.penalizesKey) allCrossable = false
                val hasNext = index + 1 < queue.size
                logs.log(
                    if (hasNext) RoutingEvent.FALLBACK else RoutingEvent.ERROR,
                    if (hasNext) "Fallback dari ${endpoint.keyAlias} → $reason" else reason,
                    group?.id, endpoint.keyId, endpoint.keyAlias, endpoint.providerName, failure.httpCode, latency
                )
                previous = route
            }
            break@attempt
            }
        }
        throw AllRoutesFailedException(
            "Semua rute gagal (${failures.size} percobaan):\n" + failures.joinToString("\n") { "• $it" },
            failures
        )
    }

    private val limitsAsked = ConcurrentHashMap.newKeySet<String>()
    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** Batas model belum diketahui → ambil daftar model penyedia sekali di latar (tidak menunda jawaban). */
    private fun learnLimits(endpoint: ResolvedEndpoint) {
        if (PricingCatalog.hasLearned(endpoint.model) || !limitsAsked.add(endpoint.providerId)) return
        background.launch { runCatching { client.listModels(endpoint) } }
    }

    private fun estimatePromptTokens(request: LlmRequest): Int {
        val chars = request.messages.sumOf {
            when (it) {
                is LlmMessage.System -> it.content.length
                is LlmMessage.User -> it.content.length
                is LlmMessage.Assistant -> it.content.length + it.toolCalls.sumOf { tc -> tc.arguments.length }
                is LlmMessage.ToolResult -> it.content.length
            }
        }
        return (chars / 4).coerceAtLeast(1)
    }

    /** Ambil daftar model dari API memakai key pertama yang punya secret. */
    suspend fun listModels(providerId: String, overrideSecret: String? = null): List<String> {
        val provider = providerDao.getById(providerId) ?: throw IOException("Provider tidak ditemukan")
        val key = apiKeyDao.getByProvider(providerId).firstOrNull { vault.has(it.id) }
        val secret = overrideSecret?.takeIf { it.isNotBlank() } ?: key?.let { vault.get(it.id) }
            ?: throw IOException("Tambahkan API key dulu untuk mengambil daftar model")
        val endpoint = ResolvedEndpoint(
            keyId = key?.id ?: "probe",
            keyAlias = key?.alias ?: "probe",
            providerId = provider.id,
            providerName = provider.name,
            providerType = provider.type,
            baseUrl = provider.baseUrl.ifBlank { provider.type.defaultBaseUrl },
            apiKey = secret,
            model = provider.defaultModel,
            headers = ProviderRepository.decodeHeaders(provider.customHeadersJson)
        )
        return client.listModels(endpoint)
    }

    // ---------------- Health Check ----------------

    suspend fun testKey(key: ApiKeyEntity): KeyTestResult {
        var provider = providerDao.getById(key.providerId)
            ?: return KeyTestResult(key.id, key.alias, "?", null, false, 0, "Provider tidak ditemukan")
        var endpoint = resolve(Candidate(key, provider))
        if (endpoint == null) {
            apiKeyDao.setHealth(key.id, KeyStatus.ERROR, 0L, "Secret tidak ditemukan", null, 0)
            return KeyTestResult(key.id, key.alias, provider.name, null, false, 0, "Secret tidak ditemukan")
        }
        val started = System.currentTimeMillis()
        val result = try {
            var probe = client.probe(endpoint)
            var note = ""
            if (!probe.ok && probe.wrongBaseUrl) {
                // Coba perbaiki Base URL otomatis (mis. lupa /v1).
                val fixed = repairBaseUrl(endpoint)
                if (fixed != null) {
                    val (newBase, newProbe) = fixed
                    provider = provider.copy(baseUrl = newBase)
                    providerDao.upsert(provider)
                    endpoint = endpoint.copy(baseUrl = newBase)
                    probe = newProbe
                    note = " · Base URL diperbaiki otomatis ke $newBase"
                    logs.log(RoutingEvent.TEST, "Base URL ${provider.name} diperbaiki → $newBase",
                        null, key.id, key.alias, provider.name, newProbe.code, 0)
                }
            }
            val code = probe.code
            val latency = System.currentTimeMillis() - started
            val ok = probe.ok
            val msg = if (ok) "OK$note" else probe.message
            val (status, until) = when {
                ok -> KeyStatus.ACTIVE to 0L
                code == 429 -> KeyStatus.COOLDOWN to System.currentTimeMillis() + 60_000
                else -> KeyStatus.ERROR to 0L
            }
            if (key.status != KeyStatus.DISABLED) {
                apiKeyDao.setHealth(key.id, status, until, if (ok) null else msg, code, latency)
            }
            KeyTestResult(key.id, key.alias, provider.name, code, ok, latency, msg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            val msg = e.message ?: e.javaClass.simpleName
            if (key.status != KeyStatus.DISABLED) {
                apiKeyDao.setHealth(key.id, KeyStatus.ERROR, 0L, msg, null, latency)
            }
            KeyTestResult(key.id, key.alias, provider.name, null, false, latency, msg)
        }
        logs.log(
            RoutingEvent.TEST,
            if (result.ok) "Health check OK (${result.latencyMs} ms)" else "Health check gagal: ${result.message}",
            null, key.id, key.alias, provider.name, result.httpCode, result.latencyMs
        )
        return result
    }

    data class GeneratedImage(val bytes: ByteArray, val mime: String, val route: RouteInfo, val revisedPrompt: String?)

    /**
     * Buat gambar lewat endpoint OpenAI-compatible /images/generations.
     * Mencoba key model gambar di grup [groupId] dulu, lalu semua key model gambar lain.
     */
    suspend fun generateImage(groupId: String?, prompt: String, size: String?): GeneratedImage =
        runImage(groupId, "Gambar dibuat") { endpoint -> client.generateImage(endpoint, prompt, size) }

    /** Edit gambar acuan lewat /images/edits. */
    suspend fun editImage(groupId: String?, image: ByteArray, mime: String, prompt: String, size: String?): GeneratedImage =
        runImage(groupId, "Gambar diedit") { endpoint -> client.editImage(endpoint, image, mime, prompt, size) }

    private suspend fun runImage(
        groupId: String?,
        successLabel: String,
        call: suspend (ResolvedEndpoint) -> Triple<ByteArray, String, String?>
    ): GeneratedImage {
        val inGroup = orderedCandidates(groupId, Kind.IMAGE).second
        val all = orderedCandidates(null, Kind.IMAGE).second
        val candidates = (inGroup + all).distinctBy { it.key.id }
        if (candidates.isEmpty()) {
            throw IOException(
                "Belum ada API key untuk model gambar. Tambahkan key dengan model gambar " +
                    "(mis. gpt-image-1, dall-e-3, qwen-image, flux) di tab Keys."
            )
        }
        val errors = mutableListOf<String>()
        for (c in candidates.take(3)) {
            val endpoint = resolve(c) ?: continue
            val route = RouteInfo(
                keyId = endpoint.keyId, keyAlias = endpoint.keyAlias,
                providerName = endpoint.providerName, model = endpoint.model, attempt = errors.size + 1
            )
            val started = System.currentTimeMillis()
            try {
                val (bytes, mime, revised) = call(endpoint)
                val latency = System.currentTimeMillis() - started
                apiKeyDao.recordSuccess(endpoint.keyId, 0L, 0L, PricingCatalog.currentMonth(started), System.currentTimeMillis(), latency)
                logs.log(RoutingEvent.SUCCESS, "$successLabel (${bytes.size / 1024} KB)", groupId,
                    endpoint.keyId, endpoint.keyAlias, endpoint.providerName, 200, latency)
                return GeneratedImage(bytes, mime, route, revised)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = FailureClassifier.classify(e)
                errors += "${endpoint.keyAlias}: ${failure.message}"
                logs.log(RoutingEvent.FALLBACK, "Gagal membuat gambar: ${failure.message}", groupId,
                    endpoint.keyId, endpoint.keyAlias, endpoint.providerName, failure.httpCode, System.currentTimeMillis() - started)
            }
        }
        throw IOException("Gagal membuat gambar:\n" + errors.joinToString("\n") { "• $it" })
    }

    /** Mencoba variasi Base URL umum; mengembalikan yang pertama berhasil. */
    private suspend fun repairBaseUrl(endpoint: ResolvedEndpoint): Pair<String, StreamingLlmClient.ProbeResult>? {
        for (candidate in baseUrlCandidates(endpoint.baseUrl, endpoint.providerType.wireFormat)) {
            val r = runCatching { client.probe(endpoint.copy(baseUrl = candidate)) }.getOrNull() ?: continue
            if (r.ok || (!r.wrongBaseUrl && r.code in listOf(401, 403, 429))) return candidate to r
        }
        return null
    }

    suspend fun testAllKeys(): List<KeyTestResult> = coroutineScope {
        val semaphore = Semaphore(4)
        apiKeyDao.getAll()
            .filter { it.status != KeyStatus.DISABLED }
            .map { key -> async { semaphore.withPermit { testKey(key) } } }
            .awaitAll()
    }

    companion object {
        private const val SAME_KEY_RETRIES = 2
        private const val SAME_KEY_DELAY_MS = 2000L
        private const val CROSS_PROVIDER_MAX = 2

        private val TOKEN_LIMIT_HINTS = listOf(
            "max_tokens", "max_completion_tokens", "maxoutputtokens", "max_output_tokens",
            "output tokens", "maximum context", "context length", "context_length", "too many tokens"
        )

        fun isTokenLimitError(message: String): Boolean {
            val m = message.lowercase()
            return TOKEN_LIMIT_HINTS.any { it in m }
        }

        /** Ambil angka batas dari pesan error bila ada; jika tidak, turunkan ke seperempat. */
        fun suggestedCap(message: String, current: Int): Int {
            val numbers = Regex("\\d[\\d,_.]*").findAll(message)
                .mapNotNull { it.value.replace(",", "").replace("_", "").replace(".", "").toIntOrNull() }
                .filter { it in 256 until current }
                .toList()
            val fromMsg = numbers.maxOrNull()
            return (fromMsg ?: (current / 4)).coerceIn(1_024, current - 1)
        }

        /** Variasi Base URL yang umum dipakai provider. */
        fun baseUrlCandidates(baseUrl: String, format: WireFormat): List<String> {
            val raw = baseUrl.trim().trimEnd('/')
            if (raw.isBlank()) return emptyList()
            val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return emptyList()
            val origin = "${uri.scheme}://${uri.authority}"
            val suffixes = when (format) {
                WireFormat.GEMINI -> listOf("/v1beta", "/v1")
                WireFormat.ANTHROPIC -> listOf("/v1")
                WireFormat.OPENAI -> listOf("/v1", "/api/v1", "/openai/v1", "/api/openai/v1", "/v1/openai")
            }
            val out = LinkedHashSet<String>()
            suffixes.forEach { out += raw + it }
            suffixes.forEach { out += origin + it }
            // Host "api." sering terpisah dari website.
            if (!uri.authority.orEmpty().startsWith("api.")) {
                suffixes.take(2).forEach { out += "${uri.scheme}://api.${uri.authority}$it" }
            }
            out.remove(raw)
            return out.toList()
        }
    }
}
