package org.glassreader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun ViewerContent(doc: DocItem, vm: AppViewModel) {
    BackHandler { vm.close() }
    val g = G
    var textSp by rememberSaveable(doc.key) { mutableStateOf(15) }
    var htmlSource by rememberSaveable(doc.key) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", { vm.close() })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    doc.name,
                    color = g.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOf(doc.type.title, formatSize(doc.size)).filter { it.isNotEmpty() }.joinToString("  ·  "),
                    color = g.sub,
                    fontSize = 12.sp
                )
            }
            ViewerActions(doc, textSp, { textSp = it }, htmlSource, { htmlSource = it })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (doc.type) {
                DocType.PDF -> PdfViewer(doc)
                DocType.WORD -> DocxViewer(doc)
                DocType.SHEET -> XlsxViewer(doc)
                DocType.SLIDES -> PptxViewer(doc)
                DocType.HTML -> if (htmlSource) TextViewer(doc, textSp) else HtmlViewer(doc)
                DocType.TEXT -> TextViewer(doc, textSp)
                DocType.IMAGE -> ImageViewer(doc)
            }
        }
    }
}

@Composable
private fun RowScope.ViewerActions(
    doc: DocItem,
    textSp: Int,
    onTextSp: (Int) -> Unit,
    htmlSource: Boolean,
    onHtmlSource: (Boolean) -> Unit
) {
    val showText = doc.type == DocType.TEXT || (doc.type == DocType.HTML && htmlSource)
    if (showText) {
        GlassTextButton("A−", { onTextSp((textSp - 1).coerceAtLeast(10)) })
        Spacer(Modifier.width(8.dp))
        GlassTextButton("A+", { onTextSp((textSp + 1).coerceAtMost(30)) })
    }
    if (doc.type == DocType.HTML) {
        Spacer(Modifier.width(8.dp))
        GlassTextButton(if (htmlSource) "Page" else "Source", { onHtmlSource(!htmlSource) })
    }
}

/** Runs [load] on a background thread and shows spinner / error / content. */
@Composable
fun <T> AsyncContent(key: Any, load: () -> T, content: @Composable (T) -> Unit) {
    val state by produceState<Result<T>?>(null, key) {
        value = withContext(Dispatchers.IO) { runCatching(load) }
    }
    val r = state
    when {
        r == null -> LoadingBox()
        r.isFailure -> ErrorBox(r.exceptionOrNull()?.message)
        else -> content(r.getOrThrow())
    }
}

@Composable
fun LoadingBox() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = G.accent)
    }
}

@Composable
fun ErrorBox(message: String?) {
    val g = G
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .glass(RoundedCornerShape(28.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Rounded.Warning, null, tint = g.accent, modifier = Modifier.size(40.dp))
            Spacer(Modifier.padding(6.dp))
            Text("Can't open this file", color = g.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.padding(4.dp))
            Text(
                (message ?: "Unknown error") +
                    "\n\nIf the file is an Office document protected by a password, remove the protection first – " +
                    "only password-protected PDFs can be unlocked.",
                color = g.sub,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ---------------------------------------------------------------- Text

private fun readTextLines(ctx: android.content.Context, doc: DocItem): List<String> {
    val out = ArrayList<String>()
    var total = 0L
    openStream(ctx, doc).bufferedReader(Charsets.UTF_8).use { r ->
        while (true) {
            val line = r.readLine() ?: break
            if (line.length > 2000) line.chunked(2000).forEach { out.add(it) } else out.add(line)
            total += line.length + 1
            if (total > 12_000_000L) {
                out.add("")
                out.add("[ File truncated – too large to display completely ]")
                break
            }
        }
    }
    return out
}

@Composable
fun TextViewer(doc: DocItem, textSp: Int) {
    val ctx = LocalContext.current
    val g = G
    AsyncContent(doc.key, { readTextLines(ctx, doc) }) { lines ->
        SelectionContainer {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 12.dp, bottom = navBottom() + 8.dp)
                    .glass(RoundedCornerShape(22.dp)),
                contentPadding = PaddingValues(16.dp)
            ) {
                items(lines.size) { i ->
                    val l = lines[i]
                    Text(
                        if (l.isEmpty()) " " else l,
                        color = g.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = textSp.sp,
                        lineHeight = (textSp * 1.45f).sp
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- HTML

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlViewer(doc: DocItem) {
    val ctx = LocalContext.current
    AsyncContent(doc.key, {
        openStream(ctx, doc).bufferedReader(Charsets.UTF_8).use { it.readText() }.take(8_000_000)
    }) { html ->
        val base = doc.path?.let { "file://" + (File(it).parent ?: "") + "/" }
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 12.dp, bottom = navBottom() + 8.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(androidx.compose.ui.graphics.Color.White)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = false      // no scripts
                        settings.blockNetworkLoads = true       // guaranteed offline
                        settings.allowFileAccess = base != null // local images / css next to the file
                        settings.allowContentAccess = false
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        setBackgroundColor(android.graphics.Color.WHITE)
                        loadDataWithBaseURL(base, html, "text/html", "UTF-8", null)
                    }
                },
                onRelease = { it.destroy() }
            )
        }
    }
}

// ---------------------------------------------------------------- Image

private fun decodeSampled(ctx: android.content.Context, doc: DocItem, max: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream(ctx, doc).use { BitmapFactory.decodeStream(it, null, o) }
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2
    val o2 = BitmapFactory.Options().apply { inSampleSize = s }
    return openStream(ctx, doc).use { BitmapFactory.decodeStream(it, null, o2) }
}

@Composable
fun ImageViewer(doc: DocItem) {
    val ctx = LocalContext.current
    AsyncContent(doc.key, {
        decodeSampled(ctx, doc, 2400) ?: throw java.io.IOException("Unsupported image")
    }) { bmp ->
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = doc.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = navBottom())
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 8f)
                        offset = if (scale <= 1f) Offset.Zero else offset + pan
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}

/** On tablets the reader stays a comfortable width and is centered. */
@Composable
fun ViewerScreen(doc: DocItem, vm: AppViewModel) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
            ViewerContent(doc, vm)
        }
    }
}
