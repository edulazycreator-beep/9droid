package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.repository.NotesRepository
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.agent.mcp.McpClient
import com.ninedroid.app.domain.agent.mcp.McpTool
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.llm.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Tingkat risiko eksekusi tool — dipakai untuk konfirmasi pengguna. */
/**
 * [detail] = pratinjau perubahan (mis. diff) untuk dialog konfirmasi.
 * [scope] = cakupan izin "selalu izinkan", mis. "github:owner/repo".
 */
data class ToolRisk(
    val needsConfirm: Boolean,
    val summary: String = "",
    val detail: String? = null,
    val scope: String? = null
)

interface AgentTool {
    val name: String
    val displayName: String
    val description: String
    val parameters: JsonObject
    suspend fun execute(args: JsonObject): String

    /** Aksi yang mengubah data (POST/PUT/DELETE, MCP non read-only) perlu konfirmasi. */
    fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    /** URL tujuan untuk pengecekan allowlist domain (null = bukan tool jaringan). */
    fun targetUrl(args: JsonObject): String? = null

    fun spec(): ToolSpec = ToolSpec(name, description, parameters)
}

data class ToolExecResult(val output: String, val isError: Boolean, val durationMs: Long)

/** Permintaan persetujuan yang ditampilkan ke pengguna. */
data class ApprovalRequest(
    val toolName: String,
    val summary: String,
    val detail: String,
    val scope: String? = null,
    /** true bila [detail] berupa diff (+/-) yang perlu diwarnai. */
    val isDiff: Boolean = false
)

interface ToolApprover {
    suspend fun approve(request: ApprovalRequest): Boolean
}

/** Kebijakan eksekusi per agent. */
/** Batas ukuran hasil tool; diperbarui dari pengaturan setiap run agent. */
object ToolLimits {
    @Volatile
    var maxOutput: Int = 32_000

    fun clip(text: String, limit: Int = maxOutput): String =
        if (text.length <= limit) text
        else text.take(limit) + "\n…[dipotong: ${text.length - limit} dari ${text.length} karakter tidak ditampilkan. " +
            "Naikkan 'Batas hasil tool' di Settings, atau minta bagian yang lebih spesifik.]"
}

data class ToolPolicy(
    val allowedDomains: List<String> = emptyList(),
    val confirmRisky: Boolean = true,
    val approver: ToolApprover? = null
)

/** Kumpulan tool aktif untuk satu run agent. */
class ResolvedTools(val tools: Map<String, AgentTool>) {

    fun specs(): List<ToolSpec> = tools.values.map { it.spec() }

    suspend fun execute(name: String, argumentsJson: String, policy: ToolPolicy = ToolPolicy()): ToolExecResult {
        val started = System.currentTimeMillis()
        val tool = tools[name] ?: return ToolExecResult("Error: tool '$name' tidak tersedia.", true, 0)
        return try {
            val args = parseArgs(argumentsJson)
            val url = tool.targetUrl(args)
            if (url != null && policy.allowedDomains.isNotEmpty()) {
                val host = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull().orEmpty()
                val ok = policy.allowedDomains.any { d -> host == d || host.endsWith(".$d") }
                if (!ok) {
                    return ToolExecResult(
                        "Error: domain '$host' tidak ada di allowlist agent (${policy.allowedDomains.joinToString()}).",
                        true, 0
                    )
                }
            }
            val risk = tool.risk(args)
            if (risk.needsConfirm && policy.confirmRisky && policy.approver != null) {
                val approved = policy.approver.approve(
                    ApprovalRequest(
                        tool.name,
                        risk.summary.ifBlank { tool.displayName },
                        risk.detail ?: argumentsJson.take(1500),
                        risk.scope,
                        isDiff = risk.detail != null
                    )
                )
                if (!approved) {
                    return ToolExecResult(
                        "Pengguna menolak eksekusi tool ini. Jangan ulangi tanpa izin; lanjutkan dengan alternatif lain.",
                        true, System.currentTimeMillis() - started
                    )
                }
            }
            val depth = (coroutineContext[AgentRunContext]?.depth ?: 0) + 1
            val out = try {
                withContext(AgentRunContext(policy.approver, depth)) { tool.execute(args) }
            } catch (e: Exception) {
                if (risk.needsConfirm && e !is CancellationException) {
                    com.ninedroid.app.system.ActivityLog.record("HP", tool.name, risk.summary.ifBlank { tool.displayName } + " — gagal: ${e.message}", false)
                }
                throw e
            }
            // Tindakan penting dicatat di Log aktivitas agent.
            if (risk.needsConfirm) {
                com.ninedroid.app.system.ActivityLog.record("HP", tool.name, risk.summary.ifBlank { tool.displayName }, true)
            }
            ToolExecResult(ToolLimits.clip(out), false, System.currentTimeMillis() - started)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecResult("Error: ${e.message ?: e.javaClass.simpleName}", true, System.currentTimeMillis() - started)
        }
    }

