package com.ninedroid.app.domain.pricing

import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.model.ProviderType
import java.util.Calendar

/**
 * Katalog harga & jendela konteks model populer (USD per 1 juta token).
 * Angka adalah ESTIMASI harga publik dan bisa berubah — override per provider tersedia
 * di form provider. Model yang tidak dikenali dihitung dengan tarif fallback.
 */
object PricingCatalog {

    data class ModelInfo(
        val prefix: String,
        val inputPerM: Double,
        val outputPerM: Double,
        val contextTokens: Int,
        val vision: Boolean = true,
        /** Batas token output maksimum model (perkiraan konservatif). */
        val maxOutput: Int = 8_192
    )

    // Urutan penting: prefix yang lebih spesifik harus lebih dulu.
    private val models = listOf(
        // OpenAI
        ModelInfo("gpt-5-nano", 0.05, 0.40, 400_000, maxOutput = 128000),
        ModelInfo("gpt-5-mini", 0.25, 2.00, 400_000, maxOutput = 128000),
        ModelInfo("gpt-5", 1.25, 10.0, 400_000, maxOutput = 128000),
        ModelInfo("gpt-4.1-nano", 0.10, 0.40, 1_000_000, maxOutput = 32768),
        ModelInfo("gpt-4.1-mini", 0.40, 1.60, 1_000_000, maxOutput = 32768),
        ModelInfo("gpt-4.1", 2.00, 8.00, 1_000_000, maxOutput = 32768),
        ModelInfo("gpt-4o-mini", 0.15, 0.60, 128_000, maxOutput = 16384),
        ModelInfo("gpt-4o", 2.50, 10.0, 128_000, maxOutput = 16384),
        ModelInfo("o4-mini", 1.10, 4.40, 200_000, maxOutput = 100000),
        ModelInfo("o3-mini", 1.10, 4.40, 200_000, vision = false, maxOutput = 100000),
        ModelInfo("o3", 2.00, 8.00, 200_000, maxOutput = 100000),
        ModelInfo("o1", 15.0, 60.0, 200_000, maxOutput = 65536),
        ModelInfo("gpt-oss", 0.10, 0.50, 128_000, vision = false, maxOutput = 32768),
        ModelInfo("gpt-4-turbo", 10.0, 30.0, 128_000, maxOutput = 4096),
        ModelInfo("gpt-4", 30.0, 60.0, 8_192, vision = false, maxOutput = 4096),
        ModelInfo("gpt-3.5", 0.50, 1.50, 16_385, vision = false, maxOutput = 4096),
        // Anthropic
        ModelInfo("claude-opus-4", 15.0, 75.0, 200_000, maxOutput = 32000),
        ModelInfo("claude-sonnet-4", 3.00, 15.0, 200_000, maxOutput = 64000),
        ModelInfo("claude-haiku-4", 1.00, 5.00, 200_000, maxOutput = 64000),
        ModelInfo("claude-3-7-sonnet", 3.00, 15.0, 200_000, maxOutput = 64000),
        ModelInfo("claude-3-5-haiku", 0.80, 4.00, 200_000, maxOutput = 8192),
        ModelInfo("claude-3-haiku", 0.25, 1.25, 200_000, maxOutput = 4096),
        ModelInfo("claude-3-opus", 15.0, 75.0, 200_000, maxOutput = 4096),
        ModelInfo("claude-3", 3.00, 15.0, 200_000, maxOutput = 8192),
        ModelInfo("claude", 3.00, 15.0, 200_000, maxOutput = 32000),
        // Google
        ModelInfo("gemini-3", 2.00, 12.0, 1_000_000, maxOutput = 65_536),
        ModelInfo("gemini-2.5-pro", 1.25, 10.0, 1_000_000, maxOutput = 65536),
        ModelInfo("gemini-2.5-flash-lite", 0.10, 0.40, 1_000_000, maxOutput = 65536),
        ModelInfo("gemini-2.5-flash", 0.30, 2.50, 1_000_000, maxOutput = 65536),
        ModelInfo("gemini-2.0-flash", 0.10, 0.40, 1_000_000, maxOutput = 8192),
        ModelInfo("gemini-1.5", 0.10, 0.40, 1_000_000, maxOutput = 8192),
        ModelInfo("gemini", 0.30, 2.50, 1_000_000, maxOutput = 65536),
        // DeepSeek
        ModelInfo("deepseek-reasoner", 0.55, 2.19, 128_000, vision = false, maxOutput = 32768),
        ModelInfo("deepseek-chat", 0.27, 1.10, 128_000, vision = false, maxOutput = 8192),
        ModelInfo("deepseek", 0.27, 1.10, 128_000, maxOutput = 16384),
        // Groq / open models
        ModelInfo("kimi", 0.60, 2.50, 128_000, maxOutput = 32768),
        ModelInfo("moonshot", 0.60, 2.50, 128_000, maxOutput = 16384),
        ModelInfo("glm", 0.60, 2.20, 128_000, maxOutput = 32768),
        ModelInfo("grok", 3.00, 15.0, 128_000, maxOutput = 32768),
        ModelInfo("minimax", 0.30, 1.20, 192_000, maxOutput = 32768),
        ModelInfo("qwen3", 0.30, 0.90, 128_000, vision = false, maxOutput = 32768),
        ModelInfo("llama-4", 0.20, 0.60, 128_000, maxOutput = 8192),
        ModelInfo("mistral", 0.40, 2.00, 128_000, maxOutput = 16384),
        ModelInfo("codestral", 0.30, 0.90, 128_000, maxOutput = 16384),
        ModelInfo("devstral", 0.40, 2.00, 128_000, maxOutput = 16384),
        ModelInfo("llama-3.3-70b", 0.59, 0.79, 128_000, vision = false, maxOutput = 32768),
        ModelInfo("llama-3.1-8b", 0.05, 0.08, 128_000, vision = false, maxOutput = 8192),
        ModelInfo("qwen", 0.30, 0.90, 128_000, vision = false, maxOutput = 8192),
        ModelInfo("mixtral", 0.24, 0.24, 32_000, vision = false, maxOutput = 8192)
    )

