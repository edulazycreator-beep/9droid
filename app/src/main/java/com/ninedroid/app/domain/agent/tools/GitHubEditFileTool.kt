package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.llm.Schema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException

/**
 * Edit file GitHub dengan "ganti teks persis" (old_text → new_text) lalu commit langsung.
 * Hanya bagian yang berubah yang dikirim model, jadi jauh lebih hemat daripada menulis ulang file.
 */
class GitHubEditFileTool(private val files: GitHubFiles) : AgentTool {

    override val name = NAME
    override val displayName = "Edit File GitHub"
    override val description =
        "Ubah file di repo GitHub dengan mengganti potongan teks persis (old_text → new_text), lalu commit. " +
            "old_text harus sama persis dengan isi file (termasuk spasi & indentasi) dan unik; sertakan 2–3 baris " +
            "di sekitarnya agar unik. Bisa beberapa edit sekaligus lewat 'edits' dalam satu commit. " +
            "Untuk membuat file baru: old_text kosong dan new_text berisi seluruh isi file. " +
            "Gunakan ini, BUKAN menulis ulang seluruh file, untuk setiap perubahan pada file yang sudah ada."

    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            put("repo", Schema.string("'owner/repo', URL GitHub, atau nama repo milik pemilik token"))
            put("path", Schema.string("Path file di repo"))
            put("old_text", Schema.string("Teks lama yang persis ada di file (kosong = buat file baru)"))
            put("new_text", Schema.string("Teks pengganti"))
            putJsonObject("edits") {
                put("type", "array")
                put("description", "Opsional. Beberapa edit sekaligus, diterapkan berurutan dalam satu commit.")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("old_text", Schema.string("Teks lama persis"))
                        put("new_text", Schema.string("Teks pengganti"))
                    }
                    putJsonArray("required") {
                        add(JsonPrimitive("old_text"))
                        add(JsonPrimitive("new_text"))
                    }
                }
            }
            put("replace_all", Schema.boolean("Opsional. Ganti semua kemunculan old_text (default false)."))
            put("branch", Schema.string("Opsional. Branch tujuan. Default: branch utama."))
            put("message", Schema.string("Opsional. Pesan commit."))
        }
        putJsonArray("required") {
            add(JsonPrimitive("repo"))
            add(JsonPrimitive("path"))
        }
    }

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(
        needsConfirm = true,
        summary = "Edit ${args.string("path") ?: "?"} di ${args.string("repo") ?: "?"}",
        detail = GitHubFiles.diffPreview(parseEdits(args).map { it.old to it.new }),
        scope = GitHubFiles.scopeOf(args.string("repo"))
    )

    override fun targetUrl(args: JsonObject): String = GitHubApi.API

    private data class Edit(val old: String, val new: String)

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val path = (args.string("path") ?: throw IllegalArgumentException("Parameter 'path' wajib diisi")).trim().trimStart('/')
        val branch = args.string("branch")?.trim()?.takeIf { it.isNotBlank() } ?: files.defaultBranch(token, repo)
        val replaceAll = (args["replace_all"] as? JsonPrimitive)?.booleanOrNull == true
        val edits = parseEdits(args)
        if (edits.isEmpty()) throw IllegalArgumentException("Isi old_text/new_text atau 'edits'.")

        val current = files.getForEdit(token, repo, path, branch)

        // Buat file baru.
        if (current == null) {
            if (edits.size != 1 || edits[0].old.isNotEmpty()) {
                throw IOException("File $path belum ada di $repo @$branch. Untuk membuat file baru, kosongkan old_text.")
            }
            val sha = files.put(token, repo, path, branch, edits[0].new, null, args.string("message") ?: "Buat $path")
            return "File baru $path dibuat di $repo @$branch (${edits[0].new.lines().size} baris) · commit $sha"
        }

        val original = current.text
        val crlf = original.contains("\r\n")
        var text = if (crlf) original.replace("\r\n", "\n") else original
        val changedLines = mutableListOf<Int>()

        edits.forEachIndexed { i, e ->
            val label = if (edits.size > 1) "Edit #${i + 1}: " else ""
            if (e.old.isEmpty()) throw IOException("${label}old_text kosong, padahal file sudah ada. Isi teks yang mau diganti.")
            val old = e.old.replace("\r\n", "\n")
            val new = e.new.replace("\r\n", "\n")
            val count = occurrences(text, old)
            when {
                count == 0 -> throw IOException(label + notFoundMessage(text, old, path))
                count > 1 && !replaceAll -> {
                    val lines = positions(text, old).map { lineOf(text, it) }
                    throw IOException(
                        "${label}old_text muncul $count kali (baris ${lines.joinToString()}). " +
                            "Tambahkan baris di sekitarnya agar unik, atau set replace_all=true."
                    )
                }
            }
            positions(text, old).let { pos -> (if (replaceAll) pos else pos.take(1)).forEach { changedLines += lineOf(text, it) } }
            text = if (replaceAll) text.replace(old, new) else text.replaceFirst(old, new)
        }

        val output = if (crlf) text.replace("\n", "\r\n") else text
        if (output == original) return "Tidak ada perubahan: new_text sama dengan old_text."
        val message = args.string("message")?.takeIf { it.isNotBlank() }
            ?: "Edit $path${if (edits.size > 1) " (${edits.size} perubahan)" else ""}"
        val sha = files.put(token, repo, path, branch, output, current.sha, message)

        val before = original.lines().size
        val after = output.lines().size
        return buildString {
            append("Berhasil: $path di $repo @$branch diperbarui · commit $sha")
            append("\nBaris yang diubah sekitar: ${changedLines.distinct().sorted().joinToString()}")
            append(" · jumlah baris $before → $after.")
            append("\nBila perlu memeriksa hasil, baca bagian itu saja dengan github_read_file.")
        }
    }

    private fun parseEdits(args: JsonObject): List<Edit> {
        val list = mutableListOf<Edit>()
        val raw = args["edits"]
        val arr = when (raw) {
            is JsonArray -> raw
            is JsonPrimitive -> raw.contentOrNull?.let { runCatching { LlmJson.parseToJsonElement(it) as? JsonArray }.getOrNull() }
            else -> null
        }
        arr?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val old = (o["old_text"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val new = (o["new_text"] as? JsonPrimitive)?.contentOrNull ?: ""
            list += Edit(old, new)
        }
        val single = (args["old_text"] as? JsonPrimitive)?.contentOrNull
        val singleNew = (args["new_text"] as? JsonPrimitive)?.contentOrNull
        if (list.isEmpty() && singleNew != null) list += Edit(single.orEmpty(), singleNew)
        return list
    }

    private fun occurrences(text: String, needle: String): Int = positions(text, needle).size

    private fun positions(text: String, needle: String): List<Int> {
        if (needle.isEmpty()) return emptyList()
        val out = mutableListOf<Int>()
        var i = text.indexOf(needle)
        while (i >= 0) {
            out += i
            i = text.indexOf(needle, i + needle.length)
        }
        return out
    }

    private fun lineOf(text: String, index: Int): Int = text.substring(0, index).count { it == '\n' } + 1

    /** Pesan "tidak ditemukan" yang membantu model memperbaiki old_text sendiri. */
    private fun notFoundMessage(text: String, old: String, path: String): String {
        val lines = text.split('\n')
        val firstOld = old.split('\n').map { it.trim() }.firstOrNull { it.length >= 3 }
        val sb = StringBuilder("old_text tidak ditemukan persis di $path.")
        // Cocok bila spasi/indentasi diabaikan?
        val normOld = old.split('\n').joinToString("\n") { it.trim() }.trim()
        val normText = lines.joinToString("\n") { it.trim() }
        if (normOld.isNotEmpty() && normText.contains(normOld)) {
            sb.append(" Teksnya ada, tapi spasi/indentasi berbeda — salin persis dari hasil github_read_file.")
        }
        if (firstOld != null) {
            val hits = lines.withIndex().filter { it.value.contains(firstOld) || similar(it.value.trim(), firstOld) }.take(3)
            if (hits.isNotEmpty()) {
                sb.append("\nBagian yang mirip:")
                hits.forEach { h ->
                    val from = (h.index - 2).coerceAtLeast(0)
                    val to = (h.index + 4).coerceAtMost(lines.lastIndex)
                    sb.append("\n--- baris ${from + 1}–${to + 1} ---")
                    for (k in from..to) sb.append("\n${k + 1} | ${lines[k]}")
                }
            } else {
                sb.append(" Tidak ada baris yang mirip; baca ulang file dengan github_read_file atau cari dengan github_grep.")
            }
        }
        return sb.toString()
    }

    private fun similar(a: String, b: String): Boolean {
        if (a.length < 3 || b.length < 3) return false
        val shorter = if (a.length < b.length) a else b
        val longer = if (a.length < b.length) b else a
        if (shorter.length < longer.length * 0.6) return false
        val tokensA = a.lowercase().split(Regex("\\W+")).filter { it.length > 2 }.toSet()
        val tokensB = b.lowercase().split(Regex("\\W+")).filter { it.length > 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        val overlap = tokensA.intersect(tokensB).size.toDouble() / maxOf(tokensA.size, tokensB.size)
        return overlap >= 0.6
    }

    companion object {
        const val NAME = "github_edit_file"
    }
}
