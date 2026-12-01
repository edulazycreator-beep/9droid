package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Pencarian web sungguhan. Penyedia:
 * - "auto": DuckDuckGo (gratis, tanpa key) dengan cadangan Bing,
 * - "brave": Brave Search API (key),
 * - "tavily": Tavily API (key, dioptimalkan untuk AI).
 */
class WebSearchTool(
    baseClient: OkHttpClient,
    private val settings: SettingsRepository,
    private val vault: KeyVault
) : AgentTool {

    data class Hit(val title: String, val url: String, val snippet: String)

    private val client = baseClient.newBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    override val name = NAME
    override val displayName = "Pencarian web"
    override val description =
        "Cari di internet untuk informasi terkini (berita, harga, versi library, dokumentasi, fakta yang bisa berubah). " +
            "Mengembalikan daftar hasil (judul, URL, cuplikan). Baca halaman yang relevan dengan web_fetch untuk detail, " +
            "dan sebutkan URL sumber di jawaban. Kueri singkat & spesifik (2-6 kata) bekerja paling baik."
    override val parameters = Schema.obj(
        listOf("query"),
        "query" to Schema.string("Kata kunci pencarian"),
        "count" to Schema.number("Jumlah hasil (1-10, default 6)"),
        "freshness" to Schema.string("Opsional. Batasi ke hasil terbaru", listOf("day", "week", "month", "year"))
    )

    override fun targetUrl(args: JsonObject): String? = null

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.IO) {
        val query = args.string("query") ?: throw IllegalArgumentException("Parameter query wajib")
        val count = (args.number("count")?.toInt() ?: 6).coerceIn(1, 10)
        val fresh = args.string("freshness")
        val provider = settings.current.searchProvider
        val key = vault.get(VAULT_KEY).orEmpty()
        val (hits, source) = when {
            provider == "brave" && key.isNotBlank() -> brave(query, count, fresh, key) to "Brave"
            provider == "tavily" && key.isNotBlank() -> tavily(query, count, fresh, key) to "Tavily"
            else -> {
                val ddg = runCatching { duckDuckGo(query, count, fresh) }.getOrDefault(emptyList())
                if (ddg.isNotEmpty()) ddg to "DuckDuckGo" else bing(query, count, fresh) to "Bing"
            }
        }
        if (hits.isEmpty()) return@withContext "Tidak ada hasil untuk \"$query\". Coba kata kunci lain yang lebih umum/spesifik."
        buildString {
            append("Hasil pencarian \"").append(query).append("\" (").append(source).append("):\n\n")
            hits.take(count).forEachIndexed { i, h ->
                append(i + 1).append(". ").append(h.title).append('\n')
                append("   ").append(h.url).append('\n')
                if (h.snippet.isNotBlank()) append("   ").append(h.snippet.take(300)).append('\n')
            }
            append("\nBaca halaman yang paling relevan dengan web_fetch sebelum menyimpulkan, lalu cantumkan URL sumbernya.")
        }
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val b = Request.Builder().url(url).header("User-Agent", UA).header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    private fun duckDuckGo(query: String, count: Int, fresh: String?): List<Hit> {
        val form = FormBody.Builder().add("q", query).apply {
            when (fresh) {
                "day" -> add("df", "d"); "week" -> add("df", "w"); "month" -> add("df", "m"); "year" -> add("df", "y")
            }
        }.build()
        val html = client.newCall(
            Request.Builder().url("https://html.duckduckgo.com/html/").header("User-Agent", UA)
                .header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8").post(form).build()
        ).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val out = mutableListOf<Hit>()
        val blocks = html.split("class=\"result__body\"").drop(1)
        for (block in blocks) {
            if (out.size >= count) break
            val a = Regex("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(block) ?: continue
            var href = a.groupValues[1].replace("&amp;", "&")
            if (href.contains("uddg=")) {
                href = URLDecoder.decode(href.substringAfter("uddg=").substringBefore('&'), "UTF-8")
            }
            if (href.startsWith("//")) href = "https:$href"
            if (!href.startsWith("http") || href.contains("duckduckgo.com/y.js")) continue
            val snippet = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1).orEmpty()
            out += Hit(clean(a.groupValues[2]), href, clean(snippet))
        }
        return out
    }

    private fun bing(query: String, count: Int, fresh: String?): List<Hit> {
        val url = "https://www.bing.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("count", count.toString())
            .apply {
                when (fresh) {
                    "day" -> addQueryParameter("filters", "ex1:\"ez1\"")
                    "week" -> addQueryParameter("filters", "ex1:\"ez2\"")
                    "month" -> addQueryParameter("filters", "ex1:\"ez3\"")
                }
            }.build().toString()
        val html = get(url)
        val out = mutableListOf<Hit>()
        for (block in html.split("<li class=\"b_algo\"").drop(1)) {
            if (out.size >= count) break
            val a = Regex("<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(block) ?: continue
            val href = a.groupValues[1].replace("&amp;", "&")
            if (!href.startsWith("http")) continue
            val snippet = Regex("<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1).orEmpty()
            out += Hit(clean(a.groupValues[2]), href, clean(snippet))
        }
        return out
    }

    private fun brave(query: String, count: Int, fresh: String?, key: String): List<Hit> {
        val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("count", count.toString())
            .apply {
                when (fresh) {
                    "day" -> addQueryParameter("freshness", "pd"); "week" -> addQueryParameter("freshness", "pw")
                    "month" -> addQueryParameter("freshness", "pm"); "year" -> addQueryParameter("freshness", "py")
                }
            }.build().toString()
        val body = get(url, mapOf("X-Subscription-Token" to key, "Accept" to "application/json"))
        val root = LlmJson.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val results = ((root["web"] as? JsonObject)?.get("results") as? JsonArray) ?: return emptyList()
        return results.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            Hit(clean(o.s("title")), o.s("url"), clean(o.s("description")))
        }.filter { it.url.startsWith("http") }
    }

    private fun tavily(query: String, count: Int, fresh: String?, key: String): List<Hit> {
        val payload = buildJsonObject {
            put("api_key", key)
            put("query", query)
            put("max_results", count)
            put("search_depth", "basic")
            when (fresh) {
                "day" -> put("days", 1); "week" -> put("days", 7); "month" -> put("days", 30); "year" -> put("days", 365)
            }
            if (fresh != null) put("topic", "news")
        }
        val req = Request.Builder().url("https://api.tavily.com/search")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        val body = client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Tavily HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val root = LlmJson.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            Hit(o.s("title"), o.s("url"), o.s("content"))
        }
    }

    private fun JsonObject.s(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun clean(html: String): String = html
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: "" }
        .replace(Regex("\\s+"), " ")
        .trim()

    companion object {
        const val NAME = "web_search"
        const val VAULT_KEY = "search_api_key"
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
    }
}
