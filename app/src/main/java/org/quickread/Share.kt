package org.quickread

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

fun mimeOf(f: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

/** Shares one or more real files through the system share sheet (no internet needed by this app). */
fun shareFiles(ctx: Context, files: List<File>) {
    if (files.isEmpty()) return
    val uris = ArrayList<Uri>()
    for (f in files) {
        try {
            uris.add(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f))
        } catch (_: Exception) {
        }
    }
    if (uris.isEmpty()) return
    val i = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mimeOf(files[0])
            putExtra(Intent.EXTRA_STREAM, uris[0])
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
    }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(chooser)
    } catch (_: Exception) {
    }
}

/** Shares a library document (copies content:// documents to a real file first). */
fun shareDoc(ctx: Context, doc: DocItem) {
    val f = try {
        materialize(ctx, doc)
    } catch (_: Exception) {
        return
    }
    shareFiles(ctx, listOf(f))
}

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