    private fun parseArgs(raw: String): JsonObject {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return LlmJson.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalArgumentException("Argumen tool harus berupa JSON object")
    }

    companion object {
        const val MAX_OUTPUT = 8_000
    }
}

/** Tool bawaan yang otomatis aktif bila server MCP GitHub terhubung. */
private val GITHUB_COMPANIONS = setOf(
    "github_pages", "github_read_file", "github_grep", "github_edit_file", "github_write_files", "github_actions_status",
    "github_save_image", "github_commit_diff"
)

/**
 * Registry tool: built-in + custom tool + tool dari server MCP.
 * Profil agent mengaktifkan tool lewat nama; server MCP lewat token `mcp:<serverId>`.
 */
class ToolRegistry(
    private val builtins: List<AgentTool>,
    private val toolsRepo: ToolsRepository,
    private val mcp: McpClient,
    private val http: OkHttpClient,
    /** True bila ada key model gambar; tool generate_image lalu aktif otomatis. */
    private val imageAvailable: suspend () -> Boolean = { false },
    /** True bila API key ElevenLabs diisi; tool elevenlabs lalu aktif otomatis. */
    private val elevenAvailable: () -> Boolean = { false }
) {
    val all: List<AgentTool> = builtins

    suspend fun resolve(enabled: List<String>): ResolvedTools {
        val map = LinkedHashMap<String, AgentTool>()
        builtins.filter { it.name in enabled }.forEach { tool ->
            map[tool.name] = if (tool is DelegateAgentTool) tool.snapshot() else tool
        }
        if (runCatching { imageAvailable() }.getOrDefault(false)) {
            builtins.filter { it.name == GenerateImageTool.NAME || it.name == EditImageTool.NAME }
                .forEach { map.putIfAbsent(it.name, it) }
        } else {
            // Tanpa key model gambar tool ini pasti gagal: sembunyikan supaya agent tidak membuang langkah.
            map.remove(GenerateImageTool.NAME)
            map.remove(EditImageTool.NAME)
        }
        if (runCatching { elevenAvailable() }.getOrDefault(false)) {
            builtins.filter { it.name == ElevenLabsTool.NAME }.forEach { map.putIfAbsent(it.name, it) }
        }
        toolsRepo.getCustomTools()
            .filter { it.enabled && it.name in enabled }
            .forEach { map[it.name] = CustomHttpTool(it, http) }
        val mcpIds = enabled.filter { it.startsWith("mcp:") }.map { it.removePrefix("mcp:") }.toSet()
        if (mcpIds.isNotEmpty()) {
            toolsRepo.getMcpServers()
                .filter { it.enabled && it.id in mcpIds }
                .forEach { server ->
                    ToolJson.decodeMcpTools(server.toolsJson).forEach { info ->
                        val tool = McpTool(server, info, mcp)
                        map[tool.name] = tool
                    }
                    // Server MCP GitHub aktif -> tool GitHub tambahan ikut tersedia otomatis.
                    if (server.url.contains("github", true) || server.name.contains("github", true)) {
                        builtins.filter { it.name in GITHUB_COMPANIONS }.forEach { map.putIfAbsent(it.name, it) }
                    }
                }
        }
        return ResolvedTools(map)
    }
}

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.number(key: String): Double? =
    (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

internal fun requireHttpUrl(url: String): String {
    val u = url.trim()
    require(u.startsWith("http://", true) || u.startsWith("https://", true)) {
        "URL harus diawali http:// atau https://"
    }
    return u
}

// ---------------------------------------------------------------------
// http_request
// ---------------------------------------------------------------------
class HttpRequestTool(baseClient: OkHttpClient) : AgentTool {
    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    override val name = "http_request"
    override val displayName = "HTTP Request"
    override val description =
        "Melakukan HTTP request (GET/POST/PUT/PATCH/DELETE) ke API eksternal dan mengembalikan status, " +
            "header penting, serta body respons (dipotong maks 6000 karakter)."
    override val parameters = Schema.obj(
        listOf("url"),
        "url" to Schema.string("URL lengkap (http/https)"),
        "method" to Schema.string("HTTP method", listOf("GET", "POST", "PUT", "PATCH", "DELETE")),
        "headers" to Schema.string("Header opsional sebagai JSON object string, contoh {\"Accept\":\"application/json\"}"),
        "body" to Schema.string("Body request opsional (untuk POST/PUT/PATCH)"),
        "content_type" to Schema.string("Content-Type body, default application/json")
    )

    override fun targetUrl(args: JsonObject): String? = args.string("url")

    override fun risk(args: JsonObject): ToolRisk {
        val method = (args.string("method") ?: "GET").uppercase()
        return ToolRisk(method != "GET" && method != "HEAD", "$method ${args.string("url").orEmpty()}")
    }

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.IO) {
        val url = requireHttpUrl(args.string("url") ?: throw IllegalArgumentException("Parameter url wajib"))
        val method = (args.string("method") ?: "GET").uppercase()
        val contentType = args.string("content_type") ?: "application/json"
        val bodyText = args.string("body")
        val headers = parseHeaders(args.string("headers"))

        val requestBody = when (method) {
            "GET", "DELETE" -> if (method == "DELETE" && bodyText != null)
                bodyText.toRequestBody(contentType.toMediaTypeOrNull()) else null
            "POST", "PUT", "PATCH" -> (bodyText ?: "").toRequestBody(contentType.toMediaTypeOrNull())
            else -> throw IllegalArgumentException("Method $method tidak didukung")
        }
        val builder = Request.Builder().url(url).method(method, requestBody)
        builder.header("User-Agent", "9droid-agent/1.0")
        headers.forEach { (k, v) ->
            val name = Clean.headerName(k)
            if (name.isNotBlank()) builder.header(name, Clean.headerValue(v))
        }

        client.newCall(builder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val interesting = listOf("content-type", "content-length", "location", "retry-after")
            val headerLines = resp.headers.filter { it.first.lowercase() in interesting }
                .joinToString("\n") { "${it.first}: ${it.second}" }
            buildString {
                appendLine("HTTP ${resp.code} ${resp.message}".trim())
                if (headerLines.isNotBlank()) appendLine(headerLines)
                appendLine()
                append(ToolLimits.clip(body, ToolLimits.maxOutput - 500))
            }
        }
    }

    private fun parseHeaders(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = LlmJson.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
            obj.mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() }
        } catch (e: Exception) {
            raw.lines().mapNotNull { line ->
                val i = line.indexOf(':')
                if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }.toMap()
        }
    }
}

