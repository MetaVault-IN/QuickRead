package org.quickread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Wraps Android's native PdfRenderer (fast, offline). Only one page can be open at a time, hence the mutex. */
class PdfSession(
    val file: File,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val temps: List<File>
) {
    val pageCount: Int = renderer.pageCount
    val firstRatio: Float = if (pageCount == 0) {
        0.707f
    } else {
        val p = renderer.openPage(0)
        val r = p.width.toFloat() / p.height.toFloat()
        p.close()
        r
    }
    private val mutex = Mutex()

    @Volatile
    private var closed = false

    suspend fun render(index: Int, widthPx: Int): Bitmap? = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (closed) return@withLock null
            val page = renderer.openPage(index)
            try {
                var w = widthPx
                var h = (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                // keep one page bitmap under ~16 million pixels (about 64 MB) so big zoom never runs out of memory
                val maxPixels = 16_000_000f
                if (w.toFloat() * h > maxPixels) {
                    val k = Math.sqrt((maxPixels / (w.toFloat() * h)).toDouble()).toFloat()
                    w = (w * k).toInt().coerceAtLeast(1)
                    h = (h * k).toInt().coerceAtLeast(1)
                }
                val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bm.eraseColor(android.graphics.Color.WHITE)
                page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bm
            } finally {
                page.close()
            }
        }
    }

    fun close() {
        closed = true
        CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
                temps.forEach { it.delete() }
            }
        }
    }
}

sealed interface PdfOpen {
    class Ok(val session: PdfSession) : PdfOpen
    object NeedPassword : PdfOpen
    object WrongPassword : PdfOpen
    class Fail(val message: String) : PdfOpen
}

private fun makeSession(file: File, temps: List<File>): PdfSession {
    val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    try {
        return PdfSession(file, pfd, PdfRenderer(pfd), temps)
    } catch (e: Throwable) {
        runCatching { pfd.close() }
        throw e
    }
}

/**
 * password == null  -> try to open directly (works for normal PDFs).
 * password != null  -> decrypt with PdfBox (offline), write a temporary unlocked copy, open that.
 */
suspend fun openPdf(ctx: Context, src: File, password: String?): PdfOpen = withContext(Dispatchers.IO) {
    try {
        if (password == null) {
            try {
                PdfOpen.Ok(makeSession(src, emptyList()))
            } catch (e: SecurityException) {
                PdfOpen.NeedPassword
            }
        } else {
            PDFBoxResourceLoader.init(ctx.applicationContext)
            val out = File(ctx.cacheDir, "unlocked_${System.nanoTime()}.pdf")
            try {
                PDDocument.load(src, password).use { doc ->
                    doc.setAllSecurityToBeRemoved(true)
                    doc.save(out)
                }
                PdfOpen.Ok(makeSession(out, listOf(out)))
            } catch (e: InvalidPasswordException) {
                out.delete()
                PdfOpen.WrongPassword
            }
        }
    } catch (e: Throwable) {
        if (e !is kotlinx.coroutines.CancellationException) AppLog.error("open PDF", e)
        PdfOpen.Fail(e.message ?: "This PDF could not be opened.")
    }
}

private sealed interface PdfUi {
    object Loading : PdfUi
    class NeedPw(val wrong: Boolean) : PdfUi
    class Ready(val session: PdfSession) : PdfUi
    class Fail(val message: String) : PdfUi
}

private fun PdfOpen.toUi(): PdfUi = when (this) {
    is PdfOpen.Ok -> PdfUi.Ready(session)
    PdfOpen.NeedPassword -> PdfUi.NeedPw(false)
    PdfOpen.WrongPassword -> PdfUi.NeedPw(true)
    is PdfOpen.Fail -> PdfUi.Fail(message)
}

