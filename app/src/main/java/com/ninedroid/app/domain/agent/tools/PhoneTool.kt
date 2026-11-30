package com.ninedroid.app.domain.agent.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Kendali HP: alarm, timer, kalender, buka aplikasi, clipboard, pesan WhatsApp/SMS (disiapkan, pengguna yang menekan kirim),
 * senter, panel pengaturan, dan info perangkat. Aksi yang mengubah sesuatu selalu dikonfirmasi.
 */
class PhoneTool(private val context: Context) : AgentTool {

    override val name = NAME
    override val displayName = "Kendali HP"
    override val description =
        "Lakukan aksi di HP pengguna. action:\n" +
            "- set_alarm: hour, minute, label\n" +
            "- set_timer: seconds, label\n" +
            "- add_event: title, start (yyyy-MM-dd HH:mm), end (opsional), location, description → membuka form kalender terisi\n" +
            "- open_app: app (nama aplikasi, mis. 'YouTube')\n" +
            "- open_url: url\n" +
            "- copy: text → salin ke clipboard\n" +
            "- whatsapp: text, phone (opsional, format 62812…) → membuka WhatsApp dengan pesan terisi\n" +
            "- sms: text, phone → membuka aplikasi SMS dengan pesan terisi\n" +
            "- share: text → lembar bagikan Android\n" +
            "- flashlight: on (true/false)\n" +
            "- settings: panel (wifi | bluetooth | internet | volume | display | battery | location | app)\n" +
            "- device_info: tanggal/jam, baterai, model HP\n" +
            "Pesan tidak pernah dikirim otomatis; pengguna yang menekan kirim."

    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string(
            "Jenis aksi",
            listOf("set_alarm", "set_timer", "add_event", "open_app", "open_url", "copy", "whatsapp", "sms", "share",
                "flashlight", "settings", "device_info")
        ),
        "hour" to Schema.number("Jam 0–23 (set_alarm)"),
        "minute" to Schema.number("Menit 0–59 (set_alarm)"),
        "seconds" to Schema.number("Durasi detik (set_timer)"),
        "label" to Schema.string("Label alarm/timer"),
        "title" to Schema.string("Judul acara"),
        "start" to Schema.string("Mulai acara, format yyyy-MM-dd HH:mm"),
        "end" to Schema.string("Selesai acara, format yyyy-MM-dd HH:mm"),
        "location" to Schema.string("Lokasi acara"),
        "description" to Schema.string("Deskripsi acara"),
        "app" to Schema.string("Nama aplikasi yang dibuka"),
        "url" to Schema.string("URL yang dibuka"),
        "text" to Schema.string("Teks untuk copy/whatsapp/sms/share"),
        "phone" to Schema.string("Nomor telepon tujuan"),
        "on" to Schema.boolean("Senter nyala (true) / mati (false)"),
        "panel" to Schema.string("Panel pengaturan", listOf("wifi", "bluetooth", "internet", "volume", "display", "battery", "location", "app"))
    )

    override fun risk(args: JsonObject): ToolRisk {
        val action = args.string("action").orEmpty()
        val summary = when (action) {
            "set_alarm" -> "Pasang alarm ${args.number("hour")?.toInt() ?: "?"}:${(args.number("minute")?.toInt() ?: 0).toString().padStart(2, '0')}" +
                (args.string("label")?.let { " — $it" } ?: "")
            "set_timer" -> "Pasang timer ${args.number("seconds")?.toInt() ?: "?"} detik"
            "add_event" -> "Tambah acara kalender: ${args.string("title") ?: "?"} (${args.string("start") ?: "?"})"
            "open_app" -> "Buka aplikasi ${args.string("app") ?: "?"}"
            "open_url" -> "Buka ${args.string("url") ?: "?"}"
            "whatsapp" -> "Siapkan pesan WhatsApp${args.string("phone")?.let { " ke $it" } ?: ""}"
            "sms" -> "Siapkan SMS ke ${args.string("phone") ?: "?"}"
            "flashlight" -> "Senter ${if ((args["on"] as? JsonPrimitive)?.booleanOrNull != false) "nyala" else "mati"}"
            else -> "Aksi HP: $action"
        }
        val needs = action !in setOf("device_info", "copy", "share", "settings")
        return ToolRisk(needs, summary)
    }

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.Main) {
        when (val action = args.string("action").orEmpty()) {
            "set_alarm" -> {
                val hour = args.number("hour")?.toInt()?.coerceIn(0, 23) ?: throw IllegalArgumentException("'hour' wajib")
                val minute = (args.number("minute")?.toInt() ?: 0).coerceIn(0, 59)
                start(
                    Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, args.string("label") ?: "9droid")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                )
                "Alarm dipasang pukul ${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}."
            }
            "set_timer" -> {
                val sec = args.number("seconds")?.toInt()?.coerceIn(1, 86_400) ?: throw IllegalArgumentException("'seconds' wajib")
                start(
                    Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, sec)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, args.string("label") ?: "9droid")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                )
                "Timer $sec detik dimulai."
            }
            "add_event" -> {
                val title = args.string("title") ?: throw IllegalArgumentException("'title' wajib")
                val start = parseTime(args.string("start")) ?: throw IllegalArgumentException("'start' wajib, format yyyy-MM-dd HH:mm")
                val end = parseTime(args.string("end")) ?: (start + 60 * 60_000L)
                start(
                    Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.Events.TITLE, title)
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                        .putExtra(CalendarContract.Events.EVENT_LOCATION, args.string("location").orEmpty())
                        .putExtra(CalendarContract.Events.DESCRIPTION, args.string("description").orEmpty())
                )
                "Form kalender dibuka untuk \"$title\" — pengguna tinggal menekan Simpan."
            }
            "open_app" -> {
                val query = args.string("app")?.trim()?.lowercase() ?: throw IllegalArgumentException("'app' wajib")
                val pm = context.packageManager
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = pm.queryIntentActivities(launcher, 0)
                val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == query }
                    ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(query) }
                    ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(query.replace(" ", "")) }
                    ?: throw IllegalArgumentException("Aplikasi '$query' tidak ditemukan di HP.")
                val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
                    ?: throw IllegalStateException("Aplikasi tidak bisa dibuka.")
                start(intent)
                "Membuka ${match.loadLabel(pm)}."
            }
            "open_url" -> {
                val url = args.string("url")?.trim() ?: throw IllegalArgumentException("'url' wajib")
                start(Intent(Intent.ACTION_VIEW, Uri.parse(if (url.contains("://")) url else "https://$url")))
                "Membuka $url."
            }
            "copy" -> {
                val text = args.string("text") ?: throw IllegalArgumentException("'text' wajib")
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("9droid", text))
                "Teks disalin ke clipboard (${text.length} karakter)."
            }
            "whatsapp" -> {
                val text = args.string("text") ?: throw IllegalArgumentException("'text' wajib")
                val phone = args.string("phone")?.filter { it.isDigit() }.orEmpty()
                val uri = Uri.parse("https://wa.me/$phone?text=" + Uri.encode(text))
                start(Intent(Intent.ACTION_VIEW, uri))
                "WhatsApp dibuka dengan pesan terisi${if (phone.isNotEmpty()) " ke $phone" else " (pilih kontak)"}; pengguna menekan kirim."
            }
            "sms" -> {
                val text = args.string("text") ?: throw IllegalArgumentException("'text' wajib")
                val phone = args.string("phone")?.filter { it.isDigit() || it == '+' }.orEmpty()
                start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", text))
                "Aplikasi SMS dibuka dengan pesan terisi; pengguna menekan kirim."
            }
            "share" -> {
                val text = args.string("text") ?: throw IllegalArgumentException("'text' wajib")
                start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Bagikan"))
                "Lembar bagikan dibuka."
            }
            "flashlight" -> {
                val on = (args["on"] as? JsonPrimitive)?.booleanOrNull ?: true
                val cm = context.getSystemService(CameraManager::class.java) ?: throw IllegalStateException("Kamera tidak tersedia")
                val id = cm.cameraIdList.firstOrNull {
                    cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } ?: throw IllegalStateException("HP ini tidak punya senter.")
                cm.setTorchMode(id, on)
                "Senter ${if (on) "dinyalakan" else "dimatikan"}."
            }
            "settings" -> {
                val panel = args.string("panel").orEmpty()
                val intent = when (panel) {
                    "wifi" -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
                    "internet" -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    "volume" -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_VOLUME) else Intent(Settings.ACTION_SOUND_SETTINGS)
                    "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
                    "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                    "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    "app" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    else -> Intent(Settings.ACTION_SETTINGS)
                }
                start(intent)
                "Panel pengaturan '$panel' dibuka."
            }
            "device_info" -> {
                val bm = context.getSystemService(BatteryManager::class.java)
                val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                val charging = bm?.isCharging == true
                val now = SimpleDateFormat("EEEE, d MMMM yyyy HH:mm", Locale("id")).format(Date())
                buildString {
                    appendLine("Waktu: $now (${java.util.TimeZone.getDefault().id})")
                    appendLine("Baterai: ${if (level >= 0) "$level%" else "?"}${if (charging) " (mengisi daya)" else ""}")
                    append("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                }
            }
            else -> throw IllegalArgumentException("Aksi '$action' tidak dikenal.")
        }
    }

    private fun start(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            throw IllegalStateException("Tidak ada aplikasi di HP yang bisa menangani aksi ini.")
        }
    }

    private fun parseTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        for (p in listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd")) {
            runCatching { SimpleDateFormat(p, Locale.US).apply { isLenient = false }.parse(s.trim()) }.getOrNull()
                ?.let { return it.time }
        }
        return null
    }

    companion object {
        const val NAME = "phone_action"
    }
}
