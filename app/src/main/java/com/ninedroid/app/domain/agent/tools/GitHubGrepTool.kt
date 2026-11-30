package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Cari teks/regex di repo GitHub dan kembalikan "path:baris: isi".
 * Membaca file langsung (bukan GitHub code search) sehingga repo baru pun langsung bisa dicari.
 */
class GitHubGrepTool(private val files: GitHubFiles) : AgentTool {

    override val name = NAME
    override val displayName = "Cari di Repo GitHub"
    override val description =
        "Cari teks atau regex di file/folder repo GitHub, hasilnya daftar 'path:nomor_baris: isi baris'. " +
            "Pakai SEBELUM membaca atau mengedit: temukan letak kode yang relevan, lalu baca bagian itu saja " +
            "dengan github_read_file. Juga bisa menampilkan daftar file (pattern kosong)."

    override val parameters = Schema.obj(
        listOf("repo"),
        "repo" to Schema.string("'owner/repo', URL GitHub, atau nama repo milik pemilik token"),
        "pattern" to Schema.string("Teks yang dicari (tidak peka huruf besar/kecil). Kosong = tampilkan daftar file saja."),
        "path" to Schema.string("Opsional. File atau folder untuk membatasi pencarian, mis. 'src/' atau 'index.html'."),
        "regex" to Schema.boolean("Opsional. true bila pattern adalah regex."),
        "ref" to Schema.string("Opsional. Branch/tag/SHA. Default: branch utama."),
        "max_results" to Schema.number("Opsional. Maksimum baris hasil. Default 40.")
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override fun targetUrl(args: JsonObject): String = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val rules = ProjectRules.prefix(files, token, repo)
        val ref = args.string("ref")?.trim()?.takeIf { it.isNotBlank() } ?: files.defaultBranch(token, repo)
        val scope = args.string("path")?.trim()?.trimStart('/').orEmpty()
        val pattern = args.string("pattern").orEmpty()
        val isRegex = (args["regex"] as? JsonPrimitive)?.booleanOrNull == true
        val max = (args.number("max_results")?.toInt() ?: 40).coerceIn(1, 200)

        val (tree, truncated) = files.tree(token, repo, ref)
        val inScope = tree.filter { e ->
            scope.isEmpty() || e.path == scope || e.path.startsWith(scope.trimEnd('/') + "/")
        }
        if (inScope.isEmpty()) return "Tidak ada file di '$scope' ($repo @$ref)."

        if (pattern.isBlank()) {
            return buildString {
                append(rules)
                appendLine("${inScope.size} file di $repo @$ref${if (scope.isNotEmpty()) " / $scope" else ""}:")
                inScope.take(300).forEach { appendLine("${it.path}  (${it.size} B)") }
                if (inScope.size > 300) append("…dan ${inScope.size - 300} file lain. Persempit dengan 'path'.")
            }
        }

        val regex: Regex? = if (isRegex) {
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }
                .getOrElse { throw IllegalArgumentException("Regex tidak valid: ${it.message}") }
        } else null
        val matcher: (String) -> Boolean = { line ->
            regex?.containsMatchIn(line) ?: line.contains(pattern, ignoreCase = true)
        }

        val candidates = inScope
            .filter { it.size in 1..MAX_FILE_BYTES && isTextFile(it.path) }
            .take(MAX_FILES)
        val semaphore = Semaphore(6)
        val perFile: List<Pair<String, List<Pair<Int, String>>>> = coroutineScope {
            candidates.map { entry ->
                async {
                    semaphore.withPermit {
                        val lines = runCatching { files.lines(token, repo, entry.path, ref) }.getOrDefault(emptyList())
                        entry.path to lines.withIndex()
                            .filter { matcher(it.value) }
                            .map { (it.index + 1) to it.value.trim().take(200) }
                    }
                }
            }.awaitAll()
        }

        val hits = perFile.flatMap { (path, matches) -> matches.map { Triple(path, it.first, it.second) } }
        return buildString {
            append(rules)
            if (hits.isEmpty()) {
                append("Tidak ada hasil untuk \"$pattern\" di ${candidates.size} file ($repo @$ref).")
            } else {
                appendLine("${hits.size} hasil untuk \"$pattern\" di $repo @$ref:")
                hits.take(max).forEach { (path, line, text) -> appendLine("$path:$line: $text") }
                if (hits.size > max) appendLine("…${hits.size - max} hasil lain. Persempit dengan 'path' atau pattern yang lebih spesifik.")
            }
            val skipped = inScope.size - candidates.size
            if (skipped > 0) append("\n($skipped file biner/besar atau di luar batas $MAX_FILES file tidak dicari.)")
            if (truncated) append("\n(Daftar file repo terpotong oleh GitHub; persempit dengan 'path'.)")
        }
    }

    private fun isTextFile(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext !in BINARY_EXT
    }

    companion object {
        const val NAME = "github_grep"
        private const val MAX_FILES = 60
        private const val MAX_FILE_BYTES = 400_000L
        private val BINARY_EXT = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "svgz", "pdf", "zip", "gz", "tar", "jar", "aar",
            "apk", "so", "dll", "exe", "bin", "ttf", "otf", "woff", "woff2", "mp3", "mp4", "mov", "wav", "ogg",
            "webm", "keystore", "jks", "class", "dex", "lock"
        )
    }
}
