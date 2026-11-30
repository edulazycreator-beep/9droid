package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Simpan gambar dari percakapan (hasil generate/edit atau lampiran) ke repo GitHub, mis. untuk aset website. */
class GitHubSaveImageTool(private val files: GitHubFiles) : AgentTool {

    override val name = NAME
    override val displayName = "Simpan Gambar ke Repo"
    override val description =
        "Simpan gambar dari percakapan ini (hasil generate_image/edit_image atau lampiran pengguna) ke repo GitHub sebagai file, " +
            "mis. 'assets/hero.png' untuk website. 'index' = urutan gambar (1 = pertama); kosong = gambar terakhir. " +
            "Setelah disimpan, rujuk dengan path relatif di HTML (mis. <img src=\"assets/hero.png\">)."

    override val parameters = Schema.obj(
        listOf("repo", "path"),
        "repo" to Schema.string("'owner/repo' atau nama repo milik pemilik token"),
        "path" to Schema.string("Path tujuan, mis. assets/hero.png"),
        "index" to Schema.number("Opsional. Urutan gambar di percakapan ini (1 = pertama). Default: terakhir.")
    )

    override fun risk(args: JsonObject) = ToolRisk(
        true, "Simpan gambar ke ${args.string("repo") ?: "?"}/${args.string("path") ?: "?"}",
        scope = GitHubFiles.scopeOf(args.string("repo"))
    )

    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val run = coroutineContext[RunArtifacts]
        val images = run?.inputImages.orEmpty() + run?.all().orEmpty()
        if (images.isEmpty()) throw IOException("Belum ada gambar di percakapan ini. Buat dulu dengan generate_image.")
        val idx = args.number("index")?.toInt()
        val img = if (idx != null) images.getOrNull(idx - 1) ?: throw IOException("Gambar ke-$idx tidak ada (tersedia ${images.size}).")
        else images.last()
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        var path = (args.string("path") ?: throw IllegalArgumentException("Parameter 'path' wajib diisi")).trim().trimStart('/')
        val ext = File(img.path).extension.ifBlank { "png" }
        if (!path.contains('.')) path = "$path.$ext"
        val bytes = withContext(Dispatchers.IO) { File(img.path).readBytes() }
        val branch = files.defaultBranch(token, repo)
        val sha = files.writeFiles(token, repo, branch, emptyMap(), "Tambah gambar $path", binary = mapOf(path to bytes))
        return "Gambar disimpan ke $repo/$path (${bytes.size / 1024} KB, commit $sha). Rujuk dengan path relatif \"$path\"."
    }

    companion object {
        const val NAME = "github_save_image"
    }
}
