package com.ninedroid.app.ui.components

import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Ubah langkah teknis agent (nama tool + JSON) menjadi kalimat yang mudah dipahami. */
object StepLabels {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun args(step: AgentStep): JsonObject =
        runCatching { json.parseToJsonElement(step.input) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.count(k: String): Int = (this[k] as? JsonArray)?.size ?: 0
    private fun host(url: String?): String = url?.substringAfter("://")?.substringBefore('/')?.removePrefix("www.") ?: "web"
    private fun repo(a: JsonObject) = a.s("repo")?.substringAfter('/')?.let { " $it" } ?: ""
    private fun short(s: String?, n: Int = 48) = s?.replace(Regex("\\s+"), " ")?.let { if (it.length > n) it.take(n) + "…" else it }.orEmpty()

    /** Judul ramah. Nama tool MCP "server__tool" → "Server: tool". */
    fun title(step: AgentStep): String {
        if (step.type != StepType.TOOL_CALL) return step.title
        val raw = step.title
        val a = args(step)
        val tool = raw.substringAfter("__", raw)
        val prefix = raw.substringBefore("__", "")
        val base = when (tool) {
            "github_write_files" -> "Menulis ${a.count("files").takeIf { it > 0 } ?: ""} file ke repo${repo(a)}".replace("  ", " ")
            "github_edit_file" -> "Mengedit ${a.s("path") ?: "file"}"
            "github_read_file" -> "Membaca ${a.s("path") ?: "file"}"
            "github_grep" -> "Mencari \"${short(a.s("pattern") ?: a.s("query"), 30)}\" di repo"
            "github_create_repo" -> "Membuat repo ${a.s("name") ?: ""}".trim()
            "github_commit_diff" -> "Melihat perubahan commit"
            "github_actions_status" -> "Mengecek build GitHub Actions"
            "github_pages" -> "Menerbitkan website (GitHub Pages)"
            "github_save_image" -> "Menyimpan gambar ke repo"
            "android_scaffold" -> "Menyiapkan proyek Android ${a.s("app_name") ?: ""}".trim()
            "android_set_icon" -> "Membuat ikon aplikasi"
            "web_search" -> "Mencari di web: ${short(a.s("query"), 40)}"
            "web_fetch" -> "Membaca ${host(a.s("url"))}"
            "http_request" -> "Memanggil API ${host(a.s("url"))}"
            "calculator" -> "Menghitung"
            "run_javascript" -> "Menjalankan kode JavaScript"
            "generate_image" -> "Membuat gambar"
            "edit_image" -> "Mengedit gambar"
            "image_transform" -> "Mengubah ukuran gambar"
            "update_todos" -> "Memperbarui daftar tugas"
            "memory" -> if (a.s("action") == "delete") "Menghapus dari ingatan" else "Mengingat hal penting"
            "canvas" -> when (a.s("action")) {
                "read" -> "Membaca kanvas"
                "edit" -> "Mengubah kanvas"
                "append" -> "Menyambung isi kanvas"
                else -> "Menulis kanvas ${a.s("title")?.let { "\"${short(it, 30)}\"" } ?: ""}".trim()
            }
            "ask_user" -> "Bertanya ke kamu"
            "load_skill" -> "Memuat skill /${a.s("name") ?: ""}"
            "search_knowledge" -> "Mencari di dokumen: ${short(a.s("query"), 36)}"
            "search_past_chats" -> "Mencari di chat lama: ${short(a.s("query"), 36)}"
            "local_notes" -> "Catatan lokal"
            "phone_action" -> "Aksi di HP"
            "delegate_to_agent" -> "Meminta bantuan ${a.s("agent") ?: "agent lain"}"
            // VPS Runner
            "shell" -> shellTitle(a.s("command").orEmpty())
            "job_status" -> "Menunggu proses di VPS"
            "write_files" -> "Menulis ${a.count("files").takeIf { it > 0 } ?: ""} file di VPS".replace("  ", " ")
            "read_file" -> "Membaca ${a.s("path") ?: "file"} di VPS"
            "list_files" -> "Melihat isi folder di VPS"
            "workspace" -> when (a.s("action")) {
                "find" -> "Mencari ${a.s("pattern") ?: "file"} di workspace"
                "import" -> "Menyalin ${a.s("path") ?: "file"} dari ${a.s("from") ?: "workspace lain"}"
                "restore" -> "Mengembalikan workspace ke snapshot"
                "snapshot" -> "Membuat snapshot workspace"
                else -> "Mengelola workspace"
            }
            "file_link" -> "Membuat link unduh ${a.s("path")?.substringAfterLast('/') ?: ""}".trim()
            "build_android" -> "Build APK${a.s("repo")?.let { " " + it.substringAfter('/') } ?: ""}"
            "publish_preview" -> "Menerbitkan preview website"
            "browse" -> "Membuka ${host(a.s("url"))} (${if (a.s("device") == "desktop") "desktop" else "HP"})"
            "transcribe" -> "Mentranskripsi ${a.s("path")?.substringAfterLast('/') ?: "audio"}"
            "service" -> when (a.s("action")) {
                "deploy" -> "Menjalankan layanan ${a.s("name") ?: ""}".trim()
                "logs" -> "Melihat log layanan ${a.s("name") ?: ""}".trim()
                "stop" -> "Menghentikan layanan ${a.s("name") ?: ""}".trim()
                else -> "Mengelola layanan"
            }
            "database" -> if (a.s("action") == "create") "Menyiapkan database ${a.s("name") ?: ""}".trim() else "Mengelola database"
            "schedule" -> if (a.s("action") == "add") "Membuat jadwal ${short(a.s("name"), 30)}".trim() else "Mengelola jadwal"
            "runner_info" -> "Mengecek kondisi VPS"
            else -> null
        }
        if (base != null) return base
        // Tool MCP lain: "notion__search" → "Notion: search"
        return if (prefix.isNotEmpty()) "${prefix.replaceFirstChar { it.uppercase() }}: ${tool.replace('_', ' ')}" else raw.replace('_', ' ')
    }

    /** Perintah asli (untuk "Detail teknis"), bukan JSON pembungkusnya. */
    fun rawInput(step: AgentStep): String =
        if (step.title.substringAfter("__", step.title) == "shell") args(step).s("command") ?: step.input else step.input

    private fun base(path: String) = path.trim('"', '\'', ';', ')').trimEnd('/').substringAfterLast('/')

    /** Perintah shell → kalimat biasa. Perintah aslinya tetap ada di detail langkah. */
    fun shellTitle(command: String): String {
        val key = command.take(2_000)
        return titles.get(key) ?: describeShell(key).also { titles.put(key, it) }
    }

    private val titles = android.util.LruCache<String, String>(200)

    private fun describeShell(command: String): String {
        // Buang awalan yang tidak penting: cd …, set -e, export, VAR=…, sudo, timeout.
        var c = command.trim()
        while (true) {
            val next = c
                .replaceFirst(Regex("^cd\\s+[^\\n;&|]+\\s*(&&|;|\\n)\\s*"), "")
                .replaceFirst(Regex("^(set\\s+-\\S+(\\s+pipefail)?|export\\s+[^\\n;&]+)\\s*(&&|;|\\n)\\s*"), "")
                .replaceFirst(Regex("^(sudo(\\s+-E)?|timeout\\s+\\S+|time|nohup)\\s+"), "")
                .replaceFirst(Regex("^[A-Z_][A-Z0-9_]*=\\S*\\s+"), "")
                .replaceFirst(Regex("^#[^\\n]*\\n\\s*"), "")
                .trimStart()
            if (next == c || next.isEmpty()) break
            c = next
        }
        val first = c.lineSequence().first()
        // File yang dibuat lewat heredoc: cat > a.py <<'EOF' … lalu mungkin langsung dijalankan.
        Regex("^(?:cat|tee)\\s+(?:<<\\S+\\s*)?>{0,2}\\s*(\\S+)").find(first)?.takeIf { "<<" in first }?.let { m ->
            val name = base(m.groupValues[1])
            val runs = Regex("(?:python3?|node|bash|sh)\\s+\\S*" + Regex.escape(name)).containsMatchIn(c.substringAfter('\n', ""))
            return "Membuat $name" + if (runs) " lalu menjalankannya" else ""
        }
        val words = first.split(Regex("\\s+")).filter { it.isNotBlank() }
        val cmd = base(words.firstOrNull().orEmpty())
        val plain = words.drop(1).takeWhile { it !in setOf("|", "&&", "||", ";", ">", ">>") }.filter { !it.startsWith("-") }
        val target = plain.firstOrNull()?.let { short(base(it), 32) }.orEmpty()
        val last = plain.lastOrNull()?.let { short(base(it), 32) }.orEmpty()
        fun withName(verb: String, name: String, fallback: String) = if (name.isBlank()) fallback else "$verb $name"
        return when (cmd) {
            "python", "python3" -> if ("-c" in words || "<<" in first || target.isBlank() || words.getOrNull(1) == "-") "Menjalankan skrip Python"
                else if ("-m" in words) "Menjalankan modul Python $target" else "Menjalankan $target"
            "node", "bash", "sh", "deno", "bun" -> if (target.isBlank() || "-e" in words || "-c" in words || "<<" in first) "Menjalankan skrip" else "Menjalankan $target"
            "pip", "pip3", "npm", "pnpm", "yarn", "apt", "apt-get", "npx" -> when {
                target in setOf("install", "i", "add", "ci") -> "Memasang paket " + plain.drop(1).take(2).joinToString(", ") { short(it, 24) }
                target == "update" || target == "upgrade" -> "Memperbarui paket"
                else -> "Menjalankan $cmd " + plain.take(2).joinToString(" ") { short(it, 24) }
            }.trim()
            "git" -> when (target) {
                "clone" -> withName("Mengunduh repo", last.takeIf { it != "clone" }.orEmpty().removeSuffix(".git"), "Mengunduh repo")
                "commit" -> "Menyimpan commit"
                "push" -> "Mengirim perubahan ke GitHub"
                "pull", "fetch" -> "Mengambil perubahan terbaru"
                "status", "diff", "log", "show" -> "Memeriksa perubahan"
                "add" -> "Menyiapkan perubahan"
                else -> "Menjalankan git $target".trim()
            }
            "ls", "find", "tree", "du", "pwd" -> "Melihat isi folder"
            "cat", "head", "tail", "less", "wc", "stat", "file" -> withName("Membaca", last, "Membaca file")
            "sed", "awk" -> if ("-i" in words) withName("Mengubah", last, "Mengubah file") else withName("Membaca", last, "Membaca file")
            "grep", "rg", "ag" -> "Mencari teks di file"
            "curl", "wget" -> "Mengambil data dari " + host(words.map { it.trim('"', '\'') }.firstOrNull { it.startsWith("http") })
            "mkdir" -> withName("Membuat folder", last, "Membuat folder")
            "rm", "rmdir" -> withName("Menghapus", last, "Menghapus file")
            "cp" -> withName("Menyalin", target, "Menyalin file")
            "mv" -> withName("Memindahkan", target, "Memindahkan file")
            "unzip", "tar", "zip", "gzip", "7z" -> "Mengolah arsip"
            "ffmpeg", "ffprobe" -> "Mengolah audio/video"
            "gradlew", "gradle" -> "Build proyek Android"
            "pytest", "jest", "vitest" -> "Menjalankan tes"
            "sleep" -> "Menunggu sebentar"
            "echo", "printf" -> "Mencatat hasil"
            "" -> "Menjalankan perintah"
            else -> "Menjalankan ${short(cmd, 30)}"
        }
    }

    /** "Selesai dalam 0 dtk · exit code 0" tidak menambah informasi: titik hijau & durasi sudah cukup. */
    private val PLAIN_OK = Regex("^(✅\\s*)?Selesai dalam .*exit code 0\\b.*$")

    /** Baris kecil di bawah judul (ringkasan hasil), bukan JSON mentah. */
    fun detail(step: AgentStep): String? {
        if (step.type != StepType.TOOL_CALL) return null
        val out = step.output.trim()
        if (out.isBlank()) return if (step.status.name == "RUNNING") "Sedang berjalan…" else null
        val firstLine = out.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("{") && !it.startsWith("---") }
        return firstLine?.takeUnless { PLAIN_OK.matches(it) }?.let { short(it, 90) }
    }
}
