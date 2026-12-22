package org.quickread

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal val LockOpenIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "LockOpen", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.addPathNodes(
            "M12,17c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM18,8h-1L17,6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6h1.9c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2L6,8c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2L20,10c0,-1.1 -0.9,-2 -2,-2zM18,20L6,20L6,10h12v10z"
        ),
        fill = androidx.compose.ui.graphics.SolidColor(Color.Black)
    ).build()
}

enum class Tool(
    val title: String,
    val hint: String,
    val badge: String,
    val color: Color,
    val multi: Boolean,
    val mimes: Array<String>,
    val icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    Merge("Merge PDF", "Combine several PDFs into one", "A+B", Color(0xFF30D158), true, arrayOf("application/pdf"), ToolIcons.Merge),
    Split("Split PDF", "Cut pages or ranges into new PDFs", "A|B", Color(0xFFFF2D6F), false, arrayOf("application/pdf"), ToolIcons.Split),
    Compress("Compress PDF", "Make the file size smaller", "ZIP", Color(0xFF0A84FF), false, arrayOf("application/pdf"), ToolIcons.Compress),
    PdfToWord("PDF to Word", "Turn PDF text into a .docx file", "DOC", Color(0xFFFFC400), false, arrayOf("application/pdf"), ToolIcons.Doc),
    WordToPdf("Word to PDF", "Word, ODT or RTF into a PDF", "PDF", Color(0xFFA855F7), false, arrayOf("*/*"), ToolIcons.Pdf),
    JpgToPdf("JPG to PDF", "Pictures into one PDF", "JPG", Color(0xFF00B894), true, arrayOf("image/jpeg", "image/png", "image/webp"), ToolIcons.Image),
    PdfToJpg("PDF to JPG", "Save every page as a picture", "IMG", Color(0xFFFF453A), false, arrayOf("application/pdf"), ToolIcons.Image),
    Protect("Protect PDF", "Lock a PDF with a password", "", Color(0xFF5E5CE6), false, arrayOf("application/pdf"), Icons.Rounded.Lock),
    Unlock("Unlock PDF", "Remove a PDF password", "", Color(0xFFFF9F0A), false, arrayOf("application/pdf"), LockOpenIcon),
    ESign("E-Signature", "Sign a PDF with your finger", "SIGN", Color(0xFF64D2FF), false, arrayOf("application/pdf"), ToolIcons.Edit),
    Cut("Cut page", "Cut every page into two pages", "CUT", Color(0xFF84CC16), false, arrayOf("application/pdf"), ToolIcons.Cut),
    Crop("Crop page", "Trim the edges of a page", "CROP", Color(0xFFE11D48), false, arrayOf("application/pdf"), ToolIcons.Crop),
    Organize("Organize pages", "Reorder, rotate or delete pages", "ORG", Color(0xFF06B6D4), false, arrayOf("application/pdf"), ToolIcons.Organize),
    Watermark("Watermark", "Put text or a picture on every page", "WM", Color(0xFFD946EF), false, arrayOf("application/pdf"), ToolIcons.Watermark),
    PageNumbers("Page numbers", "Add a number to every page", "NO", Color(0xFF2563EB), false, arrayOf("application/pdf"), ToolIcons.Number)
}

