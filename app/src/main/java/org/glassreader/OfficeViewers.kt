package org.glassreader

import android.util.Xml
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

// =============================================================== DOCX

data class Para(val text: String, val kind: Int) // 0 body, 1-3 heading, 9 bullet

private fun headingLevel(style: String): Int = when {
    style.equals("Title", true) -> 1
    style.equals("Subtitle", true) -> 3
    style.startsWith("Heading", true) -> (style.filter { it.isDigit() }.toIntOrNull() ?: 2).coerceIn(1, 3)
    else -> 0
}

fun parseDocx(file: File): List<Para> {
    ZipFile(file).use { z ->
        val entry = z.getEntry("word/document.xml")
            ?: throw IOException("This is not a readable .docx file.")
        val p = Xml.newPullParser()
        p.setInput(z.getInputStream(entry), null)

        val out = ArrayList<Para>()
        val sb = StringBuilder()
        var heading = 0
        var bullet = false
        var tbl = 0
        var inT = false

        fun flush() {
            var t = sb.toString()
            if (tbl > 0) t = t.trimEnd().removeSuffix("|")
            t = t.trim()
            if (t.isNotEmpty()) {
                out.add(Para(t, if (heading > 0) heading else if (bullet) 9 else 0))
            } else if (tbl == 0 && out.isNotEmpty() && out.last().text.isNotEmpty()) {
                out.add(Para("", 0))
            }
            sb.setLength(0)
            heading = 0
            bullet = false
        }

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "w:t" -> inT = true
                    "w:tab" -> sb.append('\t')
                    "w:br", "w:cr" -> sb.append('\n')
                    "w:pStyle" -> heading = headingLevel(p.getAttributeValue(null, "w:val") ?: "")
                    "w:numPr" -> bullet = true
                    "w:tbl" -> tbl++
                }
                XmlPullParser.TEXT -> if (inT) sb.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "w:t" -> inT = false
                    "w:p" -> if (tbl == 0) flush() else sb.append(' ')
                    "w:tc" -> sb.append("  |  ")
                    "w:tr" -> flush()
                    "w:tbl" -> tbl--
                }
            }
            ev = p.next()
        }
        flush()
        if (out.isEmpty()) out.add(Para("(This document has no text.)", 0))
        return out
    }
}

