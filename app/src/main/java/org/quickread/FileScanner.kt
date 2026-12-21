package org.quickread

import java.io.File
import java.nio.file.Files

/** Walks shared storage and collects every supported document. Runs fully offline. */
object FileScanner {
    private val skipAtRoot = setOf(
        "android", "lost.dir", "dcim", "movies", "music", "alarms", "notifications", "ringtones", "podcasts", "audiobooks"
    )
    private val skipAnywhere = setOf("cache", "thumbnails", "node_modules", "tmp")
    private const val MAX_DOCS = 50_000

    fun scan(
        root: File,
        onBatch: (List<DocItem>) -> Unit,
        isActive: () -> Boolean
    ): List<DocItem> {
        val out = ArrayList<DocItem>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        var sinceEmit = 0
        var lastEmit = 0L
        while (stack.isNotEmpty() && isActive() && out.size < MAX_DOCS) {
            val dir = stack.removeLast()
            val kids = dir.listFiles() ?: continue
            for (f in kids) {
                val n = f.name
                if (n.startsWith(".")) continue
                if (f.isDirectory) {
                    val ln = n.lowercase()
                    if (dir == root && ln in skipAtRoot) continue
                    if (ln in skipAnywhere) continue
                    if (Files.isSymbolicLink(f.toPath())) continue
                    stack.add(f)
                } else {
                    val t = DocType.fromName(n) ?: continue
                    if (t == DocType.IMAGE) continue // photos are opened on demand, not listed
                    val len = f.length()
                    if (len <= 0L) continue
                    out.add(DocItem(f.absolutePath, null, n, len, f.lastModified(), t))
                    sinceEmit++
                    if (sinceEmit >= 400) {
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 1500) {
                            lastEmit = now
                            sinceEmit = 0
                            onBatch(out.toList())
                        }
                    }
                }
            }
        }
        return out
    }

    /** True when the shared storage root can really be listed (permission is active). */
    fun canReadRoot(root: File): Boolean = try {
        root.canRead() && (root.listFiles()?.isNotEmpty() == true)
    } catch (e: Exception) {
        false
    }

    /**
     * Asks the phone's own file index (MediaStore) for documents. It is already built by Android,
     * so this is instant and uses almost no battery. Needs the same file access permission.
     */
    @Suppress("DEPRECATION")
    fun fromMediaStore(ctx: android.content.Context): List<DocItem> {
        val out = ArrayList<DocItem>()
        try {
            val exts = DocType.values().filter { it != DocType.IMAGE }.flatMap { it.exts }
            val uri = android.provider.MediaStore.Files.getContentUri("external")
            val proj = arrayOf(
                android.provider.MediaStore.Files.FileColumns.DATA,
                android.provider.MediaStore.Files.FileColumns.SIZE,
                android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED
            )
            val sel = exts.joinToString(" OR ") { "_data LIKE ?" }
            val args = exts.map { "%.$it" }.toTypedArray()
            ctx.contentResolver.query(uri, proj, sel, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    if (path.contains("/Android/") || path.contains("/.")) continue
                    val name = path.substringAfterLast('/')
                    val type = DocType.fromName(name) ?: continue
                    val f = File(path)
                    if (!f.exists()) continue
                    val size = c.getLong(1).takeIf { it > 0 } ?: f.length()
                    if (size <= 0L) continue
                    val mod = c.getLong(2) * 1000L
                    out.add(DocItem(path, null, name, size, if (mod > 0) mod else f.lastModified(), type))
                }
            }
        } catch (e: Exception) {
            AppLog.error("scan (MediaStore)", e)
        }
        return out
    }
}