// ---------------------------------------------------------------------
// web_fetch
// ---------------------------------------------------------------------
class WebFetchTool(baseClient: OkHttpClient) : AgentTool {
    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    override val name = "web_fetch"
    override val displayName = "Web Fetch"
    override val description =
        "Mengambil halaman web dari URL lalu mengembalikan judul dan teks bersih (tanpa HTML/script/style)."
    override val parameters = Schema.obj(
        listOf("url"),
        "url" to Schema.string("URL halaman (http/https)"),
        "max_chars" to Schema.number("Jumlah karakter maksimum hasil, default 12000"),
        "offset" to Schema.number("Mulai dari karakter ke-berapa (untuk membaca halaman panjang per bagian). Default 0.")
    )

    override fun targetUrl(args: JsonObject): String? = args.string("url")

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.IO) {
        val url = requireHttpUrl(args.string("url") ?: throw IllegalArgumentException("Parameter url wajib"))
        val maxChars = (args.number("max_chars")?.toInt() ?: 12_000).coerceIn(200, ToolLimits.maxOutput - 500)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) 9droid/1.0")
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext "HTTP ${resp.code}: gagal mengambil $url"
            val contentType = resp.header("Content-Type").orEmpty()
            val raw = resp.body?.string().orEmpty()
            val (title, text) = if (contentType.contains("html", true) || raw.trimStart().startsWith("<")) {
                HtmlCleaner.title(raw) to HtmlCleaner.toText(raw)
            } else {
                "" to raw
            }
            buildString {
                appendLine("URL: ${resp.request.url}")
                if (title.isNotBlank()) appendLine("Judul: $title")
                appendLine()
                val offset = (args.number("offset")?.toInt() ?: 0).coerceIn(0, text.length)
                val part = text.substring(offset).take(maxChars)
                if (offset > 0) appendLine("[mulai dari karakter $offset dari ${text.length}]")
                append(part)
                val next = offset + part.length
                if (next < text.length) {
                    append("\n…[masih ada ${text.length - next} karakter. Lanjutkan dengan offset=$next]")
                }
            }
        }
    }
}