@Composable
fun DocxViewer(doc: DocItem) {
    val ctx = LocalContext.current
    AsyncContent(doc.key, { parseDocx(materialize(ctx, doc)) }) { paras ->
        val g = G
        SelectionContainer {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 12.dp, bottom = navBottom() + 8.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(g.paper),
                contentPadding = PaddingValues(22.dp)
            ) {
                items(paras.size) { i ->
                    val p = paras[i]
                    when (p.kind) {
                        1 -> Text(
                            p.text, color = g.paperText, fontFamily = Fonts.Reading, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                        )
                        2 -> Text(
                            p.text, color = g.paperText, fontFamily = Fonts.Reading, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )
                        3 -> Text(
                            p.text, color = g.paperText, fontFamily = Fonts.Reading, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp, bottom = 3.dp)
                        )
                        9 -> Text(
                            "•  " + p.text, color = g.paperText, fontFamily = Fonts.Reading, fontSize = 16.sp, lineHeight = 24.sp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                        else -> if (p.text.isEmpty()) {
                            Spacer(Modifier.height(8.dp))
                        } else {
                            Text(
                                p.text, color = g.paperText, fontFamily = Fonts.Reading, fontSize = 16.sp, lineHeight = 24.sp,
                                modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// =============================================================== XLSX

class XSheet(val name: String, val rows: List<List<String>>, val cols: Int)

private const val MAX_ROWS = 5000
private const val MAX_COLS = 100

fun colName(i: Int): String {
    var n = i
    val sb = StringBuilder()
    do {
        sb.append('A' + n % 26)
        n = n / 26 - 1
    } while (n >= 0)
    return sb.reverse().toString()
}

private fun colIndex(ref: String): Int {
    var n = 0
    for (ch in ref) {
        if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break
    }
    return (n - 1).coerceAtLeast(0)
}

private fun tidyNumber(v: String): String {
    if (v.length > 12 && v.contains('.')) {
        val d = v.toDoubleOrNull() ?: return v
        return BigDecimal(d).round(MathContext(12)).stripTrailingZeros().toPlainString()
    }
    return v
}

fun parseXlsx(file: File): List<XSheet> {
    ZipFile(file).use { z ->
        // shared strings
        val shared = ArrayList<String>()
        z.getEntry("xl/sharedStrings.xml")?.let { e ->
            val p = Xml.newPullParser()
            p.setInput(z.getInputStream(e), null)
            val sb = StringBuilder()
            var inT = false
            var inPh = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "si" -> sb.setLength(0)
                        "t" -> inT = true
                        "rPh" -> inPh = true
                    }
                    XmlPullParser.TEXT -> if (inT && !inPh) sb.append(p.text)
                    XmlPullParser.END_TAG -> when (p.name) {
                        "t" -> inT = false
                        "rPh" -> inPh = false
                        "si" -> shared.add(sb.toString())
                    }
                }
                ev = p.next()
            }
        }

        // sheet names (+ relationship ids)
        val names = ArrayList<Pair<String, String>>()
        z.getEntry("xl/workbook.xml")?.let { e ->
            val p = Xml.newPullParser()
            p.setInput(z.getInputStream(e), null)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "sheet") {
                    names.add((p.getAttributeValue(null, "name") ?: "Sheet") to (p.getAttributeValue(null, "r:id") ?: ""))
                }
                ev = p.next()
            }
        }
        val rels = HashMap<String, String>()
        z.getEntry("xl/_rels/workbook.xml.rels")?.let { e ->
            val p = Xml.newPullParser()
            p.setInput(z.getInputStream(e), null)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                    val id = p.getAttributeValue(null, "Id")
                    val target = p.getAttributeValue(null, "Target")
                    if (id != null && target != null) rels[id] = target
                }
                ev = p.next()
            }
        }

        fun resolve(t: String) = if (t.startsWith("/")) t.removePrefix("/") else "xl/$t"

        val targets: List<Pair<String, String>> =
            if (names.isNotEmpty() && names.all { rels[it.second] != null }) {
                names.map { (n, id) -> n to resolve(rels[id]!!) }
            } else {
                val re = Regex("xl/worksheets/sheet(\\d+)\\.xml")
                z.entries().toList().map { it.name }
                    .filter { re.matches(it) }
                    .sortedBy { re.matchEntire(it)!!.groupValues[1].toInt() }
                    .mapIndexed { i, f -> (names.getOrNull(i)?.first ?: "Sheet ${i + 1}") to f }
            }

        val result = ArrayList<XSheet>()
        for ((n, path) in targets) {
            val e = z.getEntry(path) ?: continue
            if (!path.contains("worksheets/")) continue
            result.add(parseSheet(z, e, n, shared))
        }
        if (result.isEmpty()) throw IOException("No worksheets found in this file.")
        return result
    }
}

private fun parseSheet(z: ZipFile, e: ZipEntry, name: String, shared: List<String>): XSheet {
    val p = Xml.newPullParser()
    p.setInput(z.getInputStream(e), null)
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    var maxCols = 0
    var type = ""
    var col = 0
    val cur = StringBuilder()
    var capture = false

    var ev = p.eventType
    loop@ while (ev != XmlPullParser.END_DOCUMENT) {
        when (ev) {
            XmlPullParser.START_TAG -> when (p.name) {
                "row" -> {
                    val r = p.getAttributeValue(null, "r")?.toIntOrNull()
                    if (r != null) {
                        while (rows.size < r - 1 && rows.size < MAX_ROWS) rows.add(emptyList())
                    }
                    row = ArrayList()
                }
                "c" -> {
                    type = p.getAttributeValue(null, "t") ?: ""
                    col = colIndex(p.getAttributeValue(null, "r") ?: "")
                    cur.setLength(0)
                }
                "v", "t" -> capture = true
            }
            XmlPullParser.TEXT -> if (capture) cur.append(p.text)
            XmlPullParser.END_TAG -> when (p.name) {
                "v", "t" -> capture = false
                "c" -> {
                    val raw = cur.toString()
                    val value = when (type) {
                        "s" -> shared.getOrNull(raw.toIntOrNull() ?: -1) ?: ""
                        "b" -> if (raw == "1") "TRUE" else "FALSE"
                        "str", "inlineStr", "e" -> raw
                        else -> tidyNumber(raw)
                    }
                    if (col < MAX_COLS) {
                        while (row.size <= col) row.add("")
                        row[col] = value
                        if (row.size > maxCols) maxCols = row.size
                    }
                }
                "row" -> {
                    rows.add(row)
                    if (rows.size >= MAX_ROWS) break@loop
                }
            }
        }
        ev = p.next()
    }
    return XSheet(name, rows, maxCols)
}

