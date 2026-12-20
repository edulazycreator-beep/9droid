package com.ninedroid.app.domain.skills

import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.runner.RunnerApi
import com.ninedroid.app.domain.runner.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Impor skill dari GitHub (format SKILL.md: frontmatter `name`/`description` + instruksi).
 * Satu link bisa berisi banyak skill (mis. repo kumpulan skill) — semuanya ditemukan lalu dipilih.
 * File pendukung (scripts/, references/, …) bisa disalin ke VPS di /uploads/_skills/<nama>/.
 */
class SkillImporter(base: OkHttpClient, private val github: GitHubApi, private val store: SkillStore, private val runner: RunnerApi) {

    private val client = base.newBuilder().readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()

    data class Source(val owner: String, val repo: String, val ref: String?, val path: String)

    data class Found(
        val owner: String, val repo: String, val ref: String,
        val dir: String,               // folder skill di repo ("" = akar)
        val name: String,
        val description: String,
        val body: String,
        val files: List<String>,       // file lain di folder skill (relatif terhadap dir)
        val exists: Boolean            // nama sudah dipakai skill lain di 9droid
    ) {
        val webUrl get() = "https://github.com/$owner/$repo/tree/$ref" + (if (dir.isEmpty()) "" else "/$dir")
    }

    data class Result(val installed: List<String>, val vpsPath: Map<String, String>, val notes: List<String>)

    /** Terima: github.com/o/r[/tree|blob/ref/path], raw.githubusercontent.com/o/r/ref/path, atau o/r[/path]. */
    fun parse(input: String): Source {
        var s = input.trim().removeSuffix("/").removeSuffix(".git")
        s = s.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        val parts: List<String>
        var ref: String? = null
        var path: String
        when {
            s.startsWith("raw.githubusercontent.com/") -> {
                parts = s.removePrefix("raw.githubusercontent.com/").split("/")
                if (parts.size < 3) throw IOException("Link raw tidak lengkap")
                ref = parts[2]
                path = parts.drop(3).joinToString("/")
            }
            else -> {
                parts = s.removePrefix("github.com/").split("/").filter { it.isNotEmpty() }
                if (parts.size < 2) throw IOException("Tempel link repo GitHub, mis. github.com/pemilik/repo")
                path = if (parts.size >= 4 && parts[2] in setOf("tree", "blob")) {
                    ref = parts[3]; parts.drop(4).joinToString("/")
                } else parts.drop(2).joinToString("/")
            }
        }
        if (path.endsWith("SKILL.md", ignoreCase = true)) path = path.substringBeforeLast("/", "")
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (!Regex("[\\w.-]+").matches(owner) || !Regex("[\\w.-]+").matches(repo)) throw IOException("Nama repo tidak valid")
        return Source(owner, repo, ref, path.trim('/'))
    }