@Composable
fun PdfViewer(doc: DocItem, search: SearchState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember(doc.key) { mutableStateOf<PdfUi>(PdfUi.Loading) }
    var src by remember(doc.key) { mutableStateOf<File?>(null) }
    var busy by remember(doc.key) { mutableStateOf(false) }

    LaunchedEffect(doc.key) {
        val f = withContext(Dispatchers.IO) { runCatching { materialize(ctx, doc) }.getOrNull() }
        if (f == null) {
            ui = PdfUi.Fail("The file could not be read.")
            return@LaunchedEffect
        }
        src = f
        ui = openPdf(ctx, f, null).toUi()
    }

    DisposableEffect(doc.key) {
        onDispose {
            (ui as? PdfUi.Ready)?.session?.close()
            if (doc.path == null) src?.delete()
        }
    }

    when (val s = ui) {
        PdfUi.Loading -> LoadingBox()
        is PdfUi.Fail -> ErrorBox(s.message)
        is PdfUi.NeedPw -> PasswordPrompt(s.wrong, busy) { pw ->
            val file = src ?: return@PasswordPrompt
            scope.launch {
                busy = true
                val r = openPdf(ctx, file, pw)
                AppLog.add(
                    when (r) {
                        is PdfOpen.Ok -> "PDF unlocked with password"
                        PdfOpen.WrongPassword -> "Wrong PDF password entered"
                        else -> "PDF password attempt failed"
                    }
                )
                ui = r.toUi()
                busy = false
            }
        }
        is PdfUi.Ready -> PdfPages(s.session, search)
    }
}

