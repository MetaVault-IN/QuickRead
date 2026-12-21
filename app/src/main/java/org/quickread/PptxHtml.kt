package org.quickread

import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Renders a .pptx presentation as HTML: every slide is a fixed-size canvas with shapes, text,
 * pictures and tables placed where PowerPoint puts them. The WebView scales the canvas to the screen.
 */
object PptxHtml {
    private const val EMU = 9525.0

    private class Rel(val type: String, val path: String)

    private class Ph(val type: String?, val idx: String?, val layoutSp: Element?, val masterSp: Element?)

    private class Tf(val ox: Double, val oy: Double, val sx: Double, val sy: Double)

    fun render(file: File, viewDir: File, title: String): String {
        ZipFile(file).use { z ->
            val presEntry = z.getEntry("ppt/presentation.xml")
                ?: throw IOException("This is not a readable .pptx file.")
            val pres = parseDom(z.getInputStream(presEntry)).documentElement
            val sz = pres.first("p:sldSz")
            val cx = sz?.attr("cx")?.toDoubleOrNull() ?: 9144000.0
            val cy = sz?.attr("cy")?.toDoubleOrNull() ?: 6858000.0
            val r = R(z, viewDir, cx, cy, pres)
            val rels = r.rels("ppt/presentation.xml")
            val slides = ArrayList<String>()
            pres.first("p:sldIdLst")?.all("p:sldId")?.forEach { s ->
                val id = s.attr("r:id")
                val rel = if (id != null) rels[id] else null
                if (rel != null) slides.add(rel.path)
            }
            if (slides.isEmpty()) throw IOException("No slides found in this file.")
            val w = Math.round(cx / EMU).toInt()
            val h = Math.round(cy / EMU).toInt()
            val sb = StringBuilder(256 * 1024)
            sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
            sb.append("<meta name=\"viewport\" content=\"width=").append(w + 24).append(", minimum-scale=0.1, maximum-scale=10, user-scalable=yes\">")
            sb.append("<title>").append(escHtml(title)).append("</title><style>")
            sb.append("html{-webkit-text-size-adjust:100%}body{margin:0;background:#e8e8ed;font-family:'Noto Sans',Roboto,Arial,sans-serif}")
            sb.append(".sn{margin:14px 12px 4px;font:600 15px sans-serif;color:#6b6b72}")
            sb.append(".slide{position:relative;margin:0 12px;overflow:hidden;background:#fff;box-shadow:0 1px 8px rgba(0,0,0,.25);width:").append(w).append("px;height:").append(h).append("px}")
            sb.append(".t,.o{position:absolute;box-sizing:border-box;overflow:hidden}")
            sb.append(".t{display:flex;flex-direction:column}")
            sb.append(".p{white-space:pre-wrap;overflow-wrap:anywhere;margin:0}")
            sb.append("table{border-collapse:collapse;table-layout:fixed}td{overflow:hidden;vertical-align:top;overflow-wrap:anywhere}")
            sb.append("</style></head><body>")
            for ((i, sp) in slides.withIndex()) {
                sb.append("<div class=\"sn\">Slide ").append(i + 1).append("</div>")
                try {
                    r.slide(sp, sb, w, h)
                } catch (e: Exception) {
                    sb.append("<div class=\"slide\" style=\"padding:20px\">This slide could not be shown.</div>")
                }
            }
            sb.append("<div style=\"height:20px\"></div></body></html>")
            return sb.toString()
        }
    }

    private class R(val z: ZipFile, val viewDir: File, val cx: Double, val cy: Double, val pres: Element) {
        val docs = HashMap<String, Element?>()
        val theme = HashMap<String, String>()
        var clrMap: Map<String, String> = mapOf("bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2")

        init {
            for (name in listOf("ppt/theme/theme1.xml")) {
                val e = z.getEntry(name) ?: continue
                val cs = parseDom(z.getInputStream(e)).documentElement.deep("a:clrScheme").firstOrNull() ?: continue
                for (c in cs.elems()) {
                    val k = c.tagName.removePrefix("a:")
                    val v = c.elems().firstOrNull() ?: continue
                    val hex = v.attr("val")?.takeIf { it.length == 6 } ?: v.attr("lastClr")
                    if (hex != null) theme[k] = hex
                }
            }
        }

        fun doc(path: String): Element? = docs.getOrPut(path) {
            val e = z.getEntry(path)
            if (e == null) null else parseDom(z.getInputStream(e)).documentElement
        }

