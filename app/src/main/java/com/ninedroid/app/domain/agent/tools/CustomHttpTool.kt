package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Tool HTTP buatan pengguna. Template URL/header/body memakai placeholder `{{nama_param}}`:
 * di URL nilainya di-URL-encode, di body JSON nilainya di-escape sebagai string JSON.
 */
class CustomHttpTool(
    private val entity: CustomToolEntity,
    baseClient: OkHttpClient
) : AgentTool {

    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val params: List<ToolParam> = ToolJson.decodeParams(entity.paramsJson)

    override val name: String = entity.name
    override val displayName: String = entity.name
    override val description: String = entity.description.ifBlank { "Custom HTTP tool ${entity.name}" }

    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            params.forEach { p ->
                putJsonObject(p.name) {
                    put("type", if (p.type in setOf("string", "number", "boolean")) p.type else "string")
                    put("description", p.description.ifBlank { p.name })
                }
            }
        }
        val required = params.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
    }

    private val method: String get() = entity.method.uppercase()

    override fun risk(args: JsonObject): ToolRisk =
        ToolRisk(method != "GET" && method != "HEAD", "$method ${render(entity.urlTemplate, args, Mode.URL)}")

    override fun targetUrl(args: JsonObject): String = render(entity.urlTemplate, args, Mode.URL)

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.IO) {
        params.filter { it.required }.forEach { p ->
            if (value(args, p.name).isNullOrBlank()) throw IllegalArgumentException("Parameter '${p.name}' wajib diisi")
        }
        val url = requireHttpUrl(render(entity.urlTemplate, args, Mode.URL))
        val headers = render(entity.headersTemplate, args, Mode.RAW).lines().mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }
        val bodyText = entity.bodyTemplate.takeIf { it.isNotBlank() }?.let { tpl ->
            val isJson = tpl.trimStart().startsWith("{") || tpl.trimStart().startsWith("[")
            render(tpl, args, if (isJson) Mode.JSON else Mode.RAW)
        }
        val contentType = headers.firstOrNull { it.first.equals("Content-Type", true) }?.second
            ?: if (bodyText?.trimStart()?.startsWith("{") == true) "application/json" else "text/plain"
        val body = when (method) {
            "GET", "HEAD" -> null
            else -> (bodyText ?: "").toRequestBody(contentType.toMediaTypeOrNull())
        }
        val builder = Request.Builder().url(url).method(method, body).header("User-Agent", "9droid-agent/1.0")
        headers.forEach { (k, v) ->
            val name = Clean.headerName(k)
            if (name.isNotBlank()) builder.header(name, Clean.headerValue(v))
        }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            buildString {
                appendLine("HTTP ${resp.code} ${resp.message}".trim())
                appendLine()
                append(ToolLimits.clip(text, ToolLimits.maxOutput - 500))
            }
        }
    }

    private enum class Mode { URL, JSON, RAW }

    private fun value(args: JsonObject, key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull ?: args[key]?.toString()

    private fun render(template: String, args: JsonObject, mode: Mode): String =
        PLACEHOLDER.replace(template) { m ->
            val v = value(args, m.groupValues[1]).orEmpty()
            when (mode) {
                Mode.URL -> URLEncoder.encode(v, "UTF-8").replace("+", "%20")
                Mode.JSON -> v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                Mode.RAW -> v
            }
        }

    companion object {
        private val PLACEHOLDER = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}")
    }
}
