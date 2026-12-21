package org.quickread

import android.content.Context
import java.io.File

/**
 * Remembers the list of documents found by the last scan, so the Library opens instantly
 * and the phone does not have to walk through all storage every time (saves battery).
 */
object IndexCache {
    private fun file(ctx: Context) = File(ctx.filesDir, "index2.tsv")

    private fun mark(ctx: Context) = File(ctx.filesDir, "index2.ok")

    /** A list from a scan that could really read the phone; older or empty lists are scanned again. */
    fun isTrusted(ctx: Context): Boolean = mark(ctx).exists()

    fun markTrusted(ctx: Context) {
        try {
            mark(ctx).writeText("1")
        } catch (_: Exception) {
        }
    }

    fun ageMs(ctx: Context): Long {
        val f = file(ctx)
        return if (f.exists()) System.currentTimeMillis() - f.lastModified() else Long.MAX_VALUE
    }

    fun load(ctx: Context): List<DocItem> = try {
        val f = file(ctx)
        if (!f.exists()) {
            emptyList()
        } else {
            val out = ArrayList<DocItem>()
            f.useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 4) continue
                    val type = runCatching { DocType.valueOf(p[3]) }.getOrNull() ?: continue
                    val file = File(p[0])
                    if (!file.exists()) continue
                    out.add(
                        DocItem(
                            path = p[0],
                            uri = null,
                            name = file.name,
                            size = p[1].toLongOrNull() ?: 0L,
                            modified = p[2].toLongOrNull() ?: 0L,
                            type = type
                        )
                    )
                }
            }
            out.sortedByDescending { it.modified }
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(ctx: Context, list: List<DocItem>) {
        try {
            file(ctx).bufferedWriter().use { w ->
                for (d in list) {
                    val p = d.path ?: continue
                    if (p.contains('\t') || p.contains('\n')) continue
                    w.write("$p\t${d.size}\t${d.modified}\t${d.type.name}\n")
                }
            }
        } catch (_: Exception) {
        }
    }
}
