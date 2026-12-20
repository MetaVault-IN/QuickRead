package org.quickread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

object PdfToolsEngine {

    private fun outputDir(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "QuickRead"
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun tempCopy(context: Context, uri: Uri, name: String): File {
        val f = File(context.cacheDir, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(f).use { output -> input.copyTo(output) }
        }
        return f
    }

    suspend fun mergePdfs(context: Context, uris: List<Uri>): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val out = File(outputDir(), "merged_${System.currentTimeMillis()}.pdf")
                val merger = PDFMergerUtility()
                merger.destinationFileName = out.absolutePath
                uris.forEachIndexed { idx, uri ->
                    merger.addSource(tempCopy(context, uri, "merge_$idx.pdf"))
                }
                merger.mergeDocuments(null)
                out
            }
        }

    suspend fun splitPdf(context: Context, uri: Uri, range: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "split_src.pdf")
                val parts = range.trim().split("-")
                val start = (parts.getOrNull(0)?.toIntOrNull() ?: 1).coerceAtLeast(1)
                val end = (parts.getOrNull(1)?.toIntOrNull() ?: start).coerceAtLeast(start)

                PDDocument.load(src).use { doc ->
                    val maxPage = doc.numberOfPages
                    val s = start.coerceAtMost(maxPage)
                    val e = end.coerceAtMost(maxPage)
                    PDDocument().use { target ->
                        for (p in s..e) {
                            target.addPage(doc.getPage(p - 1))
                        }
                        val out = File(outputDir(), "split_${s}_to_${e}_${System.currentTimeMillis()}.pdf")
                        target.save(out)
                        out
                    }
                }
            }
        }

    suspend fun compressPdf(context: Context, uri: Uri): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "compress_src.pdf")
                val out = File(outputDir(), "compressed_${System.currentTimeMillis()}.pdf")
                val pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                val pdfDoc = PdfDocument()

                for (i in 0 until renderer.pageCount) {
                    val page = renderer.openPage(i)
                    val scale = 0.75f
                    val w = (page.width * scale).toInt().coerceAtLeast(1)
                    val h = (page.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()

                    val pageInfo = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
                    val outPage = pdfDoc.startPage(pageInfo)
                    outPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                    pdfDoc.finishPage(outPage)
                    bmp.recycle()
                }
                renderer.close()
                pfd.close()
                FileOutputStream(out).use { pdfDoc.writeTo(it) }
                pdfDoc.close()
                out
            }
        }

    suspend fun pdfToTextDoc(context: Context, uri: Uri): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "to_word.pdf")
                val out = File(outputDir(), "extracted_${System.currentTimeMillis()}.txt")
                PDDocument.load(src).use { doc ->
                    val text = PDFTextStripper().getText(doc)
                    out.writeText(text)
                }
                out
            }
        }

    suspend fun textOrDocxToPdf(context: Context, uri: Uri): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val name = uri.toString().lowercase()
                    if (name.contains("docx")) {
                        val sb = StringBuilder()
                        ZipInputStream(stream).use { zip ->
                            var entry = zip.nextEntry
                            while (entry != null) {
                                if (entry.name == "word/document.xml") {
                                    val xml = zip.bufferedReader().readText()
                                    sb.append(xml.replace(Regex("<[^>]+>"), " "))
                                }
                                entry = zip.nextEntry
                            }
                        }
                        sb.toString().replace(Regex("\\s+"), " ").trim()
                    } else {
                        stream.bufferedReader().readText()
                    }
                } ?: ""

                val out = File(outputDir(), "document_${System.currentTimeMillis()}.pdf")
                val pdfDoc = PdfDocument()
                val paint = Paint().apply {
                    color = Color.BLACK
                    textSize = 12f
                }
                val pageW = 595
                val pageH = 842
                val margin = 40f
                val maxLineChars = 75
                val lines = rawText.chunked(maxLineChars)

                var y = margin
                var pageNum = 1
                var page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                lines.forEach { line ->
                    if (y > pageH - margin) {
                        pdfDoc.finishPage(page)
                        pageNum++
                        page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                        y = margin
                    }
                    page.canvas.drawText(line, margin, y, paint)
                    y += 18f
                }
                pdfDoc.finishPage(page)
                FileOutputStream(out).use { pdfDoc.writeTo(it) }
                pdfDoc.close()
                out
            }
        }

    suspend fun imagesToPdf(context: Context, uris: List<Uri>): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val out = File(outputDir(), "images_${System.currentTimeMillis()}.pdf")
                val pdfDoc = PdfDocument()
                uris.forEachIndexed { idx, uri ->
                    val bmp = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    } ?: return@forEachIndexed
                    val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                    val page = pdfDoc.startPage(pageInfo)
                    page.canvas.drawBitmap(bmp, 0f, 0f, null)
                    pdfDoc.finishPage(page)
                    bmp.recycle()
                }
                FileOutputStream(out).use { pdfDoc.writeTo(it) }
                pdfDoc.close()
                out
            }
        }

    suspend fun pdfToImages(context: Context, uri: Uri): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "to_img.pdf")
                val pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                val stamp = System.currentTimeMillis()
                val count = renderer.pageCount

                for (i in 0 until count) {
                    val page = renderer.openPage(i)
                    val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    val imgFile = File(outputDir(), "page_${stamp}_${i + 1}.jpg")
                    FileOutputStream(imgFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    bmp.recycle()
                }
                renderer.close()
                pfd.close()
                count
            }
        }

    suspend fun protectPdf(context: Context, uri: Uri, password: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "protect_src.pdf")
                val out = File(outputDir(), "protected_${System.currentTimeMillis()}.pdf")
                PDDocument.load(src).use { doc ->
                    val ap = AccessPermission()
                    val spp = StandardProtectionPolicy(password, password, ap).apply {
                        encryptionKeyLength = 128
                    }
                    doc.protect(spp)
                    doc.save(out)
                }
                out
            }
        }

    suspend fun unlockPdf(context: Context, uri: Uri, password: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = tempCopy(context, uri, "unlock_src.pdf")
                val out = File(outputDir(), "unlocked_${System.currentTimeMillis()}.pdf")
                PDDocument.load(src, password).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    doc.save(out)
                }
                out
            }
        }
}
