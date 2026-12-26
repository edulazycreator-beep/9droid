package com.ninedroid.app.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Layar chat boleh menyembunyikan bar bawah (saat membaca / agent bekerja) supaya isi chat lebih luas. */
object ChatChrome {
    var hideBar by mutableStateOf(false)
}
