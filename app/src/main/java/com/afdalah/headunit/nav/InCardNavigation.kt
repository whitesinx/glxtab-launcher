package com.afdalah.headunit.nav

import android.graphics.Bitmap
import android.location.Geocoder
import android.location.Location
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import com.afdalah.headunit.R
import com.afdalah.headunit.notifications.NavGuidance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turn-by-turn navigation inside the dashboard's map card, free and keyless: routes from the public Valhalla server
 * (OpenStreetMap data, no live traffic), places from the platform geocoder, prompts via text-to-speech.
 * The Google Maps app is not involved.
 */
class InCardNavigation(private val app: HeadUnitApp) {

    /** A place found by [search]. */
    data class Place(val title: String, val subtitle: String, val lat: Double, val lng: Double)

    /** The active trip: route for the map, live progress and what the guidance chip shows. */
    data class Trip(val destination: Place, val route: Route, val progress: Progress, val guidance: NavGuidance, val rerouting: Boolean = false)

    private val _trip = MutableStateFlow<Trip?>(null)
    val trip: StateFlow<Trip?> = _trip.asStateFlow()

    val enabled: Boolean get() = app.configRepository.config.value.navigation.inCard

    private val voice by lazy { VoiceGuide(app) }
    private val announcer = Announcer()
    private var job: Job? = null

    /** Address or place name -> up to [max] matches, preferring ones near the car. */
    suspend fun search(query: String, max: Int = 5): List<Place> = withContext(Dispatchers.IO) {
        if (query.isBlank() || !Geocoder.isPresent()) return@withContext emptyList()
        val loc = app.driving.location.value
        runCatching {
            val geocoder = Geocoder(app)
            @Suppress("DEPRECATION")
            val found = loc?.let {
                // About ±1.5° (≈160 km) around the car first, then anywhere.
                geocoder.getFromLocationName(query, max, it.latitude - 1.5, it.longitude - 1.5, it.latitude + 1.5, it.longitude + 1.5)
            }?.takeIf { it.isNotEmpty() } ?: @Suppress("DEPRECATION") geocoder.getFromLocationName(query, max)
            found.orEmpty().map { a ->
                val line = a.getAddressLine(0).orEmpty()
                // The geocoder often names a place by its street address; then the typed name reads better.
                val feature = a.featureName?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) && !line.startsWith(it) }
                val title = feature ?: if (found?.size == 1) query.trim() else line.substringBefore(',')
                Place(title, line, a.latitude, a.longitude)
            }
        }.onFailure { Log.w("Geocoder failed", it) }.getOrDefault(emptyList())
    }

    /** Routes from the car to [place] and starts guidance. Returns null on success, else a short reason. */
    suspend fun navigateTo(place: Place): String? {
        val here = app.driving.location.value ?: return "Waiting for GPS"
        val route = try {
            ValhallaClient.route(here.latLng, LatLng(place.lat, place.lng), here.headingOrNull)
        } catch (e: ValhallaClient.RoutingException) {
            return e.message
        } catch (e: Exception) {
            Log.w("Routing failed", e)
            return "No network for routing"
        }
        start(place, route, here)
        return null
    }

    /** Ends the trip (End button, arrival, car disconnected, leaving the head unit). */
    fun stop() {
        job?.cancel()
        job = null
        _trip.value = null
        voice.stop()
    }

    private fun start(place: Place, route: Route, here: Location) {
        job?.cancel()
        announcer.reset()
        val tracker = RouteTracker(route)
        publish(place, route, tracker.update(here.latLng))
        Log.i("In-card navigation to ${place.title}: ${shownDistance(route.lengthM)}, ${route.maneuvers.size} steps")
        speak(route.maneuvers.firstOrNull()?.pre)
        job = app.scope.launch { follow(place, route, tracker) }
    }

    private suspend fun follow(place: Place, route: Route, tracker: RouteTracker) {
        var offCount = 0
        app.driving.location.filterNotNull().collect { loc ->
            val p = tracker.update(loc.latLng)
            if (p.arrived) {
                speak(route.maneuvers.lastOrNull()?.instruction ?: "You have arrived.")
                Log.i("Arrived at ${place.title}")
                job = null
                _trip.value = null
                return@collect stopCollecting()
            }
            // Off the route for a few good fixes in a row: ask for a new route from here.
            offCount = if (p.offRouteM > OFF_ROUTE_M && loc.accuracy < 40f) offCount + 1 else 0
            if (offCount >= 4) {
                offCount = 0
                _trip.value = _trip.value?.copy(rerouting = true)
                val fresh = runCatching { ValhallaClient.route(loc.latLng, LatLng(place.lat, place.lng), loc.headingOrNull) }
                    .onFailure { Log.w("Reroute failed", it) }.getOrNull()
                if (fresh != null) {
                    speak("Rerouting.")
                    start(place, fresh, loc)
                    return@collect stopCollecting()
                }
                _trip.value = _trip.value?.copy(rerouting = false)
                return@collect
            }
            publish(place, route, p)
            announcer.next(route, p, loc.speed.toDouble())?.let(::speak)
        }
    }

    /** Ends this collector; the trip has finished or [start] launched a new one. */
    private fun stopCollecting(): Nothing = throw kotlinx.coroutines.CancellationException("trip ended")

    private fun speak(text: String?) {
        if (text.isNullOrBlank() || !app.configRepository.config.value.navigation.voice) return
        voice.speak(text)
    }

    private fun publish(place: Place, route: Route, p: Progress) {
        val m = route.maneuvers.getOrNull(p.next)
        val min = ((p.remainingS + 59) / 60).toInt()
        val time = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
        val arrive = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(System.currentTimeMillis() + (p.remainingS * 1000).toLong()))
        val guidance = NavGuidance(
            title = shownDistance(p.toNextM),
            text = m?.instruction?.removeSuffix(".") ?: place.title,
            eta = "$time · ${shownDistance(p.remainingM)} · $arrive",
            maneuver = m?.let { icon(ManeuverIcons.forType(it.type)) },
            contentIntent = null,
        )
        _trip.value = Trip(place, route, p, guidance)
    }

    private val icons = HashMap<Int, ImageBitmap>()
    private fun icon(@DrawableRes id: Int): ImageBitmap? = icons.getOrPut(id) {
        val d = ContextCompat.getDrawable(app, id) ?: return null
        d.toBitmap(128, 128, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private companion object { const val OFF_ROUTE_M = 50.0 }
}

private val Location.latLng get() = LatLng(latitude, longitude)
private val Location.headingOrNull: Float? get() = if (hasBearing() && speed > 2f) bearing else null

/** Valhalla maneuver type -> arrow. Indonesia drives on the left, so roundabouts turn clockwise. */
object ManeuverIcons {
    @DrawableRes
    fun forType(type: Int): Int = when (type) {
        4, 5, 6 -> R.drawable.ic_flag
        9, 18, 20, 23 -> R.drawable.ic_arrow_up_right
        16, 19, 21, 24 -> R.drawable.ic_arrow_up_left
        10, 11 -> R.drawable.ic_corner_up_right
        14, 15 -> R.drawable.ic_corner_up_left
        12, 13 -> R.drawable.ic_undo_2
        26, 27 -> R.drawable.ic_rotate_cw
        25, 37, 38 -> R.drawable.ic_merge
        else -> R.drawable.ic_arrow_up
    }
}
