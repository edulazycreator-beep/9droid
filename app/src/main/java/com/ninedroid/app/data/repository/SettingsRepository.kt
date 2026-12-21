package com.ninedroid.app.data.repository

import android.content.Context
import com.ninedroid.app.data.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val showRouteBadge: Boolean = true,
    val requestTimeoutSec: Int = 120,
    /** Batas atas global iterasi tool-calling untuk semua agent. */
    val maxAgentIterations: Int = 12,
    /** Interval health check latar belakang (menit). 0 = mati. */
    val healthIntervalMin: Int = 0,
    val notifyKeyErrors: Boolean = true,
    val ttsAutoRead: Boolean = false,
    val onboardingDone: Boolean = false,
    val lastAgentId: String? = null,
    /** Saat semua key grup gagal karena server/jaringan, coba key dari provider lain. */
    val crossProviderFallback: Boolean = true,
    /** Nama repo GitHub private untuk backup konfigurasi. */
    val backupRepo: String = "9droid-backup",
    val autoBackup: Boolean = false,
    val lastBackupAt: Long = 0L,
    val plannerSeeded: Boolean = false,
    /** Batas panjang hasil tool yang dikirim ke model, dalam ribuan karakter. */
    val toolOutputK: Int = 32,
    val autoTokensMigrated: Boolean = false,
    val creatorAgentsSeeded: Boolean = false,
    /** Cakupan yang selalu diizinkan tanpa konfirmasi, mis. "github:nama-repo". */
    val allowedScopes: Set<String> = emptySet(),
    val creatorAgentsV2: Boolean = false,
    val agentsV3: Boolean = false,
    val agentsV4: Boolean = false,
    val smartAssistantSeeded: Boolean = false,
    /** Berapa kali agent boleh lanjut sendiri saat batas langkah tercapai (0 = tanya pengguna). */
    val autoContinueRounds: Int = 2,
    /** Grup router untuk pekerjaan latar (ringkasan konteks, judul). null = pakai grup agent. */
    val utilityGroupId: String? = null,
    /** Penyedia pencarian web: auto (DuckDuckGo/Bing gratis), brave, tavily. */
    val searchProvider: String = "auto",
    /** Agent boleh mengingat fakta penting lintas chat. */
    val memoryEnabled: Boolean = true,
    /** Gaya jawaban global: default, ringkas, penjelasan, formal, santai. */
    val responseStyle: String = "default",
    /** Semua chat dikerjakan agent di VPS Runner (tetap jalan walau aplikasi ditutup). */
    val vpsMode: Boolean = true,
    /** Izin tindakan: ask (tanya dulu), auto (otomatis kecuali yang merusak), full (selalu otomatis). */
    val approvalMode: String = "ask",
    /** Chat yang diberi izin otomatis penuh lewat dialog izin. */
    val autoApproveSessions: Set<String> = emptySet(),
    /** Maksimal pekerjaan agent di HP yang berjalan bersamaan (chat lain antre). */
    val maxParallelRuns: Int = 3,
    /** Bahasa jawaban agent: auto (ikut bahasa pengguna) | id | en | ms. */
    val replyLanguage: String = "auto",
    /** Pilihan "Atur otomatis": hemat | seimbang | kualitas (kosong = belum pernah). */
    val setupPriority: String = "",
    /** Fitur tambahan yang dinyalakan pengguna (pengaturannya tampil di Pengaturan). */
    val enabledExtras: Set<String> = emptySet(),
    /** Batas biaya per jawaban (USD). 0 = tanpa batas. Saat tercapai, agent berhenti & bertanya. */
    val budgetPerReplyUsd: Float = 0f,
    /** Tema: dark | light | system. */
    val theme: String = "dark",
    /** Pengenalan 3 layar sudah dilihat. */
    val introSeen: Boolean = false,
    /** Pilih agent spesialis otomatis dari pesan pertama. */
    val autoAgent: Boolean = true,
    /** Mode belajar: agent menjelaskan langkah & alasannya dengan bahasa sederhana. */
    val learnMode: Boolean = false,
    /** Suara natural (edge-tts di VPS) untuk membacakan jawaban. */
    val naturalVoice: Boolean = true,
    val voiceName: String = "id-ID-GadisNeural",
    /** Mode tamu/anak: hanya Chat, tool terbatas, tanpa GitHub/VPS, batas biaya kecil. Keluar dengan PIN. */
    val guestMode: Boolean = false,
    val guestPin: String = "",
    /** Selalu pakai model offline di HP (bila sudah diunduh). */
    val offlineOnly: Boolean = false,
    /** Agent wajib bertanya sampai paham & minta konfirmasi sebelum mengerjakan tugas besar. */
    val clarifyFirst: Boolean = false,
    /** Grup cadangan saat grup agent gagal (diisi oleh "Atur 3 grup otomatis"). */
    val fallbackGroupId: String? = null,
    /** Tidak dipakai lagi (maskot kini selalu 2D); disimpan agar data lama tetap terbaca. */
    val mascot3d: Boolean = true,
    /** Kepala maskot mengikuti kemiringan HP. */
    val mascotGyro: Boolean = true,
    /** Posisi maskot di chat: corner (pojok kanan bawah), top (di samping nama agent), hide_typing (sembunyi saat mengetik). */
    val mascotPosition: String = "top",
    /** Kurangi animasi (maskot diam, tanpa memantul). */
    val reduceMotion: Boolean = false,
    /** Maskot kecil di pojok chat. */
    val mascotInChat: Boolean = true,
    /** Buka kanvas file otomatis saat agent selesai membuat dokumen. */
    val autoCanvas: Boolean = true,
    /** Ekspresi maskot pilihan pengguna per keadaan agent (JSON keadaan → ekspresi; kosong = bawaan). */
    val mascotMoods: String = "",
    /** Mode panggilan: pengguna bisa memotong saat 9droid bicara. */
    val bargeIn: Boolean = true,
    /** Kamus kata khusus untuk pengenal suara (nama proyek, merek, istilah). */
    val sttVocab: String = "",
    /** Intro maskot saat aplikasi dibuka (maksimal sekali sehari). */
    val mascotIntro: Boolean = true,
    /** Utamakan penyedia/API key yang paling cepat menjawab (diukur otomatis). */
    val preferFast: Boolean = false,
    /** Pertanyaan ringan dijawab lewat jalur cepat: tanpa tool & konteks berat. */
    val fastPath: Boolean = true,
    /** Model ElevenLabs untuk panggilan & bacakan jawaban. */
    val elevenModel: String = "eleven_v4_turbo",
    /** Pengenal suara panggilan memakai ElevenLabs Scribe (bukan Whisper VPS/HP). */
    val elevenStt: Boolean = false,
    /** Nama suara ElevenLabs terpilih (untuk tampilan). */
    val elevenVoiceLabel: String = "",
    /** Tugas besar: agent menyusun rencana & minta persetujuan dulu. */
    val planFirst: Boolean = false,
    /** Mode kerja: direct (Langsung — ala Hermes, bawaan), fast (Cepat), thorough (Hati-hati: tanya, rencana, verifikasi penuh). */
    val workMode: String = "direct",
    /** Tanpa batas langkah (ala Hermes); pengaman: deteksi putaran, batas biaya, tombol Stop. */
    val unlimitedSteps: Boolean = true,
    /** 2–3 saran pesan lanjutan di bawah jawaban terakhir (satu panggilan model kecil per jawaban). */
    val followUps: Boolean = true
)

class SettingsRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("ninedroid_settings", Context.MODE_PRIVATE)
    init {
        // Sekali saja (rombakan ala Hermes): pindahkan pengguna lama ke mode Langsung — tanpa tanya/rencana wajib,
        // izin hanya untuk tindakan berisiko (hapus, push/terbit) — kecuali yang sengaja memilih mode Teliti.
        if (!prefs.getBoolean(K_HERMES_V1, false)) {
            val e = prefs.edit().putBoolean(K_HERMES_V1, true)
            if (prefs.getString(K_WORK_MODE, "auto") != "thorough") {
                e.putString(K_WORK_MODE, "direct").putBoolean(K_CLARIFY, false).putBoolean(K_PLAN_FIRST, false)
                    .putBoolean(K_UNLIMITED, true)
                if (prefs.getString(K_APPROVAL, "ask") == "ask") e.putString(K_APPROVAL, "auto")
            }
            e.apply()
        }
    }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings get() = _settings.value

    private fun load(): AppSettings = AppSettings(
        themeMode = runCatching { ThemeMode.valueOf(prefs.getString(K_THEME, ThemeMode.SYSTEM.name)!!) }
            .getOrDefault(ThemeMode.SYSTEM),
        dynamicColor = prefs.getBoolean(K_DYNAMIC, true),
        showRouteBadge = prefs.getBoolean(K_BADGE, true),
        requestTimeoutSec = prefs.getInt(K_TIMEOUT, 120),
        maxAgentIterations = prefs.getInt(K_MAX_ITER, 12),
        healthIntervalMin = prefs.getInt(K_HEALTH, 0),
        notifyKeyErrors = prefs.getBoolean(K_NOTIFY, true),
        ttsAutoRead = prefs.getBoolean(K_TTS, false),
        onboardingDone = prefs.getBoolean(K_ONBOARD, false),
        lastAgentId = prefs.getString(K_LAST_AGENT, null),
        crossProviderFallback = prefs.getBoolean(K_CROSS, true),
        backupRepo = prefs.getString(K_BACKUP_REPO, "9droid-backup") ?: "9droid-backup",
        autoBackup = prefs.getBoolean(K_AUTO_BACKUP, false),
        lastBackupAt = prefs.getLong(K_LAST_BACKUP, 0L),
        plannerSeeded = prefs.getBoolean(K_PLANNER, false),
        toolOutputK = prefs.getInt(K_TOOL_OUT, 32),
        autoTokensMigrated = prefs.getBoolean(K_AUTO_TOK, false),
        creatorAgentsSeeded = prefs.getBoolean(K_CREATORS, false),
        allowedScopes = prefs.getStringSet(K_SCOPES, emptySet())?.toSet() ?: emptySet(),
        creatorAgentsV2 = prefs.getBoolean(K_CREATORS_V2, false),
        agentsV3 = prefs.getBoolean(K_AGENTS_V3, false),
        agentsV4 = prefs.getBoolean(K_AGENTS_V4, false),
        smartAssistantSeeded = prefs.getBoolean(K_SMART, false),
        autoContinueRounds = prefs.getInt(K_AUTO_CONT, 2),
        utilityGroupId = prefs.getString(K_UTILITY, null),
        searchProvider = prefs.getString(K_SEARCH, "auto") ?: "auto",
        memoryEnabled = prefs.getBoolean(K_MEMORY, true),
        responseStyle = prefs.getString(K_STYLE, "default") ?: "default",
        vpsMode = prefs.getBoolean(K_VPS_MODE, true),
        approvalMode = prefs.getString(K_APPROVAL, "ask") ?: "ask",
        autoApproveSessions = prefs.getStringSet(K_AUTO_SESS, emptySet())?.toSet() ?: emptySet(),
        maxParallelRuns = prefs.getInt(K_MAX_PARALLEL, 3),
        replyLanguage = prefs.getString(K_REPLY_LANG, "auto") ?: "auto",
        setupPriority = prefs.getString(K_SETUP_PRIORITY, "") ?: "",
        enabledExtras = prefs.getStringSet(K_EXTRAS, emptySet())?.toSet() ?: emptySet(),
        budgetPerReplyUsd = prefs.getFloat(K_BUDGET, 0f),
        theme = prefs.getString(K_UI_THEME, "dark") ?: "dark",
        introSeen = prefs.getBoolean(K_INTRO, false),
        autoAgent = prefs.getBoolean(K_AUTO_AGENT, true),
        learnMode = prefs.getBoolean(K_LEARN, false),
        naturalVoice = prefs.getBoolean(K_NATURAL, true),
        voiceName = prefs.getString(K_VOICE_NAME, "id-ID-GadisNeural") ?: "id-ID-GadisNeural",
        guestMode = prefs.getBoolean(K_GUEST, false),
        guestPin = prefs.getString(K_GUEST_PIN, "") ?: "",
        offlineOnly = prefs.getBoolean(K_OFFLINE, false),
        clarifyFirst = prefs.getBoolean(K_CLARIFY, false),
        fallbackGroupId = prefs.getString(K_FALLBACK_GROUP, null),
        mascot3d = prefs.getBoolean(K_MASCOT3D, true),
        mascotGyro = prefs.getBoolean(K_MASCOT_GYRO, true),
        mascotPosition = prefs.getString(K_MASCOT_POS, "top") ?: "top",
        reduceMotion = prefs.getBoolean(K_REDUCE_MOTION, false),
        mascotInChat = prefs.getBoolean(K_MASCOT_CHAT, true),
        autoCanvas = prefs.getBoolean(K_AUTO_CANVAS, true),
        mascotMoods = prefs.getString(K_MASCOT_MOODS, "").orEmpty(),
        bargeIn = prefs.getBoolean(K_BARGE_IN, true),
        sttVocab = prefs.getString(K_STT_VOCAB, "") ?: "",
        mascotIntro = prefs.getBoolean(K_MASCOT_INTRO, true),
        preferFast = prefs.getBoolean(K_PREFER_FAST, false),
        fastPath = prefs.getBoolean(K_FAST_PATH, true),
        elevenModel = prefs.getString(K_EL_MODEL, "eleven_v4_turbo") ?: "eleven_v4_turbo",
        elevenStt = prefs.getBoolean(K_EL_STT, false),
        elevenVoiceLabel = prefs.getString(K_EL_VOICE_LABEL, "") ?: "",
        planFirst = prefs.getBoolean(K_PLAN_FIRST, false),
        workMode = (prefs.getString(K_WORK_MODE, "direct") ?: "direct").let { if (it == "auto") "direct" else it },
        unlimitedSteps = prefs.getBoolean(K_UNLIMITED, true),
        followUps = prefs.getBoolean(K_FOLLOW_UPS, true)
    )

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(K_THEME, next.themeMode.name)
            .putBoolean(K_DYNAMIC, next.dynamicColor)
            .putBoolean(K_BADGE, next.showRouteBadge)
            .putInt(K_TIMEOUT, next.requestTimeoutSec)
            .putInt(K_MAX_ITER, next.maxAgentIterations)
            .putInt(K_HEALTH, next.healthIntervalMin)
            .putBoolean(K_NOTIFY, next.notifyKeyErrors)
            .putBoolean(K_TTS, next.ttsAutoRead)
            .putBoolean(K_ONBOARD, next.onboardingDone)
            .putString(K_LAST_AGENT, next.lastAgentId)
            .putBoolean(K_CROSS, next.crossProviderFallback)
            .putString(K_BACKUP_REPO, next.backupRepo)
            .putBoolean(K_AUTO_BACKUP, next.autoBackup)
            .putLong(K_LAST_BACKUP, next.lastBackupAt)
            .putBoolean(K_PLANNER, next.plannerSeeded)
            .putInt(K_TOOL_OUT, next.toolOutputK)
            .putBoolean(K_AUTO_TOK, next.autoTokensMigrated)
            .putBoolean(K_CREATORS, next.creatorAgentsSeeded)
            .putStringSet(K_SCOPES, next.allowedScopes)
            .putBoolean(K_CREATORS_V2, next.creatorAgentsV2)
            .putBoolean(K_AGENTS_V3, next.agentsV3)
            .putBoolean(K_AGENTS_V4, next.agentsV4)
            .putBoolean(K_SMART, next.smartAssistantSeeded)
            .putInt(K_AUTO_CONT, next.autoContinueRounds)
            .putString(K_UTILITY, next.utilityGroupId)
            .putString(K_SEARCH, next.searchProvider)
            .putBoolean(K_MEMORY, next.memoryEnabled)
            .putString(K_STYLE, next.responseStyle)
            .putBoolean(K_VPS_MODE, next.vpsMode)
            .putString(K_APPROVAL, next.approvalMode)
            .putStringSet(K_AUTO_SESS, next.autoApproveSessions)
            .putInt(K_MAX_PARALLEL, next.maxParallelRuns)
            .putString(K_REPLY_LANG, next.replyLanguage)
            .putString(K_SETUP_PRIORITY, next.setupPriority)
            .putStringSet(K_EXTRAS, next.enabledExtras)
            .putFloat(K_BUDGET, next.budgetPerReplyUsd)
            .putString(K_UI_THEME, next.theme)
            .putBoolean(K_INTRO, next.introSeen)
            .putBoolean(K_AUTO_AGENT, next.autoAgent)
            .putBoolean(K_LEARN, next.learnMode)
            .putBoolean(K_NATURAL, next.naturalVoice)
            .putString(K_VOICE_NAME, next.voiceName)
            .putBoolean(K_GUEST, next.guestMode)
            .putString(K_GUEST_PIN, next.guestPin)
            .putBoolean(K_OFFLINE, next.offlineOnly)
            .putBoolean(K_CLARIFY, next.clarifyFirst)
            .putString(K_FALLBACK_GROUP, next.fallbackGroupId)
            .putBoolean(K_MASCOT3D, next.mascot3d)
            .putBoolean(K_MASCOT_GYRO, next.mascotGyro)
            .putString(K_MASCOT_POS, next.mascotPosition)
            .putBoolean(K_REDUCE_MOTION, next.reduceMotion)
            .putBoolean(K_MASCOT_CHAT, next.mascotInChat)
            .putBoolean(K_AUTO_CANVAS, next.autoCanvas)
            .putString(K_MASCOT_MOODS, next.mascotMoods)
            .putBoolean(K_BARGE_IN, next.bargeIn)
            .putString(K_STT_VOCAB, next.sttVocab)
            .putBoolean(K_MASCOT_INTRO, next.mascotIntro)
            .putBoolean(K_PREFER_FAST, next.preferFast)
            .putBoolean(K_FAST_PATH, next.fastPath)
            .putString(K_EL_MODEL, next.elevenModel)
            .putBoolean(K_EL_STT, next.elevenStt)
            .putString(K_EL_VOICE_LABEL, next.elevenVoiceLabel)
            .putBoolean(K_PLAN_FIRST, next.planFirst)
            .putString(K_WORK_MODE, next.workMode)
            .putBoolean(K_UNLIMITED, next.unlimitedSteps)
            .putBoolean(K_FOLLOW_UPS, next.followUps)
            .apply()
        _settings.value = next
    }

    companion object {
        private const val K_THEME = "theme_mode"
        private const val K_DYNAMIC = "dynamic_color"
        private const val K_BADGE = "show_route_badge"
        private const val K_TIMEOUT = "request_timeout"
        private const val K_MAX_ITER = "max_agent_iterations"
        private const val K_HEALTH = "health_interval_min"
        private const val K_NOTIFY = "notify_key_errors"
        private const val K_TTS = "tts_auto_read"
        private const val K_ONBOARD = "onboarding_done"
        private const val K_LAST_AGENT = "last_agent"
        private const val K_CROSS = "cross_provider_fallback"
        private const val K_BACKUP_REPO = "backup_repo"
        private const val K_AUTO_BACKUP = "auto_backup"
        private const val K_LAST_BACKUP = "last_backup_at"
        private const val K_PLANNER = "planner_seeded"
        private const val K_TOOL_OUT = "tool_output_k"
        private const val K_AUTO_TOK = "auto_tokens_migrated"
        private const val K_CREATORS = "creator_agents_seeded"
        private const val K_SCOPES = "allowed_scopes"
        private const val K_CREATORS_V2 = "creator_agents_v2"
        private const val K_AGENTS_V3 = "agents_v3"
        private const val K_AGENTS_V4 = "agents_v4"
        private const val K_SMART = "smart_assistant_seeded"
        private const val K_AUTO_CONT = "auto_continue_rounds"
        private const val K_UTILITY = "utility_group_id"
        private const val K_SEARCH = "search_provider"
        private const val K_MEMORY = "memory_enabled"
        private const val K_STYLE = "response_style"
        private const val K_VPS_MODE = "vps_mode"
        private const val K_APPROVAL = "approval_mode"
        private const val K_AUTO_SESS = "auto_approve_sessions"
        private const val K_MAX_PARALLEL = "max_parallel_runs"
        private const val K_REPLY_LANG = "reply_language"
        private const val K_SETUP_PRIORITY = "setup_priority"
        private const val K_EXTRAS = "enabled_extras"
        private const val K_BUDGET = "budget_per_reply_usd"
        private const val K_UI_THEME = "ui_theme"
        private const val K_INTRO = "intro_seen"
        private const val K_AUTO_AGENT = "auto_agent"
        private const val K_LEARN = "learn_mode"
        private const val K_NATURAL = "natural_voice"
        private const val K_VOICE_NAME = "voice_name"
        private const val K_GUEST = "guest_mode"
        private const val K_GUEST_PIN = "guest_pin"
        private const val K_OFFLINE = "offline_only"
        private const val K_CLARIFY = "clarify_first"
        private const val K_FALLBACK_GROUP = "fallback_group_id"
        private const val K_MASCOT3D = "mascot_3d"
        private const val K_MASCOT_GYRO = "mascot_gyro"
        private const val K_MASCOT_POS = "mascot_position"
        private const val K_REDUCE_MOTION = "reduce_motion"
        private const val K_MASCOT_CHAT = "mascot_in_chat"
        private const val K_AUTO_CANVAS = "auto_canvas"
        private const val K_MASCOT_MOODS = "mascot_moods"
        private const val K_BARGE_IN = "barge_in"
        private const val K_STT_VOCAB = "stt_vocab"
        private const val K_MASCOT_INTRO = "mascot_intro"
        private const val K_PREFER_FAST = "prefer_fast"
        private const val K_FAST_PATH = "fast_path"
        private const val K_EL_MODEL = "eleven_model"
        private const val K_EL_STT = "eleven_stt"
        private const val K_EL_VOICE_LABEL = "eleven_voice_label"
        private const val K_PLAN_FIRST = "plan_first"
        private const val K_WORK_MODE = "work_mode"
        private const val K_UNLIMITED = "unlimited_steps"
        private const val K_FOLLOW_UPS = "follow_ups"
        private const val K_HERMES_V1 = "hermes_mode_v1"
    }
}
