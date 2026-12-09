package com.afdalah.headunit.nav

import android.content.Context
import com.afdalah.headunit.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/**
 * Places navigated to in the card, most used first, shown in Where to? (kept only on the tablet, in the app's files).
 * Places whose name contains one of the private words (spa, massage, bar, …) are never kept.
 */
class PlaceHistory(context: Context) {

    @Serializable
    data class Entry(val title: String, val subtitle: String, val lat: Double, val lng: Double, val count: Int, val lastUsed: Long)

    private val file = File(context.filesDir, "place-history.json")
    private val _entries = MutableStateFlow(load())
    /** Most used first. */
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun record(title: String, subtitle: String, lat: Double, lng: Double, privateWords: List<String>) {
        if (isPrivate("$title $subtitle", privateWords)) {
            Log.d("Place history: not kept (private)")
            return
        }
        save(merge(_entries.value, title, subtitle, lat, lng, System.currentTimeMillis()))
    }

    fun remove(e: Entry) = save(_entries.value - e)

    fun clear() = save(emptyList())

    private fun save(list: List<Entry>) {
        _entries.value = list
        runCatching { file.writeText(json.encodeToString(list)) }.onFailure { Log.w("Place history: cannot save", it) }
    }

    private fun load(): List<Entry> = runCatching { rank(json.decodeFromString<List<Entry>>(file.readText())) }.getOrDefault(emptyList())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val MAX = 30
        /** The same place: within this many metres. */
        private const val SAME_M = 150.0

        /** Adds a visit: counts up a place within [SAME_M] (taking the new name), else adds it; keeps the top [MAX]. */
        internal fun merge(list: List<Entry>, title: String, subtitle: String, lat: Double, lng: Double, now: Long): List<Entry> {
            val here = LatLng(lat, lng)
            val old = list.firstOrNull { distanceM(LatLng(it.lat, it.lng), here) < SAME_M }
            val entry = Entry(title, subtitle, lat, lng, (old?.count ?: 0) + 1, now)
            return rank(list.filter { it !== old } + entry).take(MAX)
        }

        internal fun rank(list: List<Entry>) = list.sortedWith(compareByDescending<Entry> { it.count }.thenByDescending { it.lastUsed })

        /** A whole word (or phrase) of [words] appears in [text], ignoring case and punctuation. */
        fun isPrivate(text: String, words: List<String>): Boolean {
            fun norm(s: String) = " " + s.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
            val hay = norm(text)
            return words.any { w -> norm(w).takeIf { it.isNotBlank() }?.let { it in hay } == true }
        }
    }
}
