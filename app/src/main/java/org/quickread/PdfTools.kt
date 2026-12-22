package org.quickread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.UnderlineSpan
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Friendly error that is shown to the user as it is. */
class ToolException(message: String) : Exception(message)

class ToolResult(val files: List<File>, val note: String)

typealias Progress = (Float) -> Unit

object PdfTools {

    // ------------------------------------------------------------ helpers

    private fun init(ctx: Context) = PDFBoxResourceLoader.init(ctx.applicationContext)

    /** Public folder when we may write there, otherwise the app's own external folder. */
    fun outDir(ctx: Context, pictures: Boolean = false): File {
        @Suppress("DEPRECATION")
        val pub = File(
            Environment.getExternalStoragePublicDirectory(
                if (pictures) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOCUMENTS
            ),
            "QuickRead"
        )
        if ((pub.isDirectory || pub.mkdirs()) && pub.canWrite()) return pub
        val app = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "QuickRead")
        app.mkdirs()
        return app
    }

    fun uniqueFile(dir: File, base: String, ext: String): File {
        val safe = base.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80).ifBlank { "file" }
        var f = File(dir, "$safe.$ext")
        var n = 1
        while (f.exists()) {
            f = File(dir, "$safe ($n).$ext")
            n++
        }
        return f
    }

    fun baseName(f: File): String = f.name.substringBeforeLast('.')

    private fun load(src: File, pw: String? = null): PDDocument = try {
        if (pw == null) PDDocument.load(src) else PDDocument.load(src, pw)
    } catch (e: InvalidPasswordException) {
        throw ToolException(
            if (pw == null) "\"${src.name}\" is password-protected. Use Unlock PDF first."
            else "Wrong password."
        )
    } catch (e: IOException) {
        throw ToolException("\"${src.name}\" is not a valid PDF file.")
    }

    private fun scan(ctx: Context, files: List<File>) {
        runCatching { MediaScannerConnection.scanFile(ctx, files.map { it.absolutePath }.toTypedArray(), null, null) }
    }

    private fun <T> openRenderer(src: File, block: (PdfRenderer) -> T): T {
        val pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val r = try {
                PdfRenderer(pfd)
            } catch (e: SecurityException) {
                throw ToolException("\"${src.name}\" is password-protected. Use Unlock PDF first.")
            } catch (e: IOException) {
                throw ToolException("\"${src.name}\" is not a valid PDF file.")
            }
            try {
                return block(r)
            } finally {
                r.close()
            }
        } finally {
            runCatching { pfd.close() }
        }
    }

    fun pageCount(ctx: Context, src: File): Int = try {
        init(ctx)
        PDDocument.load(src).use { it.numberOfPages }
    } catch (e: InvalidPasswordException) {
        -1
    } catch (e: Throwable) {
        0
    }

    // ------------------------------------------------------------ 1 Merge

    fun merge(ctx: Context, inputs: List<File>, progress: Progress): ToolResult {
        if (inputs.size < 2) throw ToolException("Choose at least two PDF files.")
        init(ctx)
        progress(0.1f)
        val out = uniqueFile(outDir(ctx), "Merged", "pdf")
        val m = PDFMergerUtility()
        inputs.forEach { m.addSource(it) }
        m.destinationFileName = out.absolutePath
        try {
            m.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
        } catch (e: InvalidPasswordException) {
            out.delete()
            throw ToolException("One of the files is password-protected. Use Unlock PDF first.")
        } catch (e: IOException) {
            out.delete()
            throw ToolException("One of the files is not a valid PDF (" + (e.message ?: "error") + ").")
        }
        progress(1f)
        return ToolResult(listOf(out), "${inputs.size} files merged")
    }

    // ------------------------------------------------------------ 2 Split

    /** "1-3, 5, 7-9" -> [1..3, 5..5, 7..9]; null when invalid. */
    fun parseRanges(spec: String, pages: Int): List<IntRange>? {
        val out = ArrayList<IntRange>()
        for (part in spec.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val bits = part.split('-').map { it.trim() }
            val a = bits[0].toIntOrNull() ?: return null
            val b = if (bits.size == 1) a else (bits.getOrNull(1)?.toIntOrNull() ?: return null)
            if (bits.size > 2 || a < 1 || b < a || b > pages) return null
            out.add(a..b)
        }
        return out.ifEmpty { null }
    }

    fun split(ctx: Context, src: File, ranges: List<IntRange>?, progress: Progress): ToolResult {
        init(ctx)
        val dir = outDir(ctx)
        val files = ArrayList<File>()
        load(src).use { doc ->
            val n = doc.numberOfPages
            val list = ranges ?: (1..n).map { it..it }
            if (list.size > 500) throw ToolException("Too many parts (maximum 500).")
            for ((i, r) in list.withIndex()) {
                val suffix = if (r.first == r.last) "page ${r.first}" else "pages ${r.first}-${r.last}"
                val f = uniqueFile(dir, "${baseName(src)} - $suffix", "pdf")
                PDDocument().use { nd ->
                    for (p in r) nd.importPage(doc.getPage(p - 1))
                    nd.save(f)
                }
                files.add(f)
                progress((i + 1f) / list.size)
            }
        }
        return ToolResult(files, "${files.size} file(s) created")
    }

    // ------------------------------------------------------------ 3 Compress

    /**
     * mode 0 Low, 1 Medium, 2 High  = keep text, shrink the pictures inside the PDF
     * mode 3 Maximum                = pages become pictures (smallest possible)
     * mode 4..7                     = target size 100 KB, 200 KB, 500 KB, 1 MB
     * mode 8                        = target size given in customKb
     */
    fun compress(ctx: Context, src: File, mode: Int, customKb: Int, progress: Progress): ToolResult {
        init(ctx)
        val before = src.length()
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - compressed", "pdf")
        var note: String
        try {
            val targetKb = when (mode) {
                4 -> 100
                5 -> 200
                6 -> 500
                7 -> 1024
                8 -> customKb
                else -> 0
            }
            if (targetKb > 0) {
                if (before <= targetKb * 1024L) {
                    return ToolResult(emptyList(), "This PDF is already smaller than ${formatSize(targetKb * 1024L)}.")
                }
                shrinkToTarget(src, out, targetKb * 1024L, progress)
                val after = out.length()
                note = if (after <= targetKb * 1024L) "Reached the target size."
                else "This is the smallest the PDF can get (target ${formatSize(targetKb * 1024L)})."
            } else if (mode == 3) {
                rasterize(src, out, 90f, 0.5f, 0f, 1f, progress)
                note = "Pages are stored as pictures, so text can no longer be selected."
            } else {
                recompressImages(src, out, mode, progress)
                note = "Text stays selectable."
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not compress this PDF (${e.message ?: "error"}).")
        }
        val after = out.length()
        if (after >= before) {
            out.delete()
            return ToolResult(emptyList(), "This PDF is already small – compressing would not make it smaller.")
        }
        val saved = 100 - (after * 100 / before).toInt()
        return ToolResult(listOf(out), "${formatSize(before)} → ${formatSize(after)} (saved $saved%). $note")
    }

    /** Shrinks the pictures inside the PDF but keeps text and drawings as they are. */
    private fun recompressImages(src: File, out: File, mode: Int, progress: Progress) {
        val quality = floatArrayOf(0.80f, 0.60f, 0.40f)[mode.coerceIn(0, 2)]
        val maxSide = intArrayOf(100000, 1600, 1000)[mode.coerceIn(0, 2)]
        load(src).use { doc ->
            val cache = HashMap<Any, com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject>()
            val n = doc.numberOfPages
            for (i in 0 until n) {
                val res = doc.getPage(i).resources
                if (res != null) {
                    val names = res.xObjectNames.toList()
                    for (name in names) {
                        try {
                            if (!res.isImageXObject(name)) continue
                            val xo = res.getXObject(name) as? com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject ?: continue
                            val key: Any = xo.getCOSObject()
                            val done = cache[key]
                            if (done != null) {
                                res.put(name, done)
                                continue
                            }
                            if (xo.isStencil || xo.softMask != null || xo.mask != null) continue
                            if (xo.width.toLong() * xo.height > 24_000_000L) continue
                            var bm = xo.image ?: continue
                            val big = maxOf(bm.width, bm.height)
                            if (big > maxSide) {
                                val f = maxSide.toFloat() / big
                                val sc = Bitmap.createScaledBitmap(
                                    bm, (bm.width * f).toInt().coerceAtLeast(1), (bm.height * f).toInt().coerceAtLeast(1), true
                                )
                                bm.recycle()
                                bm = sc
                            }
                            val ni = JPEGFactory.createFromImage(doc, bm, quality)
                            bm.recycle()
                            cache[key] = ni
                            res.put(name, ni)
                        } catch (e: Throwable) {
                            // keep this picture as it is
                        }
                    }
                }
                progress((i + 1f) / n * 0.9f)
            }
            doc.save(out)
        }
        progress(1f)
    }

    /** Draws every page as a picture at the given sharpness (dpi) and JPEG quality. */
    private fun rasterize(src: File, out: File, dpi: Float, quality: Float, p0: Float, p1: Float, progress: Progress) {
        openRenderer(src) { r ->
            PDDocument().use { nd ->
                val n = r.pageCount
                for (i in 0 until n) {
                    val page = r.openPage(i)
                    val pw = page.width.toFloat()
                    val ph = page.height.toFloat()
                    var bw = (pw * dpi / 72f).toInt().coerceAtLeast(1)
                    var bh = (ph * dpi / 72f).toInt().coerceAtLeast(1)
                    val big = maxOf(bw, bh)
                    if (big > 3000) {
                        bw = bw * 3000 / big; bh = bh * 3000 / big
                    }
                    val bm = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    bm.eraseColor(Color.WHITE)
                    page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    page.close()
                    bm.setHasAlpha(false)
                    val img = JPEGFactory.createFromImage(nd, bm, quality)
                    bm.recycle()
                    val pg = PDPage(PDRectangle(pw, ph))
                    nd.addPage(pg)
                    PDPageContentStream(nd, pg).use { cs -> cs.drawImage(img, 0f, 0f, pw, ph) }
                    progress(p0 + (p1 - p0) * (i + 1f) / n)
                }
                nd.save(out)
            }
        }
    }

    /** Tries a few sharpness / quality settings until the file is close to the wanted size. */
    private fun shrinkToTarget(src: File, out: File, target: Long, progress: Progress) {
        var dpi = 110f
        var q = 0.6f
        val rounds = 5
        for (round in 0 until rounds) {
            val p0 = round.toFloat() / rounds
            val p1 = (round + 1f) / rounds
            rasterize(src, out, dpi, q, p0, p1, progress)
            val size = out.length()
            if (size <= target && size >= target * 0.6) return
            if (size <= target && round > 0) return
            if (size > target && dpi <= 36f && q <= 0.26f) return
            val ratio = target.toFloat() / size.toFloat()
            dpi = (dpi * Math.sqrt(ratio.toDouble()).toFloat()).coerceIn(36f, 200f)
            q = if (ratio < 0.5f) (q * 0.85f).coerceIn(0.25f, 0.85f)
            else if (ratio > 1.6f) (q * 1.12f).coerceIn(0.25f, 0.85f)
            else q
        }
    }

    // ------------------------------------------------------------ page boxes (cut / crop / sign)

    /** A rectangle given as margins of the page *as the person sees it* (0..1) -> PDF page box. */
    private fun displayedToBox(page: PDPage, l: Float, t: Float, r: Float, b: Float): PDRectangle {
        val box = page.cropBox
        val w = box.width
        val h = box.height
        val rot = ((page.rotation % 360) + 360) % 360
        val wd = if (rot == 90 || rot == 270) h else w
        val hd = if (rot == 90 || rot == 270) w else h
        val x0 = l * wd
        val x1 = wd - r * wd
        val y0 = t * hd
        val y1 = hd - b * hd
        fun map(xd: Float, yd: Float): Pair<Float, Float> = when (rot) {
            90 -> Pair(yd, xd)
            180 -> Pair(w - xd, yd)
            270 -> Pair(w - yd, h - xd)
            else -> Pair(xd, h - yd)
        }
        val a = map(x0, y0)
        val c = map(x1, y1)
        val minX = minOf(a.first, c.first)
        val maxX = maxOf(a.first, c.first)
        val minY = minOf(a.second, c.second)
        val maxY = maxOf(a.second, c.second)
        return PDRectangle(box.lowerLeftX + minX, box.lowerLeftY + minY, maxX - minX, maxY - minY)
    }

    /** Page picture for the preview of Crop and E-Signature. */
    fun pageBitmap(src: File, index: Int, widthPx: Int): Bitmap = openRenderer(src) { r ->
        val page = r.openPage(index.coerceIn(0, r.pageCount - 1))
        val scale = widthPx.toFloat() / page.width
        val bm = Bitmap.createBitmap(widthPx, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bm.eraseColor(Color.WHITE)
        page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close()
        bm
    }

    fun rendererPageCount(src: File): Int = openRenderer(src) { it.pageCount }

    // ------------------------------------------------------------ Cut page

    /** Cuts every page into two pages: left | right (vertical) or top / bottom (horizontal). */
    fun cut(ctx: Context, src: File, vertical: Boolean, pos: Float, progress: Progress): ToolResult {
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - cut", "pdf")
        try {
            load(src).use { doc ->
                PDDocument().use { nd ->
                    val n = doc.numberOfPages
                    for (i in 0 until n) {
                        val p = doc.getPage(i)
                        val first = nd.importPage(p)
                        val second = nd.importPage(p)
                        val b1: PDRectangle
                        val b2: PDRectangle
                        if (vertical) {
                            b1 = displayedToBox(p, 0f, 0f, 1f - pos, 0f)
                            b2 = displayedToBox(p, pos, 0f, 0f, 0f)
                        } else {
                            b1 = displayedToBox(p, 0f, 0f, 0f, 1f - pos)
                            b2 = displayedToBox(p, 0f, pos, 0f, 0f)
                        }
                        first.cropBox = b1; first.mediaBox = b1
                        second.cropBox = b2; second.mediaBox = b2
                        progress((i + 1f) / n)
                    }
                    nd.save(out)
                }
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not cut this PDF (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), "Every page is now two pages.")
    }

    // ------------------------------------------------------------ Crop page

    /** Crops one page (pageIndex) or all pages (null). Margins are 0..1 of the page. */
    fun crop(ctx: Context, src: File, l: Float, t: Float, r: Float, b: Float, pageIndex: Int?, progress: Progress): ToolResult {
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - cropped", "pdf")
        try {
            load(src).use { doc ->
                val n = doc.numberOfPages
                val targets = if (pageIndex == null) (0 until n).toList() else listOf(pageIndex.coerceIn(0, n - 1))
                for ((k, i) in targets.withIndex()) {
                    val p = doc.getPage(i)
                    val box = displayedToBox(p, l, t, r, b)
                    p.cropBox = box
                    p.mediaBox = box
                    progress((k + 1f) / targets.size)
                }
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not crop this PDF (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), if (pageIndex == null) "All pages cropped." else "Page ${pageIndex + 1} cropped.")
    }

    // ------------------------------------------------------------ E-Signature

    /**
     * Puts the signature picture on one page (pageIndex) or on every page (null).
     * cx, cy = centre and wFrac = width, all as fractions of the page the way it is seen.
     */
    fun sign(ctx: Context, src: File, sig: Bitmap, pageIndex: Int?, cx: Float, cy: Float, wFrac: Float, progress: Progress): ToolResult {
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - signed", "pdf")
        try {
            load(src).use { doc ->
                val n = doc.numberOfPages
                val targets = if (pageIndex == null) (0 until n).toList() else listOf(pageIndex.coerceIn(0, n - 1))
                val images = HashMap<Int, com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject>()
                for ((k, i) in targets.withIndex()) {
                    val p = doc.getPage(i)
                    val box = p.cropBox
                    val rot = ((p.rotation % 360) + 360) % 360
                    val w = box.width
                    val h = box.height
                    val wd = if (rot == 90 || rot == 270) h else w
                    val hd = if (rot == 90 || rot == 270) w else h
                    val sw = wFrac * wd
                    val sh = sw * sig.height / sig.width
                    val xd = cx * wd
                    val yd = cy * hd
                    val px: Float
                    val py: Float
                    when (rot) {
                        90 -> { px = yd; py = xd }
                        180 -> { px = w - xd; py = yd }
                        270 -> { px = w - yd; py = h - xd }
                        else -> { px = xd; py = h - yd }
                    }
                    val dw = if (rot == 90 || rot == 270) sh else sw
                    val dh = if (rot == 90 || rot == 270) sw else sh
                    val img = images.getOrPut(rot) {
                        val bmp = if (rot == 0) sig else {
                            val m = android.graphics.Matrix()
                            m.postRotate(-rot.toFloat())
                            Bitmap.createBitmap(sig, 0, 0, sig.width, sig.height, m, true)
                        }
                        com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, bmp)
                    }
                    PDPageContentStream(doc, p, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.drawImage(img, box.lowerLeftX + px - dw / 2f, box.lowerLeftY + py - dh / 2f, dw, dh)
                    }
                    progress((k + 1f) / targets.size)
                }
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not sign this PDF (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), if (pageIndex == null) "Signed on every page." else "Signed on page ${pageIndex + 1}.")
    }

    // ------------------------------------------------------------ 4 PDF -> Word

    private fun xml(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c.code < 32 && c != '\t' -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    fun pdfToWord(ctx: Context, src: File, progress: Progress): ToolResult {
        init(ctx)
        val body = StringBuilder()
        var chars = 0
        load(src).use { doc ->
            val n = doc.numberOfPages
            val st = PDFTextStripper()
            st.sortByPosition = true
            st.paragraphEnd = "\u0002"
            st.lineSeparator = "\n"
            for (p in 1..n) {
                st.startPage = p
                st.endPage = p
                val text = st.getText(doc)
                for (para in text.split('\u0002')) {
                    val t = para.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                    if (t.isEmpty()) continue
                    chars += t.length
                    body.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(xml(t)).append("</w:t></w:r></w:p>")
                }
                if (p < n) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                progress(p.toFloat() / n)
            }
        }
        if (chars == 0) {
            throw ToolException("This PDF has no selectable text (it looks like a scan). Converting it needs OCR, which is not available.")
        }
        val out = uniqueFile(outDir(ctx), baseName(src), "docx")
        ZipOutputStream(FileOutputStream(out)).use { z ->
            fun add(name: String, content: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            add(
                "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                    "</Types>"
            )
            add(
                "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                    "</Relationships>"
            )
            add(
                "word/document.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
                    body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                    "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>" +
                    "</w:sectPr></w:body></w:document>"
            )
        }
        return ToolResult(listOf(out), "Text converted. Images and exact layout are not included.")
    }

    // ------------------------------------------------------------ 5 Word -> PDF

    fun wordToPdf(ctx: Context, src: File, progress: Progress): ToolResult {
        val work = File(ctx.cacheDir, "w2p_${System.nanoTime()}").apply { mkdirs() }
        try {
            val ext = src.name.substringAfterLast('.', "").lowercase()
            val model = when (ext) {
                "docx" -> DocxParser.parse(src, work)
                "odt" -> OdtParser.parse(src, work)
                "rtf" -> RtfParser.parse(src)
                else -> throw ToolException("Choose a .docx, .odt or .rtf file.")
            }
            progress(0.3f)
            val out = uniqueFile(outDir(ctx), baseName(src), "pdf")
            try {
                DocPdfWriter(model).write(out)
            } catch (e: Throwable) {
                out.delete()
                throw ToolException("Could not create the PDF (${e.message ?: "error"}).")
            }
            progress(1f)
            return ToolResult(listOf(out), "Created from text, tables and pictures of the document.")
        } catch (e: ToolException) {
            throw e
        } catch (e: Throwable) {
            throw ToolException("This file could not be read (${e.message ?: "error"}).")
        } finally {
            work.deleteRecursively()
        }
    }

    // ------------------------------------------------------------ 6 JPG -> PDF

    private fun decodeImage(f: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
        val bm = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
            ?: return null
        val deg = try {
            when (ExifInterface(f.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (e: Exception) {
            0
        }
        if (deg == 0) return bm
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        val r = Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, m, true)
        if (r !== bm) bm.recycle()
        return r
    }

    /** a4 = true: every picture on an A4 page; false: page has the size of the picture. */
    fun imagesToPdf(ctx: Context, images: List<File>, a4: Boolean, progress: Progress): ToolResult {
        if (images.isEmpty()) throw ToolException("Choose at least one picture.")
        init(ctx)
        val out = uniqueFile(outDir(ctx), if (images.size == 1) baseName(images[0]) else "Pictures", "pdf")
        try {
            PDDocument().use { nd ->
                for ((i, f) in images.withIndex()) {
                    val bm = decodeImage(f, 2400) ?: throw ToolException("\"${f.name}\" is not a picture I can read.")
                    val iw = bm.width.toFloat()
                    val ih = bm.height.toFloat()
                    val pw: Float
                    val ph: Float
                    if (a4) {
                        val land = iw > ih
                        pw = if (land) 841.89f else 595.28f
                        ph = if (land) 595.28f else 841.89f
                    } else {
                        pw = iw * 0.75f
                        ph = ih * 0.75f
                    }
                    val margin = if (a4) 18f else 0f
                    val sc = minOf((pw - 2 * margin) / iw, (ph - 2 * margin) / ih)
                    val dw = iw * sc
                    val dh = ih * sc
                    bm.setHasAlpha(false)
                    val img = JPEGFactory.createFromImage(nd, bm, 0.85f)
                    bm.recycle()
                    val pg = PDPage(PDRectangle(pw, ph))
                    nd.addPage(pg)
                    PDPageContentStream(nd, pg).use { cs ->
                        cs.drawImage(img, (pw - dw) / 2f, (ph - dh) / 2f, dw, dh)
                    }
                    progress((i + 1f) / images.size)
                }
                nd.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not create the PDF (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), "${images.size} picture(s) added")
    }

    // ------------------------------------------------------------ 7 PDF -> JPG

    fun pdfToImages(ctx: Context, src: File, progress: Progress): ToolResult {
        val dir = File(outDir(ctx, pictures = true), baseName(src).take(60))
        var d = dir
        var k = 1
        while (d.exists()) {
            d = File(dir.parentFile, "${dir.name} ($k)"); k++
        }
        d.mkdirs()
        val files = ArrayList<File>()
        openRenderer(src) { r ->
            val n = r.pageCount
            for (i in 0 until n) {
                val page = r.openPage(i)
                var bw = page.width * 2
                var bh = page.height * 2
                val big = maxOf(bw, bh)
                if (big > 4000) {
                    bw = bw * 4000 / big; bh = bh * 4000 / big
                }
                val bm = Bitmap.createBitmap(bw.coerceAtLeast(1), bh.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bm.eraseColor(Color.WHITE)
                page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                page.close()
                val f = File(d, String.format(java.util.Locale.US, "page_%03d.jpg", i + 1))
                FileOutputStream(f).use { bm.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                bm.recycle()
                files.add(f)
                progress((i + 1f) / n)
            }
        }
        scan(ctx, files)
        return ToolResult(files, "${files.size} picture(s) saved in Pictures/QuickRead/${d.name}")
    }

    // ------------------------------------------------------------ 8 Protect / 9 Unlock

    fun protect(ctx: Context, src: File, password: String, progress: Progress): ToolResult {
        if (password.length < 4) throw ToolException("Use a password with at least 4 characters.")
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - protected", "pdf")
        try {
            load(src).use { doc ->
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not protect this PDF (${e.message ?: "error"}).")
        }
        progress(1f)
        return ToolResult(listOf(out), "Password set. Keep it safe – it cannot be recovered.")
    }

    fun unlock(ctx: Context, src: File, password: String, progress: Progress): ToolResult {
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - unlocked", "pdf")
        try {
            load(src, password).use { doc ->
                doc.setAllSecurityToBeRemoved(true)
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not unlock this PDF (${e.message ?: "error"}).")
        }
        progress(1f)
        return ToolResult(listOf(out), "Password and restrictions removed.")
    }
    // ------------------------------------------------------------ Organize pages

    /** pages = list of (original page number, extra rotation in degrees) in the new order. */
    fun organize(ctx: Context, src: File, pages: List<Pair<Int, Int>>, progress: Progress): ToolResult {
        init(ctx)
        if (pages.isEmpty()) throw ToolException("Keep at least one page.")
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - organized", "pdf")
        try {
            load(src).use { doc ->
                PDDocument().use { nd ->
                    for ((k, pr) in pages.withIndex()) {
                        val old = doc.getPage(pr.first)
                        val np = nd.importPage(old)
                        np.rotation = (((old.rotation + pr.second) % 360) + 360) % 360
                        progress((k + 1f) / pages.size)
                    }
                    nd.save(out)
                }
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not organize this PDF (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), "New PDF with ${pages.size} page(s).")
    }

    /** Small page picture for the Organize grid. */
    fun thumb(src: File, index: Int): Bitmap = pageBitmap(src, index, 260)

    // ------------------------------------------------------------ Watermark / page numbers helpers

    private class Geo(val page: PDPage) {
        val box = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        val w = box.width
        val h = box.height
        val wd = if (rot == 90 || rot == 270) h else w
        val hd = if (rot == 90 || rot == 270) w else h

        /** Point of the page as the person sees it (from top-left) -> PDF coordinates. */
        fun pt(xd: Float, yd: Float): Pair<Float, Float> {
            val r = when (rot) {
                90 -> Pair(yd, xd)
                180 -> Pair(w - xd, yd)
                270 -> Pair(w - yd, h - xd)
                else -> Pair(xd, h - yd)
            }
            return Pair(box.lowerLeftX + r.first, box.lowerLeftY + r.second)
        }
    }

    private fun pdFont(kind: Int, bold: Boolean = true) = when (kind) {
        1 -> if (bold) com.tom_roush.pdfbox.pdmodel.font.PDType1Font.TIMES_BOLD else com.tom_roush.pdfbox.pdmodel.font.PDType1Font.TIMES_ROMAN
        2 -> if (bold) com.tom_roush.pdfbox.pdmodel.font.PDType1Font.COURIER_BOLD else com.tom_roush.pdfbox.pdmodel.font.PDType1Font.COURIER
        else -> if (bold) com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD else com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA
    }

    // ------------------------------------------------------------ Watermark

    /**
     * text or image watermark.  sizeF 0..1, opacity 0..1, angle in degrees (counter-clockwise),
     * position 0 centre, 1 tile, 2 top, 3 bottom.
     */
    fun watermark(
        ctx: Context, src: File, text: String?, image: File?, fontKind: Int, rgb: Int,
        sizeF: Float, opacity: Float, angle: Float, position: Int, progress: Progress
    ): ToolResult {
        init(ctx)
        if (text.isNullOrBlank() && image == null) throw ToolException("Type the watermark text or choose a picture.")
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - watermark", "pdf")
        try {
            load(src).use { doc ->
                var img: com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject? = null
                var imgRatio = 1f
                if (text.isNullOrBlank() && image != null) {
                    val o = BitmapFactory.Options().apply { inSampleSize = 1 }
                    var bm = BitmapFactory.decodeFile(image.absolutePath, o)
                        ?: throw ToolException("This picture could not be opened.")
                    val big = maxOf(bm.width, bm.height)
                    if (big > 1400) {
                        val f = 1400f / big
                        bm = Bitmap.createScaledBitmap(bm, (bm.width * f).toInt().coerceAtLeast(1), (bm.height * f).toInt().coerceAtLeast(1), true)
                    }
                    imgRatio = bm.height.toFloat() / bm.width
                    img = com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, bm)
                }
                val font = pdFont(fontKind)
                val imgX = img
                val label = text?.trim().orEmpty()
                if (imgX == null) {
                    try { font.getStringWidth(label) } catch (e: Exception) {
                        throw ToolException("Use English letters, numbers and common symbols only for the text.")
                    }
                }
                val n = doc.numberOfPages
                val r = ((rgb shr 16) and 255)
                val g = ((rgb shr 8) and 255)
                val b = (rgb and 255)
                for (i in 0 until n) {
                    val page = doc.getPage(i)
                    val geo = Geo(page)
                    val frac = if (position == 1) 0.15f + 0.35f * sizeF else 0.2f + 0.7f * sizeF
                    val wMark = frac * geo.wd
                    val fs: Float
                    val hMark: Float
                    if (imgX == null) {
                        val unit = font.getStringWidth(label) / 1000f
                        fs = (wMark / unit).coerceAtLeast(6f)
                        hMark = fs * 0.72f
                    } else {
                        fs = 0f
                        hMark = wMark * imgRatio
                    }
                    val wReal = if (imgX == null) font.getStringWidth(label) / 1000f * fs else wMark
                    val centers = ArrayList<Pair<Float, Float>>()
                    when (position) {
                        1 -> {
                            val stepX = wReal * 1.35f
                            val stepY = hMark * 3.2f
                            var row = 0
                            var y = stepY / 2
                            while (y < geo.hd + stepY && centers.size < 150) {
                                var x = if (row % 2 == 0) stepX / 2 else 0f
                                while (x < geo.wd + stepX && centers.size < 150) {
                                    centers.add(Pair(x, y)); x += stepX
                                }
                                y += stepY; row++
                            }
                        }
                        2 -> centers.add(Pair(geo.wd / 2, hMark * 0.5f + geo.hd * 0.06f))
                        3 -> centers.add(Pair(geo.wd / 2, geo.hd - hMark * 0.5f - geo.hd * 0.06f))
                        else -> centers.add(Pair(geo.wd / 2, geo.hd / 2))
                    }
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        val gs = com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState()
                        gs.nonStrokingAlphaConstant = opacity.coerceIn(0.03f, 1f)
                        gs.strokingAlphaConstant = opacity.coerceIn(0.03f, 1f)
                        cs.setGraphicsStateParameters(gs)
                        val ang = Math.toRadians((angle + geo.rot).toDouble())
                        for ((cx, cy) in centers) {
                            val p = geo.pt(cx, cy)
                            cs.saveGraphicsState()
                            cs.transform(com.tom_roush.pdfbox.util.Matrix.getTranslateInstance(p.first, p.second))
                            cs.transform(com.tom_roush.pdfbox.util.Matrix.getRotateInstance(ang, 0f, 0f))
                            if (imgX != null) {
                                cs.drawImage(imgX, -wMark / 2, -hMark / 2, wMark, hMark)
                            } else {
                                cs.beginText()
                                cs.setFont(font, fs)
                                cs.setNonStrokingColor(r, g, b)
                                cs.newLineAtOffset(-wReal / 2, -fs * 0.3f)
                                cs.showText(label)
                                cs.endText()
                            }
                            cs.restoreGraphicsState()
                        }
                    }
                    progress((i + 1f) / n)
                }
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not add the watermark (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), "Watermark added on every page.")
    }

    // ------------------------------------------------------------ Page numbers

    /**
     * pos: 0 bottom centre, 1 bottom left, 2 bottom right, 3 top centre, 4 top left, 5 top right.
     * format: 0 "1", 1 "Page 1", 2 "1 / N", 3 "Page 1 of N".
     */
    fun pageNumbers(ctx: Context, src: File, pos: Int, format: Int, start: Int, fontSize: Float, rgb: Int, progress: Progress): ToolResult {
        init(ctx)
        val out = uniqueFile(outDir(ctx), "${baseName(src)} - numbered", "pdf")
        try {
            load(src).use { doc ->
                val font = pdFont(0, bold = false)
                val n = doc.numberOfPages
                val r = ((rgb shr 16) and 255)
                val g = ((rgb shr 8) and 255)
                val b = (rgb and 255)
                for (i in 0 until n) {
                    val page = doc.getPage(i)
                    val geo = Geo(page)
                    val num = start + i
                    val total = start + n - 1
                    val label = when (format) {
                        1 -> "Page $num"
                        2 -> "$num / $total"
                        3 -> "Page $num of $total"
                        else -> "$num"
                    }
                    val tw = font.getStringWidth(label) / 1000f * fontSize
                    val margin = 28f
                    val xd = when (pos % 3) {
                        1 -> margin
                        2 -> geo.wd - margin - tw
                        else -> (geo.wd - tw) / 2
                    }
                    val yd = if (pos < 3) geo.hd - margin else margin + fontSize
                    val p = geo.pt(xd, yd)
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.saveGraphicsState()
                        cs.transform(com.tom_roush.pdfbox.util.Matrix.getTranslateInstance(p.first, p.second))
                        cs.transform(com.tom_roush.pdfbox.util.Matrix.getRotateInstance(Math.toRadians(geo.rot.toDouble()), 0f, 0f))
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setNonStrokingColor(r, g, b)
                        cs.newLineAtOffset(0f, 0f)
                        cs.showText(label)
                        cs.endText()
                        cs.restoreGraphicsState()
                    }
                    progress((i + 1f) / n)
                }
                doc.save(out)
            }
        } catch (e: Throwable) {
            out.delete()
            if (e is ToolException) throw e
            throw ToolException("Could not add page numbers (${e.message ?: "error"}).")
        }
        return ToolResult(listOf(out), "Page numbers added.")
    }
}

// ====================================================================== Word -> PDF renderer

private class DocPdfWriter(private val model: DocModel) {
    private val pw = 595
    private val ph = 842
    private val margin = 56f
    private val cw get() = pw - 2 * margin
    private val pdf = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var pageNo = 0
    private var y = margin
    private val counters = HashMap<Int, IntArray>()

    private fun newPage() {
        page?.let { pdf.finishPage(it) }
        pageNo++
        val p = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo).create())
        page = p
        canvas = p.canvas
        y = margin
    }

    private fun ensure(h: Float) {
        if (page == null || y + h > ph - margin) newPage()
    }

    fun write(out: File) {
        try {
            newPage()
            for (b in model.blocks) block(b)
            page?.let { pdf.finishPage(it) }
            page = null
            FileOutputStream(out).use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    private fun block(b: Block) {
        when (b) {
            is Para -> para(b)
            is TableBlock -> table(b)
        }
    }

    private fun col(hex: String?): Int? = try {
        if (hex == null) null else Color.parseColor("#" + hex.trimStart('#'))
    } catch (e: Exception) {
        null
    }

    private fun buildText(items: List<Inline>, headSize: Float, headBold: Boolean, prefix: String): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        if (prefix.isNotEmpty()) sb.append(prefix)
        for (it in items) {
            when (it) {
                is Inline.T -> {
                    val r = it.run
                    if (r.text.isEmpty()) continue
                    val s = sb.length
                    sb.append(r.text)
                    val e = sb.length
                    val f = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    val size = if (r.sizePt > 0f) r.sizePt else headSize
                    sb.setSpan(AbsoluteSizeSpan(if (r.sup != 0) (size * 0.7f).toInt().coerceAtLeast(5) else size.toInt(), false), s, e, f)
                    val bold = r.bold || headBold
                    if (bold && r.italic) sb.setSpan(StyleSpan(android.graphics.Typeface.BOLD_ITALIC), s, e, f)
                    else if (bold) sb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, e, f)
                    else if (r.italic) sb.setSpan(StyleSpan(android.graphics.Typeface.ITALIC), s, e, f)
                    if (r.underline) sb.setSpan(UnderlineSpan(), s, e, f)
                    if (r.strike) sb.setSpan(StrikethroughSpan(), s, e, f)
                    col(r.color)?.let { c -> sb.setSpan(ForegroundColorSpan(c), s, e, f) }
                    col(r.highlight)?.let { c -> sb.setSpan(BackgroundColorSpan(c), s, e, f) }
                    if (r.sup > 0) sb.setSpan(SuperscriptSpan(), s, e, f)
                    if (r.sup < 0) sb.setSpan(SubscriptSpan(), s, e, f)
                }
                Inline.Br -> sb.append('\n')
                is Inline.Img -> {}
            }
        }
        return sb
    }

    private fun layout(text: CharSequence, width: Int, baseSize: Float, align: String?): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseSize
            color = Color.BLACK
        }
        val a = when (align) {
            "center" -> Layout.Alignment.ALIGN_CENTER
            "right", "end" -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val b = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(20))
            .setAlignment(a)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
        if (align == "justify" || align == "both") b.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
        return b.build()
    }

    private fun drawLayout(l: StaticLayout, x: Float) {
        for (i in 0 until l.lineCount) {
            val top = l.getLineTop(i).toFloat()
            val bottom = l.getLineBottom(i).toFloat()
            ensure(bottom - top)
            val cv = canvas ?: return
            cv.save()
            cv.translate(x, y - top)
            cv.clipRect(0f, top, l.width.toFloat(), bottom)
            l.draw(cv)
            cv.restore()
            y += bottom - top
        }
    }

    private fun para(p: Para) {
        if (p.pageBreak) newPage()
        val headSize = when (p.heading) {
            1 -> 22f; 2 -> 18f; 3 -> 15f; 4 -> 13f; else -> 11f
        }
        val isHead = p.heading in 1..6
        var prefix = ""
        var indent = p.indentPt
        if (p.listLevel >= 0) {
            val lvl = p.listLevel.coerceIn(0, 8)
            indent = 18f + lvl * 18f
            prefix = if (p.ordered) {
                val c = counters.getOrPut(p.listId) { IntArray(10) }
                c[lvl]++
                for (k in lvl + 1 until c.size) c[k] = 0
                "${c[lvl]}. "
            } else "\u2022  "
        }
        val width = (cw - indent).toInt()
        if (isHead) y += 6f
        // text chunks and pictures in order
        val chunk = ArrayList<Inline>()
        var first = true
        fun flush() {
            if (chunk.isEmpty()) return
            val t = buildText(chunk, if (isHead) headSize else 11f, isHead, if (first) prefix else "")
            first = false
            chunk.clear()
            if (t.isEmpty()) return
            drawLayout(layout(t, width, if (isHead) headSize else 11f, p.align), margin + indent)
        }
        for (it in p.items) {
            if (it is Inline.Img) {
                flush()
                image(it, margin + indent, width.toFloat())
            } else chunk.add(it)
        }
        flush()
        if (p.items.none { it is Inline.T && it.run.text.isNotEmpty() || it is Inline.Img }) y += 11f * 1.15f // empty line
        y += if (isHead) 4f else 5f
    }

    private fun image(img: Inline.Img, x: Float, maxW: Float) {
        val bm = BitmapFactory.decodeFile(img.file.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return
        var w = if (img.wPx > 0) img.wPx * 0.75f else bm.width * 0.75f
        var h = if (img.hPx > 0) img.hPx * 0.75f else bm.height * 0.75f
        if (w > maxW) { h = h * maxW / w; w = maxW }
        val maxH = ph - 2 * margin
        if (h > maxH) { w = w * maxH / h; h = maxH }
        ensure(h)
        val cv = canvas ?: return
        cv.drawBitmap(bm, null, android.graphics.RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        bm.recycle()
        y += h + 4f
    }

    private fun cellText(c: Cell): List<CharSequence> {
        val out = ArrayList<CharSequence>()
        fun walk(bs: List<Block>) {
            for (b in bs) when (b) {
                is Para -> out.add(buildText(b.items, 10f, b.heading in 1..6, ""))
                is TableBlock -> b.rows.forEach { r -> r.forEach { walk(it.blocks) } }
            }
        }
        walk(c.blocks)
        return out
    }

    private fun table(t: TableBlock) {
        if (t.rows.isEmpty()) return
        val cols = t.rows.maxOf { r -> r.sumOf { it.colSpan.coerceAtLeast(1) } }.coerceAtLeast(1)
        val colW = cw / cols
        val pad = 4f
        val line = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = Color.rgb(150, 150, 160) }
        val fill = Paint().apply { style = Paint.Style.FILL }
        for (row in t.rows) {
            var ci = 0
            val cells = ArrayList<Triple<Float, Float, List<StaticLayout>>>() // x, width, layouts
            var rowH = 14f
            for (cell in row) {
                val span = cell.colSpan.coerceAtLeast(1)
                val w = colW * span
                val ls = cellText(cell).filter { it.isNotEmpty() }.map { layout(it, (w - 2 * pad).toInt(), 10f, null) }
                val h = ls.sumOf { it.height.toDouble() }.toFloat() + 2 * pad
                rowH = maxOf(rowH, h)
                cells.add(Triple(margin + ci * colW, w, ls))
                ci += span
            }
            rowH = minOf(rowH, ph - 2 * margin)
            ensure(rowH)
            val cv = canvas ?: return
            for ((idx, c) in cells.withIndex()) {
                val (x, w, ls) = c
                col(row[idx].bg)?.let { bg ->
                    fill.color = bg
                    cv.drawRect(x, y, x + w, y + rowH, fill)
                }
                cv.drawRect(x, y, x + w, y + rowH, line)
                var ty = y + pad
                for (l in ls) {
                    if (ty + l.height > y + rowH + 0.5f) break
                    cv.save()
                    cv.translate(x + pad, ty)
                    l.draw(cv)
                    cv.restore()
                    ty += l.height
                }
            }
            y += rowH
        }
        y += 8f
    }

}
