package org.quickread

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import java.io.File

@Composable
private fun ViewerContent(doc: DocItem, vm: AppViewModel) {
    val g = G
    val search = remember(doc.key) { SearchState() }
    var textSp by rememberSaveable(doc.key) { mutableStateOf(100) }   // zoom percent
    var htmlSource by rememberSaveable(doc.key) { mutableStateOf(false) }
    BackHandler {
        if (search.open) {
            search.open = false
            search.reset()
        } else vm.close()
    }
    LaunchedEffect(search.query) {
        if (search.query.isNotBlank()) {
            kotlinx.coroutines.delay(1200)
            vm.addLog("Searched \"" + search.query.trim() + "\" in " + doc.name)
        }
    }
    var showCopy by remember(doc.key) { mutableStateOf(false) }
    val canSearch = doc.type != DocType.IMAGE
    val canZoom = doc.type == DocType.TEXT || doc.type == DocType.CSV || doc.type == DocType.WORD ||
        doc.type == DocType.ODT || doc.type == DocType.RTF || (doc.type == DocType.HTML)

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
            if (canZoom) {
                GlassTextButton("A−", { textSp = (textSp - 10).coerceAtLeast(60); vm.addLog("Text size " + textSp + "%") })
                Spacer(Modifier.width(6.dp))
                GlassTextButton("A+", { textSp = (textSp + 10).coerceAtMost(250); vm.addLog("Text size " + textSp + "%") })
                Spacer(Modifier.width(6.dp))
            }
            if (doc.type == DocType.HTML) {
                GlassTextButton(if (htmlSource) "Page" else "Source", {
                    htmlSource = !htmlSource
                    vm.addLog("HTML view: " + (if (htmlSource) "Source" else "Page"))
                })
                Spacer(Modifier.width(6.dp))
            }
            if (canSearch) {
                GlassIconButton(Icons.Rounded.Search, "Search", {
                    if (search.open) search.reset() else vm.addLog("Searched inside: " + doc.name)
                    search.open = !search.open
                })
            }
        }
        if (showCopy) CopyTextDialog(doc, search, vm) { showCopy = false }
        if (canSearch && search.open) SearchBar(search)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (doc.type) {
                DocType.PDF -> {
                    PdfViewer(doc, search)
                    Box(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 24.dp)) {
                        PillButton("Copy text", { showCopy = true })
                    }
                }
                DocType.IMAGE -> ImageViewer(doc)
                else -> {
                    val ctx = LocalContext.current
                    val src = htmlSource && doc.type == DocType.HTML
                    AsyncContent(doc.key to src, { buildViewFile(ctx, doc, src) }) { f ->
                        val wide = doc.type != DocType.SHEET && doc.type != DocType.CSV
                        val zoom = if (canZoom) textSp else 100
                        WebDocViewer(f, wide, zoom, search)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(s: SearchState) {
    val g = G
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
            .glass(RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (s.query.isEmpty()) Text("Search in document", color = g.sub, fontSize = 15.sp)
            BasicTextField(
                value = s.query,
                onValueChange = {
                    s.query = it
                    s.onQuery(it)
                },
                singleLine = true,
                textStyle = TextStyle(color = g.text, fontSize = 16.sp),
                cursorBrush = SolidColor(g.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { s.onNav(true) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        }
        if (s.query.isNotBlank()) {
            Text(
                s.note ?: if (s.total == 0) "No results" else "${s.current}/${s.total}",
                color = g.sub,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        GlassIconButton(Icons.Rounded.KeyboardArrowUp, "Previous", { s.onNav(false) })
        Spacer(Modifier.width(6.dp))
        GlassIconButton(Icons.Rounded.KeyboardArrowDown, "Next", { s.onNav(true) })
        Spacer(Modifier.width(6.dp))
        GlassIconButton(Icons.Rounded.Close, "Close search", {
            s.reset()
            s.open = false
        })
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
        r.isFailure -> {
            val t = r.exceptionOrNull()
            LaunchedEffect(t) { if (t != null) AppLog.error("open document", t) }
            ErrorBox(t?.message ?: t?.javaClass?.simpleName)
        }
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
                    "\n\nPassword-protected Office files can't be opened – only password-protected PDFs can be unlocked.",
                color = g.sub,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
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

@Composable
private fun CopyTextDialog(doc: DocItem, search: SearchState, vm: AppViewModel, onClose: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val file = search.pdfFile
    val page = search.page
    var text by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        text = if (file == null) "" else withContext(Dispatchers.IO) {
            try {
                PdfCopy.extract(ctx, file, page)
            } catch (e: Throwable) {
                AppLog.error("copy text", e)
                ""
            }
        }
    }
    fun copied(label: String, value: String) {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(value))
        vm.addLog("Copied text ($label) from " + doc.name)
        android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = g.paper,
        title = { Text("Copy text – page " + (page + 1), color = g.text) },
        text = {
            val t = text
            when {
                t == null -> Text("Reading text…", color = g.sub)
                t.isBlank() -> Text(
                    "This page has no selectable text (it may be a scanned picture).",
                    color = g.sub
                )
                else -> androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        t,
                        color = g.text,
                        fontSize = 14.sp,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }
            }
        },
        confirmButton = {
            Row {
                val t = text
                if (!t.isNullOrBlank()) {
                    TextButton({ copied("page " + (page + 1), t); onClose() }) { Text("Copy page") }
                }
                if (file != null) {
                    TextButton({
                        if (busy) return@TextButton
                        busy = true
                        scope.launch {
                            val all = withContext(Dispatchers.IO) {
                                try {
                                    PdfCopy.extract(ctx, file, null)
                                } catch (e: Throwable) {
                                    AppLog.error("copy all text", e)
                                    ""
                                }
                            }
                            busy = false
                            if (all.isBlank()) {
                                android.widget.Toast.makeText(ctx, "No selectable text found", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                copied("all pages", all)
                                onClose()
                            }
                        }
                    }) { Text(if (busy) "Please wait…" else "Copy all") }
                }
            }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } }
    )
}
