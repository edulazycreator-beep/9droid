package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val GITHUB_MCP_URL = "https://api.githubcopilot.com/mcp/"
private const val TOKEN_URL = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=9droid"

/** Baris "GitHub" di Pengaturan → Integrasi: tempel token, cek, simpan. */
@Composable
fun GitHubRow() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    var login by remember { mutableStateOf<String?>(null) }
    var hasToken by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        val token = runCatching { container.gitHubApi.token() }.getOrNull()
        hasToken = token != null
        login = token?.let { t ->
            runCatching { container.gitHubApi.call(t, "GET", "/user").takeIf { it.ok }?.json()?.let { j ->
                (j["login"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            } }.getOrNull()
        }
    }
    ListRow(
        title = "GitHub",
        subtitle = when {
            login != null -> "Tersambung sebagai @$login · dipakai untuk membuat aplikasi & website (HP dan VPS)"
            hasToken -> "Token tersimpan, tapi tidak bisa dicek — ketuk untuk memperbarui"
            else -> "Belum tersambung · tempel token agar agent bisa membuat repo, commit, dan build"
        },
        subtitleMaxLines = 3,
        leading = { IconBadge(NineIcons.Branch) },
        trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
        horizontalPadding = 18.dp,
        onClick = { open = true }
    )
    if (open) GitHubSheet(connected = login != null || hasToken, onDismiss = { open = false }, onChanged = { version++ })
}

@Composable
private fun GitHubSheet(connected: Boolean, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    Sheet(
        title = "GitHub",
        subtitle = "Agent memakai token ini untuk membuat repo, menulis kode, commit, GitHub Actions, dan GitHub Pages.",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                if (connected) "Ganti token" else "Hubungkan",
                modifier = Modifier.fillMaxWidth(),
                enabled = token.isNotBlank() && !busy,
                loading = busy,
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            val clean = Clean.secret(token.removePrefix("Bearer ").removePrefix("bearer "))
                            val res = container.gitHubApi.call(clean, "GET", "/user")
                            if (!res.ok) throw IllegalStateException(if (res.code == 401) "Token ditolak GitHub (salah atau kedaluwarsa)" else "GitHub HTTP ${res.code}: ${res.message()}")
                            val name = (res.json()["login"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "?"
                            val tools = container.toolsRepository
                            val existing = tools.getMcpServers().firstOrNull { GitHubApi.isGitHubServer(it) }
                            val server = (existing ?: McpServerEntity(id = "github", name = "GitHub", url = GITHUB_MCP_URL))
                                .copy(headers = "Authorization: Bearer $clean", enabled = true)
                            tools.saveMcpServer(server)
                            container.mcpClient.reset(server.id)
                            runCatching { tools.updateMcpSync(server.id, container.mcpClient.listTools(server), null) }
                            isError = false
                            message = "Tersambung sebagai @$name. Agent sudah bisa memakai GitHub."
                            token = ""
                            onChanged()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            isError = true
                            message = e.message ?: e.javaClass.simpleName
                        } finally {
                            busy = false
                        }
                    }
                }
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("1. Buat token", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            Text(
                "Buka halaman pembuatan token (izin repo & workflow sudah tercentang), pilih masa berlaku, lalu Generate token dan salin (ghp_…).",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            GhostButton("Buka halaman token GitHub", icon = NineIcons.Share, onClick = { runCatching { uri.openUri(TOKEN_URL) } })
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("2. Tempel token", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            SoftTextField(
                value = token, onValueChange = { token = it }, label = "Token GitHub",
                placeholder = if (connected) "Tersimpan · tempel untuk mengganti" else "ghp_…",
                isSecret = true, monospace = true,
                supportingText = "Disimpan di HP. Di Mode VPS, token dikirim ke VPS-mu agar agent bisa memakai git & gh."
            )
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (isError) NineColors.StatusError else NineColors.SecondaryText) }
        }
        if (connected) {
            if (confirmRemove) {
                Text("Putuskan GitHub? Agent tidak bisa lagi mengakses repo-mu.", style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                PrimaryButton("Ya, putuskan", onClick = {
                    scope.launch {
                        val tools = container.toolsRepository
                        tools.getMcpServers().filter { GitHubApi.isGitHubServer(it) }.forEach { tools.deleteMcpServer(it.id) }
                        onChanged()
                        onDismiss()
                    }
                })
            } else {
                GhostButton("Putuskan GitHub", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = { confirmRemove = true })
            }
        }
    }
}
