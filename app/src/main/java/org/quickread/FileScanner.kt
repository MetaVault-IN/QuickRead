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
}