object HtmlCleaner {
    private val dropBlocks = Regex(
        "<(script|style|noscript|svg|iframe|template|head)[^>]*>[\\s\\S]*?</\\1>",
        RegexOption.IGNORE_CASE
    )
    private val comments = Regex("<!--[\\s\\S]*?-->")
    private val blockTags = Regex(
        "</?(p|div|br|li|ul|ol|h[1-6]|tr|table|section|article|header|footer|nav|blockquote|pre)[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val tags = Regex("<[^>]+>")
    private val titleRegex = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val numericEntity = Regex("&#(x?[0-9a-fA-F]+);")

    fun title(html: String): String = titleRegex.find(html)?.groupValues?.get(1)?.let { decode(it).trim() }.orEmpty()

    fun toText(html: String): String {
        var s = html
        s = comments.replace(s, " ")
        s = dropBlocks.replace(s, " ")
        s = blockTags.replace(s, "\n")
        s = tags.replace(s, " ")
        s = decode(s)
        return s.lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun decode(s: String): String {
        var out = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = numericEntity.replace(out) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x", true)) v.drop(1).toIntOrNull(16) else v.toIntOrNull()
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return out
    }
}

// ---------------------------------------------------------------------
// calculator
// ---------------------------------------------------------------------
class CalculatorTool : AgentTool {
    override val name = "calculator"
    override val displayName = "Calculator"
    override val description =
        "Mengevaluasi ekspresi matematika. Mendukung + - * / % ^, kurung, konstanta pi & e, serta fungsi " +
            "sqrt, cbrt, abs, sin, cos, tan, asin, acos, atan, ln, log, log2, exp, floor, ceil, round, min, max, pow."
    override val parameters = Schema.obj(
        listOf("expression"),
        "expression" to Schema.string("Ekspresi matematika, contoh: (12.5*4)^2 / sqrt(16)")
    )

    override suspend fun execute(args: JsonObject): String {
        val expr = args.string("expression") ?: throw IllegalArgumentException("Parameter expression wajib")
        val value = ExpressionEvaluator(expr).evaluate()
        return "$expr = ${ExpressionEvaluator.format(value)}"
    }
}

/** Recursive-descent parser untuk ekspresi matematika. */
class ExpressionEvaluator(private val input: String) {
    private var pos = 0

    fun evaluate(): Double {
        val v = parseExpression()
        skipWs()
        if (pos < input.length) throw IllegalArgumentException("Karakter tidak terduga '${input[pos]}' di posisi $pos")
        if (v.isNaN()) throw ArithmeticException("Hasil tidak terdefinisi (NaN)")
        return v
    }

    private fun skipWs() {
        while (pos < input.length && input[pos].isWhitespace()) pos++
    }

    private fun peek(): Char? {
        skipWs(); return if (pos < input.length) input[pos] else null
    }

    private fun eat(c: Char): Boolean {
        if (peek() == c) { pos++; return true }
        return false
    }

    private fun parseExpression(): Double {
        var v = parseTerm()
        while (true) {
            v = when {
                eat('+') -> v + parseTerm()
                eat('-') -> v - parseTerm()
                else -> return v
            }
        }
    }

    private fun parseTerm(): Double {
        var v = parseUnary()
        while (true) {
            v = when {
                eat('*') || eat('×') -> v * parseUnary()
                eat('/') || eat('÷') -> {
                    val d = parseUnary()
                    if (d == 0.0) throw ArithmeticException("Pembagian dengan nol")
                    v / d
                }
                eat('%') -> v % parseUnary()
                else -> return v
            }
        }
    }

    private fun parseUnary(): Double = when {
        eat('-') -> -parseUnary()
        eat('+') -> parseUnary()
        else -> parsePower()
    }

    private fun parsePower(): Double {
        val base = parsePostfix()
        return if (eat('^')) Math.pow(base, parseUnary()) else base
    }

    private fun parsePostfix(): Double {
        var v = parsePrimary()
        while (peek() == '!') {
            pos++
            v = factorial(v)
        }
        return v
    }

    private fun factorial(n: Double): Double {
        if (n < 0 || n != Math.floor(n) || n > 170) throw ArithmeticException("Faktorial tidak valid")
        var r = 1.0
        var i = 2
        while (i <= n.toInt()) { r *= i; i++ }
        return r
    }

    private fun parsePrimary(): Double {
        val c = peek() ?: throw IllegalArgumentException("Ekspresi tidak lengkap")
        if (c == '(') {
            pos++
            val v = parseExpression()
            if (!eat(')')) throw IllegalArgumentException("Kurung tutup ')' hilang")
            return v
        }
        if (c.isDigit() || c == '.') {
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E') &&
                pos + 1 < input.length && (input[pos + 1].isDigit() || input[pos + 1] == '-' || input[pos + 1] == '+')
            ) {
                pos++
                if (input[pos] == '-' || input[pos] == '+') pos++
                while (pos < input.length && input[pos].isDigit()) pos++
            }
            return input.substring(start, pos).toDoubleOrNull()
                ?: throw IllegalArgumentException("Angka tidak valid: ${input.substring(start, pos)}")
        }
        if (c.isLetter()) {
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) pos++
            val name = input.substring(start, pos).lowercase()
            when (name) {
                "pi", "π" -> return Math.PI
                "e" -> return Math.E
                "tau" -> return Math.PI * 2
            }
            if (!eat('(')) throw IllegalArgumentException("Fungsi '$name' membutuhkan tanda kurung")
            val args = mutableListOf<Double>()
            if (!eat(')')) {
                do { args += parseExpression() } while (eat(','))
                if (!eat(')')) throw IllegalArgumentException("Kurung tutup fungsi '$name' hilang")
            }
            return callFunction(name, args)
        }
        if (c == 'π') { pos++; return Math.PI }
        throw IllegalArgumentException("Karakter tidak dikenal '$c'")
    }

