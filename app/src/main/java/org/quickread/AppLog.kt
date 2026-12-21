package org.quickread

/** Lets any screen add a line to the App logs. Errors start with "ERROR" and are shown in red. */
object AppLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun add(message: String) {
        sink?.invoke(message)
    }

    /** Short description of a problem: what happened and where. */
    fun describe(t: Throwable): String {
        val top = t.stackTrace.firstOrNull { it.className.startsWith("org.quickread") }
            ?: t.stackTrace.firstOrNull()
        val where = if (top != null) " @ " + top.fileName + ":" + top.lineNumber else ""
        return t.javaClass.simpleName + ": " + (t.message ?: "no details") + where
    }

    fun error(where: String, t: Throwable) {
        add("ERROR [" + where + "] " + describe(t))
    }

    fun error(where: String, message: String) {
        add("ERROR [" + where + "] " + message)
    }
}
