package org.quickread

import org.w3c.dom.Element
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import java.io.File

/** Turns an .xlsx workbook into a readable HTML page: sheets, number/date formats, colours, merged cells. */
object XlsxHtml {
    private const val MAX_ROWS = 10_000
    private const val MAX_COLS = 200

    private class Xf(
        val numFmtId: Int,
        val bold: Boolean,
        val italic: Boolean,
        val color: String?,
        val fill: String?,
        val align: String?
    )

    private class CellD(val col: Int, val text: String, val xf: Int, val numeric: Boolean)

    private class RowD(val r: Int) {
        val cells = HashMap<Int, CellD>()
    }

    private class SheetD(val name: String) {
        val rows = ArrayList<RowD>()
        val colWidths = HashMap<Int, Int>() // col index -> px
        val merges = ArrayList<IntArray>()  // r1,c1,r2,c2 (0-based cols, 1-based rows)
        var maxCol = 0
        var truncated = false
    }

    fun render(file: File, title: String): String {
        ZipFile(file).use { z ->
            if (z.getEntry("xl/workbook.xml") == null) throw IOException("This is not a readable .xlsx file.")
            val shared = readShared(z)
            val (xfs, numFmts) = readStyles(z)

            // sheet names and relationship ids
            val wb = parseDom(z.getInputStream(z.getEntry("xl/workbook.xml"))).documentElement
            val rels = HashMap<String, String>()
            z.getEntry("xl/_rels/workbook.xml.rels")?.let { e ->
                for (r in parseDom(z.getInputStream(e)).documentElement.all("Relationship")) {
                    val id = r.attr("Id")
                    val t = r.attr("Target")
                    if (id != null && t != null) rels[id] = t
                }
            }
            val sheets = ArrayList<SheetD>()
            val sheetEls = wb.first("sheets")?.all("sheet") ?: emptyList()
            var idx = 0
            for (s in sheetEls) {
                idx++
                if (s.attr("state") == "hidden" || s.attr("state") == "veryHidden") continue
                val name = s.attr("name") ?: "Sheet $idx"
                val rid = s.attr("r:id")
                var target = if (rid != null) rels[rid] else null
                if (target == null) target = "worksheets/sheet$idx.xml"
                val path = if (target.startsWith("/")) target.removePrefix("/") else "xl/$target"
                val e = z.getEntry(path) ?: continue
                sheets.add(readSheet(z, e, name, shared, xfs, numFmts))
            }
            if (sheets.isEmpty()) throw IOException("No worksheets found in this file.")
            return html(sheets, xfs, title)
        }
    }

    // ------------------------------------------------------------ shared strings

    private fun sax(): javax.xml.parsers.SAXParser {
        val f = SAXParserFactory.newInstance()
        f.isNamespaceAware = false
        return f.newSAXParser()
    }