        fun resolve(base: String, target: String): String {
            if (target.startsWith("/")) return target.removePrefix("/")
            val parts = ArrayList<String>()
            for (p in (base + "/" + target).split('/')) {
                when (p) {
                    "", "." -> {}
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts.add(p)
                }
            }
            return parts.joinToString("/")
        }

        fun rels(part: String): Map<String, Rel> {
            val dir = part.substringBeforeLast('/', "")
            val name = part.substringAfterLast('/')
            val e = z.getEntry("$dir/_rels/$name.rels") ?: return emptyMap()
            val out = HashMap<String, Rel>()
            for (r in parseDom(z.getInputStream(e)).documentElement.all("Relationship")) {
                if (r.attr("TargetMode") == "External") continue
                val id = r.attr("Id") ?: continue
                val t = r.attr("Target") ?: continue
                out[id] = Rel(r.attr("Type") ?: "", resolve(dir, t))
            }
            return out
        }

        fun media(path: String): String? {
            val ext = path.substringAfterLast('.', "").lowercase()
            if (ext == "emf" || ext == "wmf" || ext == "tif" || ext == "tiff") return null
            val e = z.getEntry(path) ?: return null
            val dir = File(viewDir, "media").also { it.mkdirs() }
            val out = File(dir, path.substringAfterLast('/'))
            if (!out.exists()) z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            return "media/" + out.name
        }

        // ---------------------------------------------------------------- colours

