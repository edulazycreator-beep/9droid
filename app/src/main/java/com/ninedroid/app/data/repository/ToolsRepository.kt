package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.CustomToolDao
import com.ninedroid.app.data.local.dao.McpServerDao
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.local.entity.McpServerEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Parameter untuk custom tool. */
@Serializable
data class ToolParam(
    val name: String,
    val description: String = "",
    /** "string" | "number" | "boolean" */
    val type: String = "string",
    val required: Boolean = true
)

/** Tool hasil tools/list dari server MCP. */
@Serializable
data class McpToolInfo(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject = JsonObject(emptyMap()),
    val readOnly: Boolean = false
)

object ToolJson {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val paramList = ListSerializer(ToolParam.serializer())
    private val mcpList = ListSerializer(McpToolInfo.serializer())

    fun encodeParams(p: List<ToolParam>): String = json.encodeToString(paramList, p)
    fun decodeParams(raw: String?): List<ToolParam> =
        if (raw.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(paramList, raw) }.getOrDefault(emptyList())

    fun encodeMcpTools(t: List<McpToolInfo>): String = json.encodeToString(mcpList, t)
    fun decodeMcpTools(raw: String?): List<McpToolInfo> =
        if (raw.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(mcpList, raw) }.getOrDefault(emptyList())
}

/** Repository custom tool & server MCP. */
class ToolsRepository(
    private val customDao: CustomToolDao,
    private val mcpDao: McpServerDao
) {
    val customTools: Flow<List<CustomToolEntity>> = customDao.observeAll()
    val mcpServers: Flow<List<McpServerEntity>> = mcpDao.observeAll()

    suspend fun getCustomTools(): List<CustomToolEntity> = customDao.getAll()
    suspend fun getMcpServers(): List<McpServerEntity> = mcpDao.getAll()
    suspend fun getMcpServer(id: String): McpServerEntity? = mcpDao.getById(id)

    suspend fun saveCustomTool(tool: CustomToolEntity) = customDao.upsert(tool)
    suspend fun deleteCustomTool(id: String) = customDao.delete(id)

    suspend fun saveMcpServer(server: McpServerEntity) = mcpDao.upsert(server)
    suspend fun deleteMcpServer(id: String) = mcpDao.delete(id)
    suspend fun updateMcpSync(id: String, tools: List<McpToolInfo>, error: String?) =
        mcpDao.updateSync(id, ToolJson.encodeMcpTools(tools), System.currentTimeMillis(), error)

    companion object {
        private val nameRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]{1,47}$")
        val RESERVED = setOf("http_request", "web_fetch", "calculator", "local_notes", "github_pages", "delegate_to_agent", "github_read_file", "github_grep", "github_edit_file", "generate_image", "github_create_repo", "github_write_files", "android_scaffold", "github_actions_status", "android_set_icon", "edit_image", "search_knowledge", "run_javascript", "phone_action", "github_save_image", "github_commit_diff", "image_transform")

        fun isValidToolName(name: String): Boolean = nameRegex.matches(name) && name !in RESERVED

        /** Token pengaktifan semua tool dari satu server MCP di profil agent. */
        fun mcpToken(serverId: String) = "mcp:$serverId"
    }
}
