package com.afdalah.headunit.nav

import com.afdalah.headunit.BuildConfig
import com.afdalah.headunit.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import android.content.Context
import kotlinx.serialization.encodeToString
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Toll-road rest areas (OSM highway=services / rest_area) near the car, from the free public Overpass API
 * (the map tiles leave these out). One request per 15 km driven, at most every 2 minutes, trying a mirror when the
 * main server is busy. Everything found is kept on disk, so known rest areas still show offline or when Overpass is down.
 */
class RestAreas(context: Context, private val scope: CoroutineScope) {

    @Serializable
    data class Place(val name: String, val lat: Double, val lng: Double)

    private val cacheFile = File(context.filesDir, "rest-areas.json")
    private val _places = MutableStateFlow(load())
    val places: StateFlow<List<Place>> = _places.asStateFlow()

    private var lastAt: LatLng? = null
    private var lastTime = 0L
    private var busy = false

    fun update(lat: Double, lng: Double) {
        val here = LatLng(lat, lng)
        val moved = lastAt?.let { distanceM(it, here) } ?: Double.MAX_VALUE
        if (busy || moved < REFRESH_M || System.currentTimeMillis() - lastTime < MIN_INTERVAL_MS) return
        busy = true
        lastTime = System.currentTimeMillis()
        scope.launch {
            val found = runCatching { withContext(Dispatchers.IO) { fetch(here) } }
                .onFailure { Log.w("Rest areas: Overpass request failed", it) }.getOrNull()
            if (found != null) {
                // Merge with what's known (same place = within ~100 m), newest name wins.
                val merged = (found + _places.value).distinctBy { "%.3f,%.3f".format(java.util.Locale.US, it.lat, it.lng) }
                _places.value = merged
                withContext(Dispatchers.IO) { runCatching { cacheFile.writeText(json.encodeToString(merged)) } }
                lastAt = here
                Log.d("Rest areas: ${found.size} within ${RADIUS_M / 1000} km")
            }
            busy = false
        }
    }

    private fun load(): List<Place> =
        runCatching { json.decodeFromString<List<Place>>(cacheFile.readText()) }.getOrDefault(emptyList())

    private fun fetch(at: LatLng): List<Place> {
        var last: Exception? = null
        for (endpoint in ENDPOINTS) {
            try { return fetch(endpoint, at) } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("no Overpass endpoint")
    }

    private fun fetch(endpoint: String, at: LatLng): List<Place> {
        val q = """[out:json][timeout:20];(nwr["highway"~"^(services|rest_area)$"](around:$RADIUS_M,${at.lat},${at.lng}););out center tags 200;"""
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 25_000
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", "HeadUnit/${BuildConfig.VERSION_NAME} (personal car launcher)")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
            if (conn.responseCode != 200) error("Overpass ${conn.responseCode} at $endpoint")
            return parse(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
        )
        private const val RADIUS_M = 40_000
        private const val REFRESH_M = 15_000.0
        private const val MIN_INTERVAL_MS = 120_000L
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parse(text: String): List<Place> = json.decodeFromString<Body>(text).elements.mapNotNull { e ->
            val lat = e.lat ?: e.center?.lat ?: return@mapNotNull null
            val lng = e.lon ?: e.center?.lon ?: return@mapNotNull null
            val name = e.tags["name"] ?: e.tags["name:id"] ?: e.tags["ref"]?.let { "Rest Area $it" } ?: "Rest Area"
            Place(name, lat, lng)
        }

        @Serializable private class Body(val elements: List<Element> = emptyList())
        @Serializable private class Element(val lat: Double? = null, val lon: Double? = null, val center: Center? = null, val tags: Map<String, String> = emptyMap())
        @Serializable private class Center(val lat: Double, val lon: Double)
    }
}