@Composable
fun XlsxViewer(doc: DocItem) {
    val ctx = LocalContext.current
    AsyncContent(doc.key, { parseXlsx(materialize(ctx, doc)) }) { sheets ->
        val g = G
        var idx by rememberSaveable(doc.key) { mutableStateOf(0) }
        val sheet = sheets[idx.coerceIn(0, sheets.lastIndex)]
        Column(Modifier.fillMaxSize()) {
            if (sheets.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    itemsIndexed(sheets) { i, s ->
                        val sel = i == idx
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (sel) g.accent else Color.Transparent)
                                .glass(CircleShape)
                                .clickable { idx = i }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                s.name,
                                color = if (sel) Color.White else g.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            SheetGrid(sheet)
        }
    }
}

@Composable
private fun SheetGrid(sheet: XSheet) {
    val g = G
    if (sheet.cols == 0 || sheet.rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("This sheet is empty.", color = g.sub, fontSize = 15.sp)
        }
        return
    }
    val hs = rememberScrollState()
    val colW = remember(sheet) {
        IntArray(sheet.cols) { c ->
            var m = 4
            for (r in 0 until minOf(sheet.rows.size, 200)) {
                val row = sheet.rows[r]
                if (c < row.size) m = maxOf(m, row[c].length)
            }
            (m * 8 + 20).coerceIn(64, 280)
        }
    }
    val rowNumW = 52
    val total = (rowNumW + colW.sum()).dp

    Box(
        Modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, bottom = navBottom() + 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(g.paper)
    ) {
        Box(Modifier.fillMaxSize().horizontalScroll(hs)) {
            LazyColumn(Modifier.width(total).fillMaxHeight()) {
                item {
                    Row {
                        GridCell("", rowNumW, true)
                        for (c in 0 until sheet.cols) GridCell(colName(c), colW[c], true)
                    }
                }
                items(sheet.rows.size) { r ->
                    val row = sheet.rows[r]
                    Row {
                        GridCell("${r + 1}", rowNumW, true)
                        for (c in 0 until sheet.cols) GridCell(row.getOrElse(c) { "" }, colW[c], false)
                    }
                }
            }
        }
    }
}

@Composable
private fun GridCell(text: String, widthDp: Int, header: Boolean) {
    val g = G
    Text(
        text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontSize = 13.sp,
        fontWeight = if (header) FontWeight.Medium else FontWeight.Normal,
        color = if (header) g.sub else g.paperText,
        modifier = Modifier
            .width(widthDp.dp)
            .background(if (header) g.paperHeader else Color.Transparent)
            .border(0.5.dp, g.paperLine)
            .padding(horizontal = 8.dp, vertical = 7.dp)
    )
}

// =============================================================== PPTX

fun parsePptx(file: File): List<List<String>> {
    ZipFile(file).use { z ->
        val re = Regex("ppt/slides/slide(\\d+)\\.xml")
        val names = z.entries().toList().map { it.name }
            .filter { re.matches(it) }
            .sortedBy { re.matchEntire(it)!!.groupValues[1].toInt() }
        if (names.isEmpty()) throw IOException("No slides found in this file.")
        return names.map { n ->
            val p = Xml.newPullParser()
            p.setInput(z.getInputStream(z.getEntry(n)), null)
            val lines = ArrayList<String>()
            val sb = StringBuilder()
            var inT = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "a:t" -> inT = true
                        "a:br" -> sb.append(' ')
                    }
                    XmlPullParser.TEXT -> if (inT) sb.append(p.text)
                    XmlPullParser.END_TAG -> when (p.name) {
                        "a:t" -> inT = false
                        "a:p" -> {
                            val t = sb.toString().trim()
                            if (t.isNotEmpty()) lines.add(t)
                            sb.setLength(0)
                        }
                    }
                }
                ev = p.next()
            }
            lines
        }
    }
}

@Composable
fun PptxViewer(doc: DocItem) {
    val ctx = LocalContext.current
    AsyncContent(doc.key, { parsePptx(materialize(ctx, doc)) }) { slides ->
        val g = G
        SelectionContainer {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = navBottom() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(slides.size) { i ->
                    val lines = slides[i]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(g.paper)
                            .padding(20.dp)
                    ) {
                        Text(
                            "SLIDE ${i + 1}",
                            color = g.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        if (lines.isEmpty()) {
                            Text("(no text on this slide)", color = g.sub, fontSize = 15.sp)
                        } else {
                            Text(lines[0], color = g.paperText, fontFamily = Fonts.Reading, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            for (k in 1 until lines.size) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "•  " + lines[k],
                                    color = g.paperText,
                                    fontFamily = Fonts.Reading,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