    /** Model tak dikenal: anggap jendela 128 rb (sama dengan ambang peringkasan), bukan 32 rb yang membuat jawaban terpotong. */
    private val fallback = ModelInfo("*", 1.00, 3.00, 128_000, maxOutput = 16_384)

    // ---- Batas asli dari penyedia (daftar model / pesan error), lebih dipercaya daripada tabel di atas ----
    private class Limits(val context: Int, val output: Int)
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Limits>()
    private var prefs: android.content.SharedPreferences? = null

    fun init(context: android.content.Context) {
        val p = context.getSharedPreferences("ninedroid_model_limits", android.content.Context.MODE_PRIVATE)
        prefs = p
        p.getString("limits", "").orEmpty().lineSequence().forEach { l ->
            val f = l.split('\t')
            if (f.size == 3) learned[f[0]] = Limits(f[1].toIntOrNull() ?: 0, f[2].toIntOrNull() ?: 0)
        }
    }

    private fun key(model: String) = model.lowercase().substringAfterLast('/')

    /** Catat batas asli model; nilai null/aneh diabaikan. */
    fun learn(model: String, context: Int?, output: Int?) {
        val c = context?.takeIf { it in 4_000..20_000_000 } ?: 0
        val o = output?.takeIf { it in 512..2_000_000 } ?: 0
        if (c == 0 && o == 0) return
        val old = learned[key(model)]
        learned[key(model)] = Limits(if (c > 0) c else old?.context ?: 0, if (o > 0) o else old?.output ?: 0)
    }

    fun hasLearned(model: String) = learned.containsKey(key(model))

    fun saveLearned() {
        prefs?.edit()?.putString("limits", learned.entries.take(3_000).joinToString("\n") { "${it.key}\t${it.value.context}\t${it.value.output}" })?.apply()
    }

