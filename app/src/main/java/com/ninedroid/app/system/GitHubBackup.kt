package com.ninedroid.app.system

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.repository.ConfigTransferRepository
import com.ninedroid.app.data.repository.ImportResult
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubApi.Companion.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Backup konfigurasi (provider, group, agent, tool kustom, server MCP) ke repo GitHub private.
 * API key dan header berisi token TIDAK ikut dicadangkan.
 */
class GitHubBackup(
    private val github: GitHubApi,
    private val config: ConfigTransferRepository,
    private val settings: SettingsRepository
) {
    data class Target(val owner: String, val repo: String) {
        override fun toString() = "$owner/$repo"
    }

    private suspend fun target(token: String): Target {
        val raw = settings.current.backupRepo.trim().ifBlank { "9droid-backup" }
            .removePrefix("https://github.com/").trimEnd('/')
        val parts = raw.split('/').filter { it.isNotBlank() }
        return if (parts.size >= 2) Target(parts[0], parts[1]) else Target(github.login(token), raw)
    }

    /** Buat repo private bila belum ada. */
    private suspend fun ensureRepo(token: String, t: Target) {
        val r = github.call(token, "GET", "/repos/${t.owner}/${t.repo}")
        if (r.ok) return
        if (r.code != 404) r.requireOk("Gagal membaca repo backup")
        val body = buildJsonObject {
            put("name", t.repo)
            put("private", true)
            put("auto_init", true)
            put("description", "Backup konfigurasi 9droid (tanpa API key)")
        }
        val created = github.call(token, "POST", "/user/repos", body.toString())
        when {
            created.ok -> Unit
            created.code == 403 || created.code == 404 -> throw IOException(
                "Tidak bisa membuat repo ${t}. Buat repo private '${t.repo}' secara manual di GitHub, " +
                    "atau beri token izin 'Administration: Read and write'."
            )
            else -> created.requireOk("Gagal membuat repo backup")
        }
    }

    suspend fun backup(): String {
        val token = github.requireToken()
        val t = target(token)
        ensureRepo(token, t)
        val content = config.export(includeSecrets = false)
        val path = "/repos/${t.owner}/${t.repo}/contents/$FILE"
        val existing = github.call(token, "GET", path)
        val sha = if (existing.ok) existing.json().str("sha") else null
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val body = buildJsonObject {
            put("message", "Backup 9droid $stamp")
            put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
            if (sha != null) put("sha", sha)
        }
        val r = github.call(token, "PUT", path, body.toString())
        if (r.code == 403) throw IOException("Akses ditolak. Beri token izin 'Contents: Read and write' untuk repo ${t}.")
        r.requireOk("Gagal menyimpan backup")
        settings.update { it.copy(lastBackupAt = System.currentTimeMillis()) }
        return "Backup tersimpan di $t"
    }

    suspend fun restore(): ImportResult {
        val token = github.requireToken()
        val t = target(token)
        val r = github.call(token, "GET", "/repos/${t.owner}/${t.repo}/contents/$FILE")
        if (r.code == 404) throw IOException("Belum ada backup di $t")
        r.requireOk("Gagal mengambil backup")
        val encoded = r.json().str("content") ?: throw IOException("File backup kosong")
        val raw = String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8)
        return config.import(raw)
    }

    companion object {
        const val FILE = "9droid-config.json"
    }
}

/** Backup otomatis harian di latar belakang. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? NineDroidApplication ?: return Result.failure()
        if (!app.container.settingsRepository.current.autoBackup) return Result.success()
        return try {
            app.container.gitHubBackup.backup()
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

object BackupScheduler {
    private const val WORK = "ninedroid_github_backup"

    fun apply(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val req = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}