    private fun readShared(z: ZipFile): List<String> {
        val e = z.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val out = ArrayList<String>()
        val h = object : DefaultHandler() {
            val sb = StringBuilder()
            var inT = false
            var inPh = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes?) {
                when (q.substringAfter(':')) {
                    "si" -> sb.setLength(0)
                    "t" -> inT = true
                    "rPh" -> inPh = true
                }
            }

            override fun characters(ch: CharArray, s: Int, len: Int) {
                if (inT && !inPh) sb.append(ch, s, len)
            }

            override fun endElement(u: String?, l: String?, q: String) {
                when (q.substringAfter(':')) {
                    "t" -> inT = false
                    "rPh" -> inPh = false
                    "si" -> out.add(sb.toString())
                }
            }
        }
        z.getInputStream(e).use { sax().parse(it, h) }
        return out
    }

    // ------------------------------------------------------------ styles

    private fun argb(el: Element?): String? {
        val v = el?.attr("rgb") ?: return null
        return if (v.length == 8) v.substring(2) else if (v.length == 6) v else null
    }

    private fun readStyles(z: ZipFile): Pair<List<Xf>, Map<Int, String>> {
        val e = z.getEntry("xl/styles.xml") ?: return Pair(emptyList(), emptyMap())
        val root = parseDom(z.getInputStream(e)).documentElement
        val numFmts = HashMap<Int, String>()
        root.first("numFmts")?.all("numFmt")?.forEach {
            val id = it.attr("numFmtId")?.toIntOrNull()
            val code = it.attr("formatCode")
            if (id != null && code != null) numFmts[id] = code
        }
        class F(val b: Boolean, val i: Boolean, val c: String?)
        val fonts = ArrayList<F>()
        root.first("fonts")?.all("font")?.forEach { f ->
            fonts.add(F(f.first("b") != null && f.first("b")?.attr("val") != "0", f.first("i") != null && f.first("i")?.attr("val") != "0", argb(f.first("color"))))
        }
        val fills = ArrayList<String?>()
        root.first("fills")?.all("fill")?.forEach { f ->
            val pf = f.first("patternFill")
            fills.add(if (pf?.attr("patternType") == "solid") argb(pf.first("fgColor")) else null)
        }
        val xfs = ArrayList<Xf>()
        root.first("cellXfs")?.all("xf")?.forEach { x ->
            val font = fonts.getOrNull(x.attr("fontId")?.toIntOrNull() ?: 0)
            var fill = fills.getOrNull(x.attr("fillId")?.toIntOrNull() ?: 0)
            if (fill == "FFFFFF") fill = null
            val color = if (font?.c == "000000") null else font?.c
            xfs.add(
                Xf(
                    x.attr("numFmtId")?.toIntOrNull() ?: 0,
                    font?.b ?: false, font?.i ?: false, color, fill,
                    x.first("alignment")?.attr("horizontal")
                )
            )
        }
        return Pair(xfs, numFmts)
    }

    // ------------------------------------------------------------ sheet

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1)
            else break
        }
        return (n - 1).coerceAtLeast(0)
    }

    private fun rowNum(ref: String): Int = ref.dropWhile { !it.isDigit() }.toIntOrNull() ?: 0

    private fun readSheet(
        z: ZipFile, e: java.util.zip.ZipEntry, name: String,
        shared: List<String>, xfs: List<Xf>, numFmts: Map<Int, String>
    ): SheetD {
        val sheet = SheetD(name)
        val h = object : DefaultHandler() {
            var row: RowD? = null
            var rowCounter = 0
            var type = ""
            var style = 0
            var col = 0
            val v = StringBuilder()
            var inV = false
            var inIs = false
            var inT = false
            val isText = StringBuilder()
            var stop = false

            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                if (stop) return
                when (q.substringAfter(':')) {
                    "col" -> {
                        val mn = a.getValue("min")?.toIntOrNull() ?: return
                        val mx = (a.getValue("max")?.toIntOrNull() ?: mn).coerceAtMost(MAX_COLS)
                        val w = a.getValue("width")?.toDoubleOrNull() ?: return
                        if (a.getValue("hidden") == "1") return
                        for (c in mn..mx) sheet.colWidths[c - 1] = (w * 7 + 5).toInt()
                    }
                    "row" -> {
                        rowCounter++
                        val r = a.getValue("r")?.toIntOrNull() ?: rowCounter
                        rowCounter = r
                        if (r > MAX_ROWS) {
                            sheet.truncated = true
                            stop = true
                            return
                        }
                        row = RowD(r)
                    }
                    "c" -> {
                        type = a.getValue("t") ?: ""
                        style = a.getValue("s")?.toIntOrNull() ?: 0
                        col = colIndex(a.getValue("r") ?: "")
                        v.setLength(0)
                        isText.setLength(0)
                    }
                    "v" -> {
                        inV = true
                        v.setLength(0)
                    }
                    "is" -> inIs = true
                    "t" -> if (inIs) inT = true
                    "mergeCell" -> {
                        val ref = a.getValue("ref") ?: return
                        val parts = ref.split(':')
                        if (parts.size == 2) {
                            sheet.merges.add(
                                intArrayOf(rowNum(parts[0]), colIndex(parts[0]), rowNum(parts[1]), colIndex(parts[1]))
                            )
                        }
                    }
                }
            }

            override fun characters(ch: CharArray, s: Int, len: Int) {
                if (inV) v.append(ch, s, len)
                else if (inT) isText.append(ch, s, len)
            }

            override fun endElement(u: String?, l: String?, q: String) {
                if (stop) return
                when (q.substringAfter(':')) {
                    "v" -> inV = false
                    "t" -> inT = false
                    "is" -> inIs = false
                    "c" -> {
                        val r = row ?: return
                        if (col >= MAX_COLS) return
                        val raw = v.toString()
                        var numeric = false
                        val text = when (type) {
                            "s" -> shared.getOrNull(raw.trim().toIntOrNull() ?: -1) ?: ""
                            "inlineStr" -> isText.toString()
                            "str", "e", "d" -> raw
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> {
                                if (raw.isBlank()) "" else {
                                    numeric = raw.toDoubleOrNull() != null
                                    formatNumber(raw.trim(), xfs.getOrNull(style)?.numFmtId ?: 0, numFmts)
                                }
                            }
                        }
                        if (text.isNotEmpty() || xfs.getOrNull(style)?.fill != null) {
                            r.cells[col] = CellD(col, text, style, numeric)
                            if (col + 1 > sheet.maxCol) sheet.maxCol = col + 1
                        }
                    }
                    "row" -> {
                        row?.let { sheet.rows.add(it) }
                        row = null
                    }
                }
            }
        }
        z.getInputStream(e).use { sax().parse(it, h) }
        return sheet
    }

    // ------------------------------------------------------------ number formats

    private val BUILTIN = mapOf(
        0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%",
        11 to "0.00E+00", 14 to "mm-dd-yy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy",
        18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yy h:mm",
        37 to "#,##0 ;(#,##0)", 38 to "#,##0 ;[Red](#,##0)", 39 to "#,##0.00;(#,##0.00)",
        40 to "#,##0.00;[Red](#,##0.00)", 45 to "mm:ss", 46 to "[h]:mm:ss", 47 to "mmss.0", 49 to "@"
    )

    private fun general(d: Double): String {
        if (d == Math.floor(d) && Math.abs(d) < 1e15) return d.toLong().toString()
        return BigDecimal(d).round(MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private fun stripQuoted(code: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    i++
                    while (i < code.length && code[i] != '"') i++
                }
                c == '[' -> {
                    i++
                    while (i < code.length && code[i] != ']') i++
                }
                c == '\\' || c == '_' || c == '*' -> i++
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun isDateCode(code: String): Boolean {
        if (code.equals("General", true)) return false
        val s = stripQuoted(code).lowercase()
        if (s.contains('0') || s.contains('#') || s.contains('?')) return false
        return s.any { it == 'd' || it == 'm' || it == 'y' || it == 'h' || it == 's' }
    }

    private val MONTHS = arrayOf(
        "January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"
    )
    private val DAYS = arrayOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    private fun formatDate(serial: Double, code: String): String {
        val days = Math.floor(serial).toLong()
        var secs = Math.round((serial - days) * 86400.0)
        var date = LocalDate.of(1899, 12, 30).plusDays(days)
        if (secs >= 86400) {
            secs -= 86400
            date = date.plusDays(1)
        }
        val dt: LocalDateTime = date.atStartOfDay().plusSeconds(secs)

        // tokenise the format code
        class Tok(val letter: Char, val text: String) // letter = ' ' for literal
        val toks = ArrayList<Tok>()
        var i = 0
        var ampm = false
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < code.length && code[i] != '"') sb.append(code[i++])
                    toks.add(Tok(' ', sb.toString()))
                    i++
                }
                c == '[' -> {
                    while (i < code.length && code[i] != ']') i++
                    i++
                }
                c == '\\' && i + 1 < code.length -> {
                    toks.add(Tok(' ', code[i + 1].toString()))
                    i += 2
                }
                (c == '_' || c == '*') && i + 1 < code.length -> i += 2
                c.lowercaseChar() == 'a' && code.regionMatches(i, "AM/PM", 0, 5, true) -> {
                    toks.add(Tok('p', "AM/PM"))
                    ampm = true
                    i += 5
                }
                c.lowercaseChar() == 'a' && code.regionMatches(i, "A/P", 0, 3, true) -> {
                    toks.add(Tok('p', "A/P"))
                    ampm = true
                    i += 3
                }
                c.lowercaseChar() in "dmyhs" -> {
                    val l = c.lowercaseChar()
                    var j = i
                    while (j < code.length && code[j].lowercaseChar() == l) j++
                    toks.add(Tok(l, code.substring(i, j)))
                    i = j
                }
                else -> {
                    toks.add(Tok(' ', c.toString()))
                    i++
                }
            }
        }
        val sb = StringBuilder()
        for ((k, t) in toks.withIndex()) {
            when (t.letter) {
                ' ' -> sb.append(t.text)
                'y' -> sb.append(if (t.text.length <= 2) String.format("%02d", dt.year % 100) else dt.year.toString())
                'd' -> when (t.text.length) {
                    1 -> sb.append(dt.dayOfMonth)
                    2 -> sb.append(String.format("%02d", dt.dayOfMonth))
                    3 -> sb.append(DAYS[dt.dayOfWeek.value - 1].substring(0, 3))
                    else -> sb.append(DAYS[dt.dayOfWeek.value - 1])
                }
                'm' -> {
                    // minute if after hours or before seconds, otherwise month
                    var prev: Char? = null
                    for (q in k - 1 downTo 0) if (toks[q].letter != ' ') { prev = toks[q].letter; break }
                    var next: Char? = null
                    for (q in k + 1 until toks.size) if (toks[q].letter != ' ') { next = toks[q].letter; break }
                    val minute = prev == 'h' || next == 's'
                    if (minute) {
                        sb.append(if (t.text.length >= 2) String.format("%02d", dt.minute) else dt.minute.toString())
                    } else when (t.text.length) {
                        1 -> sb.append(dt.monthValue)
                        2 -> sb.append(String.format("%02d", dt.monthValue))
                        3 -> sb.append(MONTHS[dt.monthValue - 1].substring(0, 3))
                        4 -> sb.append(MONTHS[dt.monthValue - 1])
                        else -> sb.append(MONTHS[dt.monthValue - 1].substring(0, 1))
                    }
                }
                'h' -> {
                    var h = dt.hour
                    if (ampm) {
                        h %= 12
                        if (h == 0) h = 12
                    }
                    sb.append(if (t.text.length >= 2) String.format("%02d", h) else h.toString())
                }
                's' -> sb.append(if (t.text.length >= 2) String.format("%02d", dt.second) else dt.second.toString())
                'p' -> {
                    val pm = dt.hour >= 12
                    sb.append(if (t.text.length > 3) (if (pm) "PM" else "AM") else (if (pm) "P" else "A"))
                }
            }
        }
        return sb.toString()
    }

    private fun splitSections(code: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        for (c in code) {
            if (c == '"') q = !q
            if (c == ';' && !q) {
                out.add(sb.toString())
                sb.setLength(0)
            } else sb.append(c)
        }
        out.add(sb.toString())
        return out
    }

    private fun formatNumberCode(d: Double, section: String, useAbs: Boolean): String {
        var value = if (useAbs) Math.abs(d) else d
        val pct = section.contains('%')
        if (pct) value *= 100.0
        // prefix / suffix literals around the digit placeholders
        var firstPh = -1
        var lastPh = -1
        var inQ = false
        for ((i, c) in section.withIndex()) {
            if (c == '"') inQ = !inQ
            if (!inQ && (c == '0' || c == '#' || c == '?')) {
                if (firstPh < 0) firstPh = i
                lastPh = i
            }
        }
        fun literal(s: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '"' -> {
                        i++
                        while (i < s.length && s[i] != '"') sb.append(s[i++])
                    }
                    c == '[' -> {
                        val end = s.indexOf(']', i)
                        if (end > i) {
                            val inner = s.substring(i + 1, end)
                            if (inner.startsWith("$")) {
                                val cur = inner.substring(1).substringBefore('-')
                                sb.append(cur)
                            }
                            i = end
                        }
                    }
                    c == '\\' && i + 1 < s.length -> {
                        sb.append(s[i + 1])
                        i++
                    }
                    c == '_' || c == '*' -> i++
                    c == '%' -> sb.append('%')
                    c == '@' -> {}
                    else -> sb.append(c)
                }
                i++
            }
            return sb.toString()
        }
        if (firstPh < 0) return literal(section)
        val prefix = literal(section.substring(0, firstPh))
        val suffix = literal(section.substring(lastPh + 1))
        val core = section.substring(firstPh, lastPh + 1)
        val dot = core.indexOf('.')
        val dec = if (dot >= 0) core.substring(dot + 1).count { it == '0' || it == '#' || it == '?' } else 0
        val thousands = core.contains(',')
        val pattern = StringBuilder(if (thousands) "#,##0" else "0")
        if (dec > 0) pattern.append('.').append("0".repeat(dec))
        val df = DecimalFormat(pattern.toString(), DecimalFormatSymbols(Locale.US))
        df.roundingMode = RoundingMode.HALF_UP
        return prefix + df.format(value) + suffix
    }

    private fun formatNumber(raw: String, numFmtId: Int, custom: Map<Int, String>): String {
        val d = raw.toDoubleOrNull() ?: return raw
        val code = custom[numFmtId] ?: BUILTIN[numFmtId] ?: "General"
        if (code.equals("General", true) || code == "@") return general(d)
        if (isDateCode(code)) {
            return try {
                formatDate(d, splitSections(code)[0])
            } catch (e: Exception) {
                general(d)
            }
        }
        if (code.contains("E+", true) || code.contains("E-", true)) {
            return String.format(Locale.US, "%.2E", d)
        }
        return try {
            val secs = splitSections(code)
            if (d < 0 && secs.size > 1) formatNumberCode(d, secs[1], true)
            else formatNumberCode(d, secs[0], false)
        } catch (e: Exception) {
            general(d)
        }
    }

    // ------------------------------------------------------------ html

    private fun colLetters(i: Int): String {
        var n = i
        val sb = StringBuilder()
        do {
            sb.append('A' + n % 26)
            n = n / 26 - 1
        } while (n >= 0)
        return sb.reverse().toString()
    }

    private const val CSS = """
html{-webkit-text-size-adjust:100%}
body{margin:0;background:#e8e8ed;font-family:'Noto Sans',Roboto,Arial,sans-serif;color:#1c1c1e}
.nav{position:sticky;top:0;z-index:5;background:#f6f6fa;border-bottom:1px solid #d4d4da;padding:8px 10px;white-space:nowrap;overflow-x:auto}
.nav a{display:inline-block;margin-right:8px;padding:5px 12px;border-radius:14px;background:#fff;border:1px solid #cfcfd6;color:#0a63d6;text-decoration:none;font-size:14px}
h2{font-size:16px;margin:14px 10px 6px}
.sc{margin:0 8px 14px;background:#fff;border-radius:6px;box-shadow:0 1px 5px rgba(0,0,0,.15);overflow-x:auto}
table{border-collapse:collapse;table-layout:fixed;font-size:13px}
td,th{border:1px solid #dadadf;padding:3px 6px;vertical-align:top;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.35}
th{background:#f1f1f5;color:#6b6b72;font-weight:500;text-align:center;position:sticky;top:0}
td.rn{background:#f1f1f5;color:#6b6b72;text-align:center}
.note{margin:6px 12px;color:#a33;font-size:13px}
"""

    private fun html(sheets: List<SheetD>, xfs: List<Xf>, title: String): String {
        val sb = StringBuilder(128 * 1024)
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, minimum-scale=0.25, maximum-scale=10, user-scalable=yes\">")
        sb.append("<title>").append(escHtml(title)).append("</title><style>").append(CSS).append("</style></head><body>")
        if (sheets.size > 1) {
            sb.append("<div class=\"nav\">")
            for ((i, s) in sheets.withIndex()) {
                sb.append("<a href=\"#s").append(i).append("\">").append(escHtml(s.name)).append("</a>")
            }
            sb.append("</div>")
        }
        for ((si, sh) in sheets.withIndex()) {
            sb.append("<h2 id=\"s").append(si).append("\">").append(escHtml(sh.name)).append("</h2>")
            if (sh.rows.isEmpty()) {
                sb.append("<div class=\"note\" style=\"color:#6b6b72\">This sheet is empty.</div>")
                continue
            }
            val ncols = sh.maxCol.coerceAtLeast(1)
            // merge maps
            val start = HashMap<Long, IntArray>()
            val covered = HashSet<Long>()
            for (m in sh.merges) {
                val r1 = m[0]; val c1 = m[1]; val r2 = m[2]; val c2 = m[3]
                if (r2 - r1 > 500 || c2 - c1 > 100) continue
                start[r1 * 1000L + c1] = intArrayOf(r2 - r1 + 1, c2 - c1 + 1)
                for (r in r1..r2) for (c in c1..c2) if (r != r1 || c != c1) covered.add(r * 1000L + c)
            }
            var total = 46
            val widths = IntArray(ncols) { sh.colWidths[it] ?: 72 }
            for (w in widths) total += w
            sb.append("<div class=\"sc\"><table style=\"width:").append(total).append("px\"><colgroup><col style=\"width:46px\">")
            for (w in widths) sb.append("<col style=\"width:").append(w).append("px\">")
            sb.append("</colgroup><tr><th></th>")
            for (c in 0 until ncols) sb.append("<th>").append(colLetters(c)).append("</th>")
            sb.append("</tr>")
            for (row in sh.rows) {
                sb.append("<tr><td class=\"rn\">").append(row.r).append("</td>")
                for (c in 0 until ncols) {
                    val key = row.r * 1000L + c
                    if (covered.contains(key)) continue
                    val cell = row.cells[c]
                    val span = start[key]
                    sb.append("<td")
                    if (span != null) {
                        if (span[0] > 1) sb.append(" rowspan=\"").append(span[0]).append('"')
                        if (span[1] > 1) sb.append(" colspan=\"").append(span[1]).append('"')
                    }
                    if (cell != null) {
                        val xf = xfs.getOrNull(cell.xf)
                        val st = StringBuilder()
                        if (xf != null) {
                            if (xf.bold) st.append("font-weight:700;")
                            if (xf.italic) st.append("font-style:italic;")
                            if (xf.color != null) st.append("color:#").append(xf.color).append(';')
                            if (xf.fill != null) st.append("background:#").append(xf.fill).append(';')
                            val al = xf.align
                            if (al == "center" || al == "right" || al == "left") st.append("text-align:").append(al).append(';')
                            else if (cell.numeric) st.append("text-align:right;")
                        } else if (cell.numeric) st.append("text-align:right;")
                        if (st.isNotEmpty()) sb.append(" style=\"").append(st).append('"')
                        sb.append('>').append(escHtml(cell.text))
                    } else sb.append('>')
                    sb.append("</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</table></div>")
            if (sh.truncated) {
                sb.append("<div class=\"note\">Showing the first $MAX_ROWS rows of this sheet.</div>")
            }
        }
        sb.append("</body></html>")
        return sb.toString()
    }
}
