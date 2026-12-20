package org.quickread

import java.io.File
import java.io.IOException
import java.nio.charset.Charset

/** Reads an .rtf file into a [DocModel] (text, bold/italic/underline, size, colours, alignment, tables). */
object RtfParser {

    fun parse(file: File): DocModel {
        if (file.length() > 40_000_000L) throw IOException("This document is too large to open.")
        val bytes = file.readBytes()
        if (bytes.size < 5 || String(bytes, 0, 5, Charsets.ISO_8859_1) != "{\\rtf") {
            throw IOException("This is not a readable .rtf file.")
        }
        return Reader(bytes).read()
    }

    private val SKIP = setOf(
        "fonttbl", "stylesheet", "info", "header", "headerl", "headerr", "headerf", "footer", "footerl",
        "footerr", "footerf", "pict", "object", "listtable", "listoverridetable", "rsidtbl", "generator",
        "themedata", "datastore", "latentstyles", "xmlnstbl", "fldinst", "filetbl", "revtbl", "pgptbl",
        "colorschememapping", "nonshppict", "shpinst", "private", "fchars", "lchars", "bkmkstart", "bkmkend"
    )

    private class St {
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        var size = 0f
        var color = 0
        var hl = 0
        var sup = 0
        var align: String? = null
        var skip = false
        var uc = 1

        fun copy(): St {
            val s = St()
            s.bold = bold; s.italic = italic; s.underline = underline; s.strike = strike
            s.size = size; s.color = color; s.hl = hl; s.sup = sup; s.align = align
            s.skip = skip; s.uc = uc
            return s
        }
    }

    private class Reader(val b: ByteArray) {
        var i = 0
        var cs: Charset = Charset.forName("windows-1252")
        val colors = ArrayList<String?>()
        val stack = ArrayList<St>()
        var cur = St()

        val blocks = ArrayList<Block>()
        var items = ArrayList<Inline>()
        val buf = StringBuilder()
        var pageBreakNext = false

        var rowOpen = false
        val rows = ArrayList<List<Cell>>()
        var cells = ArrayList<Cell>()
        var cellBlocks = ArrayList<Block>()

        var inColor = false
        var colorDepth = 0
        var cr = -1
        var cg = -1
        var cb = -1
        var fallback = 0

        fun flushText() {
            if (buf.isEmpty()) return
            val col = if (cur.color > 0 && cur.color < colors.size) colors[cur.color] else null
            val hl = if (cur.hl > 0 && cur.hl < colors.size) colors[cur.hl] else null
            items.add(
                Inline.T(Run(buf.toString(), cur.bold, cur.italic, cur.underline, cur.strike, cur.size, col, hl, cur.sup))
            )
            buf.setLength(0)
        }

        fun endPara() {
            flushText()
            val p = Para(items = items, align = cur.align, pageBreak = pageBreakNext)
            pageBreakNext = false
            items = ArrayList()
            if (rowOpen) {
                cellBlocks.add(p)
            } else {
                if (rows.isNotEmpty()) {
                    blocks.add(TableBlock(ArrayList(rows)))
                    rows.clear()
                }
                blocks.add(p)
            }
        }

        fun endCell() {
            flushText()
            if (items.isNotEmpty()) {
                cellBlocks.add(Para(items = items, align = cur.align))
                items = ArrayList()
            }
            cells.add(Cell(cellBlocks))
            cellBlocks = ArrayList()
        }

        fun endRow() {
            if (cellBlocks.isNotEmpty() || items.isNotEmpty()) endCell()
            if (cells.isNotEmpty()) rows.add(cells)
            cells = ArrayList()
            rowOpen = false
        }

        fun addText(s: String) {
            if (cur.skip || inColor) return
            if (fallback > 0) {
                fallback--
                return
            }
            buf.append(s)
        }

        fun hex(c: Int): Int = when (c.toChar()) {
            in '0'..'9' -> c - '0'.code
            in 'a'..'f' -> c - 'a'.code + 10
            in 'A'..'F' -> c - 'A'.code + 10
            else -> -1
        }

