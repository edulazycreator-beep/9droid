package com.ninedroid.app.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubApi.Companion.str
import com.ninedroid.app.domain.github.GitHubFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/** Unduh APK dari artifact GitHub Actions lalu buka layar instalasi Android. */
class ApkInstaller(
    private val context: Context,
    private val github: GitHubApi,
    private val files: GitHubFiles
) {
    data class RunInfo(val id: Long, val status: String, val conclusion: String?, val url: String, val sha: String?)

    /** Run Actions terbaru (opsional hanya yang sukses). */
    suspend fun latestRun(repoArg: String, successOnly: Boolean = false): RunInfo? {
        val token = github.requireToken()
        val repo = files.resolveRepo(token, repoArg)
        val q = if (successOnly) "?status=success&per_page=1" else "?per_page=1"
        val r = github.call(token, "GET", "/repos/$repo/actions/runs$q")
        if (!r.ok) return null
        val run = (r.json()["workflow_runs"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        return RunInfo(
            id = (run["id"] as? JsonPrimitive)?.longOrNull ?: return null,
            status = run.str("status") ?: "?",
            conclusion = run.str("conclusion"),
            url = run.str("html_url") ?: "https://github.com/$repo/actions",
            sha = run.str("head_sha")?.take(7)
        )
    }

    /** Unduh APK dari run [runId] (atau run sukses terbaru) dan kembalikan file APK. */
    suspend fun download(repoArg: String, runId: Long?): File {
        val token = github.requireToken()
        val repo = files.resolveRepo(token, repoArg)
        val id = runId ?: latestRun(repoArg, successOnly = true)?.id
            ?: throw IOException("Belum ada build yang berhasil di $repo.")
        val arts = github.call(token, "GET", "/repos/$repo/actions/runs/$id/artifacts")
        arts.requireOk("Gagal membaca artifact")
        val list = (arts.json()["artifacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { it.str("expired") != "true" }
        if (list.isEmpty()) throw IOException("Run #$id tidak punya artifact (atau sudah kedaluwarsa).")
        val pick = list.firstOrNull { (it.str("name") ?: "").contains("debug", true) }
            ?: list.firstOrNull { (it.str("name") ?: "").contains("apk", true) } ?: list.first()
        val url = pick.str("archive_download_url") ?: throw IOException("Artifact tanpa URL unduhan")
        val zip = github.download(token, url)
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "apk").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "${repo.name}-$id.apk")
            ZipInputStream(ByteArrayInputStream(zip)).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk", true)) {
                        out.outputStream().use { zin.copyTo(it) }
                        return@withContext out
                    }
                    entry = zin.nextEntry
                }
            }
            throw IOException("Tidak ada file .apk di artifact '${pick.str("name")}'.")
        }
    }

    /** true bila layar instalasi dibuka; false bila pengguna perlu mengizinkan instalasi dari 9droid dulu. */
    fun install(apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }

    companion object {
        private val RUN_URL = Regex("https://github\\.com/([\\w.-]+)/([\\w.-]+)/actions/runs/(\\d+)")

        /** Cari link run Actions di teks: (owner/repo, runId). */
        fun findRun(text: String): Pair<String, Long>? =
            RUN_URL.findAll(text).lastOrNull()?.let { m ->
                "${m.groupValues[1]}/${m.groupValues[2]}" to m.groupValues[3].toLong()
            }
    }
}
