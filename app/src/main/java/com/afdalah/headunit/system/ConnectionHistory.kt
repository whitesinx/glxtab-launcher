package com.afdalah.headunit.system

import android.content.Context
import com.afdalah.headunit.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Wi-Fi networks or Bluetooth devices the tablet has been connected to, most used first (minutes connected, then
 * times joined), so the Wi-Fi and Bluetooth buttons know what to join. Kept only on the tablet, in [fileName] in
 * the app's files. Only names seen connected are listed: Android has them saved (Wi-Fi) or paired (Bluetooth).
 */
class ConnectionHistory(context: Context, fileName: String) {

    @Serializable
    data class Entry(val ssid: String, val minutes: Int, val joins: Int, val lastUsed: Long)
    // (ssid: the network or device name; the field keeps its name so saved Wi-Fi history still loads.)

    private val file = File(context.filesDir, fileName)
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    /** Counts a join on each new network and a minute for every minute connected. Runs for the app's lifetime. */
    suspend fun track(connected: kotlinx.coroutines.flow.Flow<String?>) {
        connected.distinctUntilChanged().collectLatest { ssid ->
            if (ssid == null) return@collectLatest
            save(add(_entries.value, ssid, minutes = 0, joins = 1, now = System.currentTimeMillis()))
            while (true) {
                delay(60_000)
                save(add(_entries.value, ssid, minutes = 1, joins = 0, now = System.currentTimeMillis()))
            }
        }
    }

    private fun save(list: List<Entry>) {
        _entries.value = list
        runCatching { file.writeText(json.encodeToString(list)) }.onFailure { Log.w("Connection history: cannot save", it) }
    }

    private fun load(): List<Entry> = runCatching { rank(json.decodeFromString<List<Entry>>(file.readText())) }.getOrDefault(emptyList())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val MAX = 20

        internal fun add(list: List<Entry>, ssid: String, minutes: Int, joins: Int, now: Long): List<Entry> {
            val old = list.firstOrNull { it.ssid == ssid }
            val e = Entry(ssid, (old?.minutes ?: 0) + minutes, (old?.joins ?: 0) + joins, now)
            return rank(list.filter { it.ssid != ssid } + e).take(MAX)
        }

        /** Most used first: minutes connected, then joins, then most recent. */
        internal fun rank(list: List<Entry>) =
            list.sortedWith(compareByDescending<Entry> { it.minutes }.thenByDescending { it.joins }.thenByDescending { it.lastUsed })
    }
}
