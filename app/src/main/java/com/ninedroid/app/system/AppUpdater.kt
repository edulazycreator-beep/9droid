package com.ninedroid.app.system

import android.content.Context
import com.ninedroid.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Update di dalam aplikasi: cek rilis terbaru di GitHub (tag v1.0.<nomor build>),
 * unduh APK-nya, lalu buka layar pemasangan Android.
 */
class AppUpdater(private val context: Context, private val client: OkHttpClient, private val installer: ApkInstaller) {

    data class Release(val versionCode: Int, val name: String, val notes: String, val apkUrl: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** null bila sudah versi terbaru (atau rilis belum ada). */
    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@withContext null
            val o = json.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject ?: return@withContext null
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@withContext null
            val code = tag.substringAfterLast('.').toIntOrNull() ?: return@withContext null
            // Rilis berisi APK per prosesor: pilih yang cocok dengan HP ini (arm64 → 9droid.apk, 32-bit → 9droid-32bit.apk).
            val apks = (o["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                ?.filter { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true }.orEmpty()
            val is64 = android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")
            val wanted = if (is64) "9droid.apk" else "9droid-32bit.apk"
            val apk = (apks.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == wanted } ?: apks.firstOrNull())
                ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull ?: return@withContext null
            if (code <= BuildConfig.VERSION_CODE) return@withContext null
            Release(
                code,
                o["name"]?.jsonPrimitive?.contentOrNull ?: tag,
                o["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .lineSequence().filterNot { it.startsWith("Co-Authored-By") || it.startsWith("Claude-Session") }
                    .joinToString("\n").trim(),
                apk
            )
        }
    }

    /** Unduh lalu buka pemasang. false = perlu izin "pasang aplikasi tak dikenal" dulu. */
    suspend fun install(release: Release): Boolean {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "apk").apply { mkdirs() }
            val out = File(dir, "9droid-${release.versionCode}.apk")
            if (!out.exists() || out.length() == 0L) {
                client.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Gagal mengunduh update (HTTP ${r.code})")
                    val tmp = File(dir, out.name + ".part")
                    r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.renameTo(out)
                }
            }
            out
        }
        return installer.install(file)
    }

    companion object {
        const val REPO = "edulazycreator-beep/9droid"
    }
}
