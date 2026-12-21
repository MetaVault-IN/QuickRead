package org.quickread

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

enum class DocType(
    val label: String,
    val title: String,
    val color: Color,
    val exts: Set<String>
) {
    PDF("PDF", "PDF", Color(0xFFFF2D6F), setOf("pdf")),
    WORD("DOC", "Word", Color(0xFF0A84FF), setOf("docx")),
    SHEET("XLS", "Excel", Color(0xFF30D158), setOf("xlsx")),
    SLIDES("PPT", "Slides", Color(0xFFFFB800), setOf("pptx")),
    HTML("HTML", "Web", Color(0xFFA855F7), setOf("html", "htm", "xhtml")),
    TEXT("TXT", "Text", Color(0xFFA855F7), setOf("txt", "md", "markdown", "log", "json", "xml")),
    CSV("CSV", "CSV", Color(0xFF30D158), setOf("csv", "tsv")),
    RTF("RTF", "RTF", Color(0xFFFFB800), setOf("rtf")),
    ODT("ODT", "ODT", Color(0xFF0A84FF), setOf("odt")),
    IMAGE("IMG", "Images", Color(0xFF30D158), setOf("jpg", "jpeg", "png", "webp", "gif", "bmp"));

    companion object {
        private val byExt: Map<String, DocType> =
            values().flatMap { t -> t.exts.map { it to t } }.toMap()

        fun fromName(name: String): DocType? =
            byExt[name.substringAfterLast('.', "").lowercase(Locale.ROOT)]

        fun fromMime(mime: String?): DocType? {
            if (mime == null) return null
            return when {
                mime == "application/pdf" -> PDF
                mime.contains("wordprocessingml") -> WORD
                mime.contains("spreadsheetml") -> SHEET
                mime.contains("presentationml") -> SLIDES
                mime == "application/vnd.oasis.opendocument.text" -> ODT
                mime == "application/rtf" || mime == "text/rtf" -> RTF
                mime == "text/csv" || mime == "text/comma-separated-values" || mime == "text/tab-separated-values" -> CSV
                mime == "text/html" || mime == "application/xhtml+xml" -> HTML
                mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" -> TEXT
                mime.startsWith("image/") -> IMAGE
                else -> null
            }
        }
    }
}

data class DocItem(
    val path: String?,
    val uri: String?,
    val name: String,
    val size: Long,
    val modified: Long,
    val type: DocType
) {
    val key: String get() = path ?: uri ?: name

    fun toJson(): JSONObject = JSONObject().apply {
        put("path", path ?: JSONObject.NULL)
        put("uri", uri ?: JSONObject.NULL)
        put("name", name)
        put("size", size)
        put("modified", modified)
        put("type", type.name)
    }

    companion object {
        fun fromJson(o: JSONObject): DocItem? = try {
            DocItem(
                path = if (o.isNull("path")) null else o.getString("path"),
                uri = if (o.isNull("uri")) null else o.getString("uri"),
                name = o.getString("name"),
                size = o.optLong("size"),
                modified = o.optLong("modified"),
                type = DocType.valueOf(o.getString("type"))
            )
        } catch (e: Exception) {
            null
        }
    }
}

fun docFromFile(f: File): DocItem? {
    val t = DocType.fromName(f.name) ?: return null
    return DocItem(f.absolutePath, null, f.name, f.length(), f.lastModified(), t)
}

fun docFromUri(ctx: Context, uri: Uri): DocItem? {
    if (uri.scheme == "file") {
        val p = uri.path ?: return null
        return docFromFile(File(p))
    }
    var name: String? = null
    var size = 0L
    try {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni)
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
    } catch (_: Exception) {
    }
    val n = name ?: uri.lastPathSegment ?: "Document"
    val type = DocType.fromName(n) ?: DocType.fromMime(ctx.contentResolver.getType(uri)) ?: return null
    return DocItem(null, uri.toString(), n, size, System.currentTimeMillis(), type)
}

fun openStream(ctx: Context, doc: DocItem): InputStream {
    doc.path?.let { return FileInputStream(it) }
    return ctx.contentResolver.openInputStream(Uri.parse(doc.uri))
        ?: throw IOException("Cannot open this file")
}

/** Returns a real file on disk for the document (copies content:// documents into app cache). */
fun materialize(ctx: Context, doc: DocItem): File {
    doc.path?.let { return File(it) }
    val dir = File(ctx.cacheDir, "open").apply { mkdirs() }
    val safe = doc.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
    val f = File(dir, "${System.nanoTime()}_$safe")
    openStream(ctx, doc).use { input -> f.outputStream().use { out -> input.copyTo(out) } }
    return f
}

fun formatSize(b: Long): String = when {
    b <= 0 -> ""
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "${b / 1024} KB"
    else -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("quickread", Context.MODE_PRIVATE)

    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) {
            sp.edit().putInt("theme", v).apply()
        }

    fun recents(): List<DocItem> = try {
        val arr = JSONArray(sp.getString("recents", "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { DocItem.fromJson(arr.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveRecents(list: List<DocItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("recents", arr.toString()).apply()
    }

    fun notes(): Map<String, String> {
        val m = HashMap<String, String>()
        for ((k, v) in sp.all) if (k.startsWith("note:") && v is String) m[k.removePrefix("note:")] = v
        return m
    }

    fun saveNote(key: String, text: String) {
        if (text.isBlank()) sp.edit().remove("note:$key").apply()
        else sp.edit().putString("note:$key", text).apply()
    }

    fun logs(): List<Pair<Long, String>> = try {
        val arr = JSONArray(sp.getString("logs", "[]") ?: "[]")
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            o.getLong("t") to o.getString("m")
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveLogs(list: List<Pair<Long, String>>, now: Boolean = false) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.first).put("m", it.second)) }
        val e = sp.edit().putString("logs", arr.toString())
        if (now) e.commit() else e.apply()
    }

    fun favorites(): Set<String> = sp.getStringSet("favs", emptySet())?.toSet() ?: emptySet()

    fun saveFavorites(s: Set<String>) {
        sp.edit().putStringSet("favs", s).apply()
    }
}
