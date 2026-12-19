package org.glassreader

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    val docs = MutableStateFlow<List<DocItem>>(emptyList())
    val scanning = MutableStateFlow(false)
    val hasAccess = MutableStateFlow(false)
    val recents = MutableStateFlow(prefs.recents())
    val favorites = MutableStateFlow(prefs.favorites())
    val theme = MutableStateFlow(prefs.theme)
    val opened = MutableStateFlow<DocItem?>(null)
    val message = MutableStateFlow<String?>(null)

    private var job: Job? = null
    private var scannedOnce = false

    fun setAccess(ok: Boolean) {
        hasAccess.value = ok
        if (ok && !scannedOnce) rescan()
    }

    fun rescan() {
        if (!hasAccess.value) return
        scannedOnce = true
        job?.cancel()
        scanning.value = true
        job = viewModelScope.launch(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory()
            val result = FileScanner.scan(root, { docs.value = it }, { isActive })
            if (isActive) {
                docs.value = result.sortedByDescending { it.modified }
                scanning.value = false
            }
        }
    }

    fun open(doc: DocItem) {
        val list = (listOf(doc) + recents.value.filter { it.key != doc.key }).take(40)
        recents.value = list
        prefs.saveRecents(list)
        opened.value = doc
    }

    fun close() {
        opened.value = null
    }

    fun toggleFavorite(doc: DocItem) {
        val s = favorites.value.toMutableSet()
        if (!s.add(doc.key)) s.remove(doc.key)
        favorites.value = s
        prefs.saveFavorites(s)
    }

    fun setTheme(mode: Int) {
        theme.value = mode
        prefs.theme = mode
    }

    fun flash(text: String) {
        message.value = text
    }
}
