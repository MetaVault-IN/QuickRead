package org.quickread

import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Share
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class Dlg { None, Rename, Info, Edit }

fun fullDate(ms: Long): String =
    if (ms <= 0) "—" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

private class PdfMeta(val pages: Int, val title: String, val author: String, val subject: String, val keywords: String, val locked: Boolean)

private fun readPdfMeta(ctx: android.content.Context, f: File): PdfMeta {
    PDFBoxResourceLoader.init(ctx.applicationContext)
    return try {
        val d = PDDocument.load(f)
        try {
            val i = d.documentInformation
            PdfMeta(d.numberOfPages, i?.title ?: "", i?.author ?: "", i?.subject ?: "", i?.keywords ?: "", false)
        } finally {
            d.close()
        }
    } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
        PdfMeta(0, "", "", "", "", true)
    } catch (e: Throwable) {
        PdfMeta(0, "", "", "", "", false)
    }
}

@Composable
private fun MenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val g = G
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = g.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Icon(icon, null, tint = g.text, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun MenuDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(G.sub.copy(alpha = 0.18f)))
}

/** The "⋮" button of a document row with Rename, Share, Info and Edit information. */
@Composable
fun DocMenuButton(doc: DocItem, vm: AppViewModel) {
    val g = G
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var dlg by remember { mutableStateOf(Dlg.None) }

    Box {
        Icon(
            Icons.Rounded.MoreVert,
            contentDescription = "More",
            tint = g.sub,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .clickable { menu = true }
                .padding(9.dp)
        )
        if (menu) {
            Popup(
                alignment = Alignment.TopEnd,
                onDismissRequest = { menu = false },
                properties = PopupProperties(focusable = true)
            ) {
                val sc = remember { Animatable(0.82f) }
                LaunchedEffect(Unit) { sc.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 520f)) }
                Column(
                    Modifier
                        .graphicsLayer {
                            scaleX = sc.value
                            scaleY = sc.value
                            alpha = ((sc.value - 0.82f) / 0.18f).coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(1f, 0f)
                        }
                        .padding(8.dp)
                        .width(210.dp)
                        .shadow(18.dp, RoundedCornerShape(24.dp), ambientColor = Color(0x33000000), spotColor = Color(0x44000000))
                        .clip(RoundedCornerShape(24.dp))
                        .background(g.paper.copy(alpha = 0.55f))
                        .glass(RoundedCornerShape(24.dp))
                ) {
                    MenuItem("Rename", Icons.Rounded.Edit) { menu = false; dlg = Dlg.Rename }
                    MenuDivider()
                    MenuItem("Share", Icons.Rounded.Share) {
                        menu = false
                        vm.addLog("Shared: " + doc.name)
                        shareDoc(ctx, doc)
                    }
                    MenuDivider()
                    MenuItem("Info", Icons.Rounded.Info) {
                        menu = false
                        vm.addLog("Viewed info: " + doc.name)
                        dlg = Dlg.Info
                    }
                }
            }
        }
    }

    when (dlg) {
        Dlg.Rename -> RenameDialog(doc, vm) { dlg = Dlg.None }
        Dlg.Info -> InfoDialog(doc, vm) { dlg = Dlg.None }
        Dlg.Edit -> {}
        Dlg.None -> {}
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    val g = G
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, color = g.sub, fontSize = 12.sp)
        Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                textStyle = TextStyle(color = g.text, fontSize = 15.sp),
                cursorBrush = SolidColor(g.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RenameDialog(doc: DocItem, vm: AppViewModel, onClose: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(doc.name.substringBeforeLast('.')) }
    var error by remember { mutableStateOf<String?>(null) }
    val ext = doc.name.substringAfterLast('.', "")
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = g.paper,
        title = { Text("Rename", color = g.text) },
        text = {
            Column {
                Field("New name" + if (ext.isNotEmpty()) " (.$ext stays)" else "", name) { name = it; error = null }
                error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFFF453A), fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton({
                val full = if (ext.isNotEmpty()) name.trim() + "." + ext else name.trim()
                val err = vm.rename(doc, full)
                if (err == null) {
                    android.widget.Toast.makeText(ctx, "Renamed", android.widget.Toast.LENGTH_SHORT).show()
                    onClose()
                } else error = err
            }) { Text("Rename") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } }
    )
}

