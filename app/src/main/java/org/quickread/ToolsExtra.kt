package org.quickread

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Everything the Crop, Cut and E-Signature screens need to remember. */
class EditState {
    var page by mutableIntStateOf(0)
    var pageCount by mutableIntStateOf(0)
    var l by mutableFloatStateOf(0f)
    var t by mutableFloatStateOf(0f)
    var r by mutableFloatStateOf(0f)
    var b by mutableFloatStateOf(0f)
    var allPages by mutableStateOf(false)
    var sig by mutableStateOf<Bitmap?>(null)
    var sx by mutableFloatStateOf(0.5f)
    var sy by mutableFloatStateOf(0.78f)
    var sw by mutableFloatStateOf(0.34f)
    var vertical by mutableStateOf(true)
    var cutPos by mutableFloatStateOf(0.5f)

    // organize
    val org = androidx.compose.runtime.mutableStateListOf<OrgPage>()
    val thumbs = androidx.compose.runtime.mutableStateMapOf<Int, Bitmap>()

    // watermark
    var wmText by mutableStateOf("CONFIDENTIAL")
    var wmUseImage by mutableStateOf(false)
    var wmImage by mutableStateOf<File?>(null)
    var wmFont by mutableIntStateOf(0)
    var wmColor by mutableIntStateOf(0)
    var wmSize by mutableFloatStateOf(0.5f)
    var wmOpacity by mutableFloatStateOf(0.3f)
    var wmAngle by mutableFloatStateOf(45f)
    var wmPos by mutableIntStateOf(0)

    // page numbers
    var pnPos by mutableIntStateOf(0)
    var pnFormat by mutableIntStateOf(0)
    var pnStart by mutableStateOf("1")
    var pnSize by mutableIntStateOf(1)
    var pnColor by mutableIntStateOf(2)
}

data class OrgPage(val idx: Int, val rot: Int)

val Swatches = intArrayOf(0xE53935, 0x3F51B5, 0x212121, 0x9E9E9E, 0x2E7D32, 0xFF8F00)

private enum class PreviewMode { Crop, Cut, Sign, Plain }

@Composable
private fun NiceSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>) {
    val g = G
    Slider(
        value = value, onValueChange = onChange, valueRange = range,
        colors = SliderDefaults.colors(
            thumbColor = g.accent, activeTrackColor = g.accent,
            inactiveTrackColor = g.text.copy(alpha = 0.15f)
        )
    )
}

@Composable
private fun PageNav(st: EditState) {
    val g = G
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "  ‹  ", color = if (st.page > 0) g.accent else g.sub, fontSize = 26.sp,
            modifier = Modifier.bounceClick { if (st.page > 0) st.page-- }
        )
        Text(
            "Page ${st.page + 1} of ${st.pageCount}", color = g.text, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Text(
            "  ›  ", color = if (st.page < st.pageCount - 1) g.accent else g.sub, fontSize = 26.sp,
            modifier = Modifier.bounceClick { if (st.page < st.pageCount - 1) st.page++ }
        )
    }
}

