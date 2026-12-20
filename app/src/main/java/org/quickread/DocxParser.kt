package org.quickread

import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Reads a .docx file (formatting, lists, tables and pictures) into a [DocModel]. */
object DocxParser {

    fun parse(file: File, viewDir: File): DocModel {
        ZipFile(file).use { z ->
            val entry = z.getEntry("word/document.xml")
                ?: throw IOException("This is not a readable .docx file.")
            if (entry.size > 60_000_000L) throw IOException("This document is too large to open.")
            val dom = parseDom(z.getInputStream(entry))
            val c = Ctx(z, viewDir)
            c.loadRels()
            c.loadStyles()
            c.loadNumbering()
            val body = dom.documentElement.first("w:body") ?: throw IOException("This document is empty.")
            return DocModel(c.blocks(body))
        }
    }

    private class RP {
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        var size = 0f
        var color: String? = null
        var hl: String? = null
        var sup = 0

        fun copy(): RP {
            val r = RP()
            r.bold = bold; r.italic = italic; r.underline = underline; r.strike = strike
            r.size = size; r.color = color; r.hl = hl; r.sup = sup
            return r
        }

        fun toRun(text: String) = Run(text, bold, italic, underline, strike, size, color, hl, sup)
    }

    private class Style(val name: String, val basedOn: String?, val rpr: Element?, val ppr: Element?)

    private class Tmp(val col: Int, val span: Int, val vm: Int, val blocks: List<Block>, val bg: String?) {
        var rowSpan = 1
        var skip = false
    }

    private class Ctx(val z: ZipFile, val viewDir: File) {
        val rels = HashMap<String, String>()
        val styles = HashMap<String, Style>()
        var defaultRpr: Element? = null
        val numToAbstract = HashMap<String, String>()
        val levelFmt = HashMap<String, String>() // "abstractId:ilvl" -> numFmt

        private fun on(e: Element): Boolean {
            val v = e.attr("w:val")
            return v == null || !(v == "0" || v == "false" || v == "off")
        }

        private fun hlColor(v: String?): String? = when (v) {
            "yellow" -> "FFFF00"
            "green" -> "00FF00"
            "cyan" -> "00FFFF"
            "magenta" -> "FF00FF"
            "blue" -> "0000FF"
            "red" -> "FF0000"
            "darkBlue" -> "000080"
            "darkCyan" -> "008080"
            "darkGreen" -> "008000"
            "darkMagenta" -> "800080"
            "darkRed" -> "800000"
            "darkYellow" -> "808000"
            "darkGray" -> "808080"
            "lightGray" -> "C0C0C0"
            "black" -> "000000"
            else -> null
        }

        fun loadRels() {
            val e = z.getEntry("word/_rels/document.xml.rels") ?: return
            val dom = parseDom(z.getInputStream(e))
            for (r in dom.documentElement.all("Relationship")) {
                val id = r.attr("Id") ?: continue
                val t = r.attr("Target") ?: continue
                rels[id] = t
            }
        }

        fun loadStyles() {
            val e = z.getEntry("word/styles.xml") ?: return
            val dom = parseDom(z.getInputStream(e))
            val root = dom.documentElement
            defaultRpr = root.first("w:docDefaults")?.first("w:rPrDefault")?.first("w:rPr")
            for (s in root.all("w:style")) {
                val id = s.attr("w:styleId") ?: continue
                val name = s.first("w:name")?.attr("w:val") ?: ""
                val based = s.first("w:basedOn")?.attr("w:val")
                styles[id] = Style(name, based, s.first("w:rPr"), s.first("w:pPr"))
            }
        }

        fun loadNumbering() {
            val e = z.getEntry("word/numbering.xml") ?: return
            val dom = parseDom(z.getInputStream(e))
            val root = dom.documentElement
            for (a in root.all("w:abstractNum")) {
                val aid = a.attr("w:abstractNumId") ?: continue
                for (l in a.all("w:lvl")) {
                    val il = l.attr("w:ilvl") ?: continue
                    val fmt = l.first("w:numFmt")?.attr("w:val") ?: "decimal"
                    levelFmt["$aid:$il"] = fmt
                }
            }
            for (n in root.all("w:num")) {
                val id = n.attr("w:numId") ?: continue
                val aid = n.first("w:abstractNumId")?.attr("w:val") ?: continue
                numToAbstract[id] = aid
            }
        }

        private fun isOrdered(numId: String, ilvl: Int): Boolean {
            val aid = numToAbstract[numId] ?: return false
            val fmt = levelFmt["$aid:$ilvl"] ?: return false
            return fmt != "bullet" && fmt != "none"
        }

