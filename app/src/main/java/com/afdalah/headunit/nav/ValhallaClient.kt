package com.afdalah.headunit.nav

import com.afdalah.headunit.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Car routes from the free public Valhalla server run by FOSSGIS (OpenStreetMap data, no key, no live traffic).
 * Their terms allow at most one request per second; a trip makes one request, plus one per reroute.
 */
object ValhallaClient {

    private const val ENDPOINT = "https://valhalla1.openstreetmap.de/route"
    private val json = Json { ignoreUnknownKeys = true }
    private val gate = Mutex()
    private var lastRequestAt = 0L

    class RoutingException(message: String) : Exception(message)

    /**
     * [useTolls]: 0 avoids toll roads where it can, 0.5 is neutral, 1 prefers them.
     * [exclude]: points on roads the route must not use (Valhalla drops the road each point lies on; at most 50).
     */
    data class Options(val useTolls: Double = 0.5, val exclude: List<LatLng> = emptyList())

    const val MAX_EXCLUDE = 50

    /** [heading]: the car's direction of travel in degrees, so a reroute doesn't start with a U-turn. */
    suspend fun route(from: LatLng, to: LatLng, heading: Float? = null, options: Options = Options()): Route = gate.withLock {
        val wait = 1_100 - (System.currentTimeMillis() - lastRequestAt)
        if (wait > 0) delay(wait)
        lastRequestAt = System.currentTimeMillis()
        withContext(Dispatchers.IO) { parse(post(body(from, to, heading, options))) }
    }

    /** "prefer" / "avoid" / anything else (neutral) -> Valhalla's use_tolls. */
    fun useTolls(setting: String): Double = when (setting.lowercase()) {
        "prefer" -> 1.0
        "avoid" -> 0.0
        else -> 0.5
    }

    private fun body(from: LatLng, to: LatLng, heading: Float?, options: Options) = buildJsonObject {
        putJsonArray("locations") {
            addJsonObject {
                put("lat", from.lat); put("lon", from.lng)
                if (heading != null) { put("heading", heading.toInt()); put("heading_tolerance", 45) }
            }
            addJsonObject { put("lat", to.lat); put("lon", to.lng) }
        }
        put("costing", "auto")
        putJsonObject("costing_options") { putJsonObject("auto") { put("use_tolls", options.useTolls) } }
        if (options.exclude.isNotEmpty()) putJsonArray("exclude_locations") {
            options.exclude.take(MAX_EXCLUDE).forEach { p -> addJsonObject { put("lat", p.lat); put("lon", p.lng) } }
        }
        putJsonObject("directions_options") { put("units", "kilometers"); put("language", "en-US") }
    }.toString()

    private fun post(body: String): String {
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "HeadUnit/${BuildConfig.VERSION_NAME} (personal car launcher)")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { json.decodeFromString<ErrorBody>(text).errorMessage }.getOrNull()
                throw RoutingException(if (code == 400 && msg != null) msg else "Routing server error $code")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(text: String): Route {
        val trip = json.decodeFromString<RouteBody>(text).trip
        val leg = trip.legs.firstOrNull() ?: throw RoutingException("No route found")
        val maneuvers = leg.maneuvers.map {
            Maneuver(it.type, it.instruction, it.alert, it.pre, it.begin, it.end, it.streets, it.toll)
        }
        return Route(decodePolyline6(leg.shape), maneuvers, trip.summary.time)
    }

    @Serializable private class ErrorBody(@SerialName("error") val errorMessage: String? = null)
    @Serializable private class RouteBody(val trip: Trip)
    @Serializable private class Trip(val legs: List<Leg>, val summary: Summary)
    @Serializable private class Summary(val time: Double = 0.0)
    @Serializable private class Leg(val shape: String, val maneuvers: List<ManeuverBody>)
    @Serializable private class ManeuverBody(
        val type: Int = 0,
        val instruction: String = "",
        @SerialName("verbal_transition_alert_instruction") val alert: String? = null,
        @SerialName("verbal_pre_transition_instruction") val pre: String? = null,
        @SerialName("begin_shape_index") val begin: Int = 0,
        @SerialName("end_shape_index") val end: Int = 0,
        @SerialName("street_names") val streets: List<String> = emptyList(),
        val toll: Boolean = false,
    )
}
