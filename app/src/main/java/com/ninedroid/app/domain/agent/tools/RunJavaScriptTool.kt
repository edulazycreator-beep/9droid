package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.File
import kotlin.coroutines.coroutineContext
import org.mozilla.javascript.Context as JsContext

/**
 * Jalankan JavaScript langsung di HP (interpreter Rhino, tanpa akses jaringan / sistem).
 * Cocok untuk hitungan presisi, olah data CSV/JSON dari lampiran, dan membuat SVG grafik.
 */
class RunJavaScriptTool : AgentTool {

    override val name = NAME
    override val displayName = "Jalankan JavaScript"
    override val description =
        "Jalankan kode JavaScript (ES6, interpreter Rhino) di HP dan kembalikan output console.log serta nilai ekspresi terakhir. " +
            "Pakai untuk hitungan yang harus tepat, statistik, konversi, mengolah CSV/JSON dari lampiran pengguna, atau membuat SVG grafik. " +
            "Fungsi tersedia: console.log(...), files.list() → nama lampiran, files.read(nama) → isi teks lampiran. " +
            "Tidak ada fetch/DOM/Node.js. Batas waktu 10 detik."

    override val parameters = Schema.obj(
        listOf("code"),
        "code" to Schema.string("Kode JavaScript. Gunakan console.log untuk menampilkan hasil.")
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val code = args.string("code")?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Parameter 'code' wajib diisi")
        val inputs = coroutineContext[RunArtifacts]?.inputFiles.orEmpty()
            .filter { it.kind != AttachmentKind.IMAGE && File(it.path).exists() }
        return withContext(Dispatchers.Default) { run(code, inputs.associate { it.name to it.path }) }
    }

    private class TimedFactory(private val deadline: Long) : ContextFactory() {
        override fun makeContext(): JsContext = super.makeContext().apply {
            @Suppress("DEPRECATION")
            optimizationLevel = -1
            languageVersion = JsContext.VERSION_ES6
            instructionObserverThreshold = 10_000
        }

        override fun observeInstructionCount(cx: JsContext?, instructionCount: Int) {
            if (System.currentTimeMillis() > deadline) throw Error("Waktu habis (maks ${TIMEOUT_MS / 1000} detik)")
        }
    }

    private fun run(code: String, files: Map<String, String>): String {
        val out = StringBuilder()
        val factory = TimedFactory(System.currentTimeMillis() + TIMEOUT_MS)
        val cx = factory.enterContext()
        return try {
            val scope = cx.initSafeStandardObjects()
            fun fn(body: (Array<out Any?>) -> Any?) = object : BaseFunction() {
                override fun call(c: JsContext?, s: Scriptable?, thisObj: Scriptable?, a: Array<out Any?>): Any? = body(a)
            }
            val console = cx.newObject(scope)
            val log = fn { a ->
                if (out.length < MAX_OUT) out.append(a.joinToString(" ") { stringify(it) }).append('\n')
                Undefined.instance
            }
            ScriptableObject.putProperty(console, "log", log)
            ScriptableObject.putProperty(console, "info", log)
            ScriptableObject.putProperty(console, "warn", log)
            ScriptableObject.putProperty(console, "error", log)
            ScriptableObject.putProperty(scope, "console", console)

            val filesObj = cx.newObject(scope)
            ScriptableObject.putProperty(filesObj, "list", fn { cx.newArray(scope, files.keys.toTypedArray<Any>()) })
            ScriptableObject.putProperty(filesObj, "read", fn { a ->
                val name = a.firstOrNull()?.let { JsContext.toString(it) }.orEmpty()
                val path = files[name] ?: files.entries.firstOrNull { it.key.contains(name, true) }?.value
                    ?: throw JsContext.reportRuntimeError("Lampiran '$name' tidak ada. Tersedia: ${files.keys.joinToString()}")
                File(path).readText().take(2_000_000)
            })
            ScriptableObject.putProperty(scope, "files", filesObj)

            val result = cx.evaluateString(scope, code, "kode.js", 1, null)
            buildString {
                if (out.isNotEmpty()) append(out.toString().trimEnd())
                if (result != null && result !is Undefined) {
                    if (isNotEmpty()) append("\n")
                    append("→ ").append(stringify(result))
                }
                if (isEmpty()) append("(selesai tanpa output — pakai console.log untuk menampilkan hasil)")
            }.let { ToolLimits.clip(it) }
        } catch (e: RhinoException) {
            val partial = if (out.isNotEmpty()) "Output sebelum error:\n${out.toString().trimEnd()}\n\n" else ""
            "${partial}Error JavaScript (baris ${e.lineNumber()}): ${e.details()}"
        } catch (e: Error) {
            val partial = if (out.isNotEmpty()) "Output sebelum berhenti:\n${out.toString().trimEnd()}\n\n" else ""
            "$partial${e.message}"
        } finally {
            JsContext.exit()
        }
    }

    /** Ubah nilai JS menjadi teks yang mudah dibaca (objek/array → JSON). */
    private fun stringify(v: Any?): String = when (v) {
        null, is Undefined -> "undefined"
        is NativeArray, is NativeObject -> runCatching {
            val cx = JsContext.getCurrentContext()
            val scope = (v as Scriptable).parentScope ?: v
            org.mozilla.javascript.NativeJSON.stringify(cx, scope, v, null, 2)?.toString()
        }.getOrNull() ?: JsContext.toString(v)
        is Double -> if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        else -> JsContext.toString(v)
    }

    companion object {
        const val NAME = "run_javascript"
        private const val TIMEOUT_MS = 10_000L
        private const val MAX_OUT = 200_000
    }
}