        private fun applyRpr(rp: RP, rpr: Element?) {
            if (rpr == null) return
            for (e in rpr.elems()) {
                when (e.tagName) {
                    "w:b" -> rp.bold = on(e)
                    "w:i" -> rp.italic = on(e)
                    "w:u" -> rp.underline = (e.attr("w:val") ?: "single") != "none"
                    "w:strike", "w:dstrike" -> rp.strike = on(e)
                    "w:sz" -> e.attr("w:val")?.toFloatOrNull()?.let { rp.size = it / 2f }
                    "w:color" -> {
                        val v = e.attr("w:val")
                        if (v != null && v.length == 6 && !v.equals("auto", true)) rp.color = v
                    }
                    "w:highlight" -> hlColor(e.attr("w:val"))?.let { rp.hl = it }
                    "w:shd" -> {
                        val v = e.attr("w:fill")
                        if (v != null && v.length == 6 && !v.equals("auto", true)) rp.hl = v
                    }
                    "w:vertAlign" -> rp.sup = when (e.attr("w:val")) {
                        "superscript" -> 1
                        "subscript" -> -1
                        else -> 0
                    }
                }
            }
        }

        private fun applyStyle(rp: RP, id: String?, depth: Int = 0) {
            if (id == null || depth > 8) return
            val s = styles[id] ?: return
            applyStyle(rp, s.basedOn, depth + 1)
            applyRpr(rp, s.rpr)
        }

        private fun headingOf(id: String?, depth: Int = 0): Int {
            if (id == null || depth > 8) return 0
            val s = styles[id] ?: return 0
            val n = s.name.lowercase()
            if (n.startsWith("heading")) {
                val d = n.filter { it.isDigit() }.toIntOrNull()
                return (d ?: 1).coerceIn(1, 6)
            }
            if (n == "title") return 1
            val o = s.ppr?.first("w:outlineLvl")?.attr("w:val")?.toIntOrNull()
            if (o != null && o in 0..5) return o + 1
            return headingOf(s.basedOn, depth + 1)
        }

        private fun styleAlign(id: String?, depth: Int = 0): String? {
            if (id == null || depth > 8) return null
            val s = styles[id] ?: return null
            val j = s.ppr?.first("w:jc")?.attr("w:val")
            return alignOf(j) ?: styleAlign(s.basedOn, depth + 1)
        }

        private fun alignOf(j: String?): String? = when (j) {
            "center" -> "center"
            "right", "end" -> "right"
            "both", "distribute" -> "justify"
            "left", "start" -> "left"
            else -> null
        }