    /** Saran model bila daftar dari API belum bisa diambil. */
    fun suggestions(type: ProviderType): List<String> = when (type) {
        ProviderType.OPENAI -> listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1", "gpt-5-mini", "gpt-5", "o4-mini")
        ProviderType.ANTHROPIC -> listOf("claude-sonnet-4-5", "claude-haiku-4-5", "claude-opus-4-1", "claude-3-5-haiku-latest")
        ProviderType.GEMINI -> listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash")
        ProviderType.DEEPSEEK -> listOf("deepseek-chat", "deepseek-reasoner")
        ProviderType.GROQ -> listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen/qwen3-32b")
        ProviderType.OPENROUTER -> listOf(
            "openai/gpt-4o-mini", "anthropic/claude-sonnet-4.5", "google/gemini-2.5-flash",
            "deepseek/deepseek-chat", "meta-llama/llama-3.3-70b-instruct"
        )
        ProviderType.CUSTOM -> emptyList()
    }

    fun info(model: String): ModelInfo {
        val m = key(model)
        val base = match(m) ?: fallback
        val l = learned[m] ?: return base
        return base.copy(
            contextTokens = if (l.context > 0) l.context else base.contextTokens,
            maxOutput = if (l.output > 0) l.output else base.maxOutput
        )
    }

    private fun match(m: String): ModelInfo? = models.firstOrNull { m.startsWith(it.prefix) }
        // Nama dengan awalan penyedia, mis. "moonshotai.kimi-k2" atau "accounts-glm-4.6".
        ?: models.firstOrNull { it.prefix.length >= 4 && it.prefix in m }

    fun contextWindow(model: String): Int = info(model).contextTokens

    fun isKnown(model: String): Boolean = match(key(model)) != null || (learned[key(model)]?.context ?: 0) > 0

    private val IMAGE_MODEL = Regex(
        "(^|[/_-])(gpt-image|dall-?e|imagen|flux|sdxl|sd3|stable-diffusion|seedream|seededit|midjourney|kolors|" +
            "hidream|recraft|ideogram|playground-v|cogview|wanx|hunyuan-image)|[/_-]image([/_-]|\\d|$)|-image$|image-\\d",
        RegexOption.IGNORE_CASE
    )

    /** Model pembuat gambar (bukan model chat), mis. gpt-image-1, dall-e-3, qwen-image-3, flux. */
    fun isImageModel(model: String): Boolean = IMAGE_MODEL.containsMatchIn(model.trim())

    /**
     * Token output efektif untuk request. [requested] <= 0 berarti otomatis:
     * pakai batas model (maks 32k) dan sisakan ruang untuk prompt di context window.
     * Nilai manual dipotong ke batas model bila modelnya dikenal.
     */
    fun effectiveMaxTokens(model: String, requested: Int, promptTokens: Int): Int {
        val i = info(model)
        val known = isKnown(model)
        val room = (i.contextTokens - promptTokens - 1_024).coerceAtLeast(1_024)
        return if (requested <= 0) {
            minOf(i.maxOutput, AUTO_CAP, room)
        } else if (known) {
            minOf(requested, i.maxOutput, room).coerceAtLeast(256)
        } else requested
    }

    /** Batas output untuk runner VPS (runner sendiri yang menyesuaikan dengan ukuran percakapan). */
    fun outputLimit(model: String, requested: Int): Int = if (requested > 0) requested else minOf(info(model).maxOutput, AUTO_CAP)

    private const val AUTO_CAP = 32_768

    fun supportsVision(model: String): Boolean = info(model).vision

    /** Estimasi biaya dalam micro-USD. */
    fun costMicros(model: String, provider: ProviderEntity?, promptTokens: Int, completionTokens: Int): Long {
        val i = info(model)
        val inRate = provider?.inputPricePerM ?: i.inputPerM
        val outRate = provider?.outputPricePerM ?: i.outputPerM
        // (token / 1e6) * USD * 1e6 micro = token * USD
        return Math.round(promptTokens * inRate + completionTokens * outRate)
    }

    fun currentMonth(now: Long = System.currentTimeMillis()): Int {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return c.get(Calendar.YEAR) * 100 + (c.get(Calendar.MONTH) + 1)
    }

    fun formatUsd(micros: Long): String {
        val usd = micros / 1_000_000.0
        return when {
            micros == 0L -> "\$0"
            usd < 0.01 -> String.format(java.util.Locale.US, "\$%.4f", usd)
            usd < 10 -> String.format(java.util.Locale.US, "\$%.2f", usd)
            else -> String.format(java.util.Locale.US, "\$%,.0f", usd)
        }
    }
}
