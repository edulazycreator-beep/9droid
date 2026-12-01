package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Skills: paket instruksi yang bisa dipanggil dengan "/nama" di chat,
 * atau dimuat sendiri oleh agent saat tugasnya cocok dengan deskripsi skill.
 */
class SkillStore(context: Context) {

    @Serializable
    data class Skill(val name: String, val description: String, val instructions: String)

    private val prefs = context.getSharedPreferences("ninedroid_skills", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Skill.serializer())
    private val _skills = MutableStateFlow(load())
    val skills: StateFlow<List<Skill>> = _skills.asStateFlow()

    // Catatan: dipanggil saat _skills diinisialisasi, jadi JANGAN menyentuh _skills di sini.
    private fun load(): List<Skill> {
        val raw = prefs.getString(KEY, null)
        if (raw == null) {
            prefs.edit().putString(KEY, json.encodeToString(serializer, DEFAULTS)).apply()
            return DEFAULTS
        }
        val list = runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(DEFAULTS)
        // Pengguna lama: tambahkan skill desain (sekali saja; bila dihapus, tidak muncul lagi).
        if (!prefs.getBoolean(K_DESIGN, false)) {
            val have = list.map { it.name.lowercase() }.toSet()
            val merged = (list + com.ninedroid.app.domain.design.DesignSkills.skills.filter { it.name !in have }).sortedBy { it.name }
            prefs.edit().putString(KEY, json.encodeToString(serializer, merged)).putBoolean(K_DESIGN, true).apply()
            return merged
        }
        return list
    }

    private fun save(list: List<Skill>) {
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
        _skills.value = list
    }

    fun all(): List<Skill> = _skills.value

    fun find(name: String): Skill? = all().firstOrNull { it.name.equals(norm(name), true) }

    @Synchronized
    fun upsert(original: String?, skill: Skill) {
        val s = skill.copy(name = norm(skill.name))
        require(s.name.isNotEmpty()) { "Nama skill kosong" }
        val rest = all().filterNot { it.name.equals(original ?: s.name, true) || it.name.equals(s.name, true) }
        save((rest + s).sortedBy { it.name })
    }

    @Synchronized
    fun delete(name: String) = save(all().filterNot { it.name.equals(name, true) })

    fun resetDefaults() = save(DEFAULTS)

    /** "/nama sisa teks" → instruksi skill + permintaan. null bila bukan perintah skill. */
    fun expand(input: String): String? {
        if (!input.startsWith("/")) return null
        val name = input.drop(1).takeWhile { !it.isWhitespace() }
        val skill = find(name) ?: return null
        val rest = input.drop(1 + name.length).trim()
        return "[Skill /${skill.name}]\n${skill.instructions.trim()}\n\n" +
            "Permintaan pengguna: " + rest.ifBlank { "(tidak ada tambahan — jalankan skill dengan asumsi wajar, tanyakan bila benar-benar perlu)" }
    }

    fun promptList(): String = all().joinToString("\n") { "- ${it.name}: ${it.description}" }

    companion object {
        private const val KEY = "skills"
        fun norm(n: String) = n.trim().removePrefix("/").lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(30)

        private const val K_DESIGN = "design_skills_v1"

        val DEFAULTS get() = BASE_DEFAULTS + com.ninedroid.app.domain.design.DesignSkills.skills

        private val BASE_DEFAULTS = listOf(
            Skill(
                "apk", "Buat aplikasi Android lengkap sampai APK siap pasang",
                """Delegasikan ke agent "Android Builder" (bila kamu bukan Android Builder). Alur: tanyakan maksimal 1 hal penting dengan ask_user bila permintaan ambigu → susun daftar tugas → buat repo (type=android) → scaffold → tulis fitur → build (VPS Runner bila tersedia, kalau tidak GitHub Actions) sampai hijau → kirim link APK + ringkasan fitur."""
            ),
            Skill(
                "landing", "Buat landing page/website satu halaman yang rapi lalu publikasikan",
                """Delegasikan ke agent "Web Builder" (bila kamu bukan Web Builder). Desain modern & responsif (mobile-first), satu file index.html dengan CSS/JS di dalamnya, teks dalam bahasa pengguna. Tampilkan dulu di kanvas (type=html) untuk dicek, lalu publikasikan (GitHub Pages / preview runner) dan beri link."""
            ),
            Skill(
                "riset", "Riset mendalam multi-sumber dengan laporan & daftar sumber",
                """Delegasikan ke agent "Peneliti" dengan instruksi riset mendalam: pecah menjadi 3-5 sub-pertanyaan, cari tiap sub-pertanyaan secara paralel, baca sumber primer, bandingkan, lalu tulis laporan terstruktur (ringkasan eksekutif, temuan per bagian, tabel perbandingan bila cocok, kesimpulan) di kanvas (type=markdown) dengan daftar sumber ber-URL."""
            ),
            Skill(
                "dokumen", "Buat file Word/Excel/PDF/PowerPoint yang bisa diunduh",
                """Buat file sungguhan dengan VPS Runner (runner__shell + Python: python-docx untuk Word, openpyxl untuk Excel dengan rumus asli, python-pptx untuk PowerPoint, reportlab untuk PDF). Simpan di /work/hasil/, lalu beri link unduh dengan runner__file_link. Bila runner tidak tersedia, tulis isinya di kanvas (type=markdown) dan jelaskan cara menyimpannya."""
            ),
            Skill(
                "rapikan", "Rapikan & perbaiki tulisan tanpa mengubah maknanya",
                """Perbaiki ejaan, tata bahasa, dan alur teks pengguna; pertahankan makna, gaya, dan bahasanya. Tampilkan hasil akhir saja, lalu daftar singkat perubahan penting (maks 5 poin)."""
            ),
            Skill(
                "ringkas", "Ringkas teks, dokumen, atau halaman web",
                """Ringkas isi yang diberikan (teks, lampiran, atau URL — baca dengan web_fetch) menjadi: 1 kalimat inti, 3-7 poin utama, dan hal yang perlu ditindaklanjuti bila ada. Pakai bahasa pengguna."""
            ),
            Skill(
                "debug", "Cari & perbaiki bug di repo GitHub",
                """Delegasikan ke "Asisten Kode" (bila kamu bukan Asisten Kode). Reproduksi/pahami error dulu (baca log/stack trace), temukan penyebab dengan github_grep & github_read_file, perbaiki seminimal mungkin, verifikasi dengan build/test (runner atau GitHub Actions), lalu jelaskan penyebab & perbaikannya."""
            )
        )
    }
}
