package org.quickread

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Pages for plain text, source code and CSV files. */
object TextHtml {
    private const val MAX_BYTES = 14_000_000
    private const val MAX_ROWS = 20_000

    /** Reads a text file; understands UTF-8, UTF-16 (with BOM) and falls back to Windows-1252. */
    fun readText(file: File): String {
        val raw = file.inputStream().use { ins ->
            val bos = java.io.ByteArrayOutputStream()
            val buf = ByteArray(65536)
            var total = 0
            while (total <= MAX_BYTES) {
                val r = ins.read(buf, 0, minOf(buf.size, MAX_BYTES + 1 - total))
                if (r < 0) break
                bos.write(buf, 0, r)
                total += r
            }
            bos.toByteArray()
        }
        val truncated = raw.size > MAX_BYTES
        val bytes = if (truncated) raw.copyOf(MAX_BYTES) else raw
        var text: String
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            text = String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        } else if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            text = String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        } else {
            val off = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
            text = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, off, bytes.size - off)).toString()
            } catch (e: CharacterCodingException) {
                String(bytes, off, bytes.size - off, Charset.forName("windows-1252"))
            }
        }
        if (truncated) text += "\n\n[ File shortened: it is too large to show completely ]"
        return text
    }

    private const val CSS = """
html{-webkit-text-size-adjust:100%}
body{margin:0;background:#e8e8ed;font-family:'Noto Sans',Roboto,Arial,sans-serif;color:#1c1c1e}
pre{margin:10px;padding:14px;background:#fff;border-radius:8px;box-shadow:0 1px 5px rgba(0,0,0,.15);
 font-family:'Roboto Mono','Droid Sans Mono',monospace;font-size:13px;line-height:1.5;white-space:pre-wrap;overflow-wrap:anywhere;tab-size:4}
.sc{margin:8px;background:#fff;border-radius:6px;box-shadow:0 1px 5px rgba(0,0,0,.15);overflow-x:auto}
table{border-collapse:collapse;font-size:13px}
td,th{border:1px solid #dadadf;padding:4px 8px;vertical-align:top;white-space:pre-wrap;overflow-wrap:anywhere;max-width:420px;line-height:1.35}
th{background:#eef0f7;font-weight:700;text-align:left;position:sticky;top:0}
td.rn{background:#f1f1f5;color:#6b6b72;text-align:center}
.note{margin:6px 12px;color:#a33;font-size:13px}
"""

    private fun head(title: String): StringBuilder {
        val sb = StringBuilder(32 * 1024)
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, minimum-scale=0.25, maximum-scale=10, user-scalable=yes\">")
        sb.append("<title>").append(escHtml(title)).append("</title><style>").append(CSS).append("</style></head><body>")
        return sb
    }

    fun plain(text: String, title: String): String {
        val sb = head(title)
        sb.append("<pre>").append(escHtml(text)).append("</pre></body></html>")
        return sb.toString()
    }

    fun parseCsv(text: String, delim: Char, maxRows: Int): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var inQ = false
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < n && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else inQ = false
                } else cell.append(c)
            } else {
                when {
                    c == '"' && cell.isEmpty() -> inQ = true
                    c == delim -> {
                        row.add(cell.toString())
                        cell.setLength(0)
                    }
                    c == '\n' || c == '\r' -> {
                        if (c == '\r' && i + 1 < n && text[i + 1] == '\n') i++
                        row.add(cell.toString())
                        cell.setLength(0)
                        rows.add(row)
                        row = ArrayList()
                        if (rows.size >= maxRows) return rows
                    }
                    else -> cell.append(c)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows
    }

    private fun detectDelimiter(text: String, name: String): Char {
        if (name.lowercase().endsWith(".tsv")) return '\t'
        val sample = text.lineSequence().take(8).joinToString("\n")
        var best = ','
        var bestCount = -1
        for (d in charArrayOf(',', ';', '\t', '|')) {
            val c = sample.count { it == d }
            if (c > bestCount) {
                bestCount = c
                best = d
            }
        }
        return best
    }

    fun csv(file: File, title: String): String {
        val text = readText(file)
        val rows = parseCsv(text, detectDelimiter(text, file.name), MAX_ROWS)
        val sb = head(title)
        if (rows.isEmpty()) {
            sb.append("<div class=\"note\" style=\"color:#6b6b72\">This file is empty.</div></body></html>")
            return sb.toString()
        }
        val ncols = rows.maxOf { it.size }
        sb.append("<div class=\"sc\"><table>")
        for ((ri, r) in rows.withIndex()) {
            sb.append("<tr><td class=\"rn\">").append(if (ri == 0) "#" else ri.toString()).append("</td>")
            val tag = if (ri == 0) "th" else "td"
            for (c in 0 until ncols) {
                sb.append('<').append(tag).append('>').append(escHtml(r.getOrElse(c) { "" })).append("</").append(tag).append('>')
            }
            sb.append("</tr>")
        }
        sb.append("</table></div>")
        if (rows.size >= MAX_ROWS) sb.append("<div class=\"note\">Showing the first $MAX_ROWS rows.</div>")
        sb.append("</body></html>")
        return sb.toString()
    }
}
