package org.quickread

/** Turns a [DocModel] into a clean, readable HTML page (shown inside the offline WebView). */
object DocHtml {
    private const val CSS = """
html{-webkit-text-size-adjust:100%}
body{margin:0;background:#e8e8ed;font-family:'Noto Sans',Roboto,Arial,sans-serif;color:#1c1c1e}
.page{background:#fff;margin:10px auto;padding:26px 22px;max-width:840px;box-sizing:border-box;
 box-shadow:0 1px 6px rgba(0,0,0,.18);border-radius:8px;line-height:1.5;font-size:11pt;overflow-wrap:anywhere}
p{margin:0 0 .55em;white-space:pre-wrap;tab-size:4;min-height:1em}
h1,h2,h3,h4,h5,h6{margin:.9em 0 .4em;line-height:1.25;font-weight:700}
h1{font-size:1.7em}h2{font-size:1.4em}h3{font-size:1.2em}h4,h5,h6{font-size:1.05em}
table{border-collapse:collapse;margin:.6em 0;max-width:100%}
td{border:1px solid #bdbdc4;padding:4px 7px;vertical-align:top}
td p{margin:0 0 .25em}
img{max-width:100%;height:auto;vertical-align:middle}
.li{margin-bottom:.3em}
.mk{display:inline-block;min-width:1.3em}
.pb{border:0;border-top:1px dashed #b5b5bd;margin:1.2em 0}
"""

    fun render(model: DocModel, title: String): String {
        val sb = StringBuilder(64 * 1024)
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, minimum-scale=0.25, maximum-scale=10, user-scalable=yes\">")
        sb.append("<title>").append(escHtml(title)).append("</title><style>").append(CSS).append("</style></head><body>")
        sb.append("<div class=\"page\">")
        val counters = HashMap<Int, IntArray>()
        blocks(model.blocks, sb, counters)
        sb.append("</div></body></html>")
        return sb.toString()
    }

    private fun blocks(list: List<Block>, sb: StringBuilder, counters: HashMap<Int, IntArray>) {
        for (b in list) {
            when (b) {
                is Para -> para(b, sb, counters)
                is TableBlock -> table(b, sb, counters)
            }
        }
    }

    private fun letters(n: Int): String {
        var x = n
        val s = StringBuilder()
        while (x > 0) {
            x--
            s.append('a' + x % 26)
            x /= 26
        }
        return s.reverse().toString()
    }

    private fun para(p: Para, sb: StringBuilder, counters: HashMap<Int, IntArray>) {
        if (p.pageBreak) sb.append("<hr class=\"pb\">")
        val style = StringBuilder()
        if (p.align != null) style.append("text-align:").append(p.align).append(';')
        var marker = ""
        val tag: String
        if (p.heading in 1..6) {
            tag = "h" + p.heading
        } else {
            tag = "p"
        }
        if (p.listLevel >= 0) {
            val lvl = p.listLevel.coerceIn(0, 8)
            style.append("margin-left:").append(24 + lvl * 22).append("px;text-indent:-20px;")
            if (p.ordered) {
                val c = counters.getOrPut(p.listId) { IntArray(10) }
                c[lvl]++
                for (k in lvl + 1 until c.size) c[k] = 0
                marker = if (lvl % 2 == 0) "${c[lvl]}." else "${letters(c[lvl])}."
            } else {
                marker = when (lvl % 3) {
                    0 -> "\u2022"
                    1 -> "\u25E6"
                    else -> "\u25AA"
                }
            }
        } else if (p.indentPt > 0f) {
            style.append("margin-left:").append(p.indentPt.toInt()).append("pt;")
        }
        sb.append('<').append(tag)
        if (p.listLevel >= 0) sb.append(" class=\"li\"")
        if (style.isNotEmpty()) sb.append(" style=\"").append(style).append('"')
        sb.append('>')
        if (marker.isNotEmpty()) sb.append("<span class=\"mk\">").append(escHtml(marker)).append("</span> ")
        for (it in p.items) inline(it, sb)
        sb.append("</").append(tag).append('>')
    }

    private fun inline(i: Inline, sb: StringBuilder) {
        when (i) {
            is Inline.Br -> sb.append("<br>")
            is Inline.Img -> {
                sb.append("<img src=\"media/").append(escHtml(i.file.name)).append('"')
                if (i.wPx > 0) sb.append(" width=\"").append(i.wPx).append('"')
                sb.append(">")
            }
            is Inline.T -> run(i.run, sb)
        }
    }

    private fun run(r: Run, sb: StringBuilder) {
        if (r.text.isEmpty()) return
        val st = StringBuilder()
        if (r.bold) st.append("font-weight:700;")
        if (r.italic) st.append("font-style:italic;")
        if (r.underline && r.strike) st.append("text-decoration:underline line-through;")
        else if (r.underline) st.append("text-decoration:underline;")
        else if (r.strike) st.append("text-decoration:line-through;")
        if (r.sizePt > 0f) st.append("font-size:").append(r.sizePt).append("pt;")
        if (r.color != null) st.append("color:#").append(r.color).append(';')
        if (r.highlight != null) st.append("background:#").append(r.highlight).append(';')
        val text = escHtml(r.text)
        val open = when {
            r.sup > 0 -> "<sup"
            r.sup < 0 -> "<sub"
            else -> "<span"
        }
        val close = when {
            r.sup > 0 -> "</sup>"
            r.sup < 0 -> "</sub>"
            else -> "</span>"
        }
        if (st.isEmpty() && r.sup == 0) {
            sb.append(text)
        } else {
            sb.append(open)
            if (st.isNotEmpty()) sb.append(" style=\"").append(st).append('"')
            sb.append('>').append(text).append(close)
        }
    }

    private fun table(t: TableBlock, sb: StringBuilder, counters: HashMap<Int, IntArray>) {
        sb.append("<table>")
        for (row in t.rows) {
            sb.append("<tr>")
            for (c in row) {
                sb.append("<td")
                if (c.colSpan > 1) sb.append(" colspan=\"").append(c.colSpan).append('"')
                if (c.rowSpan > 1) sb.append(" rowspan=\"").append(c.rowSpan).append('"')
                if (c.bg != null) sb.append(" style=\"background:#").append(c.bg).append('"')
                sb.append('>')
                blocks(c.blocks, sb, counters)
                sb.append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table>")
    }
}
