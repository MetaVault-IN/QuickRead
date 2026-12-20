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
    val favorites = MutableStateFlow(prefs.favorites())
    val logs = MutableStateFlow(prefs.logs())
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

    fun addLog(message: String) {
        val l = (listOf(System.currentTimeMillis() to message) + logs.value).take(100)
        logs.value = l
        prefs.saveLogs(l)
    }

    fun clearLogs() {
        logs.value = emptyList()
        prefs.saveLogs(emptyList())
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
        if (!s.add(doc.key)) s.remove(doc.key)
        favorites.value = s
        prefs.saveFavorites(s)
    }

    fun setTheme(mode: Int) {
        addLog("Changed theme to " + listOf("System", "Light", "Dark").getOrElse(mode) { "System" })
        theme.value = mode
        prefs.theme = mode
    }

    fun flash(text: String) {
        message.value = text
    }
}