    suspend fun scan(input: String): List<Found> {
        val src = parse(input)
        val token = runCatching { github.token() }.getOrNull()
        val ref = src.ref ?: run {
            val info = api(token, "/repos/${src.owner}/${src.repo}")
            info.str("default_branch") ?: "main"
        }
        val tree = api(token, "/repos/${src.owner}/${src.repo}/git/trees/${enc(ref)}?recursive=1")
        val paths = (tree["tree"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            if ((o["type"] as? JsonPrimitive)?.contentOrNull != "blob") null else (o["path"] as? JsonPrimitive)?.contentOrNull
        }
        val prefix = if (src.path.isEmpty()) "" else src.path + "/"
        val skillMds = paths.filter { (it.startsWith(prefix) || it == "${src.path}/SKILL.md") && it.substringAfterLast('/').equals("SKILL.md", true) }
            .sortedBy { it.count { c -> c == '/' } }
            .take(60)
        if (skillMds.isEmpty()) throw IOException("Tidak ada file SKILL.md di link ini. Pastikan link mengarah ke repo/folder skill.")
        val dirs = skillMds.map { it.substringBeforeLast("/", "") }
        return coroutineScope {
            skillMds.zip(dirs).map { (md, dir) ->
                async {
                    runCatching {
                        val text = raw(token, src.owner, src.repo, ref, md)
                        val (meta, body) = frontmatter(text)
                        val name = SkillStore.norm(meta["name"]?.takeIf { it.isNotBlank() } ?: dir.substringAfterLast('/').ifEmpty { src.repo })
                        // File milik folder ini saja (bukan milik skill lain yang bersarang di dalamnya).
                        val nested = dirs.filter { it != dir && (dir.isEmpty() || it.startsWith("$dir/")) }
                        val own = paths.filter { p ->
                            (dir.isEmpty() || p.startsWith("$dir/")) && p != md && nested.none { p.startsWith("$it/") }
                        }.map { if (dir.isEmpty()) it else it.removePrefix("$dir/") }
                            .filterNot { it.startsWith(".") || it.contains("/.") }
                        Found(src.owner, src.repo, ref, dir, name, meta["description"].orEmpty().trim(), body.trim(),
                            if (dir.isEmpty() && dirs.size > 1) emptyList() else own.take(200), store.find(name) != null)
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull().distinctBy { it.name }
        }.ifEmpty { throw IOException("SKILL.md ditemukan tapi tidak bisa dibaca") }
    }

    suspend fun install(skills: List<Found>, copyFiles: Boolean): Result {
        val installed = mutableListOf<String>()
        val vps = mutableMapOf<String, String>()
        val notes = mutableListOf<String>()
        val vpsOn = copyFiles && runCatching { runner.isConnected() }.getOrDefault(false)
        val token = runCatching { github.token() }.getOrNull()
        for (f in skills) {
            var where: String? = null
            if (f.files.isNotEmpty() && vpsOn) {
                runCatching {
                    runner.rawCall("POST", "/api/skills/install", emptyMap(), mapOf(
                        "name" to f.name, "owner" to f.owner, "repo" to f.repo, "ref" to f.ref, "dir" to f.dir,
                        "files" to f.files, "token" to token
                    ))
                }.onSuccess { r ->
                    r.str("error")?.let { notes += "/${f.name}: $it" } ?: run { where = r.str("path") }
                }.onFailure { notes += "/${f.name}: file pendukung gagal disalin ke VPS (${it.message?.take(80)})" }
            }
            val footer = buildString {
                append("\n\n---\nSumber skill: ").append(f.webUrl)
                if (f.files.isNotEmpty()) {
                    if (where != null) {
                        append("\nFile pendukung skill ini ada di VPS: ").append(where)
                            .append("/ — path relatif di instruksi di atas (mis. scripts/…) mengacu ke folder itu. ")
                            .append("Baca/jalankan dari shell VPS bila dibutuhkan.")
                    } else {
                        append("\nFile pendukung (unduh dengan web_fetch bila instruksi membutuhkannya):")
                        f.files.take(40).forEach { rel ->
                            append("\n- ").append(rel).append(": https://raw.githubusercontent.com/${f.owner}/${f.repo}/${f.ref}/")
                                .append(if (f.dir.isEmpty()) rel else "${f.dir}/$rel")
                        }
                        if (f.files.size > 40) append("\n- … ${f.files.size - 40} file lagi di ${f.webUrl}")
                    }
                }
            }
            val desc = f.description.ifBlank { "Skill dari ${f.owner}/${f.repo}" }.take(600)
            store.upsert(null, SkillStore.Skill(f.name, desc, (f.body.take(MAX_BODY) + footer)))
            if (f.body.length > MAX_BODY) notes += "/${f.name}: instruksi dipotong ke ${MAX_BODY / 1000} rb karakter"
            installed += f.name
            where?.let { vps[f.name] = it }
        }
        return Result(installed, vps, notes)
    }

    private suspend fun api(token: String?, path: String): JsonObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(GitHubApi.API + path)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
            .build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            when {
                r.code == 404 -> throw IOException("Repo/branch tidak ditemukan (atau repo private — hubungkan token GitHub di Pengaturan)")
                r.code == 403 || r.code == 429 -> throw IOException("Batas akses GitHub tercapai. Coba lagi nanti, atau hubungkan token GitHub di Pengaturan.")
                !r.isSuccessful -> throw IOException("GitHub menolak (HTTP ${r.code})")
            }
            (runCatching { LlmJson.parseToJsonElement(body) }.getOrNull() as? JsonObject) ?: JsonObject(emptyMap())
        }
    }

    private suspend fun raw(token: String?, owner: String, repo: String, ref: String, path: String): String = withContext(Dispatchers.IO) {
        val url = "https://raw.githubusercontent.com/$owner/$repo/${enc(ref)}/" + path.split("/").joinToString("/") { enc(it) }
        val req = Request.Builder().url(url).apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }.build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Gagal mengunduh $path (HTTP ${r.code})")
            r.body?.string().orEmpty()
        }
    }

    companion object {
        const val MAX_BODY = 60_000

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Frontmatter YAML sederhana: `key: nilai`, nilai berkutip, dan blok `|` / `>` berindentasi. */
        fun frontmatter(text: String): Pair<Map<String, String>, String> {
            val t = text.removePrefix("\uFEFF").replace("\r\n", "\n")
            if (!t.startsWith("---")) return emptyMap<String, String>() to t
            val end = t.indexOf("\n---", 3)
            if (end < 0) return emptyMap<String, String>() to t
            val head = t.substring(3, end).trim('\n')
            val body = t.substring(end + 4).substringAfter('\n', "")
            val meta = mutableMapOf<String, String>()
            val lines = head.lines()
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val m = Regex("^([A-Za-z_][\\w-]*):\\s*(.*)$").find(line)
                if (m == null) { i++; continue }
                val key = m.groupValues[1].lowercase()
                var v = m.groupValues[2].trim()
                if (v == "|" || v == ">" || v == "|-" || v == ">-" || v.isEmpty()) {
                    val block = mutableListOf<String>()
                    i++
                    while (i < lines.size && (lines[i].startsWith(" ") || lines[i].startsWith("\t") || lines[i].isBlank())) {
                        block += lines[i].trim(); i++
                    }
                    v = if (v.startsWith("|")) block.joinToString("\n").trim() else block.filter { it.isNotEmpty() }.joinToString(" ")
                } else {
                    if ((v.startsWith("\"") && v.endsWith("\"") && v.length >= 2) || (v.startsWith("'") && v.endsWith("'") && v.length >= 2)) {
                        v = v.substring(1, v.length - 1).replace("\\\"", "\"").replace("''", "'")
                    }
                    i++
                }
                meta[key] = v
            }
            return meta to body
        }
    }
}
