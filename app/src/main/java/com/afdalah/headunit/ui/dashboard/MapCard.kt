package com.afdalah.headunit.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import com.afdalah.headunit.ui.theme.HuMotion
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.R
import com.afdalah.headunit.app
import com.afdalah.headunit.data.Destination
import com.afdalah.headunit.nav.InCardNavigation
import com.afdalah.headunit.notifications.NavGuidance
import com.afdalah.headunit.system.GoogleMapsWindow
import com.afdalah.headunit.system.SystemActions
import com.afdalah.headunit.ui.HeadUnitActions
import com.afdalah.headunit.ui.components.GlassPanel
import com.afdalah.headunit.ui.components.HuIcon
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.ui.theme.HuDimens
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import kotlin.math.roundToInt

/**
 * Live map ([NavMap]: MapLibre + OpenFreeMap) with in-card turn-by-turn. It isn't draggable: tapping it opens
 * search when parked. While the Google Maps app navigates (e.g. started by Gemini) it is placed over this card.
 */
@Composable
fun MapCard(moving: Boolean, actions: HeadUnitActions, modifier: Modifier) {
    val context = LocalContext.current
    val app = context.app
    val location by app.driving.location.collectAsStateWithLifecycle()
    val guidance by app.notificationHub.guidance.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val trip by app.inCardNav.trip.collectAsStateWithLifecycle()
    val topPlaces by app.placeHistory.entries.collectAsStateWithLifecycle()
    val c = HuTheme.colors
    val dark = c.isDark
    val scope = rememberCoroutineScope()
    // In-card navigation: the search panel, and "finding a route" while Valhalla answers.
    var searching by remember { mutableStateOf(false) }
    var routing by remember { mutableStateOf(false) }
    LaunchedEffect(moving) { if (moving) searching = false }
    val goTo: (InCardNavigation.Place) -> Unit = { place ->
        if (!routing) {
            routing = true
            scope.launch {
                app.inCardNav.navigateTo(place)?.let { actions.showHint(it) }
                routing = false
                searching = false
            }
        }
    }
    // A station tapped on the map: one tap to go, even while driving (no typing). Not added to the top places.
    val goToStation: (InCardNavigation.Place) -> Unit = { place ->
        if (!routing) {
            routing = true
            scope.launch {
                app.inCardNav.navigateTo(place, remember = false)?.let { actions.showHint(it) }
                routing = false
            }
        }
    }
    val goToDestination: (Destination) -> Unit = { dest ->
        if (!routing) scope.launch {
            routing = true
            val place = app.inCardNav.search(dest.address, max = 1).firstOrNull()?.copy(title = dest.label)
            if (place == null) {
                routing = false
                actions.showHint("Can't find ${dest.label}: check its address in Settings")
            } else {
                app.inCardNav.navigateTo(place, remember = false)?.let { actions.showHint(it) }
                routing = false
            }
        }
    }

    // While Google Maps navigates it is shown as a window placed exactly over this card (screen px).
    val view = LocalView.current
    var cardBounds by remember { mutableStateOf<Rect?>(null) }
    val navigating = guidance != null
    val mapsInCard = config.navigation.mapsInCard
    val showMapsInCard: () -> Boolean = {
        val b = cardBounds
        (b != null && SystemActions.openMapsInBounds(context, b)).also { if (it) GoogleMapsWindow.opened() }
    }
    LaunchedEffect(navigating, cardBounds, mapsInCard) {
        if (navigating && mapsInCard) {
            kotlinx.coroutines.delay(300) // Let the card settle first (the dashboard animates its layout).
            showMapsInCard()
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> {
                    // Back on the dashboard (e.g. after HOME): put Maps back into the card.
                    if (app.notificationHub.guidance.value != null && app.configRepository.config.value.navigation.mapsInCard) showMapsInCard()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val guiding = trip != null
    // Hand the in-card trip to Google Maps (live traffic). The in-card route stays on the card, silent, until Maps
    // reports navigation (its notification); then the in-card trip ends and Maps' window takes the card. If Maps
    // hasn't started within 20 s, the in-card trip carries on.
    var handingOff by remember { mutableStateOf(false) }
    val switchToGoogleMaps: () -> Unit = {
        val d = trip?.destination
        if (d != null && !handingOff) {
            val bounds = if (mapsInCard) cardBounds else null
            if (SystemActions.navigateWithGoogleMaps(context, d.lat, d.lng, bounds)) {
                handingOff = true
                app.inCardNav.quiet = true
                GoogleMapsWindow.opened()
                // An old Maps pop-up keeps its old size: if it doesn't fill the card, close it and start again.
                if (bounds != null) scope.launch {
                    GoogleMapsWindow.fitToCard(bounds) { SystemActions.navigateWithGoogleMaps(context, d.lat, d.lng, bounds) }
                }
            } else {
                actions.showHint("Install Google Maps")
            }
        }
    }
    LaunchedEffect(handingOff, guidance != null, trip == null) {
        when {
            !handingOff -> Unit
            trip == null -> handingOff = false // Ended meanwhile (End, arrival).
            guidance != null -> {
                app.inCardNav.stop()
                handingOff = false
            }
            else -> {
                delay(20_000)
                handingOff = false
                app.inCardNav.quiet = false
                actions.showHint("Google Maps didn't start navigating")
            }
        }
    }

    val openMaps: () -> Unit = {
        val g = guidance
        if (guiding) {
            Unit // In-card trip: the map already shows it.
        } else if (g == null && app.inCardNav.enabled) {
            if (moving) actions.showHint("Search is available when parked") else searching = true
        } else if (g != null && mapsInCard && showMapsInCard()) {
            Unit
        } else if (g?.contentIntent != null) {
            runCatching { g.contentIntent.send() }
        } else if (!SystemActions.openMaps(context)) {
            actions.showHint("Install Google Maps")
        }
    }

    val measured = modifier.onGloballyPositioned { coords ->
        val r = coords.boundsInWindow()
        val origin = IntArray(2).also { view.getLocationOnScreen(it) }
        val next = Rect(
            origin[0] + r.left.roundToInt(), origin[1] + r.top.roundToInt(),
            origin[0] + r.right.roundToInt(), origin[1] + r.bottom.roundToInt(),
        )
        if (next != cardBounds && next.width() > 0) cardBounds = next
    }
    if (navigating && mapsInCard && !guiding) {
        // Google Maps' own window fills this slot. Draw only the page background (no panel, border or map),
        // so nothing of ours shows around it; a tap here brings Maps back if it was moved or closed.
        Box(
            measured.clip(HuShapes.card).background(if (c.isDark) GoogleMapsNavy else GoogleMapsDay)
                .huClickable(label = "Show Google Maps") { showMapsInCard() },
        )
        return
    }
    GlassPanel(measured) {
        // Taps: an SPBU shows its prices, anywhere else opens search (or Google Maps).
        NavMap(guiding = guiding, moving = moving, onTap = openMaps, onNavigate = goToStation, modifier = Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            val t = trip
            val g = t?.guidance ?: guidance
            val reduce = HuTheme.reduceMotion
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Search row, turn-by-turn or rerouting: each change cross-fades.
                val topKind = when { t?.rerouting == true -> 0; g != null -> 1; else -> 2 }
                AnimatedContent(topKind, transitionSpec = { HuMotion.swap(reduce) }, label = "mapTop") { k ->
                when {
                    k == 0 -> MapChip(R.drawable.ic_refresh_cw, "Rerouting…") {}
                    k == 1 && g != null -> GuidanceChip(g, openMaps)
                    else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MapChip(R.drawable.ic_search, if (routing) "Finding route…" else "Where to?", onClick = openMaps)
                        // Beside it, the 2 most used destinations: one tap to go (also while driving: no typing).
                        if (app.inCardNav.enabled && !routing && config.navigation.history) {
                            topPlaces.take(2).forEach { e ->
                                TopPlaceChip(e.title, Modifier.weight(1f, fill = false)) {
                                    goTo(InCardNavigation.Place(e.title, e.subtitle, e.lat, e.lng))
                                }
                            }
                        }
                    }
                }
                }
                // Weather (here: when rain starts or stops; on a trip: at the destination on arrival) and air quality.
                WeatherPillView(t, Modifier.align(Alignment.End))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            t?.notice?.let { notice ->
                Row(
                    Modifier.clip(HuShapes.pill).background(c.background.copy(alpha = 0.88f))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HuIcon(R.drawable.ic_triangle_alert, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
                    HuText(notice, HuTheme.type.callout, maxLines = 1)
                }
            }
            AnimatedContent(t != null, transitionSpec = { HuMotion.swap(reduce) }, label = "mapBottom") { onTrip ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HuDimens.targetSpacing)) {
                val nav = config.navigation
                if (onTrip && t != null) {
                    MapChip(R.drawable.ic_x, "End") { app.inCardNav.stop() }
                    MapChip(R.drawable.ic_navigation, if (handingOff) "Opening Google Maps…" else "Google Maps", onClick = switchToGoogleMaps)
                    // Plain text, not another pill; a soft shadow in the background colour keeps it legible on the map.
                    HuText(
                        t.guidance.eta,
                        HuTheme.type.headline.copy(
                            shadow = androidx.compose.ui.graphics.Shadow(c.background.copy(alpha = 0.9f), blurRadius = 12f),
                        ),
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.CenterVertically).padding(horizontal = 8.dp),
                    )
                } else {
                    listOf(R.drawable.ic_house to nav.home, R.drawable.ic_briefcase to nav.work)
                        .filter { it.second.isConfigured }
                        .forEach { (icon, dest) ->
                            if (app.inCardNav.enabled) MapChip(icon, dest.label) { goToDestination(dest) }
                            else DestinationChip(icon, dest, nav.preferredApp, actions)
                        }
                }
            }
            }
            }
        }
        AnimatedVisibility(searching, enter = HuMotion.enterPop(HuTheme.reduceMotion), exit = HuMotion.exitPop(HuTheme.reduceMotion)) {
            PlaceSearch(busy = routing, onPick = goTo, onClose = { searching = false })
        }
    }
}

