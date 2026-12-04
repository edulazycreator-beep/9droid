package com.ninedroid.app.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius

/** HTML siap tampil untuk artifact React, diagram Mermaid, dan grafik Chart.js. */
object ArtifactHtml {
    private const val REACT = "https://cdnjs.cloudflare.com/ajax/libs/react/18.3.1/umd/react.production.min.js"
    private const val REACT_DOM = "https://cdnjs.cloudflare.com/ajax/libs/react-dom/18.3.1/umd/react-dom.production.min.js"
    private const val BABEL = "https://cdnjs.cloudflare.com/ajax/libs/babel-standalone/7.26.4/babel.min.js"
    private const val CHARTJS = "https://cdnjs.cloudflare.com/ajax/libs/Chart.js/4.4.1/chart.umd.min.js"
    private const val MERMAID = "https://cdnjs.cloudflare.com/ajax/libs/mermaid/10.9.1/mermaid.min.js"

    fun isReact(lang: String, code: String): Boolean {
        val l = lang.trim().lowercase()
        return (l == "jsx" || l == "tsx" || l == "react") && (code.contains("export default") || code.contains("function App"))
    }

    /** Komponen React satu file (`export default function App`) → halaman lengkap (React + Tailwind + Chart.js). */
    fun react(code: String): String {
        val body = code.lines().filterNot { it.trimStart().startsWith("import ") }.joinToString("\n")
            .replace(Regex("export\\s+default\\s+function\\s+(\\w+)"), "function $1")
            .replace(Regex("export\\s+default\\s+(\\w+)\\s*;?"), "")
        val name = Regex("export\\s+default\\s+(?:function\\s+)?(\\w+)").find(code)?.groupValues?.get(1) ?: "App"
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<script src="$REACT"></script><script src="$REACT_DOM"></script><script src="$BABEL"></script>
<script src="https://cdn.tailwindcss.com"></script><script src="$CHARTJS"></script>
<style>body{margin:0;font-family:system-ui,sans-serif}</style></head><body><div id="root"></div>
<script type="text/babel" data-presets="react,typescript" data-filename="App.tsx">
const {useState,useEffect,useMemo,useRef,useCallback,useReducer,Fragment} = React;
$body
ReactDOM.createRoot(document.getElementById('root')).render(React.createElement($name));
</script>
<script>window.onerror=function(m){document.body.insertAdjacentHTML('beforeend','<pre style="color:#c00;white-space:pre-wrap;padding:12px">'+m+'</pre>')}</script>
</body></html>"""
    }

    private fun shell(dark: Boolean, head: String, body: String) = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<script>function rep(){try{Android.height(Math.ceil(document.getElementById('v').getBoundingClientRect().height))}catch(e){}}</script>$head
<style>html,body{margin:0;padding:0;background:${if (dark) "#16161a" else "#ffffff"};color:${if (dark) "#e8e8ea" else "#1a1a1e"};
font-family:system-ui,sans-serif}#v{padding:10px}</style></head><body><div id="v">$body</div>
<script>window.addEventListener('load',function(){setTimeout(rep,60);setTimeout(rep,600)});</script></body></html>"""

    fun mermaid(code: String, dark: Boolean) = shell(
        dark, "<script src=\"$MERMAID\"></script>",
        "<pre class=\"mermaid\">${code.replace("<", "&lt;")}</pre><script>mermaid.initialize({startOnLoad:false,theme:'${if (dark) "dark" else "neutral"}'});" +
            "mermaid.run().then(function(){setTimeout(rep,50);setTimeout(rep,400)},function(e){document.getElementById('v').innerText='Diagram tidak valid: '+e.message;rep()});</script>"
    )

    fun chart(json: String, dark: Boolean) = shell(
        dark, "<script src=\"$CHARTJS\"></script>",
        "<div style=\"position:relative;height:260px\"><canvas id=\"c\"></canvas></div><script>try{var cfg=" + json +
            ";Chart.defaults.color='${if (dark) "#bdbdc4" else "#4a4a52"}';Chart.defaults.borderColor='${if (dark) "#2c2c33" else "#e6e6ea"}';" +
            "cfg.options=Object.assign({responsive:true,maintainAspectRatio:false},cfg.options||{});new Chart(document.getElementById('c'),cfg)}" +
            "catch(e){document.getElementById('v').innerText='Grafik tidak valid: '+e.message}</script>"
    )
}

/** WebView kecil di dalam jawaban yang tingginya mengikuti isi (diagram/grafik). */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun InlineWebView(html: String, minHeight: Int = 120, modifier: Modifier = Modifier) {
    var h by remember { mutableIntStateOf(minHeight) }
    AndroidView(
        modifier = modifier.fillMaxWidth().height(h.dp),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isVerticalScrollBarEnabled = false
                webViewClient = WebViewClient()
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun height(px: Int) {
                        post { h = px.coerceIn(60, 900) }
                    }
                }, "Android")
                loadDataWithBaseURL("https://visual.9droid.local/", html, "text/html", "UTF-8", null)
            }
        }
    )
}

/** Blok ```mermaid / ```chart di jawaban → diagram/grafik sungguhan, dengan tombol lihat kode. */
@Composable
fun VisualBlock(lang: String, code: String) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    var showCode by remember { mutableStateOf(false) }
    val html = remember(code, dark, lang) {
        if (lang.equals("mermaid", true)) ArtifactHtml.mermaid(code, dark) else ArtifactHtml.chart(code, dark)
    }
    Column(Modifier.fillMaxWidth().background(NineColors.Elevated, Radius.Panel).padding(6.dp)) {
        if (showCode) CodeBlock(lang, code) else InlineWebView(html, if (lang.equals("chart", true)) 280 else 160)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (lang.equals("mermaid", true)) "Diagram" else "Grafik", style = MaterialTheme.typography.labelSmall,
                color = NineColors.FaintText, modifier = Modifier.padding(start = 6.dp).weight(1f))
            GhostButton(if (showCode) "Lihat visual" else "Lihat kode", icon = NineIcons.Eye, color = NineColors.TertiaryText,
                onClick = { showCode = !showCode })
        }
    }
}