@Composable
fun ToolsTab(vm: AppViewModel, header: @Composable () -> Unit) {
    var active by remember { mutableStateOf<Tool?>(null) }
    val t = active
    if (t != null) {
        BackHandler { active = null }
        ToolScreen(t, vm) { vm.addLog("Closed tool: " + t.title); active = null }
        return
    }
    header()
    val g = G
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 120.dp)
        ) {
            Text(
                "Free, offline and private – your files never leave this phone.",
                color = g.sub,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
            Spacer(Modifier.height(8.dp))
            val tools = Tool.values().toList()
            for (rowTools in tools.chunked(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (tl in rowTools) {
                        ToolTile(tl, Modifier.weight(1f)) {
                            vm.addLog("Opened tool: " + tl.title)
                            active = tl
                        }
                    }
                    for (k in rowTools.size until 3) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun ToolTile(tool: Tool, modifier: Modifier, onClick: () -> Unit) {
    val g = G
    Column(
        modifier
            .aspectRatio(0.82f)
            .bounceClick(onClick)
            .glass(RoundedCornerShape(24.dp))
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(46.dp)
                .background(tool.color, RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center
        ) {
            val ic = tool.icon
            if (ic != null) androidx.compose.material3.Icon(ic, tool.title, tint = Color.White, modifier = Modifier.size(26.dp))
            else Text(tool.badge, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            tool.title,
            color = g.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private sealed interface RunState {
    object Idle : RunState
    class Running(val progress: Float) : RunState
    class Done(val result: ToolResult) : RunState
    class Failed(val message: String) : RunState
}

@Composable
private fun ToolScreen(tool: Tool, vm: AppViewModel, onBack: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = remember(tool) { mutableStateListOf<File>() }
    var state by remember(tool) { mutableStateOf<RunState>(RunState.Idle) }
    var pages by remember(tool) { mutableStateOf(0) }
    var option by remember(tool) { mutableStateOf(if (tool == Tool.Compress) 1 else 0) }
    var customKb by remember(tool) { mutableStateOf("300") }
    val st = remember(tool) { EditState() }
    var ranges by remember(tool) { mutableStateOf("") }
    var pw by remember(tool) { mutableStateOf("") }
    var pw2 by remember(tool) { mutableStateOf("") }
    val busy = state is RunState.Running

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "tools")
                (if (tool.multi) uris else uris.take(1)).mapNotNull { copyPickedToCache(ctx, it, dir) }
            }
            if (!tool.multi) files.clear()
            files.addAll(copied)
            state = RunState.Idle
            if ((tool == Tool.ESign || tool == Tool.Crop || tool == Tool.Cut || tool == Tool.Organize || tool == Tool.Watermark || tool == Tool.PageNumbers) && files.isNotEmpty()) {
                st.page = 0
                try {
                    st.pageCount = withContext(Dispatchers.IO) { PdfTools.rendererPageCount(files[0]) }
                    st.thumbs.clear()
                    st.org.clear()
                    for (k in 0 until st.pageCount) st.org.add(OrgPage(k, 0))
                } catch (e: Throwable) {
                    files.clear()
                    state = RunState.Failed("This PDF could not be opened. If it has a password, unlock it first with Unlock PDF.")
                }
            }
            if (tool == Tool.Split && files.isNotEmpty()) {
                pages = withContext(Dispatchers.IO) { PdfTools.pageCount(ctx, files[0]) }
            }
        }
    }

    fun run() {
        state = RunState.Running(0f)
        val inputs = files.toList()
        val opt = option
        val rng = ranges
        val kb = customKb.toIntOrNull() ?: 0
        val sigBmp = st.sig
        val pass = pw
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    val prog: Progress = { p -> state = RunState.Running(p) }
                    val res = when (tool) {
                        Tool.Merge -> PdfTools.merge(ctx, inputs, prog)
                        Tool.Split -> {
                            val list = if (opt == 0) null else (PdfTools.parseRanges(rng, pages)
                                ?: throw ToolException("Write pages like 1-3, 5, 8-10 (this PDF has $pages pages)."))
                            PdfTools.split(ctx, inputs[0], list, prog)
                        }
                        Tool.Compress -> PdfTools.compress(ctx, inputs[0], opt, kb, prog)
                        Tool.ESign -> PdfTools.sign(
                            ctx, inputs[0], sigBmp ?: throw ToolException("Draw your signature first."),
                            if (st.allPages) null else st.page, st.sx, st.sy, st.sw, prog
                        )
                        Tool.Organize -> PdfTools.organize(ctx, inputs[0], st.org.map { Pair(it.idx, it.rot) }, prog)
                        Tool.Watermark -> PdfTools.watermark(
                            ctx, inputs[0], if (st.wmUseImage) null else st.wmText, if (st.wmUseImage) st.wmImage else null,
                            st.wmFont, Swatches[st.wmColor], st.wmSize, st.wmOpacity, st.wmAngle, st.wmPos, prog
                        )
                        Tool.PageNumbers -> PdfTools.pageNumbers(
                            ctx, inputs[0], st.pnPos, st.pnFormat, st.pnStart.toIntOrNull() ?: 1,
                            floatArrayOf(10f, 12f, 16f)[st.pnSize], Swatches[st.pnColor], prog
                        )
                        Tool.Cut -> PdfTools.cut(ctx, inputs[0], st.vertical, st.cutPos, prog)
                        Tool.Crop -> PdfTools.crop(
                            ctx, inputs[0], st.l, st.t, st.r, st.b, if (st.allPages) null else st.page, prog
                        )
                        Tool.PdfToWord -> PdfTools.pdfToWord(ctx, inputs[0], prog)
                        Tool.WordToPdf -> PdfTools.wordToPdf(ctx, inputs[0], prog)
                        Tool.JpgToPdf -> PdfTools.imagesToPdf(ctx, inputs, opt == 0, prog)
                        Tool.PdfToJpg -> PdfTools.pdfToImages(ctx, inputs[0], prog)
                        Tool.Protect -> PdfTools.protect(ctx, inputs[0], pass, prog)
                        Tool.Unlock -> PdfTools.unlock(ctx, inputs[0], pass, prog)
                    }
                    RunState.Done(res)
                } catch (e: ToolException) {
                    RunState.Failed(e.message ?: "Something went wrong.")
                } catch (e: OutOfMemoryError) {
                    RunState.Failed("This file is too large for the phone's memory.")
                } catch (e: Throwable) {
                    AppLog.error(tool.title, e)
                    RunState.Failed(e.message ?: "Something went wrong.")
                }
            }
            when (r) {
                is RunState.Done -> {
                    r.result.files.forEach { vm.addFile(it) }
                    vm.addLog("Tool used: " + tool.title + " (" + r.result.files.size + " file(s) created)")
                }
                is RunState.Failed -> vm.addLog("ERROR [" + tool.title + "] " + r.message)
                else -> {}
            }
            state = r
        }
    }

    val needPw = tool == Tool.Protect || tool == Tool.Unlock
    val pwOk = !needPw || (pw.isNotEmpty() && (tool == Tool.Unlock || pw == pw2))
    val canRun = files.isNotEmpty() && !busy && pwOk &&
        (tool != Tool.Merge || files.size >= 2) &&
        (tool != Tool.Split || option == 0 || ranges.isNotBlank()) &&
        (tool != Tool.Compress || option != 8 || (customKb.toIntOrNull() ?: 0) >= 20) &&
        (tool != Tool.ESign || st.sig != null) &&
        (tool != Tool.Watermark || (if (st.wmUseImage) st.wmImage != null else st.wmText.isNotBlank())) &&
        (tool != Tool.PageNumbers || st.pnStart.isNotEmpty()) &&
        (tool != Tool.Crop || st.l + st.t + st.r + st.b > 0.001f)

    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tool.title, color = g.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(tool.hint, color = g.sub, fontSize = 13.sp)
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 140.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ---- file selection
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp)) {
                    Text(
                        if (tool.multi) "Files" else "File",
                        color = g.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    if (files.isEmpty()) {
                        Text("Nothing chosen yet.", color = g.sub, fontSize = 14.sp)
                    }
                    files.forEachIndexed { i, f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${i + 1}. ${f.name}",
                                color = g.text, fontSize = 14.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            Text(formatSize(f.length()), color = g.sub, fontSize = 12.sp)
                            if (tool.multi && i > 0) {
                                Text(
                                    "  ↑  ", color = g.accent, fontSize = 18.sp,
                                    modifier = Modifier.bounceClick { val x = files.removeAt(i); files.add(i - 1, x) }
                                )
                            }
                            Text(
                                "  ✕  ", color = Color(0xFFFF453A), fontSize = 16.sp,
                                modifier = Modifier.bounceClick { files.removeAt(i) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    PillButton(
                        if (files.isEmpty()) (if (tool.multi) "Choose files" else "Choose file")
                        else (if (tool.multi) "Add more" else "Change file"),
                        { if (!busy) picker.launch(tool.mimes) }
                    )
                }

                // ---- options
                when (tool) {
                    Tool.Split -> OptionCard("Split by") {
                        Segmented(listOf("Every page", "Page ranges"), option) { option = it }
                        if (option == 1) {
                            Spacer(Modifier.height(10.dp))
                            TextBox(ranges, { ranges = it }, "e.g. 1-3, 5, 8-10", KeyboardType.Text, false)
                            if (pages > 0) Text("This PDF has $pages pages.", color = g.sub, fontSize = 12.sp)
                        }
                    }
                    Tool.Compress -> CompressOptions(option, { option = it }, customKb, { customKb = it })
                    Tool.ESign -> SignOptions(files.firstOrNull(), st)
                    Tool.Cut -> CutOptions(files.firstOrNull(), st)
                    Tool.Crop -> CropOptions(files.firstOrNull(), st)
                    Tool.Organize -> OrganizeOptions(files.firstOrNull(), st)
                    Tool.Watermark -> WatermarkOptions(files.firstOrNull(), st)
                    Tool.PageNumbers -> NumberOptions(files.firstOrNull(), st)
                    Tool.JpgToPdf -> OptionCard("Page size") {
                        Segmented(listOf("A4 page", "Fit picture"), option) { option = it }
                    }
                    Tool.Protect -> OptionCard("Password") {
                        TextBox(pw, { pw = it }, "Password (min 4 characters)", KeyboardType.Password, true)
                        Spacer(Modifier.height(8.dp))
                        TextBox(pw2, { pw2 = it }, "Repeat password", KeyboardType.Password, true)
                        if (pw2.isNotEmpty() && pw != pw2) {
                            Text("Passwords do not match.", color = Color(0xFFFF453A), fontSize = 12.sp)
                        }
                    }
                    Tool.Unlock -> OptionCard("Current password") {
                        TextBox(pw, { pw = it }, "Password of this PDF", KeyboardType.Password, true)
                    }
                    else -> {}
                }

                // ---- run
                when (val s = state) {
                    is RunState.Running -> {
                        LinearProgressIndicator(
                            progress = { s.progress.coerceIn(0.03f, 1f) },
                            color = g.accent,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("Working… please keep the app open.", color = g.sub, fontSize = 13.sp)
                    }
                    else -> PillButton(tool.title, { if (canRun) run() }, filled = canRun)
                }

                // ---- result
                when (val s = state) {
                    is RunState.Failed -> Column(
                        Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp)
                    ) {
                        Text("Could not finish", color = Color(0xFFFF453A), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(s.message, color = g.sub, fontSize = 14.sp)
                    }
                    is RunState.Done -> ResultCard(s.result, vm)
                    else -> {}
                }
            }
        }
    }
}

@Composable
internal fun ResultCard(r: ToolResult, vm: AppViewModel) {
    val g = G
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp)) {
        Text(
            if (r.files.isEmpty()) "Done" else "Done ✓",
            color = Color(0xFF30D158), fontSize = 16.sp, fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(r.note, color = g.sub, fontSize = 14.sp)
        if (r.files.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            r.files.take(5).forEach {
                Text(it.name, color = g.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (r.files.size > 5) Text("… and ${r.files.size - 5} more", color = g.sub, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text("Saved in: ${r.files[0].parentFile?.absolutePath ?: ""}", color = g.sub, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Open", {
                    val first = r.files[0]
                    val d = docFromFile(first)
                    if (d != null) vm.open(d)
                    else Notice.show("Saved: ${first.name}")
                }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun OptionCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp)) {
        Text(title, color = G.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
internal fun TextBox(value: String, onChange: (String) -> Unit, hint: String, kt: KeyboardType, secret: Boolean) {
    val g = G
    Box(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (value.isEmpty()) Text(hint, color = g.sub, fontSize = 15.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = kt),
            textStyle = TextStyle(color = g.text, fontSize = 16.sp),
            cursorBrush = SolidColor(g.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
