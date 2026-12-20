package org.quickread

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Reads an OpenDocument text file (.odt) into a [DocModel]. */
object OdtParser {

    fun parse(file: File, viewDir: File): DocModel {
        ZipFile(file).use { z ->
            val ce = z.getEntry("content.xml") ?: throw IOException("This is not a readable .odt file.")
            if (ce.size > 60_000_000L) throw IOException("This document is too large to open.")
            val c = Ctx(z, viewDir)
            z.getEntry("styles.xml")?.let { c.loadStyles(parseDom(z.getInputStream(it)).documentElement) }
            val root = parseDom(z.getInputStream(ce)).documentElement
            c.loadStyles(root)
            val text = root.first("office:body")?.first("office:text")
                ?: throw IOException("This document is empty.")
            return DocModel(c.blocks(text))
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

        fun toRun(t: String) = Run(t, bold, italic, underline, strike, size, color, hl, sup)
    }

    private class Sty(val parent: String?, val tp: Element?, val pp: Element?, val cellBg: String?)

    private class Ctx(val z: ZipFile, val viewDir: File) {
        val styles = HashMap<String, Sty>()
        val orderedLists = HashMap<String, Set<Int>>()

        fun loadStyles(root: Element) {
            for (s in root.deep("style:style")) {
                val name = s.attr("style:name") ?: continue
                var bg: String? = null
                val cp = s.first("style:table-cell-properties")
                val b = cp?.attr("fo:background-color")
                if (b != null && b.startsWith("#") && b.length == 7) bg = b.substring(1)
                styles[name] = Sty(
                    s.attr("style:parent-style-name"),
                    s.first("style:text-properties"),
                    s.first("style:paragraph-properties"),
                    bg
                )
            }
            for (l in root.deep("text:list-style")) {
                val name = l.attr("style:name") ?: continue
                val set = HashSet<Int>()
                for (lv in l.all("text:list-level-style-number")) {
                    val n = lv.attr("text:level")?.toIntOrNull() ?: continue
                    set.add(n - 1)
                }
                orderedLists[name] = set
            }
        }

        private fun applyTp(rp: RP, tp: Element?) {
            if (tp == null) return
            tp.attr("fo:font-weight")?.let { rp.bold = it == "bold" || (it.toIntOrNull() ?: 0) >= 600 }
            tp.attr("fo:font-style")?.let { rp.italic = it == "italic" || it == "oblique" }
            tp.attr("style:text-underline-style")?.let { rp.underline = it != "none" }
            tp.attr("style:text-line-through-style")?.let { rp.strike = it != "none" }
            tp.attr("fo:font-size")?.let { v ->
                if (v.endsWith("pt")) v.removeSuffix("pt").toFloatOrNull()?.let { rp.size = it }
            }
            tp.attr("fo:color")?.let { if (it.startsWith("#") && it.length == 7) rp.color = it.substring(1) }
            tp.attr("fo:background-color")?.let { if (it.startsWith("#") && it.length == 7) rp.hl = it.substring(1) }
            tp.attr("style:text-position")?.let {
                rp.sup = when {
                    it.startsWith("super") -> 1
                    it.startsWith("sub") -> -1
                    else -> 0
                }
            }
        }

        private fun applyStyle(rp: RP, name: String?, depth: Int = 0) {
            if (name == null || depth > 8) return
            val s = styles[name] ?: return
            applyStyle(rp, s.parent, depth + 1)
            applyTp(rp, s.tp)
        }

        private fun alignOf(name: String?, depth: Int = 0): String? {
            if (name == null || depth > 8) return null
            val s = styles[name] ?: return null
            val a = s.pp?.attr("fo:text-align")
            val m = when (a) {
                "center" -> "center"
                "end", "right" -> "right"
                "justify" -> "justify"
                "start", "left" -> "left"
                else -> null
            }
            return m ?: alignOf(s.parent, depth + 1)
        }

        private fun lengthPx(v: String?): Int {
            if (v == null) return 0
            val n = v.takeWhile { it.isDigit() || it == '.' }.toFloatOrNull() ?: return 0
            return when {
                v.endsWith("cm") -> (n * 37.8f).toInt()
                v.endsWith("mm") -> (n * 3.78f).toInt()
                v.endsWith("in") -> (n * 96f).toInt()
                v.endsWith("pt") -> (n * 1.333f).toInt()
                v.endsWith("px") -> n.toInt()
                else -> 0
            }
        }

        private fun picture(href: String): File? {
            val ext = href.substringAfterLast('.', "").lowercase()
            if (ext == "svm" || ext == "wmf" || ext == "emf" || ext == "tif" || ext == "tiff") return null
            val e = z.getEntry(href) ?: return null
            val dir = File(viewDir, "media").also { it.mkdirs() }
            val out = File(dir, href.substringAfterLast('/'))
            if (!out.exists()) z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            return out
        }

        private fun walk(el: Element, rp: RP, items: MutableList<Inline>) {
            var n: Node? = el.firstChild
            while (n != null) {
                if (n.nodeType == Node.TEXT_NODE) {
                    val t = (n.nodeValue ?: "").replace(Regex("\\s+"), " ")
                    if (t.isNotEmpty()) items.add(Inline.T(rp.toRun(t)))
                } else if (n is Element) {
                    when (n.tagName) {
                        "text:span" -> {
                            val r2 = rp.copy()
                            applyStyle(r2, n.attr("text:style-name"))
                            walk(n, r2, items)
                        }
                        "text:a", "text:ruby", "text:ruby-base", "text:meta", "text:bookmark-ref" -> walk(n, rp, items)
                        "text:s" -> {
                            val c = (n.attr("text:c")?.toIntOrNull() ?: 1).coerceIn(1, 200)
                            items.add(Inline.T(rp.toRun(" ".repeat(c))))
                        }
                        "text:tab" -> items.add(Inline.T(rp.toRun("\t")))
                        "text:line-break" -> items.add(Inline.Br)
                        "draw:frame" -> {
                            val img = n.first("draw:image")
                            val href = img?.attr("xlink:href")
                            if (href != null) {
                                val f = picture(href)
                                if (f != null) {
                                    items.add(Inline.Img(f, lengthPx(n.attr("svg:width")), lengthPx(n.attr("svg:height"))))
                                }
                            }
                        }
                    }
                }
                n = n.nextSibling
            }
        }

        private fun para(p: Element, heading: Int, level: Int, ordered: Boolean, listId: Int): Para {
            val sn = p.attr("text:style-name")
            val rp = RP()
            applyStyle(rp, sn)
            val items = ArrayList<Inline>()
            walk(p, rp, items)
            return Para(
                items = items,
                align = alignOf(sn),
                heading = heading,
                listLevel = level,
                ordered = ordered,
                listId = listId
            )
        }

        private fun list(l: Element, level: Int, out: MutableList<Block>, inheritedStyle: String?) {
            val style = l.attr("text:style-name") ?: inheritedStyle
            val ordered = style != null && orderedLists[style]?.contains(level) == true
            val id = (style ?: "x").hashCode()
            for (item in l.elems()) {
                if (item.tagName != "text:list-item" && item.tagName != "text:list-header") continue
                for (c in item.elems()) {
                    when (c.tagName) {
                        "text:p" -> out.add(para(c, 0, level, ordered, id))
                        "text:h" -> out.add(para(c, 0, level, ordered, id))
                        "text:list" -> list(c, level + 1, out, style)
                    }
                }
            }
        }

        private fun rowsOf(t: Element, into: MutableList<Element>) {
            for (c in t.elems()) {
                when (c.tagName) {
                    "table:table-row" -> into.add(c)
                    "table:table-header-rows", "table:table-row-group", "table:table-rows" -> rowsOf(c, into)
                }
            }
        }

        private fun table(t: Element): TableBlock {
            val trs = ArrayList<Element>()
            rowsOf(t, trs)
            val rows = ArrayList<List<Cell>>()
            for (tr in trs) {
                val cells = ArrayList<Cell>()
                for (tc in tr.all("table:table-cell")) {
                    val span = tc.attr("table:number-columns-spanned")?.toIntOrNull() ?: 1
                    val rspan = tc.attr("table:number-rows-spanned")?.toIntOrNull() ?: 1
                    val rep = tc.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1
                    val content = blocks(tc)
                    val hasText = content.any { b -> b is Para && b.items.isNotEmpty() || b is TableBlock }
                    val bg = styles[tc.attr("table:style-name") ?: ""]?.cellBg
                    val copies = if (hasText) minOf(rep, 30) else if (rep > 30) 0 else rep
                    for (k in 0 until copies) cells.add(Cell(content, span, rspan, bg))
                }
                if (cells.isNotEmpty()) rows.add(cells)
            }
            return TableBlock(rows)
        }

        fun blocks(parent: Element): List<Block> {
            val out = ArrayList<Block>()
            for (c in parent.elems()) {
                when (c.tagName) {
                    "text:p" -> out.add(para(c, 0, -1, false, 0))
                    "text:h" -> {
                        val lv = (c.attr("text:outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 6)
                        out.add(para(c, lv, -1, false, 0))
                    }
                    "text:list" -> list(c, 0, out, null)
                    "table:table" -> out.add(table(c))
                    "text:section" -> out.addAll(blocks(c))
                    "text:table-of-content", "text:index-body" -> out.addAll(blocks(c))
                }
            }
            return out
        }
    }
}
