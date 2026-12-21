package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.Radius

/**
 * Dialog PIN mode tamu/anak. [enable] = true → atur PIN lalu aktifkan; false → minta PIN untuk keluar.
 */
@Composable
fun GuestPinDialog(enable: Boolean, onDismiss: () -> Unit) {
    val repo = (LocalContext.current.applicationContext as NineDroidApplication).container.settingsRepository
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 400.dp).background(NineColors.Elevated, Radius.Panel).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(if (enable) "Aktifkan mode tamu" else "Keluar dari mode tamu", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            Text(
                if (enable) "Hanya tab Chat yang tampil, tanpa GitHub/VPS/telepon, riwayat chat milikmu disembunyikan, dan biaya dibatasi \$0,05 per jawaban. Buat PIN 4–6 angka untuk keluar."
                else "Masukkan PIN untuk kembali ke mode normal.",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            SoftTextField(value = pin, onValueChange = { pin = it.filter(Char::isDigit).take(6) }, label = "PIN", isSecret = true)
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError) }
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(if (enable) "Aktifkan" else "Keluar", enabled = pin.length >= 4, onClick = {
                    if (enable) {
                        repo.update { it.copy(guestMode = true, guestPin = pin) }
                        onDismiss()
                    } else if (pin == repo.current.guestPin) {
                        repo.update { it.copy(guestMode = false) }
                        onDismiss()
                    } else {
                        error = "PIN salah"
                    }
                })
                GhostButton("Batal", onClick = onDismiss, color = NineColors.TertiaryText)
            }
        }
    }
}
