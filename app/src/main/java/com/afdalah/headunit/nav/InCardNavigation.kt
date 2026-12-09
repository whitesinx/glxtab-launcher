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
    data class Trip(
        val destination: Place, val route: Route, val progress: Progress, val guidance: NavGuidance,
        val rerouting: Boolean = false,
        /** About the route, e.g. "Avoiding ganjil-genap roads". */
        val notice: String? = null,
    )

    /** A route and what to tell the driver about it. */
    private data class Planned(val route: Route, val notice: String?, val oddEvenLeft: Boolean = false)

    private val _trip = MutableStateFlow<Trip?>(null)
    val trip: StateFlow<Trip?> = _trip.asStateFlow()

    val enabled: Boolean get() = app.configRepository.config.value.navigation.inCard

    private val voice by lazy { VoiceGuide(app) }
    private val announcer = Announcer()
    private var job: Job? = null
    private var notice: String? = null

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
                // ...or by just its house number ("8", "No.8", "12A"): then too.
                val feature = a.featureName?.takeIf { it.isNotBlank() && !HOUSE_NUMBER.matches(it.trim()) && !line.startsWith(it) }
                val title = feature ?: if (found?.size == 1) query.trim() else line.substringBefore(',')
                Place(title, line, a.latitude, a.longitude)
            }
        }.onFailure { Log.w("Geocoder failed", it) }.getOrDefault(emptyList())
    }

    /**
     * Routes from the car to [place] and starts guidance. Returns null on success, else a short reason.
     * [remember]: add it to the place history (not for Home and Work, which have their own buttons).
     */
    suspend fun navigateTo(place: Place, remember: Boolean = true): String? {
        val here = app.driving.location.value ?: return "Waiting for GPS"
        val planned = try {
            plan(here.latLng, LatLng(place.lat, place.lng), here.headingOrNull)
        } catch (e: ValhallaClient.RoutingException) {
            return e.message
        } catch (e: Exception) {
            Log.w("Routing failed", e)
            return "No network for routing"
        }
        start(place, planned, here)
        val nav = app.configRepository.config.value.navigation
        if (remember && nav.history) app.placeHistory.record(place.title, place.subtitle, place.lat, place.lng, nav.privateWords)
        if (planned.oddEvenLeft) speak("This route uses a ganjil genap road.")
        return null
    }

    /**
     * Asks Valhalla for a route with the toll preference, then, while the ganjil-genap rule applies to this car,
     * re-asks up to three times without the listed roads it used. Keeps the last route if they can't all be avoided.
     */
    private suspend fun plan(from: LatLng, to: LatLng, heading: Float?): Planned {
        val nav = app.configRepository.config.value.navigation
        var options = ValhallaClient.Options(useTolls = ValhallaClient.useTolls(nav.tolls))
        var route = ValhallaClient.route(from, to, heading, options)
        val now = java.time.LocalDateTime.now(OddEven.JAKARTA)
        if (!OddEven.restrictedDuring(now, route.timeS, nav.plateNumber, nav.oddEven)) return Planned(route, null)
        var bad = OddEven.violations(route, nav.oddEven.roads)
        if (bad.isEmpty()) return Planned(route, null)
        Log.i("Ganjil-genap: route uses ${bad.size} restricted points, rerouting around them")
        for (round in 1..3) {
            val exclude = (options.exclude + bad).take(ValhallaClient.MAX_EXCLUDE)
            if (exclude.size == options.exclude.size) break
            options = options.copy(exclude = exclude)
            route = try {
                ValhallaClient.route(from, to, heading, options)
            } catch (e: Exception) {
                Log.w("Ganjil-genap reroute $round failed", e)
                break
            }
            bad = OddEven.violations(route, nav.oddEven.roads)
            if (bad.isEmpty()) return Planned(route, "Avoiding ganjil-genap roads")
        }
        return Planned(route, "Uses a ganjil-genap road · try Google Maps", oddEvenLeft = true)
    }

    /** Ends the trip (End button, arrival, car disconnected, leaving the head unit). */
    fun stop() {
        job?.cancel()
        job = null
        _trip.value = null
        voice.stop()
        quiet = false
    }

    /**
     * Google Maps is taking this trip over: stop talking but keep the route on the card until Maps navigates,
     * so there is no gap. [quiet] false again resumes prompts (Maps didn't start).
     */
    var quiet = false
        set(value) { field = value; if (value) voice.stop() }

    private fun start(place: Place, planned: Planned, here: Location) {
        job?.cancel()
        announcer.reset()
        val route = planned.route
        notice = planned.notice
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
                val fresh = runCatching { plan(loc.latLng, LatLng(place.lat, place.lng), loc.headingOrNull) }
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
        if (text.isNullOrBlank() || quiet || !app.configRepository.config.value.navigation.voice) return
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
        _trip.value = Trip(place, route, p, guidance, notice = notice)
    }

    private val icons = HashMap<Int, ImageBitmap>()
    private fun icon(@DrawableRes id: Int): ImageBitmap? = icons.getOrPut(id) {
        val d = ContextCompat.getDrawable(app, id) ?: return null
        d.toBitmap(128, 128, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private companion object {
        const val OFF_ROUTE_M = 50.0
        val HOUSE_NUMBER = Regex("(?i)(no\\.?\\s*)?\\d+[a-z]?")
    }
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
