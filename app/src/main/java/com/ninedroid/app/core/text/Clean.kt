package com.ninedroid.app.core.text

/**
 * Membersihkan teks hasil copy-paste dari karakter tak terlihat
 * (mis. U+200E left-to-right mark, zero-width space, BOM, NBSP) yang membuat
 * header HTTP ditolak atau model/URL tidak dikenali.
 */
object Clean {
    private fun invisible(c: Char): Boolean {
        val t = Character.getType(c)
        return t == Character.FORMAT.toInt() ||
            t == Character.CONTROL.toInt() ||
            c == ' ' || c == ' ' || c == ' ' || c == '﻿'
    }

    /** API key / token: buang semua spasi & karakter tak terlihat. */
    fun secret(s: String): String = s.filterNot { it.isWhitespace() || invisible(it) }

    /** Nilai header HTTP: hanya ASCII cetak (aturan OkHttp), spasi di tepi dibuang. */
    fun headerValue(s: String): String =
        s.filterNot { invisible(it) }.filter { it == '\t' || it.code in 0x20..0x7E }.trim()

    fun headerName(s: String): String = s.filter { it.code in 0x21..0x7E && it != ':' }

    /** URL, model ID, nama pendek: buang karakter tak terlihat & spasi di tepi. */
    fun token(s: String): String = s.filterNot { invisible(it) }.trim()
}
