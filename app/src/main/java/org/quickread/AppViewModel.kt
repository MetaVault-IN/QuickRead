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
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    val docs = MutableStateFlow<List<DocItem>>(emptyList())
    val scanning = MutableStateFlow(false)
    val hasAccess = MutableStateFlow(false)
    val recents = MutableStateFlow(prefs.recents())
    val theme = MutableStateFlow(prefs.theme)
    val opened = MutableStateFlow<DocItem?>(null)
    val message = MutableStateFlow<String?>(null)

    private var job: Job? = null

    @Volatile
    private var cacheLoaded = false

    @Volatile
    private var autoChecked = false

    init {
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
        val stale = IndexCache.ageMs(getApplication<Application>()) > 3L * 24 * 60 * 60 * 1000
        if (docs.value.isEmpty() || stale) rescan()
    }

    fun rescan() {
        if (!hasAccess.value) return
        autoChecked = true
        job?.cancel()
        scanning.value = true
        job = viewModelScope.launch(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory()
            val result = FileScanner.scan(root, { docs.value = it }, { isActive })
            if (isActive) {
                val sorted = result.sortedByDescending { it.modified }
                docs.value = sorted
                IndexCache.save(getApplication<Application>(), sorted)
                scanning.value = false
            }
        }
    }

    fun open(doc: DocItem) {
        val list = (listOf(doc) + recents.value.filter { it.key != doc.key }).take(20)
        recents.value = list
        prefs.saveRecents(list)
        opened.value = doc
    }

    fun close() {
        opened.value = null
    }

    /** Adds a freshly created file (tool result) to the library list. */
    fun addFile(f: File) {
        val d = docFromFile(f) ?: return
        if (d.type == DocType.IMAGE) return
        val list = listOf(d) + docs.value.filter { it.key != d.key }
        docs.value = list
        viewModelScope.launch(Dispatchers.IO) { IndexCache.save(getApplication<Application>(), list) }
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
        return null
    }

    /** Re-reads size and date of a file after it was changed. */
    fun refreshFile(doc: DocItem) {
        val p = doc.path ?: return
        val nd = docFromFile(File(p)) ?: return
        replaceDoc(doc, nd)
    }

    fun setTheme(mode: Int) {
        theme.value = mode
        prefs.theme = mode
    }

    fun flash(text: String) {
        message.value = text
    }
}