        private fun rgb(h: String) = intArrayOf(h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
        private fun hex(c: IntArray) = String.format("%02X%02X%02X", c[0].coerceIn(0, 255), c[1].coerceIn(0, 255), c[2].coerceIn(0, 255))

        private fun lum(hexIn: String, mod: Double, off: Double): String {
            val c = rgb(hexIn)
            val r = c[0] / 255.0
            val g = c[1] / 255.0
            val b = c[2] / 255.0
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            var l = (mx + mn) / 2
            var h = 0.0
            var s = 0.0
            if (mx != mn) {
                val d = mx - mn
                s = if (l > 0.5) d / (2 - mx - mn) else d / (mx + mn)
                h = when (mx) {
                    r -> (g - b) / d + (if (g < b) 6 else 0)
                    g -> (b - r) / d + 2
                    else -> (r - g) / d + 4
                } / 6
            }
            l = (l * mod + off).coerceIn(0.0, 1.0)
            fun hue(p: Double, q: Double, tt: Double): Double {
                var t = tt
                if (t < 0) t += 1
                if (t > 1) t -= 1
                return when {
                    t < 1.0 / 6 -> p + (q - p) * 6 * t
                    t < 1.0 / 2 -> q
                    t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                    else -> p
                }
            }
            val rr: Double
            val gg: Double
            val bb: Double
            if (s == 0.0) {
                rr = l; gg = l; bb = l
            } else {
                val q = if (l < 0.5) l * (1 + s) else l + s - l * s
                val p = 2 * l - q
                rr = hue(p, q, h + 1.0 / 3)
                gg = hue(p, q, h)
                bb = hue(p, q, h - 1.0 / 3)
            }
            return hex(intArrayOf(Math.round(rr * 255).toInt(), Math.round(gg * 255).toInt(), Math.round(bb * 255).toInt()))
        }

        fun scheme(name: String?): String? {
            if (name == null || name == "phClr") return null
            val mapped = clrMap[name] ?: name
            return theme[mapped] ?: when (mapped) {
                "dk1" -> "000000"
                "lt1" -> "FFFFFF"
                else -> null
            }
        }

        fun colorEl(c: Element): String? {
            var base: String? = when (c.tagName) {
                "a:srgbClr" -> c.attr("val")
                "a:schemeClr" -> scheme(c.attr("val"))
                "a:sysClr" -> c.attr("lastClr") ?: "000000"
                "a:prstClr" -> when (c.attr("val")) {
                    "black" -> "000000"
                    "white" -> "FFFFFF"
                    "red" -> "FF0000"
                    "green" -> "00FF00"
                    "blue" -> "0000FF"
                    "yellow" -> "FFFF00"
                    else -> "808080"
                }
                else -> null
            }
            if (base == null || base.length != 6) return null
            var mod = 1.0
            var off = 0.0
            for (m in c.elems()) {
                val v = (m.attr("val")?.toDoubleOrNull() ?: 0.0) / 100000.0
                when (m.tagName) {
                    "a:lumMod" -> mod = v
                    "a:lumOff" -> off = v
                    "a:tint" -> {
                        val cc = rgb(base!!)
                        base = hex(intArrayOf(
                            (cc[0] + (255 - cc[0]) * (1 - v)).toInt(),
                            (cc[1] + (255 - cc[1]) * (1 - v)).toInt(),
                            (cc[2] + (255 - cc[2]) * (1 - v)).toInt()
                        ))
                    }
                    "a:shade" -> {
                        val cc = rgb(base!!)
                        base = hex(intArrayOf((cc[0] * v).toInt(), (cc[1] * v).toInt(), (cc[2] * v).toInt()))
                    }
                }
            }
            if (mod != 1.0 || off != 0.0) base = lum(base!!, mod, off)
            return base
        }

        /** Colour of a fill holder (spPr, defRPr, rPr, tcPr ...). Returns null if it has no solid colour. */
        fun fillColor(holder: Element?): String? {
            if (holder == null) return null
            holder.first("a:solidFill")?.elems()?.firstOrNull()?.let { return colorEl(it) }
            val gf = holder.first("a:gradFill")
            if (gf != null) {
                val gs = gf.first("a:gsLst")?.all("a:gs")?.firstOrNull()?.elems()?.firstOrNull { it.tagName != "a:lumMod" }
                if (gs != null) return colorEl(gs)
            }
            return null
        }

        // ---------------------------------------------------------------- placeholders

        private fun phOf(sp: Element): Element? = sp.first("p:nvSpPr")?.first("p:nvPr")?.first("p:ph")

        private fun findPh(root: Element?, type: String?, idx: String?, master: Boolean): Element? {
            if (root == null) return null
            for (sp in root.deep("p:sp")) {
                val ph = phOf(sp) ?: continue
                val t = ph.attr("type")
                val i = ph.attr("idx")
                if (!master && idx != null && i == idx) return sp
                if (master) {
                    val want = when (type) {
                        "ctrTitle" -> "title"
                        "subTitle", null, "obj", "tbl", "chart", "pic", "media" -> "body"
                        else -> type
                    }
                    val have = t ?: "body"
                    if (have == want) return sp
                } else if (idx == null && t == type) return sp
            }
            if (!master && type != null) {
                for (sp in root.deep("p:sp")) {
                    val ph = phOf(sp) ?: continue
                    if (ph.attr("type") == type) return sp
                }
            }
            return null
        }

        private fun xfrmOf(sp: Element?): Element? =
            sp?.first("p:spPr")?.first("a:xfrm")

        private inner class SlideCtx(
            val rels: Map<String, Rel>,
            val layout: Element?,
            val master: Element?
        )

        // ---------------------------------------------------------------- slide

        fun slide(path: String, sb: StringBuilder, w: Int, h: Int) {
            val root = doc(path) ?: throw IOException("missing slide")
            val rels = rels(path)
            var layout: Element? = null
            var master: Element? = null
            for (r in rels.values) {
                if (r.type.endsWith("/slideLayout")) {
                    layout = doc(r.path)
                    val lr = rels(r.path)
                    for (m in lr.values) if (m.type.endsWith("/slideMaster")) master = doc(m.path)
                }
            }
            master?.first("p:clrMap")?.let { cm ->
                val m = HashMap<String, String>()
                for (k in listOf("bg1", "tx1", "bg2", "tx2")) cm.attr(k)?.let { m[k] = it }
                if (m.isNotEmpty()) clrMap = m
            }
            val ctx = SlideCtx(rels, layout, master)

            fun bgOf(d: Element?): String? {
                val bg = d?.first("p:cSld")?.first("p:bg") ?: return null
                bg.first("p:bgPr")?.let { fillColor(it)?.let { c -> return c } }
                bg.first("p:bgRef")?.elems()?.firstOrNull()?.let { colorEl(it)?.let { c -> return c } }
                return null
            }
            val bg = bgOf(root) ?: bgOf(layout) ?: bgOf(master) ?: scheme("bg1") ?: "FFFFFF"
            sb.append("<div class=\"slide\" style=\"background:#").append(bg).append(", minimum-scale=0.1, maximum-scale=10, user-scalable=yes\">")
            val tree = root.first("p:cSld")?.first("p:spTree")
            if (tree != null) shapes(tree, Tf(0.0, 0.0, 1.0, 1.0), ctx, sb)
            sb.append("</div>")
        }

        private fun shapes(parent: Element, tf: Tf, ctx: SlideCtx, sb: StringBuilder) {
            for (c in parent.elems()) {
                when (c.tagName) {
                    "p:sp" -> sp(c, tf, ctx, sb)
                    "p:pic" -> pic(c, tf, ctx, sb)
                    "p:graphicFrame" -> frame(c, tf, ctx, sb)
                    "p:cxnSp" -> connector(c, tf, sb)
                    "p:grpSp" -> {
                        val x = c.first("p:grpSpPr")?.first("a:xfrm")
                        if (x == null) {
                            shapes(c, tf, ctx, sb)
                        } else {
                            val off = x.first("a:off")
                            val ext = x.first("a:ext")
                            val cho = x.first("a:chOff")
                            val che = x.first("a:chExt")
                            val ox = off?.attr("x")?.toDoubleOrNull() ?: 0.0
                            val oy = off?.attr("y")?.toDoubleOrNull() ?: 0.0
                            val ex = ext?.attr("cx")?.toDoubleOrNull() ?: 1.0
                            val ey = ext?.attr("cy")?.toDoubleOrNull() ?: 1.0
                            val cx0 = cho?.attr("x")?.toDoubleOrNull() ?: 0.0
                            val cy0 = cho?.attr("y")?.toDoubleOrNull() ?: 0.0
                            val ecx = che?.attr("cx")?.toDoubleOrNull() ?: ex
                            val ecy = che?.attr("cy")?.toDoubleOrNull() ?: ey
                            val kx = if (ecx == 0.0) 1.0 else ex / ecx
                            val ky = if (ecy == 0.0) 1.0 else ey / ecy
                            val nt = Tf(
                                tf.ox + tf.sx * (ox - cx0 * kx),
                                tf.oy + tf.sy * (oy - cy0 * ky),
                                tf.sx * kx, tf.sy * ky
                            )
                            shapes(c, nt, ctx, sb)
                        }
                    }
                }
            }
        }

        private class Box(val x: Double, val y: Double, val w: Double, val h: Double, val rot: Double, val flipH: Boolean, val flipV: Boolean)

        private fun box(x: Element?, tf: Tf): Box? {
            if (x == null) return null
            val off = x.first("a:off") ?: return null
            val ext = x.first("a:ext") ?: return null
            val ox = off.attr("x")?.toDoubleOrNull() ?: return null
            val oy = off.attr("y")?.toDoubleOrNull() ?: return null
            val ex = ext.attr("cx")?.toDoubleOrNull() ?: return null
            val ey = ext.attr("cy")?.toDoubleOrNull() ?: return null
            return Box(
                (tf.ox + tf.sx * ox) / EMU, (tf.oy + tf.sy * oy) / EMU, tf.sx * ex / EMU, tf.sy * ey / EMU,
                (x.attr("rot")?.toDoubleOrNull() ?: 0.0) / 60000.0,
                x.attr("flipH") == "1", x.attr("flipV") == "1"
            )
        }

        private fun pos(b: Box): String {
            val sb = StringBuilder()
            sb.append("left:").append(fmt(b.x)).append("px;top:").append(fmt(b.y))
                .append("px;width:").append(fmt(b.w)).append("px;height:").append(fmt(b.h)).append("px;")
            val tr = StringBuilder()
            if (b.rot != 0.0) tr.append("rotate(").append(fmt(b.rot)).append("deg) ")
            if (b.flipH) tr.append("scaleX(-1) ")
            if (b.flipV) tr.append("scaleY(-1) ")
            if (tr.isNotEmpty()) sb.append("transform:").append(tr).append(';')
            return sb.toString()
        }

        private fun fmt(d: Double): String = String.format(java.util.Locale.US, "%.1f", d)

        // ---------------------------------------------------------------- shapes with text

        private fun sp(sp: Element, tf: Tf, ctx: SlideCtx, sb: StringBuilder) {
            val spPr = sp.first("p:spPr")
            val phEl = phOf(sp)
            var ph: Ph? = null
            if (phEl != null) {
                val type = phEl.attr("type")
                val idx = phEl.attr("idx")
                ph = Ph(type, idx, findPh(ctx.layout, type, idx, false), findPh(ctx.master, type, idx, true))
            }
            var b = box(spPr?.first("a:xfrm"), tf)
            if (b == null && ph != null) {
                b = box(xfrmOf(ph.layoutSp), tf) ?: box(xfrmOf(ph.masterSp), tf)
            }
            if (b == null) return
            val style = sp.first("p:style")

            // fill
            val css = StringBuilder()
            var fill: String? = null
            var hasNoFill = spPr?.first("a:noFill") != null
            val blip = spPr?.first("a:blipFill")?.first("a:blip")?.attr("r:embed")
            if (spPr != null) fill = fillColor(spPr)
            if (fill == null && !hasNoFill && blip == null) {
                val fr = style?.first("a:fillRef")
                if (fr != null && (fr.attr("idx")?.toIntOrNull() ?: 0) > 0) {
                    fill = fr.elems().firstOrNull()?.let { colorEl(it) }
                }
            }
            if (fill != null) css.append("background:#").append(fill).append(';')
            if (blip != null) {
                val m = ctx.rels[blip]?.let { media(it.path) }
                if (m != null) css.append("background:url('").append(m).append("') center/100% 100% no-repeat;")
            }
            // outline
            val ln = spPr?.first("a:ln")
            var lnColor: String? = null
            var lnW = 1.0
            if (ln != null && ln.first("a:noFill") == null) {
                lnColor = fillColor(ln)
                lnW = (ln.attr("w")?.toDoubleOrNull() ?: 12700.0) / EMU
            }
            if (lnColor == null && ln == null) {
                val lr = style?.first("a:lnRef")
                if (lr != null && (lr.attr("idx")?.toIntOrNull() ?: 0) > 0) {
                    lnColor = lr.elems().firstOrNull()?.let { colorEl(it) }
                    lnW = 1.3
                }
            }
            if (lnColor != null) css.append("border:").append(fmt(maxOf(lnW, 1.0))).append("px solid #").append(lnColor).append(';')
            when (spPr?.first("a:prstGeom")?.attr("prst")) {
                "ellipse" -> css.append("border-radius:50%;")
                "roundRect", "round2SameRect", "round1Rect", "snipRoundRect" -> css.append("border-radius:").append(fmt(minOf(b.w, b.h) * 0.16)).append("px;")
                "triangle" -> css.append("clip-path:polygon(50% 0,100% 100%,0 100%);")
                "diamond" -> css.append("clip-path:polygon(50% 0,100% 50%,50% 100%,0 50%);")
                "rtTriangle" -> css.append("clip-path:polygon(0 0,100% 100%,0 100%);")
            }

            val tx = sp.first("p:txBody")
            val hasText = tx != null && tx.all("a:p").any { p -> p.deep("a:t").any { (it.textContent ?: "").isNotEmpty() } }
            val styleColor = style?.first("a:fontRef")?.elems()?.firstOrNull()?.let { colorEl(it) }
            if (!hasText) {
                if (css.isNotEmpty()) {
                    sb.append("<div class=\"o\" style=\"").append(pos(b)).append(css).append("\"></div>")
                }
                return
            }
            // text box
            val bp = tx!!.first("a:bodyPr")
            fun bodyAttr(n: String): String? =
                bp?.attr(n) ?: ph?.layoutSp?.first("p:txBody")?.first("a:bodyPr")?.attr(n)
                    ?: ph?.masterSp?.first("p:txBody")?.first("a:bodyPr")?.attr(n)
            val anchor = bodyAttr("anchor") ?: "t"
            val l = (bodyAttr("lIns")?.toDoubleOrNull() ?: 91440.0) / EMU
            val t = (bodyAttr("tIns")?.toDoubleOrNull() ?: 45720.0) / EMU
            val r = (bodyAttr("rIns")?.toDoubleOrNull() ?: 91440.0) / EMU
            val bt = (bodyAttr("bIns")?.toDoubleOrNull() ?: 45720.0) / EMU
            val scale = (bp?.first("a:normAutofit")?.attr("fontScale")?.toDoubleOrNull() ?: 100000.0) / 100000.0
            sb.append("<div class=\"t\" style=\"").append(pos(b)).append(css)
                .append("justify-content:").append(when (anchor) { "ctr" -> "center"; "b" -> "flex-end"; else -> "flex-start" })
                .append(";padding:").append(fmt(t)).append("px ").append(fmt(r)).append("px ").append(fmt(bt)).append("px ").append(fmt(l)).append("px;\">")
            paragraphs(tx, sp, ph, ctx, sb, scale, styleColor)
            sb.append("</div>")
        }

        // ---------------------------------------------------------------- text

        private fun kindOf(ph: Ph?): Int = when {
            ph == null -> 2
            ph.type == "title" || ph.type == "ctrTitle" -> 0
            ph.type == "dt" || ph.type == "ftr" || ph.type == "sldNum" -> 2
            else -> 1
        }

        private fun chain(sp: Element?, ph: Ph?, lvl: Int, ctx: SlideCtx): List<Element> {
            val tag = "a:lvl${lvl + 1}pPr"
            val out = ArrayList<Element>()
            sp?.first("p:txBody")?.first("a:lstStyle")?.first(tag)?.let { out.add(it) }
            ph?.layoutSp?.first("p:txBody")?.first("a:lstStyle")?.first(tag)?.let { out.add(it) }
            ph?.masterSp?.first("p:txBody")?.first("a:lstStyle")?.first(tag)?.let { out.add(it) }
            val k = kindOf(ph)
            if (ph != null && k < 2) {
                val styleName = if (k == 0) "p:titleStyle" else "p:bodyStyle"
                ctx.master?.first("p:txStyles")?.first(styleName)?.first(tag)?.let { out.add(it) }
            }
            pres.first("p:defaultTextStyle")?.first(tag)?.let { out.add(it) }
            return out
        }

        private fun rprAttr(ch: List<Element>, name: String): String? {
            for (e in ch) e.first("a:defRPr")?.attr(name)?.let { return it }
            return null
        }

        private fun pprAttr(ch: List<Element>, name: String): String? {
            for (e in ch) e.attr(name)?.let { return it }
            return null
        }

        private fun bulletOf(own: Element?, ch: List<Element>): Element? {
            val list = ArrayList<Element>()
            if (own != null) list.add(own)
            list.addAll(ch)
            for (e in list) {
                for (n in listOf("a:buNone", "a:buChar", "a:buAutoNum")) e.first(n)?.let { return it }
            }
            return null
        }

        private fun spacing(own: Element?, ch: List<Element>, tag: String): Element? {
            own?.first(tag)?.let { return it }
            for (e in ch) e.first(tag)?.let { return it }
            return null
        }

        private fun alpha(n: Int, upper: Boolean): String {
            var x = n
            val s = StringBuilder()
            while (x > 0) {
                x--
                s.append(((if (upper) 'A' else 'a') + x % 26))
                x /= 26
            }
            return s.reverse().toString()
        }

        private fun paragraphs(
            tx: Element, sp: Element?, ph: Ph?, ctx: SlideCtx, sb: StringBuilder,
            scale: Double, shapeColor: String?
        ) {
            val nums = IntArray(10)
            val defaultSz = 18.0
            val isTitle = kindOf(ph) == 0
            for (p in tx.all("a:p")) {
                val ppr = p.first("a:pPr")
                val lvl = (ppr?.attr("lvl")?.toIntOrNull() ?: 0).coerceIn(0, 8)
                val ch = chain(sp, ph, lvl, ctx)
                // paragraph size from first run, else chain
                val firstR = p.all("a:r").firstOrNull()?.first("a:rPr")
                val szPt = ((firstR?.attr("sz") ?: p.first("a:endParaRPr")?.attr("sz") ?: rprAttr(ch, "sz"))?.toDoubleOrNull()
                    ?.div(100.0) ?: defaultSz) * scale
                val algn = when (ppr?.attr("algn") ?: pprAttr(ch, "algn")) {
                    "ctr" -> "center"
                    "r" -> "right"
                    "just", "dist" -> "justify"
                    else -> "left"
                }
                val bu = bulletOf(ppr, ch)
                var marker = ""
                val hasText = p.deep("a:t").any { (it.textContent ?: "").isNotEmpty() }
                if (hasText && bu != null && bu.tagName != "a:buNone") {
                    if (bu.tagName == "a:buChar") {
                        marker = bu.attr("char") ?: "\u2022"
                        if (marker.length == 1 && marker[0].code in 0xF000..0xF0FF) marker = "\u2022"
                    } else {
                        nums[lvl]++
                        for (k in lvl + 1 until nums.size) nums[k] = 0
                        val type = bu.attr("type") ?: "arabicPeriod"
                        marker = when {
                            type.startsWith("alphaLc") -> alpha(nums[lvl], false)
                            type.startsWith("alphaUc") -> alpha(nums[lvl], true)
                            else -> nums[lvl].toString()
                        } + if (type.endsWith("ParenR")) ")" else "."
                    }
                } else if (!hasText || bu == null) {
                    nums[lvl] = 0
                }
                var marL = (ppr?.attr("marL") ?: pprAttr(ch, "marL"))?.toDoubleOrNull()?.div(EMU)
                var indent = (ppr?.attr("indent") ?: pprAttr(ch, "indent"))?.toDoubleOrNull()?.div(EMU)
                if (marker.isNotEmpty()) {
                    if (marL == null) marL = (lvl + 1) * 28.0
                    if (indent == null) indent = -22.0
                } else {
                    if (marL == null) marL = 0.0
                    if (indent == null) indent = 0.0
                    if (!hasText) indent = 0.0
                }
                val px = szPt * 96.0 / 72.0
                val css = StringBuilder()
                css.append("font-size:").append(fmt(px)).append("px;text-align:").append(algn).append(';')
                css.append("padding-left:").append(fmt(marL)).append("px;text-indent:").append(fmt(indent)).append("px;")
                val ln = spacing(ppr, ch, "a:lnSpc")?.first("a:spcPct")?.attr("val")?.toDoubleOrNull()
                css.append("line-height:").append(fmt((ln ?: 100000.0) / 100000.0 * 1.2)).append(";")
                val sbf = spacing(ppr, ch, "a:spcBef")
                val spPts = sbf?.first("a:spcPts")?.attr("val")?.toDoubleOrNull()
                val spPct = sbf?.first("a:spcPct")?.attr("val")?.toDoubleOrNull()
                val before = when {
                    spPts != null -> spPts / 100.0 * 96.0 / 72.0
                    spPct != null -> spPct / 100000.0 * px
                    else -> 0.0
                }
                if (before > 0) css.append("margin-top:").append(fmt(before)).append("px;")
                sb.append("<div class=\"p\" style=\"").append(css).append(", minimum-scale=0.1, maximum-scale=10, user-scalable=yes\">")
                if (marker.isNotEmpty()) sb.append("<span style=\"display:inline-block;min-width:").append(fmt(-(indent ?: 0.0))).append("px;text-indent:0\">").append(escHtml(marker)).append("</span>")
                var any = false
                for (c in p.elems()) {
                    when (c.tagName) {
                        "a:r", "a:fld" -> {
                            val t = c.first("a:t")?.textContent ?: ""
                            if (t.isEmpty()) continue
                            any = true
                            val rp = c.first("a:rPr")
                            val st = StringBuilder()
                            val sz = (rp?.attr("sz") ?: rprAttr(ch, "sz"))?.toDoubleOrNull()?.div(100.0)
                            if (sz != null) st.append("font-size:").append(fmt(sz * scale * 96.0 / 72.0)).append("px;")
                            val bold = rp?.attr("b") ?: rprAttr(ch, "b")
                            if (bold == "1" || (bold == null && isTitle && false)) st.append("font-weight:700;")
                            else if (bold == "0") st.append("font-weight:400;")
                            if ((rp?.attr("i") ?: rprAttr(ch, "i")) == "1") st.append("font-style:italic;")
                            val u = rp?.attr("u") ?: rprAttr(ch, "u")
                            val strike = rp?.attr("strike")
                            val deco = ArrayList<String>()
                            if (u != null && u != "none") deco.add("underline")
                            if (strike != null && strike != "noStrike") deco.add("line-through")
                            if (deco.isNotEmpty()) st.append("text-decoration:").append(deco.joinToString(" ")).append(';')
                            var color = fillColor(rp)
                            if (color == null) for (e in ch) { color = fillColor(e.first("a:defRPr")); if (color != null) break }
                            if (color == null) color = shapeColor ?: scheme("tx1")
                            if (color != null) st.append("color:#").append(color).append(';')
                            val base = rp?.attr("baseline")?.toIntOrNull() ?: 0
                            val open = if (base > 0) "<sup" else if (base < 0) "<sub" else "<span"
                            val close = if (base > 0) "</sup>" else if (base < 0) "</sub>" else "</span>"
                            sb.append(open).append(" style=\"").append(st).append(", minimum-scale=0.1, maximum-scale=10, user-scalable=yes\">").append(escHtml(t)).append(close)
                        }
                        "a:br" -> sb.append("<br>")
                    }
                }
                if (!any && !hasText) sb.append("&nbsp;")
                sb.append("</div>")
            }
        }

        // ---------------------------------------------------------------- pictures, tables, lines

        private fun pic(p: Element, tf: Tf, ctx: SlideCtx, sb: StringBuilder) {
            val bf = p.first("p:blipFill") ?: return
            val rid = bf.first("a:blip")?.attr("r:embed") ?: return
            val src = ctx.rels[rid]?.let { media(it.path) } ?: return
            val b = box(p.first("p:spPr")?.first("a:xfrm"), tf) ?: return
            val crop = bf.first("a:srcRect")
            val fl = (crop?.attr("l")?.toDoubleOrNull() ?: 0.0) / 100000.0
            val ft = (crop?.attr("t")?.toDoubleOrNull() ?: 0.0) / 100000.0
            val fr = (crop?.attr("r")?.toDoubleOrNull() ?: 0.0) / 100000.0
            val fb = (crop?.attr("b")?.toDoubleOrNull() ?: 0.0) / 100000.0
            val vw = (1 - fl - fr).coerceAtLeast(0.05)
            val vh = (1 - ft - fb).coerceAtLeast(0.05)
            val iw = b.w / vw
            val ih = b.h / vh
            sb.append("<div class=\"o\" style=\"").append(pos(b)).append("\"><img src=\"").append(escHtml(src))
                .append("\" style=\"position:absolute;width:").append(fmt(iw)).append("px;height:").append(fmt(ih))
                .append("px;left:").append(fmt(-fl * iw)).append("px;top:").append(fmt(-ft * ih)).append("px\"></div>")
        }

        private fun connector(c: Element, tf: Tf, sb: StringBuilder) {
            val spPr = c.first("p:spPr")
            val b = box(spPr?.first("a:xfrm"), tf) ?: return
            val ln = spPr?.first("a:ln")
            val color = fillColor(ln) ?: "7F7F7F"
            val w = ((ln?.attr("w")?.toDoubleOrNull() ?: 12700.0) / EMU).coerceAtLeast(1.0)
            sb.append("<svg class=\"o\" style=\"").append(pos(Box(b.x, b.y, maxOf(b.w, 1.0), maxOf(b.h, 1.0), b.rot, b.flipH, b.flipV)))
                .append("overflow:visible\" width=\"").append(fmt(maxOf(b.w, 1.0))).append("\" height=\"").append(fmt(maxOf(b.h, 1.0)))
                .append("\"><line x1=\"0\" y1=\"0\" x2=\"").append(fmt(b.w)).append("\" y2=\"").append(fmt(b.h))
                .append("\" stroke=\"#").append(color).append("\" stroke-width=\"").append(fmt(w)).append("\"/></svg>")
        }

        private fun frame(g: Element, tf: Tf, ctx: SlideCtx, sb: StringBuilder) {
            val b = box(g.first("p:xfrm"), tf) ?: return
            val tbl = g.deep("a:tbl").firstOrNull()
            if (tbl == null) {
                val isChart = g.deep("c:chart").isNotEmpty()
                sb.append("<div class=\"o\" style=\"").append(pos(b))
                    .append("background:#f1f1f5;border:1px dashed #b5b5bd;color:#6b6b72;font:14px sans-serif;display:flex;align-items:center;justify-content:center\">")
                    .append(if (isChart) "Chart" else "Diagram / object").append(" (not shown)</div>")
                return
            }
            val cols = tbl.first("a:tblGrid")?.all("a:gridCol")?.map { (it.attr("w")?.toDoubleOrNull() ?: 914400.0) * tf.sx / EMU } ?: emptyList()
            val tblPr = tbl.first("a:tblPr")
            val firstRow = tblPr?.attr("firstRow") == "1"
            val band = tblPr?.attr("bandRow") == "1"
            val accent = scheme("accent1") ?: "4472C4"
            sb.append("<div class=\"o\" style=\"").append(pos(b)).append("height:auto;overflow:visible\"><table style=\"width:")
                .append(fmt(b.w)).append("px\"><colgroup>")
            for (w in cols) sb.append("<col style=\"width:").append(fmt(w)).append("px\">")
            sb.append("</colgroup>")
            for ((ri, tr) in tbl.all("a:tr").withIndex()) {
                val rh = (tr.attr("h")?.toDoubleOrNull() ?: 370840.0) * tf.sy / EMU
                sb.append("<tr style=\"height:").append(fmt(rh)).append("px\">")
                for (tc in tr.all("a:tc")) {
                    if (tc.attr("hMerge") == "1" || tc.attr("vMerge") == "1") continue
                    val pr = tc.first("a:tcPr")
                    var fill = fillColor(pr)
                    var textColor: String? = null
                    if (fill == null) {
                        if (firstRow && ri == 0) {
                            fill = accent
                            textColor = "FFFFFF"
                        } else if (band) {
                            fill = if (ri % 2 == 1) "CFD5EA" else "E9EBF5"
                        }
                    }
                    sb.append("<td")
                    tc.attr("gridSpan")?.toIntOrNull()?.takeIf { it > 1 }?.let { sb.append(" colspan=\"").append(it).append('"') }
                    tc.attr("rowSpan")?.toIntOrNull()?.takeIf { it > 1 }?.let { sb.append(" rowspan=\"").append(it).append('"') }
                    sb.append(" style=\"border:1px solid #fff;padding:4px 8px;")
                    if (fill != null) sb.append("background:#").append(fill).append(';')
                    sb.append(", minimum-scale=0.1, maximum-scale=10, user-scalable=yes\">")
                    val body = tc.first("a:txBody")
                    if (body != null) paragraphs(body, null, null, ctx, sb, 1.0, textColor)
                    sb.append("</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</table></div>")
        }
    }
}
