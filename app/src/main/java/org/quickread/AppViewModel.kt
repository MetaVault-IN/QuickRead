package org.quickread

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    val docs = MutableStateFlow<List<DocItem>>(emptyList())
    val scanning = MutableStateFlow(false)
    val hasAccess = MutableStateFlow(false)
    val recents = MutableStateFlow(prefs.recents())
    val favorites = MutableStateFlow(prefs.favorites())
    val logs = MutableStateFlow(prefs.logs())
    val notes = MutableStateFlow(prefs.notes())
    val theme = MutableStateFlow(prefs.theme)
    val opened = MutableStateFlow<DocItem?>(null)
    val message = MutableStateFlow<String?>(null)

    private var job: Job? = null

    @Volatile
    private var cacheLoaded = false

    @Volatile
    private var autoChecked = false

    init {
        AppLog.sink = { addLog(it) }
        viewModelScope.launch(Dispatchers.IO) {
            cleanTemp()
            val cached = IndexCache.load(getApplication<Application>())
            if (cached.isNotEmpty()) docs.value = cached
            cacheLoaded = true
            maybeScan()
        }
    }

    /** Removes leftovers from opened documents so the app never keeps extra storage. */
    private fun cleanTemp() {
        val cache = getApplication<Application>().cacheDir
        runCatching { File(cache, "open").deleteRecursively() }
        runCatching { File(cache, "view").deleteRecursively() }
        runCatching { File(cache, "tools").deleteRecursively() }
        runCatching {
            // converted pages are kept for a few days so a document reopens instantly
            val limit = System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000
            File(cache, "vc").listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
        }
        runCatching {
            cache.listFiles { f -> f.name.startsWith("unlocked_") }?.forEach { it.delete() }
        }
    }

    fun setAccess(ok: Boolean) {
        hasAccess.value = ok
        maybeScan()
    }

    /**
     * Scans automatically only when there is no saved list yet, or it is older than 3 days.
     * Otherwise the saved list is used (instant start, no battery spent). Refresh is manual.
     */
    private fun maybeScan() {
        if (!hasAccess.value || !cacheLoaded || autoChecked) return
        autoChecked = true
        val stale = IndexCache.ageMs(getApplication<Application>()) > 7L * 24 * 60 * 60 * 1000
        if (docs.value.isEmpty() || stale || !IndexCache.isTrusted(getApplication<Application>())) rescan()
    }

    private var interrupted = false

    /** Stops the long file walk when the app is not on screen (saves battery, keeps the phone cool). */
    fun pauseScan() {
        if (scanning.value) {
            job?.cancel()
            scanning.value = false
            interrupted = true
        }
    }

    fun resumeScan() {
        if (interrupted) {
            interrupted = false
            rescan()
        } else {
            maybeScan()
        }
    }

    fun rescan() {
        if (!hasAccess.value) return
        autoChecked = true
        job?.cancel()
        scanning.value = true
        job = viewModelScope.launch(Dispatchers.IO) {
            // run the long file walk at low priority so the phone stays cool and the screen smooth
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            val app = getApplication<Application>()
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory()
            try {
                val readable = FileScanner.canReadRoot(root)
                // 1) the phone's own file list: instant
                val quick = FileScanner.fromMediaStore(app)
                if (quick.isNotEmpty()) docs.value = quick.sortedByDescending { it.modified }
                // 2) walk the folders to find anything the phone's list does not know yet
                val walked = if (readable) FileScanner.scan(root, { part ->
                    val m = HashMap<String, DocItem>()
                    for (d in quick) d.path?.let { m[it] = d }
                    for (d in part) d.path?.let { m[it] = d }
                    docs.value = m.values.sortedByDescending { it.modified }
                }, { isActive }) else emptyList()
                if (isActive) {
                    val m = HashMap<String, DocItem>()
                    for (d in quick) d.path?.let { m[it] = d }
                    for (d in walked) d.path?.let { m[it] = d }
                    val sorted = m.values.sortedByDescending { it.modified }
                    docs.value = sorted
                    addLog(
                        "File scan finished: " + sorted.size + " documents (phone list " + quick.size +
                            ", folders " + walked.size + ", storage readable " + readable + ")"
                    )
                    if (!readable && sorted.isEmpty()) {
                        addLog("ERROR [scan] Storage cannot be read yet. Close the app fully and open it again.")
                    }
                    // only remember a scan that could really read the phone
                    if (readable || sorted.isNotEmpty()) {
                        IndexCache.save(app, sorted)
                        IndexCache.markTrusted(app)
                    }
                }
            } catch (e: Throwable) {
                AppLog.error("scan", e)
            } finally {
                if (isActive) scanning.value = false
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT) }
            }
        }
    }

    fun addLog(message: String) {
        val l = (listOf(System.currentTimeMillis() to message) + logs.value).take(300)
        logs.value = l
        saveJob?.cancel()
        if (message.startsWith("ERROR") || message.startsWith("App ")) {
            prefs.saveLogs(l)
        } else {
            // save once after a short pause instead of on every tap (less CPU and storage writing)
            saveJob = viewModelScope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(2000)
                prefs.saveLogs(l)
            }
        }
    }

    private var saveJob: Job? = null

    fun clearLogs() {
        logs.value = emptyList()
        prefs.saveLogs(emptyList())
        addLog("Logs cleared")
    }

    fun open(doc: DocItem) {
        addLog("Opened file: " + doc.name)
        val list = (listOf(doc) + recents.value.filter { it.key != doc.key }).take(20)
        recents.value = list
        prefs.saveRecents(list)
        opened.value = doc
    }

    fun close() {
        opened.value?.let { addLog("Closed file: " + it.name) }
        opened.value = null
    }

    fun toggleFavorite(doc: DocItem) {
        val s = favorites.value.toMutableSet()
        val pinned = s.add(doc.key)
        if (!pinned) s.remove(doc.key)
        addLog((if (pinned) "Pinned: " else "Unpinned: ") + doc.name)
        favorites.value = s
        prefs.saveFavorites(s)
    }

    /** Adds a freshly created file (tool result) to the library list. */
    fun addFile(f: File) {
        val d = docFromFile(f) ?: return
        if (d.type == DocType.IMAGE) return
        val list = listOf(d) + docs.value.filter { it.key != d.key }
        docs.value = list
        viewModelScope.launch(Dispatchers.IO) { IndexCache.save(getApplication<Application>(), list) }
    }

    fun setNote(doc: DocItem, text: String) {
        val t = text.trim()
        val m = notes.value.toMutableMap()
        if (t.isEmpty()) m.remove(doc.key) else m[doc.key] = t
        notes.value = m
        prefs.saveNote(doc.key, t)
        addLog("Edited note: " + doc.name)
    }

    private fun replaceDoc(old: DocItem, new: DocItem) {
        docs.value = docs.value.map { if (it.key == old.key) new else it }.sortedByDescending { it.modified }
        val r = recents.value.map { if (it.key == old.key) new else it }
        recents.value = r
        prefs.saveRecents(r)
        val list = docs.value
        viewModelScope.launch(Dispatchers.IO) { IndexCache.save(getApplication<Application>(), list) }
    }

    /** Returns an error message, or null on success. */
    fun rename(doc: DocItem, newName: String): String? {
        val p = doc.path ?: return "Only files stored on this device can be renamed."
        val n = newName.trim()
        if (n.isEmpty() || n.startsWith(".")) return "Please write a name."
        if (n.contains('/') || n.contains('\\') || n.contains(':') || n.contains('*') || n.contains('?') ||
            n.contains('"') || n.contains('<') || n.contains('>') || n.contains('|')
        ) return "These characters are not allowed: / \\ : * ? \" < > |"
        val src = File(p)
        val dst = File(src.parentFile, n)
        if (dst.absolutePath == src.absolutePath) return null
        if (dst.exists()) return "A file with this name already exists."
        if (!src.renameTo(dst)) return "Could not rename. Check that file access is allowed."
        val nd = docFromFile(dst) ?: return "Could not rename."
        replaceDoc(doc, nd)
        addLog("Renamed: " + doc.name + " → " + nd.name)
        return null
    }

    /** Re-reads size and date of a file after it was changed. */
    fun refreshFile(doc: DocItem) {
        val p = doc.path ?: return
        val nd = docFromFile(File(p)) ?: return
        replaceDoc(doc, nd)
    }

    fun setTheme(mode: Int) {
        addLog("Changed theme to " + listOf("System", "Light", "Dark").getOrElse(mode) { "System" })
        theme.value = mode
        prefs.theme = mode
    }

    /** Deletes the chosen documents from the phone (and from the list). */
    fun deleteDocs(list: List<DocItem>) {
        if (list.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) {
                val bad = HashSet<String>()
                for (d in list) {
                    val p = d.path ?: continue
                    try {
                        val f = File(p)
                        if (f.exists() && !f.delete()) bad.add(d.key)
                    } catch (e: Exception) {
                        bad.add(d.key)
                    }
                }
                bad
            }
            val gone = list.filter { it.key !in failed }.map { it.key }.toSet()
            for (d in list) addLog(if (d.key in failed) "ERROR [delete] Could not delete " + d.name else "Deleted: " + d.name)
            docs.value = docs.value.filter { it.key !in gone }
            val r = recents.value.filter { it.key !in gone }
            recents.value = r
            prefs.saveRecents(r)
            withContext(Dispatchers.IO) { IndexCache.save(getApplication<Application>(), docs.value) }
            flash(
                if (failed.isEmpty()) (gone.size.toString() + " deleted")
                else (gone.size.toString() + " deleted, " + failed.size + " could not be deleted")
            )
        }
    }

    fun flash(text: String) {
        message.value = text
    }
}