@Composable
private fun PagePreview(
    file: File, st: EditState, mode: PreviewMode,
    extra: @Composable androidx.compose.foundation.layout.BoxScope.(Float, Float) -> Unit = { _, _ -> }
) {
    val g = G
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file, st.page) {
        bmp = withContext(Dispatchers.IO) {
            try { PdfTools.pageBitmap(file, st.page, 900) } catch (e: Throwable) { null }
        }
    }
    val b = bmp
    if (b == null) {
        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            Text("Loading page…", color = g.sub, fontSize = 13.sp)
        }
        return
    }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(b.width.toFloat() / b.height)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White)
    ) {
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }
        val hPx = with(LocalDensity.current) { maxHeight.toPx() }
        Image(b.asImageBitmap(), null, Modifier.fillMaxWidth())
        extra(wPx, hPx)
        if (mode == PreviewMode.Crop) {
            Canvas(Modifier.matchParentSize()) {
                val dim = Color(0x99000000)
                val x0 = st.l * size.width
                val x1 = size.width - st.r * size.width
                val y0 = st.t * size.height
                val y1 = size.height - st.b * size.height
                drawRect(dim, Offset.Zero, Size(size.width, y0))
                drawRect(dim, Offset(0f, y1), Size(size.width, size.height - y1))
                drawRect(dim, Offset(0f, y0), Size(x0, y1 - y0))
                drawRect(dim, Offset(x1, y0), Size(size.width - x1, y1 - y0))
                drawRect(Color(0xFF0A84FF), Offset(x0, y0), Size(x1 - x0, y1 - y0), style = Stroke(3f))
            }
        }
        if (mode == PreviewMode.Cut) {
            Canvas(Modifier.matchParentSize()) {
                val c = Color(0xFFFF453A)
                if (st.vertical) {
                    val x = st.cutPos * size.width
                    drawLine(c, Offset(x, 0f), Offset(x, size.height), 4f)
                } else {
                    val y = st.cutPos * size.height
                    drawLine(c, Offset(0f, y), Offset(size.width, y), 4f)
                }
            }
        }
        if (mode == PreviewMode.Sign) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        detectTapGestures { p ->
                            st.sx = (p.x / wPx).coerceIn(0f, 1f)
                            st.sy = (p.y / hPx).coerceIn(0f, 1f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            st.sx = (st.sx + pan.x / wPx).coerceIn(0f, 1f)
                            st.sy = (st.sy + pan.y / hPx).coerceIn(0f, 1f)
                            st.sw = (st.sw * zoom).coerceIn(0.08f, 0.9f)
                        }
                    }
            )
            val s = st.sig
            if (s != null) {
                val wS = st.sw * wPx
                val hS = wS * s.height / s.width
                Box(
                    Modifier
                        .offset { IntOffset((st.sx * wPx - wS / 2f).roundToInt(), (st.sy * hPx - hS / 2f).roundToInt()) }
                        .size(with(LocalDensity.current) { wS.toDp() }, with(LocalDensity.current) { hS.toDp() })
                        .border(1.dp, Color(0xFF0A84FF), RoundedCornerShape(4.dp))
                ) {
                    Image(s.asImageBitmap(), null, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Crop

@Composable
fun CropOptions(file: File?, st: EditState) {
    val g = G
    if (file == null) return
    OptionCard("Crop") {
        if (st.pageCount > 1) {
            PageNav(st); Spacer(Modifier.height(6.dp))
        }
        PagePreview(file, st, PreviewMode.Crop)
        Spacer(Modifier.height(8.dp))
        Text("Left", color = g.sub, fontSize = 12.sp)
        NiceSlider(st.l, { if (it + st.r < 0.9f) st.l = it }, 0f..0.45f)
        Text("Top", color = g.sub, fontSize = 12.sp)
        NiceSlider(st.t, { if (it + st.b < 0.9f) st.t = it }, 0f..0.45f)
        Text("Right", color = g.sub, fontSize = 12.sp)
        NiceSlider(st.r, { if (it + st.l < 0.9f) st.r = it }, 0f..0.45f)
        Text("Bottom", color = g.sub, fontSize = 12.sp)
        NiceSlider(st.b, { if (it + st.t < 0.9f) st.b = it }, 0f..0.45f)
        if (st.pageCount > 1) {
            Spacer(Modifier.height(6.dp))
            Segmented(listOf("This page", "All pages"), if (st.allPages) 1 else 0) { st.allPages = it == 1 }
        }
    }
}

// ---------------------------------------------------------------- Cut

@Composable
fun CutOptions(file: File?, st: EditState) {
    val g = G
    OptionCard("Cut every page into two") {
        Segmented(listOf("Left | Right", "Top / Bottom"), if (st.vertical) 0 else 1) { st.vertical = it == 0 }
        Spacer(Modifier.height(8.dp))
        if (file != null) {
            PagePreview(file, st, PreviewMode.Cut)
            Spacer(Modifier.height(4.dp))
        }
        Text("Cut line: ${(st.cutPos * 100).roundToInt()}%", color = g.sub, fontSize = 12.sp)
        NiceSlider(st.cutPos, { st.cutPos = it }, 0.1f..0.9f)
    }
}

// ---------------------------------------------------------------- E-Signature

@Composable
fun SignOptions(file: File?, st: EditState) {
    val g = G
    var showPad by remember { mutableStateOf(false) }
    if (file == null) return
    OptionCard("E-Signature") {
        if (st.pageCount > 1) {
            PageNav(st); Spacer(Modifier.height(6.dp))
        }
        PagePreview(file, st, PreviewMode.Sign)
        Spacer(Modifier.height(8.dp))
        if (st.sig == null) {
            Text("Draw your signature, then tap the page where it should go.", color = g.sub, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            PillButton("Draw signature", { showPad = true })
        } else {
            Text("Tap the page to place it. Drag to move, pinch to resize.", color = g.sub, fontSize = 12.sp)
            Text("Size", color = g.sub, fontSize = 12.sp)
            NiceSlider(st.sw, { st.sw = it }, 0.08f..0.9f)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Draw again", { showPad = true }, Modifier.weight(1f), filled = false)
                PillButton("Remove", { st.sig = null }, Modifier.weight(1f), filled = false)
            }
            if (st.pageCount > 1) {
                Spacer(Modifier.height(8.dp))
                Segmented(listOf("This page", "All pages"), if (st.allPages) 1 else 0) { st.allPages = it == 1 }
            }
        }
    }
    if (showPad) SignaturePad(onDone = { st.sig = it; showPad = false }, onCancel = { showPad = false })
}

@Composable
private fun SignaturePad(onDone: (Bitmap) -> Unit, onCancel: () -> Unit) {
    val g = G
    var strokes by remember { mutableStateOf(listOf<List<Offset>>()) }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(1, 1)) }
    val widthPx = with(LocalDensity.current) { 3.dp.toPx() }
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFFF2F2F7)).padding(18.dp)
        ) {
            Text("E-Signature", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { p -> strokes = strokes + listOf(listOf(p)) },
                            onDrag = { change, _ ->
                                change.consume()
                                if (strokes.isNotEmpty()) {
                                    val last = strokes.last()
                                    strokes = strokes.dropLast(1) + listOf(last + change.position)
                                }
                            }
                        )
                    }
            ) {
                Canvas(Modifier.fillMaxWidth().height(200.dp)) {
                    for (s in strokes) {
                        if (s.size == 1) drawCircle(Color.Black, widthPx, s[0])
                        else {
                            val p = Path()
                            p.moveTo(s[0].x, s[0].y)
                            for (i in 1 until s.size) p.lineTo(s[i].x, s[i].y)
                            drawPath(p, Color.Black, style = Stroke(widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
                if (strokes.isEmpty()) {
                    Text(
                        "Sign here", color = Color(0xFFB0B0B8), fontSize = 16.sp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Clear", { strokes = emptyList() }, Modifier.weight(1f), filled = false)
                PillButton("Add Signature", {
                    val bm = renderSignature(strokes, widthPx)
                    if (bm != null) onDone(bm)
                }, Modifier.weight(1f), filled = strokes.isNotEmpty())
            }
        }
    }
}

/** Draws the strokes (black, transparent background) and trims the empty edges. */
private fun renderSignature(strokes: List<List<Offset>>, widthPx: Float): Bitmap? {
    val pts = strokes.flatten()
    if (pts.isEmpty()) return null
    val pad = widthPx * 2f
    val minX = pts.minOf { it.x } - pad
    val minY = pts.minOf { it.y } - pad
    val maxX = pts.maxOf { it.x } + pad
    val maxY = pts.maxOf { it.y } + pad
    val w = (maxX - minX)
    val h = (maxY - minY)
    val k = (700f / w).coerceAtMost(3f)
    val bw = (w * k).roundToInt().coerceAtLeast(2)
    val bh = (h * k).roundToInt().coerceAtLeast(2)
    val bm = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bm)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = widthPx * k
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
    for (s in strokes) {
        if (s.size == 1) {
            c.drawCircle((s[0].x - minX) * k, (s[0].y - minY) * k, widthPx * k, dot)
        } else {
            val p = android.graphics.Path()
            p.moveTo((s[0].x - minX) * k, (s[0].y - minY) * k)
            for (i in 1 until s.size) p.lineTo((s[i].x - minX) * k, (s[i].y - minY) * k)
            c.drawPath(p, paint)
        }
    }
    return bm
}

// ---------------------------------------------------------------- Compression list

@Composable
fun CompressOptions(mode: Int, onMode: (Int) -> Unit, customKb: String, onKb: (String) -> Unit) {
    val g = G
    OptionCard("Compression Level") {
        RadioRow(mode == 0, "Low", "Better quality, smaller reduction") { onMode(0) }
        RadioRow(mode == 1, "Medium", "Balanced (recommended)") { onMode(1) }
        RadioRow(mode == 2, "High", "Maximum reduction, lower quality") { onMode(2) }
        RadioRow(mode == 3, "Maximum", "Rasterize pages (smallest possible size)") { onMode(3) }
        Spacer(Modifier.height(10.dp))
        Text("Target size", color = g.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        RadioRow(mode == 4, "100 KB", "") { onMode(4) }
        RadioRow(mode == 5, "200 KB", "") { onMode(5) }
        RadioRow(mode == 6, "500 KB", "") { onMode(6) }
        RadioRow(mode == 7, "1 MB", "") { onMode(7) }
        RadioRow(mode == 8, "Custom…", "Type the size you want in KB") { onMode(8) }
        if (mode == 8) {
            Spacer(Modifier.height(6.dp))
            TextBox(customKb, { onKb(it.filter { c -> c.isDigit() }.take(6)) }, "Size in KB, e.g. 300", androidx.compose.ui.text.input.KeyboardType.Number, false)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (mode <= 2) "Text stays selectable. Only the pictures inside the PDF get smaller."
            else "Pages are saved as pictures, so text can no longer be selected or searched.",
            color = g.sub, fontSize = 12.sp
        )
    }
}

@Composable
private fun RadioRow(selected: Boolean, title: String, sub: String, onClick: () -> Unit) {
    val g = G
    Row(
        Modifier.fillMaxWidth().bounceClick(onClick).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(if (selected) g.accent else g.text.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = g.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (sub.isNotEmpty()) Text(sub, color = g.sub, fontSize = 12.sp)
        }
    }
}


// ---------------------------------------------------------------- Organize pages

@Composable
fun OrganizeOptions(file: File?, st: EditState) {
    val g = G
    if (file == null) return
    LaunchedEffect(file, st.pageCount) {
        for (i in 0 until st.pageCount) {
            if (st.thumbs[i] == null) {
                val b = withContext(Dispatchers.IO) { try { PdfTools.thumb(file, i) } catch (e: Throwable) { null } }
                if (b != null) st.thumbs[i] = b
            }
        }
    }
    OptionCard("Pages (${st.org.size})") {
        Text("Use the buttons under each page: move left or right, turn, or delete.", color = g.sub, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        val rows = st.org.withIndex().toList().chunked(3)
        for (row in rows) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((pos, pg) in row) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        val tb = st.thumbs[pg.idx]
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.9f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (tb != null) {
                                Image(
                                    tb.asImageBitmap(), null,
                                    Modifier.fillMaxWidth().graphicsLayer(rotationZ = pg.rot.toFloat())
                                        .padding(if (pg.rot % 180 != 0) 14.dp else 0.dp)
                                )
                            }
                        }
                        Text("${pos + 1}", color = g.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.Center) {
                            Text("‹", color = if (pos > 0) g.accent else g.sub, fontSize = 22.sp,
                                modifier = Modifier.bounceClick { if (pos > 0) { val x = st.org.removeAt(pos); st.org.add(pos - 1, x) } }.padding(horizontal = 6.dp))
                            Text("↻", color = g.accent, fontSize = 20.sp,
                                modifier = Modifier.bounceClick { st.org[pos] = pg.copy(rot = (pg.rot + 90) % 360) }.padding(horizontal = 6.dp))
                            Text("✕", color = Color(0xFFFF453A), fontSize = 17.sp,
                                modifier = Modifier.bounceClick { if (st.org.size > 1) st.org.removeAt(pos) }.padding(horizontal = 6.dp, vertical = 3.dp))
                            Text("›", color = if (pos < st.org.size - 1) g.accent else g.sub, fontSize = 22.sp,
                                modifier = Modifier.bounceClick { if (pos < st.org.size - 1) { val x = st.org.removeAt(pos); st.org.add(pos + 1, x) } }.padding(horizontal = 6.dp))
                        }
                    }
                }
                for (k in row.size until 3) Spacer(Modifier.weight(1f))
            }
        }
        PillButton("Start again", {
            st.org.clear(); for (i in 0 until st.pageCount) st.org.add(OrgPage(i, 0))
        }, filled = false)
    }
}

