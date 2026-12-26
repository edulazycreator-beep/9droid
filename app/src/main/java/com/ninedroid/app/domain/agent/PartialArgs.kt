package com.ninedroid.app.domain.agent

/**
 * Argumen tool (JSON) yang terpotong batas output: ditutup rapi supaya isi yang SUDAH ditulis model bisa
 * diselamatkan dan disambung, bukan dibuang lalu ditulis ulang dari nol.
 */
internal object PartialArgs {

    /** [cutInText] = terpotong di tengah teks (mis. isi file), jadi teks terakhir belum lengkap. */
    data class Closed(val json: String, val cutInText: Boolean)

    fun close(raw: String): Closed? {
        val stack = StringBuilder()
        val expectKey = ArrayList<Boolean>()
        var inStr = false
        var isKey = false
        var escAt = -1          // posisi '\' dari escape yang belum lengkap
        var need = 0            // sisa digit untuk \uXXXX
        var safeLen = -1
        var safeStack = ""
        fun safe(len: Int) { safeLen = len; safeStack = stack.toString() }
        for (i in raw.indices) {
            val c = raw[i]
            if (inStr) {
                when {
                    need > 0 -> { need--; if (need == 0) escAt = -1 }
                    escAt >= 0 -> if (c == 'u') need = 4 else escAt = -1
                    c == '\\' -> escAt = i
                    c == '"' -> {
                        inStr = false
                        if (isKey) expectKey[expectKey.lastIndex] = false else safe(i + 1)
                    }
                }
                continue
            }
            when (c) {
                '"' -> { inStr = true; isKey = stack.isNotEmpty() && stack.last() == '{' && expectKey.last() }
                '{', '[' -> { stack.append(c); expectKey += (c == '{'); safe(i + 1) }
                '}', ']' -> {
                    if (stack.isEmpty()) return null
                    stack.setLength(stack.length - 1); expectKey.removeAt(expectKey.lastIndex)
                    safe(i + 1)
                }
                ',' -> {
                    if (stack.isEmpty()) return null
                    safe(i)
                    if (stack.last() == '{') expectKey[expectKey.lastIndex] = true
                }
            }
        }
        fun closers(s: String) = s.reversed().map { if (it == '{') '}' else ']' }.joinToString("")
        if (inStr && !isKey) {
            var body = if (escAt >= 0) raw.substring(0, escAt) else raw
            // Pasangan surrogate (emoji) yang terbelah dibuang.
            if (body.isNotEmpty() && body.last().isHighSurrogate()) body = body.dropLast(1)
            return Closed(body + "\"" + closers(stack.toString()), true)
        }
        if (safeLen < 0) return null
        return Closed(raw.substring(0, safeLen) + closers(safeStack), false)
    }

    /**
     * Sambung [add] ke [base]. Model sering mengulang sedikit bagian terakhir → tumpang tindihnya dibuang;
     * bila ia malah memulai dokumen dari awal lagi, isi baru menggantikan yang lama.
     */
    fun join(base: String, add: String): String {
        val head = add.trimStart().take(40).lowercase()
        val restart = head.startsWith("<!doctype") || head.startsWith("<html")
        if (restart && base.trimStart().take(40).lowercase().let { it.startsWith("<!doctype") || it.startsWith("<html") })
            return if (add.length >= base.length * 0.8) add else base + dropRestart(base, add)
        for (k in minOf(1_500, base.length, add.length) downTo 16)
            if (base.regionMatches(base.length - k, add, 0, k)) return base + add.substring(k)
        return base + add
    }

    /** Dokumen dimulai ulang tapi lebih pendek: cari ujung [base] di dalam [add] dan ambil lanjutannya saja. */
    private fun dropRestart(base: String, add: String): String {
        val tail = base.takeLast(60)
        val at = add.indexOf(tail)
        return if (at >= 0) add.substring(at + tail.length) else ""
    }
}

/** Isi besar yang sudah tersimpan tidak dikirim ulang ke model di tiap langkah; diganti penanda pendek ini. */
internal object SavedMarker {
    private const val HEAD = "[[9droid:sudah-tersimpan"
    fun of(chars: Int, how: String) = "$HEAD $chars karakter; ini penanda, bukan isi. $how]]"
    fun isMarker(text: String) = text.contains(HEAD)
    fun reject(text: String) = require(!isMarker(text)) {
        "Yang kamu kirim adalah penanda, bukan isi asli. Baca isi aslinya dulu (canvas action=read / github_read_file), " +
            "atau pakai canvas_id di github_write_files."
    }
}