        private fun media(rid: String?): File? {
            if (rid == null) return null
            val t = rels[rid] ?: return null
            var path = if (t.startsWith("/")) t.removePrefix("/") else "word/$t"
            while (path.contains("/../")) {
                val i = path.indexOf("/../")
                val cut = path.lastIndexOf('/', i - 1)
                path = path.substring(0, maxOf(cut, 0)) + path.substring(i + 3)
            }
            val ext = path.substringAfterLast('.', "").lowercase()
            if (ext == "emf" || ext == "wmf" || ext == "tif" || ext == "tiff" || ext == "wdp") return null
            val e = z.getEntry(path) ?: return null
            val dir = File(viewDir, "media").also { it.mkdirs() }
            val out = File(dir, path.substringAfterLast('/'))
            if (!out.exists()) {
                z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
            return out
        }

        private fun image(el: Element, items: MutableList<Inline>) {
            var rid: String? = null
            val blips = el.deep("a:blip")
            if (blips.isNotEmpty()) rid = blips[0].attr("r:embed")
            if (rid == null) {
                val im = el.deep("v:imagedata")
                if (im.isNotEmpty()) rid = im[0].attr("r:id")
            }
            val f = media(rid) ?: return
            var w = 0
            var h = 0
            val ext = el.deep("wp:extent")
            if (ext.isNotEmpty()) {
                w = ((ext[0].attr("cx")?.toLongOrNull() ?: 0L) / 9525L).toInt()
                h = ((ext[0].attr("cy")?.toLongOrNull() ?: 0L) / 9525L).toInt()
            }
            items.add(Inline.Img(f, w, h))
        }

        private class ParaState(var pageBreak: Boolean = false)

        private fun walkRuns(el: Element, base: RP, items: MutableList<Inline>, st: ParaState) {
            for (c in el.elems()) {
                when (c.tagName) {
                    "w:r" -> run(c, base, items, st)
                    "w:hyperlink", "w:smartTag", "w:fldSimple", "w:ins", "w:sdt", "w:sdtContent", "w:customXml" ->
                        walkRuns(c, base, items, st)
                    "mc:AlternateContent" -> c.first("mc:Choice")?.let { walkRuns(it, base, items, st) }
                }
            }
        }

        private fun run(r: Element, base: RP, items: MutableList<Inline>, st: ParaState) {
            val rp = base.copy()
            val rpr = r.first("w:rPr")
            applyStyle(rp, rpr?.first("w:rStyle")?.attr("w:val"))
            applyRpr(rp, rpr)
            val sb = StringBuilder()
            fun flush() {
                if (sb.isNotEmpty()) {
                    items.add(Inline.T(rp.toRun(sb.toString())))
                    sb.setLength(0)
                }
            }
            fun kids(parent: Element) {
                for (c in parent.elems()) {
                    when (c.tagName) {
                        "w:t" -> sb.append(c.textContent)
                        "w:tab" -> sb.append('\t')
                        "w:noBreakHyphen" -> sb.append('-')
                        "w:br" -> {
                            val t = c.attr("w:type")
                            if (t == "page") {
                                st.pageBreak = true
                            } else {
                                flush()
                                items.add(Inline.Br)
                            }
                        }
                        "w:cr" -> {
                            flush()
                            items.add(Inline.Br)
                        }
                        "w:drawing", "w:pict", "w:object" -> {
                            flush()
                            image(c, items)
                        }
                        "mc:AlternateContent" -> c.first("mc:Choice")?.let { kids(it) }
                    }
                }
            }
            kids(r)
            flush()
        }

        private fun para(p: Element): Para {
            val ppr = p.first("w:pPr")
            val styleId = ppr?.first("w:pStyle")?.attr("w:val")
            val base = RP()
            applyRpr(base, defaultRpr)
            applyStyle(base, styleId)
            val items = ArrayList<Inline>()
            val st = ParaState()
            walkRuns(p, base, items, st)

            var level = -1
            var ordered = false
            var listId = 0
            val numPr = ppr?.first("w:numPr")
            if (numPr != null) {
                val numId = numPr.first("w:numId")?.attr("w:val")
                val il = numPr.first("w:ilvl")?.attr("w:val")?.toIntOrNull() ?: 0
                if (numId != null && numId != "0") {
                    level = il
                    ordered = isOrdered(numId, il)
                    listId = numId.toIntOrNull() ?: 0
                }
            }
            val align = alignOf(ppr?.first("w:jc")?.attr("w:val")) ?: styleAlign(styleId)
            val left = ppr?.first("w:ind")?.let { it.attr("w:left") ?: it.attr("w:start") }
                ?.toFloatOrNull()?.div(20f) ?: 0f
            if (ppr?.first("w:pageBreakBefore") != null) st.pageBreak = true
            return Para(
                items = items,
                align = align,
                heading = headingOf(styleId),
                listLevel = level,
                ordered = ordered,
                listId = listId,
                indentPt = left,
                pageBreak = st.pageBreak
            )
        }

        private fun table(t: Element): TableBlock {
            val rowsTmp = ArrayList<List<Tmp>>()
            val owners = HashMap<Int, Tmp>()
            for (tr in t.all("w:tr")) {
                val cells = ArrayList<Tmp>()
                var col = 0
                for (tc in tr.all("w:tc")) {
                    val pr = tc.first("w:tcPr")
                    val span = pr?.first("w:gridSpan")?.attr("w:val")?.toIntOrNull() ?: 1
                    val vmEl = pr?.first("w:vMerge")
                    val vm = when {
                        vmEl == null -> 0
                        vmEl.attr("w:val") == "restart" -> 1
                        else -> 2
                    }
                    val fill = pr?.first("w:shd")?.attr("w:fill")
                    val bg = if (fill != null && fill.length == 6 && !fill.equals("auto", true)) fill else null
                    val tmp = Tmp(col, span, vm, blocks(tc), bg)
                    when (vm) {
                        1 -> owners[col] = tmp
                        2 -> {
                            val o = owners[col]
                            if (o != null) {
                                o.rowSpan++
                                tmp.skip = true
                            }
                        }
                        else -> owners.remove(col)
                    }
                    cells.add(tmp)
                    col += span
                }
                rowsTmp.add(cells)
            }
            val rows = rowsTmp.map { r ->
                r.filter { !it.skip }.map { Cell(it.blocks, it.span, it.rowSpan, it.bg) }
            }
            return TableBlock(rows)
        }

        fun blocks(parent: Element): List<Block> {
            val out = ArrayList<Block>()
            for (c in parent.elems()) {
                when (c.tagName) {
                    "w:p" -> out.add(para(c))
                    "w:tbl" -> out.add(table(c))
                    "w:sdt" -> c.first("w:sdtContent")?.let { out.addAll(blocks(it)) }
                    "w:customXml" -> out.addAll(blocks(c))
                }
            }
            return out
        }
    }
}
