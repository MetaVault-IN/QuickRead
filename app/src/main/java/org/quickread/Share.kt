package org.quickread

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

fun mimeOf(f: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

/** Copies a picked document into the app cache so tools can work on a real file. */
fun copyPickedToCache(ctx: Context, uri: Uri, dir: File): File? {
    return try {
        var name: String? = null
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) name = c.getString(i)
            }
        }
        val n = (name ?: uri.lastPathSegment ?: "file").substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
        dir.mkdirs()
        var f = File(dir, n)
        var k = 1
        while (f.exists()) {
            f = File(dir, "${f.nameWithoutExtension}_$k${if (f.extension.isEmpty()) "" else "." + f.extension}")
            k++
        }
        ctx.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
        f
    } catch (_: Exception) {
        null
    }
}
