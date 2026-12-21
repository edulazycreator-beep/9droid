package com.ninedroid.app.domain.runner

import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.data.repository.BuiltinAgents
import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.agent.mcp.McpClient

/**
 * Menghubungkan 9droid ke "9droid Runner" di VPS pengguna.
 * Runner adalah server MCP biasa; konektor ini hanya menyederhanakan:
 * tempel satu "kode sambung" → server tersimpan, tool tersinkron,
 * dan agent bawaan yang relevan langsung bisa memakainya.
 */
class RunnerConnector(
    private val tools: ToolsRepository,
    private val mcp: McpClient,
    private val agents: AgentRepository,
    private val builtin: BuiltinAgents,
    private val settings: SettingsRepository
) {

    data class Status(val connected: Boolean, val url: String, val toolCount: Int, val error: String?)

    suspend fun status(): Status {
        val s = tools.getMcpServer(SERVER_ID) ?: return Status(false, "", 0, null)
        val count = ToolJson.decodeMcpTools(s.toolsJson).size
        return Status(true, s.url, count, s.lastError)
    }

    /**
     * @param code "https://alamat/mcp#TOKEN" (hasil perintah `9runner` di VPS),
     *             atau URL & token dipisah spasi/baris.
     * @return jumlah tool yang tersedia.
     */
    suspend fun connect(code: String, autoAllow: Boolean): Int {
        val (url, token) = parse(code)
        val existing = tools.getMcpServer(SERVER_ID)
        val server = McpServerEntity(
            id = SERVER_ID,
            name = SERVER_NAME,
            url = url,
            headers = "Authorization: Bearer $token",
            enabled = true,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        mcp.reset(SERVER_ID)
        val list = mcp.listTools(server) // gagal → exception, tidak ada yang disimpan
        tools.saveMcpServer(server)
        tools.updateMcpSync(SERVER_ID, list, null)
        val tokenName = ToolsRepository.mcpToken(SERVER_ID)
        for (key in AGENT_KEYS) {
            val id = builtin.idOf(key) ?: continue
            val agent = agents.get(id) ?: continue
            if (tokenName !in agent.toolList()) {
                agents.save(agent.copy(enabledTools = (agent.toolList() + tokenName).joinToString(",")))
            }
        }
        if (autoAllow) settings.update { it.copy(allowedScopes = it.allowedScopes + SCOPE) }
        return list.size
    }

    suspend fun disconnect() {
        val tokenName = ToolsRepository.mcpToken(SERVER_ID)
        agents.getAll().filter { tokenName in it.toolList() }.forEach { a ->
            agents.save(a.copy(enabledTools = a.toolList().filterNot { it == tokenName }.joinToString(",")))
        }
        tools.deleteMcpServer(SERVER_ID)
        mcp.reset(SERVER_ID)
        settings.update { it.copy(allowedScopes = it.allowedScopes - SCOPE) }
    }

    companion object {
        const val SERVER_ID = "vps-runner"
        const val SERVER_NAME = "Runner"
        /** Cakupan izin "selalu izinkan" untuk semua tool runner (lihat McpTool.risk). */
        const val SCOPE = "mcp:$SERVER_NAME"
        val AGENT_KEYS = listOf("assistant", "android", "web", "coder")

        fun parse(raw: String): Pair<String, String> {
            val text = Clean.token(raw)
            require(text.isNotEmpty()) { "Kode sambung kosong" }
            val url: String
            val token: String
            if ('#' in text) {
                url = text.substringBefore('#').trim()
                // Baris panjang yang terlipat di terminal kadang tersalin dengan spasi/baris baru di tengah token.
                token = text.substringAfter('#').replace(Regex("\\s+"), "")
            } else {
                val parts = text.split(Regex("\\s+"))
                require(parts.size >= 2) { "Format: https://alamat/mcp#TOKEN" }
                url = parts[0]
                token = parts[1]
            }
            require(url.startsWith("https://") || url.startsWith("http://")) { "Alamat harus diawali https://" }
            require(token.length >= 16) {
                "Token terlalu pendek — kodenya terpotong. Di VPS jalankan: sudo 9runner, lalu salin seluruh baris https://…#… sampai habis"
            }
            val clean = url.trimEnd('/')
            val full = if (clean.endsWith("/mcp")) clean else "$clean/mcp"
            return Clean.token(full) to Clean.secret(token)
        }
    }
}
