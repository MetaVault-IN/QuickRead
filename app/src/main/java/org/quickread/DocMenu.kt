package org.quickread

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

private enum class Dlg { None, Rename, Info, Edit, NoEdit }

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
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = g.paper) {
            DropdownMenuItem(text = { Text("Rename", color = g.text) }, onClick = { menu = false; dlg = Dlg.Rename })
            DropdownMenuItem(text = { Text("Share", color = g.text) }, onClick = { menu = false; shareDoc(ctx, doc) })
            DropdownMenuItem(text = { Text("Info", color = g.text) }, onClick = { menu = false; dlg = Dlg.Info })
            DropdownMenuItem(
                text = { Text("Edit information", color = g.text) },
                onClick = { menu = false; dlg = if (doc.type == DocType.PDF && doc.path != null) Dlg.Edit else Dlg.NoEdit }
            )
        }
    }

    when (dlg) {
        Dlg.Rename -> RenameDialog(doc, vm) { dlg = Dlg.None }
        Dlg.Info -> InfoDialog(doc) { dlg = Dlg.None }
        Dlg.Edit -> EditInfoDialog(doc, vm) { dlg = Dlg.None }
        Dlg.NoEdit -> AlertDialog(
            onDismissRequest = { dlg = Dlg.None },
            containerColor = g.paper,
            title = { Text("Edit information", color = g.text) },
            text = {
                Text(
                    if (doc.type == DocType.PDF) "Only files stored on this device can be edited."
                    else "Title, author and other details can be edited for PDF files. Use Rename to change the file name.",
                    color = g.sub
                )
            },
            confirmButton = { TextButton({ dlg = Dlg.None }) { Text("OK") } }
        )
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
private fun InfoDialog(doc: DocItem, onClose: () -> Unit) {
    val g = G
    val ctx = LocalContext.current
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
    meta?.let {
        if (it.locked) lines.add("Details:  password-protected")
        else if (it.pages > 0) {
            lines.add(line("Pages", it.pages.toString()))
            if (it.title.isNotBlank()) lines.add(line("Title", it.title))
            if (it.author.isNotBlank()) lines.add(line("Author", it.author))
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
    val meta by produceState<PdfMeta?>(null, doc.key) {
        value = withContext(Dispatchers.IO) { readPdfMeta(ctx, File(doc.path!!)) }
    }
    var title by remember { mutableStateOf<String?>(null) }
    var author by remember { mutableStateOf<String?>(null) }
    var subject by remember { mutableStateOf<String?>(null) }
    var keywords by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val m = meta
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        containerColor = g.paper,
        title = { Text("Edit information", color = g.text) },
        text = {
            when {
                m == null -> Text("Loading…", color = g.sub)
                m.locked -> Text("This PDF is password-protected. Use Tools → Unlock PDF first.", color = g.sub)
                else -> Column {
                    Field("Title", title ?: m.title) { title = it }
                    Field("Author", author ?: m.author) { author = it }
                    Field("Subject", subject ?: m.subject) { subject = it }
                    Field("Keywords", keywords ?: m.keywords) { keywords = it }
                }
            }
        },
        confirmButton = {
            if (m != null && !m.locked) {
                TextButton({
                    if (busy) return@TextButton
                    busy = true
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            savePdfInfo(
                                ctx, File(doc.path!!),
                                title ?: m.title, author ?: m.author, subject ?: m.subject, keywords ?: m.keywords
                            )
                        }
                        busy = false
                        if (err == null) {
                            vm.refreshFile(doc)
                            android.widget.Toast.makeText(ctx, "Saved", android.widget.Toast.LENGTH_SHORT).show()
                            onClose()
                        } else android.widget.Toast.makeText(ctx, err, android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text(if (busy) "Saving…" else "Save") }
            } else TextButton(onClose) { Text("OK") }
        },
        dismissButton = { if (m != null && !m.locked) TextButton({ if (!busy) onClose() }) { Text("Cancel") } }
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