    private fun callFunction(name: String, a: List<Double>): Double {
        fun one(): Double {
            if (a.size != 1) throw IllegalArgumentException("$name membutuhkan 1 argumen")
            return a[0]
        }
        return when (name) {
            "sqrt" -> one().let { if (it < 0) throw ArithmeticException("sqrt bilangan negatif") else Math.sqrt(it) }
            "cbrt" -> Math.cbrt(one())
            "abs" -> Math.abs(one())
            "sin" -> Math.sin(one())
            "cos" -> Math.cos(one())
            "tan" -> Math.tan(one())
            "asin" -> Math.asin(one())
            "acos" -> Math.acos(one())
            "atan" -> Math.atan(one())
            "ln" -> Math.log(one())
            "log", "log10" -> Math.log10(one())
            "log2" -> Math.log(one()) / Math.log(2.0)
            "exp" -> Math.exp(one())
            "floor" -> Math.floor(one())
            "ceil" -> Math.ceil(one())
            "round" -> Math.round(one()).toDouble()
            "rad" -> Math.toRadians(one())
            "deg" -> Math.toDegrees(one())
            "min" -> a.minOrNull() ?: throw IllegalArgumentException("min butuh argumen")
            "max" -> a.maxOrNull() ?: throw IllegalArgumentException("max butuh argumen")
            "pow" -> if (a.size == 2) Math.pow(a[0], a[1]) else throw IllegalArgumentException("pow butuh 2 argumen")
            else -> throw IllegalArgumentException("Fungsi '$name' tidak dikenal")
        }
    }

