package org.quickread

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.StringWriter
import java.util.regex.Pattern

/** One highlighted rectangle, all values are fractions (0..1) of the page. */
class HitRect(val x: Float, val y: Float, val w: Float, val h: Float)

/** One search result: may span several lines, so it can have several rectangles. */
class PdfMatch(val page: Int, val rects: List<HitRect>, val pageRatio: Float)

class PageText(val w: Float, val h: Float, val text: String, val box: FloatArray)

/** Text + character positions of the whole PDF, built once, then searched instantly. */
class PdfTextIndex(private val pages: List<PageText>) {
    val hasText: Boolean get() = pages.any { it.text.isNotBlank() }

    fun find(query: String, limit: Int = 2000): List<PdfMatch> {
        val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val pat = Pattern.compile(
            tokens.joinToString("\\s+") { Pattern.quote(it) },
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        )
        val out = ArrayList<PdfMatch>()
        for ((pi, p) in pages.withIndex()) {
            if (p.text.isEmpty() || p.w <= 0f || p.h <= 0f) continue
            val m = pat.matcher(p.text)
            while (m.find()) {
                val rects = rectsFor(p, m.start(), m.end())
                if (rects.isNotEmpty()) out.add(PdfMatch(pi, rects, p.h / p.w))
                if (out.size >= limit) return out
            }
        }
        return out
    }

    // ---- text selection (long press) ----
    fun pageLen(page: Int): Int = pages.getOrNull(page)?.text?.length ?: 0

    fun pageString(page: Int, s: Int, e: Int): String =
        pages.getOrNull(page)?.text?.substring(s.coerceAtLeast(0), e.coerceAtMost(pageLen(page)))?.trim() ?: ""

    fun selRects(page: Int, s: Int, e: Int): List<HitRect> {
        val p = pages.getOrNull(page) ?: return emptyList()
        if (p.w <= 0f || p.h <= 0f || e <= s) return emptyList()
        return rectsFor(p, s, e.coerceAtMost(p.text.length))
    }

    /** Index of the character nearest to a point (fractions of the page), or -1. */
    fun charAt(page: Int, fx: Float, fy: Float): Int {
        val p = pages.getOrNull(page) ?: return -1
        if (p.text.isEmpty() || p.w <= 0f || p.h <= 0f) return -1
        val px = fx * p.w
        val py = fy * p.h
        var best = -1
        var bd = Float.MAX_VALUE
        for (i in p.text.indices) {
            val x = p.box[i * 4]
            if (x.isNaN()) continue
            val y = p.box[i * 4 + 1]
            val w = p.box[i * 4 + 2]
            val h = p.box[i * 4 + 3]
            val dx = maxOf(maxOf(x - px, 0f), px - (x + w))
            val dy = maxOf(maxOf(y - py, 0f), py - (y + h))
            val d = dx * dx + dy * dy * 4f
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    fun wordStart(page: Int, i: Int): Int {
        val t = pages[page].text
        var j = i.coerceIn(0, t.length - 1)
        while (j > 0 && !t[j - 1].isWhitespace()) j--
        return j
    }

    fun wordEnd(page: Int, i: Int): Int {
        val t = pages[page].text
        var j = i.coerceIn(0, t.length - 1)
        while (j < t.length && !t[j].isWhitespace()) j++
        return j
    }

    private fun rectsFor(p: PageText, s: Int, e: Int): List<HitRect> {
        val res = ArrayList<HitRect>()
        var x0 = 0f; var y0 = 0f; var x1 = 0f; var y1 = 0f
        var open = false
        fun flush() {
            if (open) res.add(HitRect(x0 / p.w, y0 / p.h, (x1 - x0) / p.w, (y1 - y0) / p.h))
            open = false
        }
        for (i in s until e) {
            val x = p.box[i * 4]
            if (x.isNaN()) continue
            val y = p.box[i * 4 + 1]
            val w = p.box[i * 4 + 2]
            val h = p.box[i * 4 + 3]
            if (open && Math.abs(y - y0) < h * 0.6f && x >= x0 - h) {
                x1 = maxOf(x1, x + w)
                y0 = minOf(y0, y)
                y1 = maxOf(y1, y + h)
            } else {
                flush()
                x0 = x; y0 = y; x1 = x + w; y1 = y + h
                open = true
            }
        }
        flush()
        return res
    }
}

object PdfSearch {
    fun build(ctx: Context, file: File): PdfTextIndex {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val doc = PDDocument.load(file)
        try {
            val n = doc.numberOfPages
            val pages = arrayOfNulls<PageText>(n)
            val stripper = Collector(pages)
            stripper.sortByPosition = true
            stripper.getText(doc)
            return PdfTextIndex(pages.map { it ?: PageText(0f, 0f, "", FloatArray(0)) })
        } finally {
            doc.close()
        }
    }

    private class Collector(private val pages: Array<PageText?>) : PDFTextStripper() {
        private var sb = StringBuilder()
        private var box = ArrayList<Float>()
        private var pw = 0f
        private var ph = 0f

        override fun startPage(page: PDPage) {
            sb = StringBuilder()
            box = ArrayList()
            val b = page.cropBox
            val rot = page.rotation
            if (rot == 90 || rot == 270) {
                pw = b.height; ph = b.width
            } else {
                pw = b.width; ph = b.height
            }
            super.startPage(page)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (sb.isNotEmpty()) addGap()
            for (tp in textPositions) {
                val u: String = tp.unicode ?: continue
                for (c in u) {
                    sb.append(c)
                    val h = tp.heightDir
                    box.add(tp.xDirAdj); box.add(tp.yDirAdj - h); box.add(tp.widthDirAdj); box.add(h)
                }
            }
        }

        private fun addGap() {
            sb.append(' ')
            box.add(Float.NaN); box.add(0f); box.add(0f); box.add(0f)
        }

        override fun endPage(page: PDPage) {
            val i = getCurrentPageNo() - 1
            if (i in pages.indices) pages[i] = PageText(pw, ph, sb.toString(), box.toFloatArray())
            super.endPage(page)
        }
    }
}

/** Plain text of a PDF page (or all pages) for the "Copy text" feature. */
object PdfCopy {
    fun extract(ctx: Context, file: File, page: Int?): String {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val doc = PDDocument.load(file)
        try {
            val st = PDFTextStripper()
            st.sortByPosition = true
            if (page != null) {
                val p = (page + 1).coerceIn(1, doc.numberOfPages.coerceAtLeast(1))
                st.startPage = p
                st.endPage = p
            }
            val text = st.getText(doc)
            return text.replace("\r\n", "\n").trim().take(3_000_000)
        } finally {
            doc.close()
        }
    }
}
