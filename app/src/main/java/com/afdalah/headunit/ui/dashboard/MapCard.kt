package com.afdalah.headunit.ui.dashboard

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
        if (navigating && mapsInCard) showMapsInCard()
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
            if (SystemActions.navigateWithGoogleMaps(context, d.lat, d.lng, if (mapsInCard) cardBounds else null)) {
                handingOff = true
                app.inCardNav.quiet = true
                GoogleMapsWindow.opened()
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
        NavMap(guiding = guiding, moving = moving, onTap = openMaps, modifier = Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            val t = trip
            val g = t?.guidance ?: guidance
            when {
                t?.rerouting == true -> MapChip(R.drawable.ic_refresh_cw, "Rerouting…") {}
                g != null -> GuidanceChip(g, openMaps)
                else -> MapChip(R.drawable.ic_search, if (routing) "Finding route…" else "Where to?", onClick = openMaps)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            t?.notice?.let { notice ->
                Row(
                    Modifier.clip(HuShapes.pill).background(c.background.copy(alpha = 0.88f))
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HuIcon(R.drawable.ic_triangle_alert, null, size = HuDimens.iconSmall, tint = c.accent)
                    HuText(notice, HuTheme.type.callout, maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HuDimens.targetSpacing)) {
                val nav = config.navigation
                if (t != null) {
                    MapChip(R.drawable.ic_x, "End") { app.inCardNav.stop() }
                    MapChip(R.drawable.ic_navigation, if (handingOff) "Opening Google Maps…" else "Google Maps", onClick = switchToGoogleMaps)
                    HuText(t.guidance.eta, HuTheme.type.headline, maxLines = 1,
                        modifier = Modifier.align(Alignment.CenterVertically).clip(HuShapes.pill)
                            .background(c.background.copy(alpha = 0.88f)).padding(horizontal = 20.dp, vertical = 10.dp))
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
        if (searching) PlaceSearch(busy = routing, onPick = goTo, onClose = { searching = false })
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
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (g.maneuver != null) {
            Image(g.maneuver, null, Modifier.size(64.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c.labelPrimary))
        } else {
            HuIcon(R.drawable.ic_navigation, null, size = 48.dp, tint = c.accent)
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
            .padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HuIcon(icon, null, size = HuDimens.iconSmall, tint = c.accent)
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