        fun read(): DocModel {
            var groupStart = false
            colors.add(null)
            while (i < b.size) {
                val ch = (b[i].toInt() and 0xFF).toChar()
                when (ch) {
                    '{' -> {
                        flushText()
                        stack.add(cur)
                        cur = cur.copy()
                        i++
                        groupStart = true
                        continue
                    }
                    '}' -> {
                        flushText()
                        if (inColor && stack.size <= colorDepth) inColor = false
                        if (stack.isNotEmpty()) cur = stack.removeAt(stack.size - 1)
                        i++
                        groupStart = false
                        continue
                    }
                    '\r', '\n' -> {
                        i++
                        continue
                    }
                    '\\' -> {
                        i++
                        if (i >= b.size) break
                        val n = (b[i].toInt() and 0xFF).toChar()
                        if (n.isLetter()) {
                            val st = i
                            while (i < b.size && (b[i].toInt() and 0xFF).toChar().isLetter()) i++
                            val word = String(b, st, i - st, Charsets.ISO_8859_1)
                            var neg = false
                            if (i < b.size && b[i].toInt().toChar() == '-') {
                                neg = true
                                i++
                            }
                            val ns = i
                            while (i < b.size && (b[i].toInt() and 0xFF).toChar().isDigit()) i++
                            var param: Int? = null
                            if (i > ns) {
                                param = String(b, ns, i - ns, Charsets.ISO_8859_1).toIntOrNull()
                                if (param != null && neg) param = -param
                            }
                            if (i < b.size && b[i].toInt().toChar() == ' ') i++
                            control(word, param, groupStart)
                            groupStart = false
                        } else {
                            i++
                            when (n) {
                                '\'' -> {
                                    if (i + 1 < b.size) {
                                        val h = hex(b[i].toInt() and 0xFF)
                                        val l = hex(b[i + 1].toInt() and 0xFF)
                                        i += 2
                                        if (h >= 0 && l >= 0) {
                                            val v = (h shl 4) or l
                                            addText(String(byteArrayOf(v.toByte()), cs))
                                        }
                                    }
                                }
                                '\\', '{', '}' -> addText(n.toString())
                                '~' -> addText("\u00A0")
                                '_' -> addText("\u2011")
                                '-' -> {}
                                '*' -> cur.skip = true
                                '\n', '\r' -> endPara()
                                else -> {}
                            }
                            groupStart = false
                        }
                        continue
                    }
                    else -> {
                        if (inColor) {
                            if (ch == ';') {
                                if (cr >= 0 && cg >= 0 && cb >= 0) {
                                    colors.add(String.format("%02X%02X%02X", cr, cg, cb))
                                } else {
                                    colors.add(null)
                                }
                                cr = -1; cg = -1; cb = -1
                            }
                        } else {
                            addText(String(byteArrayOf(b[i]), cs))
                        }
                        i++
                        groupStart = false
                    }
                }
            }
            flushText()
            if (items.isNotEmpty() || cellBlocks.isNotEmpty()) {
                if (rowOpen) endRow() else endPara()
            }
            if (rows.isNotEmpty()) {
                blocks.add(TableBlock(ArrayList(rows)))
                rows.clear()
            }
            if (blocks.isEmpty()) throw IOException("This document has no readable text.")
            return DocModel(blocks)
        }

        fun control(word: String, p: Int?, groupStart: Boolean) {
            if (groupStart && word in SKIP) {
                cur.skip = true
                return
            }
            if (word == "colortbl") {
                inColor = true
                colorDepth = stack.size
                cr = -1; cg = -1; cb = -1
                return
            }
            if (inColor) {
                when (word) {
                    "red" -> cr = p ?: 0
                    "green" -> cg = p ?: 0
                    "blue" -> cb = p ?: 0
                }
                return
            }
            if (cur.skip) return
            when (word) {
                "par" -> endPara()
                "pard" -> cur.align = null
                "plain" -> {
                    flushText()
                    cur.bold = false; cur.italic = false; cur.underline = false; cur.strike = false
                    cur.size = 0f; cur.color = 0; cur.hl = 0; cur.sup = 0
                }
                "b" -> { flushText(); cur.bold = p != 0 }
                "i" -> { flushText(); cur.italic = p != 0 }
                "ul", "uld", "uldb", "ulw" -> { flushText(); cur.underline = p != 0 }
                "ulnone" -> { flushText(); cur.underline = false }
                "strike", "striked" -> { flushText(); cur.strike = p != 0 }
                "fs" -> { flushText(); cur.size = if (p != null) p / 2f else 0f }
                "cf" -> { flushText(); cur.color = p ?: 0 }
                "highlight", "cb" -> { flushText(); if (word == "highlight") cur.hl = p ?: 0 }
                "super" -> { flushText(); cur.sup = 1 }
                "sub" -> { flushText(); cur.sup = -1 }
                "nosupersub" -> { flushText(); cur.sup = 0 }
                "qc" -> cur.align = "center"
                "qr" -> cur.align = "right"
                "qj" -> cur.align = "justify"
                "ql" -> cur.align = "left"
                "tab" -> addText("\t")
                "line" -> { flushText(); items.add(Inline.Br) }
                "page" -> pageBreakNext = true
                "emdash" -> addText("\u2014")
                "endash" -> addText("\u2013")
                "bullet" -> addText("\u2022")
                "lquote" -> addText("\u2018")
                "rquote" -> addText("\u2019")
                "ldblquote" -> addText("\u201C")
                "rdblquote" -> addText("\u201D")
                "trowd" -> { rowOpen = true; cells = ArrayList(); cellBlocks = ArrayList() }
                "cell" -> endCell()
                "row" -> endRow()
                "ansicpg" -> {
                    if (p != null) {
                        cs = try {
                            Charset.forName("windows-$p")
                        } catch (e: Exception) {
                            Charset.forName("windows-1252")
                        }
                    }
                }
                "uc" -> cur.uc = p ?: 1
                "u" -> {
                    if (p != null) {
                        val code = if (p < 0) p + 65536 else p
                        if (!cur.skip && fallback == 0) buf.append(code.toChar())
                        fallback = cur.uc
                    }
                }
            }
        }
    }
}
