package com.ninedroid.app

import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.domain.agent.mcp.McpOAuth
import kotlinx.coroutines.launch
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.ninedroid.app.di.LocalAppContainer
import com.ninedroid.app.system.SharedInbox
import com.ninedroid.app.ui.navigation.NineDroidNavHost
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme

class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        com.ninedroid.app.system.AppVisibility.foreground = true
    }

    override fun onStop() {
        com.ninedroid.app.system.AppVisibility.foreground = false
        super.onStop()
        syncVps(minGapMs = 15_000)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val container = (application as NineDroidApplication).container
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                NineDroidTheme {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(NineColors.PageGround)
                    ) {
                        NineDroidNavHost()
                        // Latar di belakang bilah status: isi yang digulir tidak lagi menimpa jam & ikon status (di semua HP).
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .windowInsetsTopHeight(androidx.compose.foundation.layout.WindowInsets.statusBars)
                                .background(NineColors.PageGround)
                        )
                        com.ninedroid.app.ui.mascot.MascotIntro()
                        com.ninedroid.app.ui.components.CrashReportDialog()
                    }
                }
            }
        }
    }

    // Sinkron riwayat/memori/skill/kanvas dengan VPS saat aplikasi dibuka & ditinggalkan.
    override fun onResume() {
        super.onResume()
        syncVps(minGapMs = 60_000)
    }

    private fun syncVps(minGapMs: Long) {
        val container = (application as NineDroidApplication).container
        if (System.currentTimeMillis() - container.vpsSync.lastSync < minGapMs) return
        container.appScope.launch {
            runCatching { container.vpsSync.sync() }
            runCatching { com.ninedroid.app.domain.runner.refreshVpsWidget(applicationContext, container.runnerApi) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Terjemahkan intent share / tile / widget / notifikasi ke [SharedInbox]. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val container = (application as NineDroidApplication).container
        val inbox = container.sharedInbox
        val data = intent.dataString
        if (intent.action == Intent.ACTION_VIEW && McpOAuth.isCallback(data)) {
            finishOAuth(container, data!!)
            return
        }
        if (intent.action == Intent.ACTION_VIEW && data?.startsWith("ninedroid://") == true) {
            // Dari notifikasi VPS: buka chat terkait.
            val sid = data.removePrefix("ninedroid://chat/").substringBefore('?').takeIf { it.isNotBlank() && !it.contains('/') }
            inbox.post(com.ninedroid.app.system.SharedInbox.Payload(sessionId = sid))
            return
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = listOfNotNull(
                    intent.getStringExtra(Intent.EXTRA_SUBJECT),
                    intent.getStringExtra(Intent.EXTRA_TEXT)
                ).joinToString("\n").ifBlank { null }
                val uri = streamExtra(intent)
                inbox.post(SharedInbox.Payload(text = text, uris = listOfNotNull(uri), newChat = true))
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                inbox.post(
                    SharedInbox.Payload(
                        text = intent.getStringExtra(Intent.EXTRA_TEXT),
                        uris = streamListExtra(intent),
                        newChat = true
                    )
                )
            }
            ACTION_NEW_CHAT -> inbox.post(SharedInbox.Payload(newChat = true))
            ACTION_VOICE -> inbox.post(SharedInbox.Payload(newChat = true, startVoice = true))
            ACTION_OPEN_ROUTER -> inbox.post(SharedInbox.Payload(openRouter = true))
        }
    }

    /** Selesaikan login OAuth MCP dari redirect browser, lalu sinkronkan tool server. */
    private fun finishOAuth(container: AppContainer, callback: String) {
        lifecycleScope.launch {
            val message = try {
                val serverId = container.mcpOAuth.complete(callback)
                container.mcpClient.reset(serverId)
                val server = container.toolsRepository.getMcpServer(serverId)
                if (server == null) "Login berhasil"
                else try {
                    val tools = container.mcpClient.listTools(server)
                    container.toolsRepository.updateMcpSync(serverId, tools, null)
                    "Login ${server.name} berhasil · ${tools.size} tool tersedia"
                } catch (e: Exception) {
                    container.toolsRepository.updateMcpSync(serverId, emptyList(), e.message)
                    "Login berhasil, tapi sinkron gagal: ${e.message}"
                }
            } catch (e: Exception) {
                "Login OAuth gagal: ${e.message}"
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun streamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streamListExtra(intent: Intent): List<Uri> =
        (
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            )?.toList().orEmpty()

    companion object {
        const val ACTION_NEW_CHAT = "com.ninedroid.app.action.NEW_CHAT"
        const val ACTION_VOICE = "com.ninedroid.app.action.VOICE"
        const val ACTION_OPEN_ROUTER = "com.ninedroid.app.action.OPEN_ROUTER"
    }
}