@Composable
private fun PdfPages(s: PdfSession, search: SearchState) {
    val g = G
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    val screenW = minOf(cfg.screenWidthDp, 900).dp
    var zoom by remember { mutableFloatStateOf(1f) }
    var renderZoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    val widthPx = remember(renderZoom, cfg.screenWidthDp) {
        // 1.5x oversampling keeps text crisp even at normal zoom
        val px = with(density) { (screenW * renderZoom).toPx() } * 1.5f
        (((px / 64f).toInt() + 1) * 64).coerceAtMost(4096)
    }
    val current by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    // ---- search
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var matches by remember(s) { mutableStateOf<List<PdfMatch>>(emptyList()) }
    var cur by remember(s) { mutableIntStateOf(0) }
    var index by remember(s) { mutableStateOf<PdfTextIndex?>(null) }
    var job by remember(s) { mutableStateOf<Job?>(null) }
    val pageWidthPx = with(density) { (screenW * zoom).toPx() }

    fun goTo(i: Int) {
        val m = matches.getOrNull(i) ?: return
        val y = m.rects.firstOrNull()?.y ?: 0f
        val off = (y * pageWidthPx * m.pageRatio - 200f).toInt().coerceAtLeast(0)
        scope.launch { listState.animateScrollToItem(m.page, off) }
    }

    LaunchedEffect(current) { search.page = current - 1 }
    DisposableEffect(s) {
        search.pdfFile = s.file
        search.onQuery = { q ->
            job?.cancel()
            if (q.isBlank()) {
                matches = emptyList()
                search.total = 0
                search.current = 0
                search.note = null
            } else {
                job = scope.launch {
                    delay(350)
                    val cached = index
                    val ix: PdfTextIndex
                    if (cached == null) {
                        search.note = "Indexing…"
                        val built = withContext(Dispatchers.IO) { runCatching { PdfSearch.build(ctx, s.file) }.getOrNull() }
                        if (built == null) {
                            search.note = "Search is not available for this PDF"
                            return@launch
                        }
                        index = built
                        ix = built
                    } else ix = cached
                    if (!ix.hasText) {
                        search.note = "No searchable text (scanned PDF)"
                        matches = emptyList()
                        return@launch
                    }
                    search.note = null
                    val m = withContext(Dispatchers.Default) { ix.find(q) }
                    matches = m
                    cur = 0
                    search.total = m.size
                    search.current = if (m.isEmpty()) 0 else 1
                    goTo(0)
                }
            }
        }
        search.onNav = { fwd ->
            val n = matches.size
            if (n > 0) {
                cur = (cur + (if (fwd) 1 else -1) + n) % n
                search.current = cur + 1
                goTo(cur)
            }
        }
        onDispose {
            job?.cancel()
            search.pdfFile = null
            search.onQuery = {}
            search.onNav = {}
            search.note = null
        }
    }
    val byPage = remember(matches) { matches.withIndex().groupBy({ it.value.page }, { it }) }

    // ---- long-press text selection (press on a word, drag to extend, then Copy)
    val haptic = LocalHapticFeedback.current
    var sel by remember(s) { mutableStateOf<IntArray?>(null) }      // page, start, end
    var anchor by remember(s) { mutableStateOf<IntArray?>(null) }   // start, end of the pressed word

    suspend fun ensureIndex(): PdfTextIndex? {
        index?.let { return it }
        val built = withContext(Dispatchers.IO) { runCatching { PdfSearch.build(ctx, s.file) }.getOrNull() }
        if (built != null) index = built
        return built
    }

    fun startSel(page: Int, fx: Float, fy: Float) {
        scope.launch {
            if (index == null) android.widget.Toast.makeText(ctx, "Preparing text…", android.widget.Toast.LENGTH_SHORT).show()
            val ix = ensureIndex()
            if (ix == null || !ix.hasText) {
                android.widget.Toast.makeText(ctx, "No selectable text in this PDF", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val c = ix.charAt(page, fx, fy)
            if (c < 0) { sel = null; return@launch }
            val a = ix.wordStart(page, c)
            val b = ix.wordEnd(page, c)
            anchor = intArrayOf(a, b)
            sel = intArrayOf(page, a, b)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    var dragging by remember(s) { mutableStateOf(false) }

    fun moveHandle(page: Int, which: Int, fx: Float, fy: Float) {
        val ix = index ?: return
        val cs = sel ?: return
        dragging = true
        val c = ix.charAt(page, fx, fy)
        if (c < 0) return
        sel = if (which == 0) intArrayOf(page, minOf(ix.wordStart(page, c), cs[2] - 1).coerceAtLeast(0), cs[2])
        else intArrayOf(page, cs[1], maxOf(ix.wordEnd(page, c), cs[1] + 1))
    }

    fun act(which: Int) {
        val sl = sel ?: return
        val ix = index ?: return
        val t = ix.pageString(sl[0], sl[1], sl[2])
        when (which) {
            0 -> {
                if (t.isNotEmpty()) {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("PDF text", t))
                    android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                    AppLog.add("Copied text from PDF")
                }
                sel = null
            }
            1 -> sel = intArrayOf(sl[0], 0, ix.pageLen(sl[0]))
            2 -> {
                if (t.isNotEmpty()) {
                    AppLog.add("Web search from PDF text")
                    try {
                        val i = android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH)
                            .putExtra(android.app.SearchManager.QUERY, t.take(300))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(i)
                    } catch (e: Exception) {
                        try {
                            val u = android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(t.take(300)))
                            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, u).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e2: Exception) {
                            android.widget.Toast.makeText(ctx, "No browser found", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                sel = null
            }
            3 -> {
                if (t.isNotEmpty()) {
                    AppLog.add("Shared selected PDF text")
                    val i = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, t)
                    try {
                        ctx.startActivity(android.content.Intent.createChooser(i, "Share").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) {
                    }
                }
                sel = null
            }
        }
    }

    fun dragSel(page: Int, fx: Float, fy: Float) {
        val ix = index ?: return
        val an = anchor ?: return
        if (sel == null) return
        val c = ix.charAt(page, fx, fy)
        if (c < 0) return
        sel = if (c >= an[0]) intArrayOf(page, an[0], ix.wordEnd(page, c))
        else intArrayOf(page, ix.wordStart(page, c), an[1])
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // Two-finger pinch zoom; single-finger drags are left to the list so scrolling stays natural.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.size >= 2) {
                            val z = ev.calculateZoom()
                            if (z != 1f) {
                                zoom = (zoom * z).coerceIn(1f, 6f)
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (zoom < 1.08f) zoom = 1f
                    renderZoom = zoom
                }
            }
    ) {
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(screenW * zoom).fillMaxHeight(),
                contentPadding = PaddingValues(
                    start = 10.dp, end = 10.dp, top = 4.dp, bottom = navBottom() + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(s.pageCount, key = { it }) { i ->
                    val hits = byPage[i]?.flatMap { iv -> iv.value.rects.map { r -> r to (iv.index == cur) } }
                    val selR = sel?.takeIf { it[0] == i }?.let { index?.selRects(i, it[1], it[2]) }
                    PdfPage(
                        s, i, widthPx, hits, selR,
                        showBar = !dragging && sel?.get(0) == i,
                        onSelStart = { p, x, y -> dragging = true; startSel(p, x, y) },
                        onSelDrag = ::dragSel,
                        onSelEnd = { dragging = false },
                        onHandle = ::moveHandle,
                        onAction = ::act,
                        onClear = { sel = null }
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
                .glass(CircleShape)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text("$current / ${s.pageCount}", color = g.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PdfPage(
    s: PdfSession,
    index: Int,
    widthPx: Int,
    hits: List<Pair<HitRect, Boolean>>?,
    selRects: List<HitRect>?,
    showBar: Boolean,
    onSelStart: (Int, Float, Float) -> Unit,
    onSelDrag: (Int, Float, Float) -> Unit,
    onSelEnd: () -> Unit,
    onHandle: (Int, Int, Float, Float) -> Unit,
    onAction: (Int) -> Unit,
    onClear: () -> Unit
) {
    val start by rememberUpdatedState(onSelStart)
    val drag by rememberUpdatedState(onSelDrag)
    val endSel by rememberUpdatedState(onSelEnd)
    val handle by rememberUpdatedState(onHandle)
    val clear by rememberUpdatedState(onClear)
    val rects by rememberUpdatedState(selRects)
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var bmp by remember(index) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(index, widthPx) {
        val b = s.render(index, widthPx)
        if (b != null) bmp = b
    }
    val ratio = bmp?.let { it.width.toFloat() / it.height.toFloat() } ?: s.firstRatio
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White)
            .onSizeChanged { box = it }
            .pointerInput(index) { detectTapGestures(onTap = { clear() }) }
            .pointerInput(index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { o -> start(index, o.x / size.width, o.y / size.height) },
                    onDrag = { c, _ ->
                        c.consume()
                        drag(index, c.position.x / size.width, c.position.y / size.height)
                    },
                    onDragEnd = { endSel() },
                    onDragCancel = { endSel() }
                )
            }
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = "Page ${index + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (selRects != null) {
            Canvas(Modifier.fillMaxSize()) {
                for (r in selRects) {
                    drawRect(
                        color = Color(0x6633B5E5),
                        topLeft = Offset(r.x * size.width, r.y * size.height),
                        size = Size(r.w * size.width, r.h * size.height)
                    )
                }
            }
        }
        val sr = selRects
        if (sr != null && sr.isNotEmpty() && box.width > 0) {
            val dens = LocalDensity.current
            val hs = with(dens) { 24.dp.roundToPx() }
            val first = sr.first()
            val last = sr.last()
            val sx = first.x * box.width
            val sy = (first.y + first.h) * box.height
            val ex = (last.x + last.w) * box.width
            val ey = (last.y + last.h) * box.height
            @Composable
            fun Handle(which: Int, px: Float, py: Float, leftSide: Boolean) {
                var hx by remember { mutableFloatStateOf(0f) }
                var hy by remember { mutableFloatStateOf(0f) }
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset((if (leftSide) px - hs else px).toInt(), py.toInt()) }
                        .size(24.dp)
                        .background(
                            G.accent,
                            androidx.compose.foundation.shape.GenericShape { sz, _ ->
                                val r = androidx.compose.ui.geometry.CornerRadius(sz.width / 2f)
                                val z = androidx.compose.ui.geometry.CornerRadius.Zero
                                addRoundRect(
                                    androidx.compose.ui.geometry.RoundRect(
                                        0f, 0f, sz.width, sz.height,
                                        topLeftCornerRadius = if (leftSide) r else z,
                                        topRightCornerRadius = if (leftSide) z else r,
                                        bottomRightCornerRadius = r, bottomLeftCornerRadius = r
                                    )
                                )
                            }
                        )
                        .pointerInput(which) {
                            detectDragGestures(
                                onDragStart = {
                                    val rr = rects
                                    if (rr != null && rr.isNotEmpty()) {
                                        val ref = if (which == 0) rr.first() else rr.last()
                                        hx = (if (which == 0) ref.x else ref.x + ref.w) * box.width
                                        hy = (ref.y + ref.h / 2f) * box.height
                                    }
                                },
                                onDrag = { c, d ->
                                    c.consume()
                                    hx += d.x
                                    hy += d.y
                                    handle(index, which, hx / box.width, hy / box.height)
                                },
                                onDragEnd = { endSel() },
                                onDragCancel = { endSel() }
                            )
                        }
                )
            }
            Handle(0, sx, sy, true)
            Handle(1, ex, ey, false)
            if (showBar) {
                val topPx = sr.minOf { it.y } * box.height
                val botPx = sr.maxOf { it.y + it.h } * box.height
                val cx = (sr.minOf { it.x } + sr.maxOf { it.x + it.w }) / 2f * box.width
                androidx.compose.ui.window.Popup(
                    popupPositionProvider = remember(cx, topPx, botPx) { SelBarPosition(cx.toInt(), topPx.toInt(), botPx.toInt()) },
                    properties = androidx.compose.ui.window.PopupProperties(focusable = false)
                ) {
                    SelBar(onAction)
                }
            }
        }
        if (hits != null) {
            Canvas(Modifier.fillMaxSize()) {
                for ((r, active) in hits) {
                    drawRect(
                        color = if (active) Color(0x99FF9500) else Color(0x66FFE600),
                        topLeft = Offset(r.x * size.width, r.y * size.height),
                        size = Size(r.w * size.width, r.h * size.height)
                    )
                }
            }
        }
    }
}

@Composable
private fun PasswordPrompt(wrong: Boolean, busy: Boolean, onSubmit: (String) -> Unit) {
    val g = G
    var pw by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .glass(RoundedCornerShape(30.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Rounded.Lock, null, tint = g.accent, modifier = Modifier.size(42.dp))
            Spacer(Modifier.height(12.dp))
            Text("Password required", color = g.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (wrong) "Incorrect password – please try again."
                else "This PDF is protected. The password is used only on your device and is never saved.",
                color = if (wrong) Color(0xFFFF453A) else g.sub,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(18.dp))
            BasicTextField(
                value = pw,
                onValueChange = { pw = it },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty() && !busy) onSubmit(pw) }),
                textStyle = TextStyle(color = g.text, fontSize = 18.sp, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(g.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(18.dp))
                    .padding(16.dp)
            )
            Spacer(Modifier.height(18.dp))
            if (busy) {
                CircularProgressIndicator(color = g.accent)
            } else {
                PillButton("Unlock", { if (pw.isNotEmpty()) onSubmit(pw) })
            }
        }
    }
}

/** Places the Copy / Select all / Web search / Share bar above the selection (or below when there is no room). */
private class SelBarPosition(val cx: Int, val top: Int, val bottom: Int) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect,
        windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        popupContentSize: androidx.compose.ui.unit.IntSize
    ): androidx.compose.ui.unit.IntOffset {
        val x = (anchorBounds.left + cx - popupContentSize.width / 2)
            .coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8))
        var y = anchorBounds.top + top - popupContentSize.height - 24
        if (y < 260) y = anchorBounds.top + bottom + 90
        y = y.coerceIn(260, (windowSize.height - popupContentSize.height - 200).coerceAtLeast(260))
        return androidx.compose.ui.unit.IntOffset(x, y)
    }
}

@Composable
private fun SelBar(onAction: (Int) -> Unit) {
    val g = G
    val labels = listOf("Copy", "Select all", "Web search", "Share")
    Row(
        Modifier
            .shadow(10.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(g.paper)
    ) {
        labels.forEachIndexed { i, t ->
            Text(
                t,
                color = g.text,
                fontSize = 15.sp,
                maxLines = 1,
                modifier = Modifier
                    .clickable { onAction(i) }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }
    }
}
