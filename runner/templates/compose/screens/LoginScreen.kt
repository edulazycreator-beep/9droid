package __PKG__.ui.screens.template

// Template layar Login — dibuat 9droid. Ganti logika onLogin dengan autentikasi sungguhan.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandAvatar
import __PKG__.ui.components.BrandButton
import __PKG__.ui.components.BrandIcons
import __PKG__.ui.components.BrandTextField

@Composable
fun LoginScreen(
    appName: String = "__NAME__",
    loading: Boolean = false,
    errorMessage: String? = null,
    onLogin: (email: String, password: String) -> Unit = { _, _ -> },
    onRegister: () -> Unit = {},
    onForgotPassword: () -> Unit = {},
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    val emailError = if (tried && !email.contains("@")) "Email belum benar" else null
    val passError = if (tried && password.length < 6) "Minimal 6 karakter" else null
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            BrandAvatar(appName, size = 64.dp)
            Spacer(Modifier.height(20.dp))
            Text("Masuk ke $appName", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Senang bertemu lagi!", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            BrandTextField(email, { email = it }, label = "Email", leading = BrandIcons.Mail, error = emailError, keyboardType = KeyboardType.Email)
            Spacer(Modifier.height(12.dp))
            BrandTextField(password, { password = it }, label = "Kata sandi", leading = BrandIcons.Lock, password = true, error = passError)
            TextButton(onClick = onForgotPassword, modifier = Modifier.align(Alignment.End)) { Text("Lupa kata sandi?") }
            if (errorMessage != null) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
            BrandButton(
                "Masuk",
                onClick = {
                    tried = true
                    if (email.contains("@") && password.length >= 6) onLogin(email.trim(), password)
                },
                loading = loading,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text("Belum punya akun?", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onRegister) { Text("Daftar") }
            }
        }
    }
}
