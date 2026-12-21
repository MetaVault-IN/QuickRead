package org.quickread

/** Lets any screen add a line to the App logs. */
object AppLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun add(message: String) {
        sink?.invoke(message)
    }
}