@Composable
private fun GuidanceChip(g: NavGuidance, onClick: () -> Unit) {
    val c = HuTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(HuShapes.button)
            .background(c.background.copy(alpha = 0.9f))
            .border(1.dp, c.glassBorder, HuShapes.button)
            .huClickable(label = "Navigation: ${g.title} ${g.text}", onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (g.maneuver != null) {
            Image(g.maneuver, null, Modifier.size(64.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c.labelPrimary))
        } else {
            HuIcon(R.drawable.ic_navigation, null, size = 48.dp, tint = c.labelPrimary)
        }
        Column(Modifier.weight(1f)) {
            HuText(g.title, HuTheme.type.title2, maxLines = 1)
            if (g.text.isNotBlank()) HuText(g.text, HuTheme.type.body, color = c.labelSecondary, maxLines = 1)
        }
    }
}

@Composable
internal fun MapChip(icon: Int, label: String, onClick: () -> Unit) {
    val c = HuTheme.colors
    Row(
        Modifier
            .height(HuDimens.minTarget)
            .clip(HuShapes.pill)
            .background(c.background.copy(alpha = 0.88f))
            .border(1.dp, c.glassBorder, HuShapes.pill)
            .huClickable(label = label, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HuIcon(icon, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
        HuText(label, HuTheme.type.headline, maxLines = 1)
    }
}

@Composable
private fun DestinationChip(icon: Int, dest: Destination, preferredApp: String, actions: HeadUnitActions) {
    val context = LocalContext.current
    MapChip(icon, dest.label) {
        if (!SystemActions.navigateTo(context, dest, preferredApp)) actions.showHint("Install Google Maps or Waze")
    }
}

/** Base colours of Google Maps' navigation map (sampled on the device), so the slot blends into its window. */
private val GoogleMapsNavy = Color(0xFF264057)
private val GoogleMapsDay = Color(0xFFE9EDF1)


/** A top place beside Where to?: shares the row, long names cut. */
@Composable
private fun TopPlaceChip(title: String, modifier: Modifier, onClick: () -> Unit) {
    val c = HuTheme.colors
    Row(
        modifier
            .widthIn(max = 280.dp)
            .height(HuDimens.minTarget)
            .clip(HuShapes.pill)
            .background(c.background.copy(alpha = 0.82f))
            .border(1.dp, c.glassBorder, HuShapes.pill)
            .huClickable(label = "Navigate to $title", onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HuIcon(R.drawable.ic_history, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
        HuText(title, HuTheme.type.callout, maxLines = 1)
    }
}

/** Icon and a short time over the map's top-right; a tap shows one line of detail for 6 s. */
@Composable
private fun WeatherPillView(trip: InCardNavigation.Trip?, modifier: Modifier) {
    val app = LocalContext.current.app
    val c = HuTheme.colors
    val forecast by app.weather.forecast.collectAsStateWithLifecycle()
    // The destination's forecast, looked up once per trip.
    val dest = trip?.destination
    var destForecast by remember(dest) { mutableStateOf<com.afdalah.headunit.weather.WeatherRepository.Forecast?>(null) }
    LaunchedEffect(dest) { if (dest != null) destForecast = app.weather.forecastAt(dest.lat, dest.lng) }
    // Re-evaluated every minute ("in 40 min" counts down).
    var minute by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); minute++ } }
    val now = remember(minute, forecast) { java.time.LocalDateTime.now() }
    val pill = remember(now, forecast, destForecast, trip?.progress?.remainingS?.let { (it / 60).toInt() }) {
        val df = destForecast
        if (trip != null && df != null) {
            // The same clock and rounding as the trip's ETA ("… · 01:32").
            com.afdalah.headunit.weather.WeatherOutlook.atArrival(
                java.time.LocalDateTime.now().plusSeconds(trip.progress.remainingS.toLong()).withSecond(0).withNano(0),
                df.hours, trip.destination.title,
            )
        } else {
            forecast?.let { com.afdalah.headunit.weather.WeatherOutlook.here(now, it.currentCode, it.tempC, it.hours) }
        }
    }
    val aqi = app.weather.aqi.collectAsStateWithLifecycle().value
    if (pill == null && aqi == null) return
    var detail by remember { mutableStateOf(false) }
    LaunchedEffect(detail) { if (detail) { kotlinx.coroutines.delay(6_000); detail = false } }
    val reduce = HuTheme.reduceMotion
    Row(
        modifier
            .animateContentSize(HuMotion.spring(HuTheme.reduceMotion)) // Short ↔ detail text resizes smoothly.
            .widthIn(max = 520.dp)
            .height(HuDimens.minTarget)
            .clip(HuShapes.pill)
            .background(c.background.copy(alpha = 0.88f))
            .border(1.dp, c.glassBorder, HuShapes.pill)
            .huClickable(label = listOfNotNull(pill?.detail, aqi?.let { "Air quality $it, ${aqiLevel(it).first}" }).joinToString(". ")) {
                detail = !detail
            }
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (pill != null) {
            HuIcon(weatherIcon(pill), null, size = HuDimens.iconSmall, tint = c.labelPrimary)
            val text = if (detail) pill.detail else pill.short
            if (text != null) {
                AnimatedContent(text, Modifier.weight(1f, fill = false), transitionSpec = { HuMotion.swap(reduce) }, label = "weatherText") {
                    HuText(it, HuTheme.type.callout, maxLines = 1)
                }
            }
        }
        // Air quality as the pill's second half; colour only when it matters (orange/red bands).
        if (aqi != null) {
            if (pill != null) Box(Modifier.width(1.dp).height(24.dp).background(c.glassBorder))
            val tint = when (aqiLevel(aqi).second) { 0, 1 -> c.labelSecondary; 2 -> c.orange; else -> c.red }
            HuText("AQI $aqi", HuTheme.type.callout, color = tint, maxLines = 1)
        }
    }
}

private fun weatherIcon(p: com.afdalah.headunit.weather.WeatherPill): Int = when (p.kind) {
    com.afdalah.headunit.weather.WeatherPill.Kind.CLEAR -> if (p.day) R.drawable.ic_sun else R.drawable.ic_moon
    com.afdalah.headunit.weather.WeatherPill.Kind.PARTLY -> if (p.day) R.drawable.ic_cloud_sun else R.drawable.ic_cloud_moon
    com.afdalah.headunit.weather.WeatherPill.Kind.CLOUDY -> R.drawable.ic_cloud
    com.afdalah.headunit.weather.WeatherPill.Kind.FOG -> R.drawable.ic_cloud_fog
    com.afdalah.headunit.weather.WeatherPill.Kind.DRIZZLE -> R.drawable.ic_cloud_drizzle
    com.afdalah.headunit.weather.WeatherPill.Kind.RAIN -> R.drawable.ic_cloud_rain
    com.afdalah.headunit.weather.WeatherPill.Kind.STORM -> R.drawable.ic_cloud_lightning
}
