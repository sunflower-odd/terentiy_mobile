package ru.terentiy.mobile.domain

/** Область локальной истории событий. Адрес хранится в каноническом виде. */
data class EventHistoryKey(val server: String, val household: String) {
    internal val storageKey: String get() = "${server.length}:$server$household"

    companion object {
        val Demo = EventHistoryKey("", "")
    }
}