// ---------------------------------------------------------------- Watermark

@Composable
private fun ColorRow(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Swatches.forEachIndexed { i, c ->
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF000000 or c.toLong())).bounceClick { onSelect(i) },
                contentAlignment = Alignment.Center
            ) {
                if (i == selected) Box(Modifier.size(14.dp).clip(CircleShape).background(Color.White))
            }
        }
    }
}

@Composable
fun WatermarkOptions(file: File?, st: EditState) {
    val g = G
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val imgPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            val f = withContext(Dispatchers.IO) { copyPickedToCache(ctx, uri, File(ctx.cacheDir, "tools")) }
            if (f != null) st.wmImage = f
        }
    }
    if (file == null) return
    val wmBmp = remember(st.wmImage) {
        st.wmImage?.let {
            try { android.graphics.BitmapFactory.decodeFile(it.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) }
            catch (e: Throwable) { null }
        }
    }
    OptionCard("Watermark") {
        if (st.pageCount > 1) { PageNav(st); Spacer(Modifier.height(6.dp)) }
        PagePreview(file, st, PreviewMode.Plain) { wPx, _ ->
            val dens = LocalDensity.current
            val tile = st.wmPos == 1
            val frac = if (tile) 0.15f + 0.35f * st.wmSize else 0.2f + 0.7f * st.wmSize
            @Composable
            fun mark() {
                if (st.wmUseImage) {
                    val bm = wmBmp
                    if (bm != null) Image(
                        bm.asImageBitmap(), null,
                        Modifier.width(with(dens) { (frac * wPx).toDp() }).graphicsLayer(rotationZ = -st.wmAngle, alpha = st.wmOpacity)
                    )
                } else {
                    val len = st.wmText.length.coerceAtLeast(1)
                    val fsPx = frac * wPx / (len * 0.68f)
                    Text(
                        st.wmText, maxLines = 1, softWrap = false,
                        color = Color(0xFF000000 or Swatches[st.wmColor].toLong()),
                        fontSize = with(dens) { fsPx.toSp() },
                        fontWeight = FontWeight.Bold,
                        fontFamily = when (st.wmFont) { 1 -> androidx.compose.ui.text.font.FontFamily.Serif; 2 -> androidx.compose.ui.text.font.FontFamily.Monospace; else -> androidx.compose.ui.text.font.FontFamily.SansSerif },
                        modifier = Modifier.graphicsLayer(rotationZ = -st.wmAngle, alpha = st.wmOpacity)
                    )
                }
            }
            if (tile) {
                Column(Modifier.matchParentSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    repeat(4) { r ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            repeat(if (r % 2 == 0) 2 else 1) { mark() }
                        }
                    }
                }
            } else {
                Box(
                    Modifier.matchParentSize().padding(vertical = 26.dp),
                    contentAlignment = when (st.wmPos) { 2 -> Alignment.TopCenter; 3 -> Alignment.BottomCenter; else -> Alignment.Center }
                ) { mark() }
            }
        }
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("Text", "Picture"), if (st.wmUseImage) 1 else 0) { st.wmUseImage = it == 1 }
        Spacer(Modifier.height(8.dp))
        if (!st.wmUseImage) {
            TextBox(st.wmText, { st.wmText = it.take(40) }, "Watermark text", androidx.compose.ui.text.input.KeyboardType.Text, false)
            Spacer(Modifier.height(8.dp))
            Segmented(listOf("Sans", "Serif", "Mono"), st.wmFont) { st.wmFont = it }
            Spacer(Modifier.height(10.dp))
            ColorRow(st.wmColor) { st.wmColor = it }
        } else {
            Text(st.wmImage?.name ?: "No picture chosen yet.", color = g.sub, fontSize = 13.sp, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            PillButton(if (st.wmImage == null) "Choose picture" else "Change picture", { imgPicker.launch(arrayOf("image/*")) })
        }
        Spacer(Modifier.height(6.dp))
        Text("Size", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        NiceSlider(st.wmSize, { st.wmSize = it }, 0f..1f)
        Text("Opacity", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        NiceSlider(st.wmOpacity, { st.wmOpacity = it }, 0.05f..1f)
        Text("Rotation  ${st.wmAngle.roundToInt()}°", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        NiceSlider(st.wmAngle, { st.wmAngle = it }, 0f..360f)
        Text("Position", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Segmented(listOf("Center", "Tile", "Top", "Bottom"), st.wmPos) { st.wmPos = it }
    }
}

// ---------------------------------------------------------------- Page numbers

@Composable
fun NumberOptions(file: File?, st: EditState) {
    val g = G
    if (file == null) return
    val start = st.pnStart.toIntOrNull() ?: 1
    val total = start + st.pageCount - 1
    fun label(n: Int) = when (st.pnFormat) {
        1 -> "Page $n"; 2 -> "$n / $total"; 3 -> "Page $n of $total"; else -> "$n"
    }
    OptionCard("Page numbers") {
        if (st.pageCount > 1) { PageNav(st); Spacer(Modifier.height(6.dp)) }
        PagePreview(file, st, PreviewMode.Plain) { wPx, _ ->
            val dens = LocalDensity.current
            val fs = floatArrayOf(10f, 12f, 16f)[st.pnSize]
            val align = when (st.pnPos) {
                0 -> Alignment.BottomCenter; 1 -> Alignment.BottomStart; 2 -> Alignment.BottomEnd
                3 -> Alignment.TopCenter; 4 -> Alignment.TopStart; else -> Alignment.TopEnd
            }
            Box(Modifier.matchParentSize().padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = align) {
                Text(
                    label(start + st.page),
                    color = Color(0xFF000000 or Swatches[st.pnColor].toLong()),
                    fontSize = with(dens) { (fs * wPx / 595f).toSp() }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("Bottom", "Top"), if (st.pnPos < 3) 0 else 1) { st.pnPos = (st.pnPos % 3) + it * 3 }
        Spacer(Modifier.height(8.dp))
        Segmented(listOf("Left", "Center", "Right"), when (st.pnPos % 3) { 1 -> 0; 2 -> 2; else -> 1 }) {
            st.pnPos = (st.pnPos / 3) * 3 + when (it) { 0 -> 1; 2 -> 2; else -> 0 }
        }
        Spacer(Modifier.height(10.dp))
        Text("Style", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        RadioRow(st.pnFormat == 0, "1", "") { st.pnFormat = 0 }
        RadioRow(st.pnFormat == 1, "Page 1", "") { st.pnFormat = 1 }
        RadioRow(st.pnFormat == 2, "1 / ${total}", "") { st.pnFormat = 2 }
        RadioRow(st.pnFormat == 3, "Page 1 of ${total}", "") { st.pnFormat = 3 }
        Spacer(Modifier.height(8.dp))
        Text("First number", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        TextBox(st.pnStart, { st.pnStart = it.filter { c -> c.isDigit() }.take(5) }, "1", androidx.compose.ui.text.input.KeyboardType.Number, false)
        Spacer(Modifier.height(10.dp))
        Text("Size", color = g.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Segmented(listOf("Small", "Normal", "Large"), st.pnSize) { st.pnSize = it }
        Spacer(Modifier.height(10.dp))
        ColorRow(st.pnColor) { st.pnColor = it }
    }
}