    companion object {
        fun format(v: Double): String {
            if (v.isInfinite()) return if (v > 0) "∞" else "-∞"
            if (v == Math.rint(v) && Math.abs(v) < 1e15) return v.toLong().toString()
            val s = String.format(Locale.US, "%.10f", v).trimEnd('0').trimEnd('.')
            return if (Math.abs(v) < 1e-6 || Math.abs(v) >= 1e15) v.toString() else s
        }
    }
}

// ---------------------------------------------------------------------
// local_notes
// ---------------------------------------------------------------------
class LocalNotesTool(private val notes: NotesRepository) : AgentTool {
    override val name = "local_notes"
    override val displayName = "Local Notes"
    override val description =
        "Memori jangka panjang agent di database lokal. Aksi: save (simpan/timpa catatan berdasarkan title), " +
            "read (baca catatan), list (daftar judul), search (cari teks), delete (hapus)."
    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("Aksi yang dilakukan", listOf("save", "read", "list", "search", "delete")),
        "title" to Schema.string("Judul/kunci catatan (untuk save, read, delete)"),
        "content" to Schema.string("Isi catatan (untuk save)"),
        "query" to Schema.string("Kata kunci pencarian (untuk search)")
    )

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    override suspend fun execute(args: JsonObject): String {
        val action = args.string("action")?.lowercase() ?: throw IllegalArgumentException("Parameter action wajib")
        return when (action) {
            "save" -> {
                val title = args.string("title") ?: throw IllegalArgumentException("title wajib untuk save")
                val content = args.string("content") ?: throw IllegalArgumentException("content wajib untuk save")
                notes.save(title, content)
                "Catatan '$title' tersimpan (${content.length} karakter)."
            }
            "read" -> {
                val title = args.string("title") ?: throw IllegalArgumentException("title wajib untuk read")
                val n = notes.read(title) ?: return "Catatan '$title' tidak ditemukan."
                "# ${n.title}\n(diperbarui ${dateFmt.format(Date(n.updatedAt))})\n\n${n.content}"
            }
            "list" -> {
                val all = notes.list()
                if (all.isEmpty()) "Belum ada catatan."
                else all.joinToString("\n") { "- ${it.title} (${dateFmt.format(Date(it.updatedAt))})" }
            }
            "search" -> {
                val q = args.string("query") ?: args.string("title")
                    ?: throw IllegalArgumentException("query wajib untuk search")
                val found = notes.search(q)
                if (found.isEmpty()) "Tidak ada catatan yang cocok dengan '$q'."
                else found.joinToString("\n\n") { "## ${it.title}\n${it.content.take(600)}" }
            }
            "delete" -> {
                val title = args.string("title") ?: throw IllegalArgumentException("title wajib untuk delete")
                if (notes.delete(title)) "Catatan '$title' dihapus." else "Catatan '$title' tidak ditemukan."
            }
            else -> throw IllegalArgumentException("Aksi '$action' tidak dikenal")
        }
    }
}
