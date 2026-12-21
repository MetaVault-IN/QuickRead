package org.quickread

import android.annotation.SuppressLint
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** State of the in-document search bar. Viewers register [onQuery] / [onNav]. */
class SearchState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var current by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var note by mutableStateOf<String?>(null)
    /** PDF only: page currently on screen (0-based) and the readable file, used by "Copy text". */
    var page by mutableIntStateOf(0)
    var pdfFile: File? = null
    var onQuery: (String) -> Unit = {}
    var onNav: (Boolean) -> Unit = {}

    fun reset() {
        query = ""
        current = 0
        total = 0
        note = null
        onQuery("")
    }
}

/** Prepares an HTML file for the document. Heavy: call on a background thread. Results are cached. */
fun buildViewFile(ctx: android.content.Context, doc: DocItem, htmlSource: Boolean): File {
    val src = materialize(ctx, doc)
    if (doc.type == DocType.HTML && !htmlSource) return src
    val root = File(ctx.cacheDir, "vc")
    val id = (doc.key + "|" + doc.size + "|" + doc.modified + "|" + src.length() + "|" + htmlSource).hashCode().toUInt().toString(16)
    val dir = File(root, id)
    val out = File(dir, "view.html")
    if (out.isFile && out.length() > 0) {
        out.setLastModified(System.currentTimeMillis())
        dir.setLastModified(System.currentTimeMillis())
        AppLog.add("Opened from saved copy: " + doc.name)
        return out
    }
    dir.deleteRecursively()
    dir.mkdirs()
    val t0 = System.currentTimeMillis()
    val title = doc.name
    val html = when (doc.type) {
        DocType.WORD -> DocHtml.render(DocxParser.parse(src, dir), title)
        DocType.ODT -> DocHtml.render(OdtParser.parse(src, dir), title)
        DocType.RTF -> DocHtml.render(RtfParser.parse(src), title)
        DocType.SHEET -> XlsxHtml.render(src, title)
        DocType.SLIDES -> PptxHtml.render(src, dir, title)
        DocType.CSV -> TextHtml.csv(src, title)
        else -> TextHtml.plain(TextHtml.readText(src), title) // TEXT and HTML source
    }
    out.writeText(html, Charsets.UTF_8)
    AppLog.add("Converted " + doc.name + " (" + html.length + " characters, " + (System.currentTimeMillis() - t0) + " ms)")
    // keep only the 6 most recent converted documents
    runCatching {
        val all = root.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        all.drop(6).forEach { it.deleteRecursively() }
    }
    return out
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebDocViewer(file: File, wide: Boolean, zoom: Int, search: SearchState) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    var failure by remember(file) { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            search.onQuery = {}
            search.onNav = {}
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, bottom = navBottom() + 8.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = false   // no scripts, ever
                    settings.blockNetworkLoads = true    // guaranteed offline
                    settings.allowFileAccess = true
                    settings.allowContentAccess = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = wide
                    settings.textZoom = zoom
                    setBackgroundColor(android.graphics.Color.WHITE)
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                            if (r.isForMainFrame) {
                                failure = "Page could not be shown (" + e.description + ")"
                                AppLog.error("viewer", e.description.toString())
                            }
                        }

                        override fun onPageFinished(v: WebView, url: String?) {
                            AppLog.add("Viewer ready, content height " + v.contentHeight)
                        }

                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                            // only in-page anchors; never leave the document
                            val cur = (v.url ?: "").substringBefore('#')
                            return r.url.toString().substringBefore('#') != cur
                        }
                    }
                    setFindListener { active, total, done ->
                        if (done) {
                            search.total = total
                            search.current = if (total == 0) 0 else active + 1
                        }
                    }
                    search.onQuery = { q ->
                        if (q.isBlank()) {
                            clearMatches()
                            search.total = 0
                            search.current = 0
                        } else findAllAsync(q)
                    }
                    search.onNav = { fwd -> findNext(fwd) }
                    holder[0] = this
                    val base = "file://" + (file.parentFile?.absolutePath ?: "") + "/"
                    val small = file.length() in 1..(8L * 1024 * 1024)
                    if (small) {
                        val html = try {
                            if (file.absolutePath.contains("/cache/vc/")) file.readText(Charsets.UTF_8)
                            else TextHtml.readText(file)
                        } catch (e: Exception) {
                            ""
                        }
                        if (html.isNotEmpty()) loadDataWithBaseURL(base, html, "text/html", "UTF-8", base + file.name)
                        else loadUrl("file://" + file.absolutePath)
                    } else loadUrl("file://" + file.absolutePath)
                }
            },
            update = { it.settings.textZoom = zoom },
            onRelease = {
                it.setFindListener(null)
                it.destroy()
                holder[0] = null
            }
        )
        failure?.let {
            androidx.compose.material3.Text(
                it,
                color = Color(0xFF444444),
                modifier = Modifier.padding(24.dp)
            )
        }
    }
}