@Composable
private fun InfoDialog(doc: DocItem, vm: AppViewModel, onClose: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    val notes by vm.notes.collectAsStateWithLifecycle()
    val meta by produceState<PdfMeta?>(null, doc.key) {
        value = if (doc.type == DocType.PDF && doc.path != null) {
            withContext(Dispatchers.IO) { readPdfMeta(ctx, File(doc.path)) }
        } else null
    }
    fun line(k: String, v: String) = "$k:  $v"
    val lines = ArrayList<String>()
    lines.add(line("Name", doc.name))
    lines.add(line("Type", doc.type.title))
    lines.add(line("Size", if (doc.size > 0) formatSize(doc.size) else "—"))
    lines.add(line("Modified", fullDate(doc.modified)))
    lines.add(line("Location", doc.path?.substringBeforeLast('/') ?: "Opened from another app"))
    notes[doc.key]?.let { lines.add(line("Note", it)) }
    val mm = meta
    if (mm != null) {
        if (mm.locked) {
            lines.add("Details:  password-protected")
        } else if (mm.pages > 0) {
            lines.add(line("Pages", mm.pages.toString()))
            if (mm.title.isNotBlank()) lines.add(line("Title", mm.title))
            if (mm.author.isNotBlank()) lines.add(line("Author", mm.author))
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = g.paper,
        title = { Text("Information", color = g.text) },
        text = {
            Column {
                lines.forEach { Text(it, color = g.sub, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp)) }
            }
        },
        confirmButton = { TextButton(onClose) { Text("OK") } }
    )
}

@Composable
private fun EditInfoDialog(doc: DocItem, vm: AppViewModel, onClose: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPdf = doc.type == DocType.PDF && doc.path != null
    val notes by vm.notes.collectAsStateWithLifecycle()
    val meta by produceState<PdfMeta?>(null, doc.key) {
        value = if (isPdf) withContext(Dispatchers.IO) { readPdfMeta(ctx, File(doc.path!!)) }
        else PdfMeta(0, "", "", "", "", false)
    }
    var title by remember { mutableStateOf<String?>(null) }
    var author by remember { mutableStateOf<String?>(null) }
    var subject by remember { mutableStateOf<String?>(null) }
    var keywords by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val m = meta
    val canPdf = isPdf && m != null && !m.locked
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        containerColor = g.paper,
        title = { Text("Edit information", color = g.text) },
        text = {
            if (m == null) Text("Loading…", color = g.sub)
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                if (canPdf) {
                    Field("Title", title ?: m.title) { title = it }
                    Field("Author", author ?: m.author) { author = it }
                    Field("Subject", subject ?: m.subject) { subject = it }
                    Field("Keywords", keywords ?: m.keywords) { keywords = it }
                } else if (isPdf) {
                    Text("This PDF is password-protected, so only the note can be edited.", color = g.sub, fontSize = 13.sp)
                }
                Field("Note (only on this phone)", note ?: (notes[doc.key] ?: "")) { note = it }
            }
        },
        confirmButton = {
            if (m != null) {
                TextButton({
                    if (busy) return@TextButton
                    busy = true
                    scope.launch {
                        var err: String? = null
                        if (canPdf) {
                            err = withContext(Dispatchers.IO) {
                                savePdfInfo(
                                    ctx, File(doc.path!!),
                                    title ?: m.title, author ?: m.author, subject ?: m.subject, keywords ?: m.keywords
                                )
                            }
                        }
                        busy = false
                        if (err == null) {
                            val nn = note
                            if (nn != null) vm.setNote(doc, nn)
                            if (canPdf) {
                                vm.addLog("Edited PDF information: " + doc.name)
                                vm.refreshFile(doc)
                            }
                            android.widget.Toast.makeText(ctx, "Saved", android.widget.Toast.LENGTH_SHORT).show()
                            onClose()
                        } else android.widget.Toast.makeText(ctx, err, android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text(if (busy) "Saving…" else "Save") }
            } else TextButton(onClose) { Text("OK") }
        },
        dismissButton = { TextButton({ if (!busy) onClose() }) { Text("Cancel") } }
    )
}

/** Returns an error message, or null when saved. */
private fun savePdfInfo(ctx: android.content.Context, f: File, title: String, author: String, subject: String, keywords: String): String? {
    PDFBoxResourceLoader.init(ctx.applicationContext)
    val tmp = File(f.parentFile, "." + f.name + ".tmp")
    try {
        val d = PDDocument.load(f)
        try {
            val i = d.documentInformation
            i.title = title.trim().ifEmpty { null }
            i.author = author.trim().ifEmpty { null }
            i.subject = subject.trim().ifEmpty { null }
            i.keywords = keywords.trim().ifEmpty { null }
            d.save(tmp)
        } finally {
            d.close()
        }
        if (!tmp.renameTo(f)) {
            tmp.inputStream().use { input -> f.outputStream().use { input.copyTo(it) } }
            tmp.delete()
        }
        return null
    } catch (e: Throwable) {
        tmp.delete()
        return "Could not save: " + (e.message ?: "error")
    }
}
