package com.afdalah.headunit.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import com.afdalah.headunit.ui.theme.HuMotion
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.R
import com.afdalah.headunit.app
import com.afdalah.headunit.data.Destination
import com.afdalah.headunit.media.NowPlaying
import com.afdalah.headunit.system.SystemActions
import com.afdalah.headunit.ui.HeadUnitActions
import com.afdalah.headunit.ui.Screen
import com.afdalah.headunit.ui.components.AppIcon
import com.afdalah.headunit.ui.components.CircleButton
import com.afdalah.headunit.ui.components.GlassPanel
import com.afdalah.headunit.ui.components.HuIcon
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.components.TileButton
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.ui.lyrics.LyricsCard
import com.afdalah.headunit.ui.theme.HuDimens
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import java.text.SimpleDateFormat
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** (Now Playing over Lyrics) | live map, trip bar underneath. */
@Composable
fun Dashboard(moving: Boolean, speedKmh: Float?, actions: HeadUnitActions) {
    Column(
        Modifier.fillMaxSize().padding(HuDimens.gutter),
        verticalArrangement = Arrangement.spacedBy(HuDimens.gutter),
    ) {
        // Nothing playing, or music paused for over 10 s: Now Playing and Lyrics fold into one strip and the map takes
        // the full width. Resuming unfolds them at once.
        val app = LocalContext.current.app
        val np = app.media.nowPlaying.collectAsStateWithLifecycle().value
        val paused = np != null && !np.isPlaying
        var pausedLong by remember { mutableStateOf(false) }
        LaunchedEffect(paused) {
            pausedLong = false
            if (paused) { kotlinx.coroutines.delay(PAUSE_FOLD_MS); pausedLong = true }
        }
        val idleNow = (np == null && app.notificationHub.listenerConnected.collectAsStateWithLifecycle().value) ||
            (paused && pausedLong)
        // While Google Maps' pop-up sits in the map card the layout holds still: Android can't resize Maps' window,
        // so the card must not change size under it.
        val mapsInCard = com.afdalah.headunit.system.GoogleMapsWindow.open.collectAsStateWithLifecycle().value ||
            app.notificationHub.guidance.collectAsStateWithLifecycle().value != null
        val heldIdle = remember(mapsInCard) { idleNow }
        val idle = if (mapsInCard) heldIdle else idleNow
        // The three cards glide between the two arrangements (0 = music layout, 1 = folded strip and wide map); their
        // contents cross-fade meanwhile.
        val reduce = HuTheme.reduceMotion
        val fold by animateFloatAsState(if (idle) 1f else 0f, HuMotion.layout(reduce), label = "fold")
        // The map doesn't resize frame by frame (a live map redrawn every frame stutters): it takes its new size at
        // once, under the gliding cards, and fades in.
        val mapFade = remember { androidx.compose.animation.core.Animatable(1f) }
        val firstLayout = remember { mutableStateOf(true) }
        LaunchedEffect(idle) {
            if (firstLayout.value) { firstLayout.value = false; return@LaunchedEffect }
            if (!reduce) { mapFade.snapTo(0f); mapFade.animateTo(1f, androidx.compose.animation.core.tween(320, delayMillis = 80)) }
        }
        val strip = HuDimens.minTarget + HuDimens.cardPadding * 2
        androidx.compose.ui.layout.Layout(
            content = {
                MapCard(moving, actions, Modifier.fillMaxSize().graphicsLayer { alpha = mapFade.value })
                NowPlayingCard(moving, actions, Modifier.fillMaxSize(), folded = idle)
                AnimatedContent(idle, Modifier.fillMaxSize(), transitionSpec = { HuMotion.swap(reduce) }, label = "lyrics") { f ->
                    if (f) LyricsIdle(Modifier.fillMaxSize(), paused = np != null) else LyricsCard(actions, Modifier.fillMaxSize())
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { parts, box ->
            val w = box.maxWidth
            val h = box.maxHeight
            val g = HuDimens.gutter.roundToPx()
            val s = strip.roundToPx()
            val left = ((w - g) * 0.92f / 2.17f).roundToInt() // Music column : map = 0.92 : 1.25.
            val top = (h - g) / 2
            val half = (w - g) / 2
            // x, y, width, height of the map, Now Playing and Lyrics: music layout → folded. The map (drawn first,
            // under the cards) jumps; the cards glide.
            val from = listOf(intArrayOf(left + g, 0, w - left - g, h), intArrayOf(0, 0, left, top), intArrayOf(0, top + g, left, h - top - g))
            val to = listOf(intArrayOf(0, s + g, w, h - s - g), intArrayOf(0, 0, half, s), intArrayOf(half + g, 0, w - half - g, s))
            val rects = from.indices.map { i ->
                val t = if (i == 0) (if (idle) 1f else 0f) else fold
                IntArray(4) { k -> (from[i][k] + (to[i][k] - from[i][k]) * t).roundToInt() }
            }
            val placed = parts.mapIndexed { i, p ->
                p.measure(androidx.compose.ui.unit.Constraints.fixed(rects[i][2].coerceAtLeast(0), rects[i][3].coerceAtLeast(0)))
            }
            layout(w, h) { placed.forEachIndexed { i, p -> p.place(rects[i][0], rects[i][1]) } }
        }
        TripBar(speedKmh, moving, actions)
    }
}

/** How long music stays paused before the dashboard folds Now Playing and Lyrics and widens the map. */
private const val PAUSE_FOLD_MS = 10_000L

@Composable
internal fun CardHeader(icon: Int, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HuIcon(icon, null, size = HuDimens.iconSmall, tint = HuTheme.colors.labelSecondary)
        HuText(title, HuTheme.type.headline, color = HuTheme.colors.labelSecondary, maxLines = 1)
    }
}

// ---------------------------------------------------------------- Now Playing

/** The Lyrics card folded to one row while nothing plays (same height as the folded Now Playing). */
@Composable
private fun LyricsIdle(modifier: Modifier, paused: Boolean = false) {
    val c = HuTheme.colors
    GlassPanel(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = HuDimens.cardPadding).align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HuIcon(R.drawable.ic_mic_vocal, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
            HuText(if (paused) "Lyrics return when it plays" else "Lyrics appear when music plays", HuTheme.type.headline, color = c.labelSecondary, maxLines = 1)
        }
    }
}


@Composable
private fun NowPlayingCard(moving: Boolean, actions: HeadUnitActions, modifier: Modifier, folded: Boolean = false) {
    val context = LocalContext.current
    val app = context.app
    val np by app.media.nowPlaying.collectAsStateWithLifecycle()
    val hasAccess by app.notificationHub.listenerConnected.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val c = HuTheme.colors
    val reduce = HuTheme.reduceMotion
    GlassPanel(modifier) {
        // 0 nothing playing (strip), 1 paused (strip), 2 no access, 3 the full player; each change cross-fades.
        val kind = when { np == null && hasAccess -> 0; np != null && folded -> 1; np == null -> 2; else -> 3 }
        AnimatedContent(kind, Modifier.fillMaxSize(), transitionSpec = { HuMotion.swap(reduce) }, contentAlignment = Alignment.CenterStart, label = "nowPlaying") { k ->
        val current = np
        if (k == 0 && current == null) {
            // One row: what's (not) playing and the way to start music.
            Row(
                Modifier.fillMaxWidth().padding(HuDimens.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HuIcon(R.drawable.ic_music, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
                HuText("Nothing playing", HuTheme.type.headline, color = c.labelSecondary, maxLines = 1, modifier = Modifier.weight(1f))
                val music = config.dock.firstOrNull { it.label == "Spotify" || it.packageName.contains("music") }
                if (music != null && app.apps.isInstalled(music.packageName)) {
                    Row(
                        Modifier.height(HuDimens.minTarget).clip(HuShapes.button).background(c.fill)
                            .huClickable(label = "Open ${music.label}") { actions.launchApp(music.packageName) }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HuIcon(R.drawable.ic_play, null, size = HuDimens.iconSmall, tint = c.labelPrimary)
                        HuText("Open ${music.label}", HuTheme.type.headline, maxLines = 1)
                    }
                }
            }
        } else if (k == 1 && current != null) {
            // Paused: one row with the track and Play; playing again unfolds the card.
            Row(
                Modifier.fillMaxWidth().padding(HuDimens.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HuIcon(R.drawable.ic_music, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
                val line = listOf(current.title.ifBlank { current.appLabel }, current.artist).filter { it.isNotBlank() }.joinToString(" · ")
                HuText(line, HuTheme.type.headline, color = c.labelSecondary, maxLines = 1,
                    modifier = Modifier.weight(1f).huClickable(label = "Open ${current.appLabel}") { app.media.openApp() })
                Row(
                    Modifier.height(HuDimens.minTarget).clip(HuShapes.button).background(c.labelPrimary) // As the player's.
                        .huClickable(label = "Play") { app.media.playPause() }
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HuIcon(R.drawable.ic_play, null, size = HuDimens.iconSmall, tint = c.background)
                    HuText("Play", HuTheme.type.headline, color = c.background, maxLines = 1)
                }
            }
        } else if (current == null) {
            Column(
                Modifier.fillMaxSize().padding(HuDimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(HuDimens.targetSpacing, Alignment.CenterVertically),
            ) {
                CardHeader(R.drawable.ic_music, "Now Playing")
                HuText(if (hasAccess) "Nothing playing" else "Media controls need notification access", HuTheme.type.title3)
                if (!hasAccess && !moving) {
                    TileButton(R.drawable.ic_settings, "Grant access", accent = true, modifier = Modifier.height(HuDimens.primaryButton)) {
                        SystemActions.openNotificationAccess(context)
                    }
                } else {
                    val music = config.dock.firstOrNull { it.label == "Spotify" || it.packageName.contains("music") }
                    if (music != null && app.apps.isInstalled(music.packageName)) {
                        TileButton(R.drawable.ic_play, "Open ${music.label}", modifier = Modifier.height(HuDimens.primaryButton)) {
                            actions.launchApp(music.packageName)
                        }
                    }
                }
            }
        } else {
            NowPlayingContent(current, onOpen = { app.media.openApp() }, onPrev = app.media::previous, onPlayPause = app.media::playPause, onNext = app.media::next)
        }
        }
    }
}

@Composable
private fun NowPlayingContent(np: NowPlaying, onOpen: () -> Unit, onPrev: () -> Unit, onPlayPause: () -> Unit, onNext: () -> Unit) {
    val c = HuTheme.colors
    Column(Modifier.fillMaxSize().padding(HuDimens.cardPadding), verticalArrangement = Arrangement.SpaceBetween) {
        Row(
            Modifier.fillMaxWidth().weight(1f).huClickable(label = "Open ${np.appLabel}", onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Box(
                Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).clip(HuShapes.artwork).background(c.fill),
                contentAlignment = Alignment.Center,
            ) {
                if (np.art != null) {
                    Image(np.art, contentDescription = "Album art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    HuIcon(R.drawable.ic_music, null, size = HuDimens.iconLarge, tint = c.labelSecondary)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HuText(np.title.ifBlank { np.appLabel }, HuTheme.type.title3)
                if (np.artist.isNotBlank()) HuText(np.artist, HuTheme.type.body, color = c.labelSecondary, maxLines = 1)
                HuText(np.appLabel, HuTheme.type.caption, color = c.labelSecondary, maxLines = 1)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            CircleButton(R.drawable.ic_skip_back, "Previous track", size = 88.dp, enabled = np.canSkipPrevious, onClick = onPrev)
            CircleButton(
                if (np.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (np.isPlaying) "Pause" else "Play",
                size = HuDimens.transportButton,
                background = c.labelPrimary, tint = c.background, // Off-white on dark (dark on light); blue is the route's.
                onClick = onPlayPause,
            )
            CircleButton(R.drawable.ic_skip_forward, "Next track", size = 88.dp, enabled = np.canSkipNext, onClick = onNext)
        }
    }
}

// ---------------------------------------------------------------- Trip bar

/** Replaces the app dock: speed, battery, outside/tablet temperature, air quality, ETA or sun, App Library, Settings. */
@Composable
private fun TripBar(speedKmh: Float?, moving: Boolean, actions: HeadUnitActions) {
    val context = LocalContext.current
    val app = context.app
    val status by app.status.state.collectAsStateWithLifecycle()
    val guidance by app.guidance.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val c = HuTheme.colors
    GlassPanel(Modifier.fillMaxWidth().height(116.dp), shape = HuShapes.panel) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Left: the trip's arrival (and RPM, phase 2). Right: every button in one group, Home first.
            // Battery, GPS and temperature live in the sidebar.
            val g = guidance
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                val eta = g?.eta?.takeIf { it.isNotBlank() }
                val lastEta = remember { mutableStateOf("") }.apply { if (eta != null) value = eta }.value // Kept while it leaves.
                AnimatedVisibility(
                    eta != null, Modifier.weight(1f, fill = false), // Gets the room it needs.
                    enter = HuMotion.enterRow(HuTheme.reduceMotion), exit = HuMotion.exitRow(HuTheme.reduceMotion),
                ) { BarStat(R.drawable.ic_clock_3, lastEta, "Arrival") }
                // No trip: the most used place you're not at, with the drive time; one tap to go.
                val onTrip = g != null || app.inCardNav.trip.collectAsStateWithLifecycle().value != null
                NextPlace(visible = !onTrip, actions = actions, modifier = Modifier.weight(1f, fill = false))
                if (config.obd.enabled) {
                    BarDivider()
                    BarStat(R.drawable.ic_gauge, "—", "RPM (phase 2)")
                }
            }
            // Google Maps navigating, or its window still in the map card: close it from here.
            val mapsOpen by com.afdalah.headunit.system.GoogleMapsWindow.open.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) {
                while (true) { com.afdalah.headunit.system.GoogleMapsWindow.refresh(); kotlinx.coroutines.delay(1_500) }
            }
            val mapsNavigating = app.notificationHub.guidance.collectAsStateWithLifecycle().value != null
            // Buttons that come and go (Close Maps, Bluetooth) or change width (Wi-Fi's name) sit at the group's left
            // end, so nothing to their right ever moves: Home keeps the far-right corner, always.
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            AnimatedVisibility(mapsOpen || mapsNavigating, enter = HuMotion.enterRow(HuTheme.reduceMotion), exit = HuMotion.exitRow(HuTheme.reduceMotion)) {
                CircleButton(R.drawable.ic_x, "Close Google Maps", size = 84.dp) {
                    scope.launch {
                        if (!com.afdalah.headunit.system.GoogleMapsWindow.close(app)) {
                            actions.showHint("Turn on the head unit's accessibility service to close Google Maps")
                        }
                    }
                }
            }
            HotspotButton(actions)
            BluetoothButton(actions)
            WifiButton(actions)
            val mode = app.modeManager.state.collectAsStateWithLifecycle().value.mode
            val settings by app.modeManager.settings.collectAsStateWithLifecycle()
            com.afdalah.headunit.ui.sidebar.ThemeToggle(mode, dark = settings.darkTheme, size = 84.dp) { app.modeManager.setDarkTheme(it) }
            // Settings opens while driving too (the owner's choice). App Library lives in the sidebar with the apps.
            CircleButton(
                R.drawable.ic_settings, "Settings", size = 84.dp,
            ) { actions.openScreen(Screen.SETTINGS) }
            CircleButton(R.drawable.ic_house, "Dashboard", size = 84.dp, onClick = actions.goHome)
        }
    }
}

/**
 * The most used top place that's over 500 m away, and how long the drive takes now (Valhalla, refreshed every
 * 5 minutes). Tap to start the in-card trip. Hidden without top places, a GPS fix or in-card navigation.
 */
@Composable
private fun NextPlace(visible: Boolean, actions: HeadUnitActions, modifier: Modifier) {
    val app = LocalContext.current.app
    val c = HuTheme.colors
    val places by app.placeHistory.entries.collectAsStateWithLifecycle()
    val here by app.driving.location.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    // Re-pick only when the car has moved a few hundred metres, not on every fix.
    val cell = here?.let { (it.latitude * 300).roundToInt() to (it.longitude * 300).roundToInt() }
    val pick = remember(places, cell) {
        val h = here
        if (h == null) null else places.firstOrNull { e ->
            val d = FloatArray(1)
            android.location.Location.distanceBetween(h.latitude, h.longitude, e.lat, e.lng, d)
            d[0] > 500f
        }
    }
    var minutes by remember(pick) { mutableStateOf<Int?>(null) }
    LaunchedEffect(pick) {
        val p = pick ?: return@LaunchedEffect
        while (true) {
            val h = app.driving.location.value
            if (h != null) {
                val route = runCatching {
                    com.afdalah.headunit.nav.ValhallaClient.route(
                        com.afdalah.headunit.nav.LatLng(h.latitude, h.longitude),
                        com.afdalah.headunit.nav.LatLng(p.lat, p.lng),
                        options = com.afdalah.headunit.nav.ValhallaClient.Options(
                            useTolls = com.afdalah.headunit.nav.ValhallaClient.useTolls(config.navigation.tolls),
                        ),
                    )
                }.getOrNull()
                if (route != null) minutes = (route.timeS / 60).roundToInt().coerceAtLeast(1)
            }
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }
    val show = visible && pick != null && app.inCardNav.enabled && config.navigation.history
    val shown = remember { mutableStateOf(pick) }.apply { if (pick != null) value = pick }.value // Kept while it leaves.
    var starting by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    AnimatedVisibility(show, modifier, enter = HuMotion.enterRow(HuTheme.reduceMotion), exit = HuMotion.exitRow(HuTheme.reduceMotion)) {
        val p = shown ?: return@AnimatedVisibility
        Row(
            Modifier.clip(HuShapes.button)
                .huClickable(label = "Go to ${p.title}") {
                    if (!starting) scope.launch {
                        starting = true
                        app.inCardNav.navigateTo(com.afdalah.headunit.nav.InCardNavigation.Place(p.title, p.subtitle, p.lat, p.lng))
                            ?.let { actions.showHint(it) }
                        starting = false
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HuIcon(R.drawable.ic_navigation, null, size = HuDimens.iconMedium, tint = c.labelSecondary)
            Column {
                HuText(p.title, HuTheme.type.title3, maxLines = 1)
                HuText(
                    when { starting -> "Finding route…"; minutes != null -> "$minutes min · tap to go"; else -> "Tap to go" },
                    HuTheme.type.caption, color = c.labelSecondary, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun BarStat(icon: Int, value: String, label: String, modifier: Modifier = Modifier, tint: androidx.compose.ui.graphics.Color = HuTheme.colors.labelPrimary) {
    Row(
        modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HuIcon(icon, null, size = HuDimens.iconMedium, tint = tint)
        Column {
            HuText(value, HuTheme.type.title3, color = tint, maxLines = 1)
            HuText(label, HuTheme.type.caption, color = HuTheme.colors.labelSecondary, maxLines = 1)
        }
    }
}

/** US AQI band: short label and severity (0 good, 1 moderate, 2 sensitive groups, 3+ unhealthy). */
internal fun aqiLevel(aqi: Int): Pair<String, Int> = when {
    aqi <= 50 -> "Good" to 0
    aqi <= 100 -> "Moderate" to 1
    aqi <= 150 -> "Sensitive" to 2
    aqi <= 200 -> "Unhealthy" to 3
    aqi <= 300 -> "Very unhealthy" to 4
    else -> "Hazardous" to 5
}

@Composable
private fun BarDivider() {
    Box(Modifier.width(1.dp).height(56.dp).background(HuTheme.colors.separator))
}

/**
 * Wi-Fi: joins the most used known network in range (see WifiConnector). Connected: green, with the network's
 * name under the icon; tapping then opens the Wi-Fi panel to change network.
 */
@Composable
private fun WifiButton(actions: HeadUnitActions) {
    val app = LocalContext.current.app
    val net = app.status.state.collectAsStateWithLifecycle().value.network
    val busy by com.afdalah.headunit.system.WifiConnector.busy.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val connected = net.type == com.afdalah.headunit.sensors.NetworkType.WIFI
    ConnectButton(
        icon = if (connected || busy) R.drawable.ic_wifi else R.drawable.ic_wifi_off,
        name = if (connected) net.wifiName ?: "Wi-Fi" else null,
        connected = connected, busy = busy, what = "Wi-Fi",
    ) {
        if (connected) com.afdalah.headunit.system.WifiConnector.openPanel(app)
        else scope.launch {
            when (com.afdalah.headunit.system.WifiConnector.connect(app)) {
                com.afdalah.headunit.system.WifiConnector.Outcome.NO_SERVICE ->
                    actions.showHint("Turn on the head unit's accessibility service to join Wi-Fi automatically")
                com.afdalah.headunit.system.WifiConnector.Outcome.PICK_BY_HAND -> actions.showHint("No known Wi-Fi in range. Pick a network")
                com.afdalah.headunit.system.WifiConnector.Outcome.CONNECTED -> Unit
            }
        }
    }
}

/**
 * Bluetooth: connects the most used paired device (see BluetoothConnector). Connected: green with the device's
 * name, then the button hides itself after 10 s (it comes back when the device disconnects).
 */
@Composable
private fun BluetoothButton(actions: HeadUnitActions) {
    val app = LocalContext.current.app
    val bt = app.status.state.collectAsStateWithLifecycle().value.bluetooth
    val busy by com.afdalah.headunit.system.BluetoothConnector.busy.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val connected = bt.connected.isNotEmpty()
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(connected) {
        hidden = false
        if (connected) { kotlinx.coroutines.delay(10_000); hidden = true }
    }
    AnimatedVisibility(!(connected && hidden), enter = HuMotion.enterRow(HuTheme.reduceMotion), exit = HuMotion.exitRow(HuTheme.reduceMotion)) {
    ConnectButton(
        icon = when { connected -> R.drawable.ic_bluetooth_connected; bt.enabled || busy -> R.drawable.ic_bluetooth; else -> R.drawable.ic_bluetooth_off },
        name = if (connected) bt.connected.first() else null,
        connected = connected, busy = busy, what = "Bluetooth",
        pulse = connected, // Connected: no name, the green icon pulses until the button leaves.
    ) {
        if (connected) com.afdalah.headunit.system.BluetoothConnector.openSettings(app)
        else scope.launch {
            when (com.afdalah.headunit.system.BluetoothConnector.connect(app)) {
                com.afdalah.headunit.system.BluetoothConnector.Outcome.NO_SERVICE ->
                    actions.showHint("Turn on the head unit's accessibility service to connect Bluetooth automatically")
                com.afdalah.headunit.system.BluetoothConnector.Outcome.PICK_BY_HAND -> actions.showHint("No paired device connected. Pick one")
                com.afdalah.headunit.system.BluetoothConnector.Outcome.CONNECTED -> Unit
            }
        }
    }
    }
}

/**
 * Mobile Hotspot (off by default): one tap turns it on, mobile data too if needed; on, it's green and a tap turns
 * it off. Both go through One UI's own switches (see CellularLink). While it's on, the button widens into one
 * pill with a small QR code that joins it (tap the code for a big one) and a device count on the icon.
 */
@Composable
private fun HotspotButton(actions: HeadUnitActions) {
    val app = LocalContext.current.app
    val c = HuTheme.colors
    val on by com.afdalah.headunit.system.CellularLink.hotspotOn.collectAsStateWithLifecycle()
    val busy by com.afdalah.headunit.system.CellularLink.busy.collectAsStateWithLifecycle()
    val clients by com.afdalah.headunit.system.CellularLink.clients.collectAsStateWithLifecycle()
    val cell = app.configRepository.config.collectAsStateWithLifecycle().value.cellular
    val payload = remember(cell.hotspotName, cell.hotspotPassword) {
        if (cell.hotspotName.isBlank()) null
        else com.afdalah.headunit.system.CellularLink.wifiQrPayload(cell.hotspotName, cell.hotspotPassword)
    }
    val showQr = on && payload != null
    var big by remember { mutableStateOf(false) }
    // Off-white, not pure white: the brightest thing in a dark cabin. Dimmed a little more in Night Drive
    // (phones still read it).
    val night = app.modeManager.state.collectAsStateWithLifecycle().value.mode == com.afdalah.headunit.mode.Mode.NIGHT
    val paper = QrPaper.copy(alpha = if (night) 0.8f else 1f)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // A full stadium alone; with the code inside, 24 dp corners so the square code nests (24 = 16 + 8 padding).
    val radius by androidx.compose.animation.core.animateDpAsState(if (showQr) 24.dp else 42.dp, label = "hotspotRadius")
    Row(
        Modifier.height(84.dp).clip(RoundedCornerShape(radius)).background(c.fill),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(showQr, enter = HuMotion.enterRow(HuTheme.reduceMotion), exit = HuMotion.exitRow(HuTheme.reduceMotion)) {
            val p = payload ?: return@AnimatedVisibility
            Box(
                Modifier.padding(start = 8.dp).size(68.dp).clip(RoundedCornerShape(16.dp)).background(paper)
                    .huClickable(label = "Hotspot QR code. Show larger") { big = true }
                    .padding(6.dp),
            ) { QrCode(p, Modifier.fillMaxSize()) }
        }
        ConnectButton(
            icon = R.drawable.ic_radio, name = if (on) "Hotspot" else null,
            connected = on, busy = busy, what = "Hotspot",
            busyLabel = if (on) "Turning off…" else "Turning on…",
            label = when {
                on && clients > 0 -> "Hotspot on, $clients ${if (clients == 1) "device" else "devices"} connected. Turn off"
                on -> "Hotspot on. Turn off"
                else -> "Turn on hotspot"
            },
            badge = if (on) clients else 0,
            filled = false, // The pill around it is the fill.
        ) {
            if (busy) return@ConnectButton
            scope.launch {
                when (com.afdalah.headunit.system.CellularLink.setHotspot(app, !on)) {
                    com.afdalah.headunit.system.CellularLink.Outcome.NO_SERVICE ->
                        actions.showHint("Turn on the head unit's accessibility service to switch the hotspot")
                    com.afdalah.headunit.system.CellularLink.Outcome.FAILED -> actions.showHint("Hotspot didn't switch. Try again")
                    com.afdalah.headunit.system.CellularLink.Outcome.DONE ->
                        if (!on && app.configRepository.config.value.cellular.hotspotName.isBlank()) {
                            actions.showHint("Add the hotspot name and password in config.json to show a QR code")
                        }
                }
            }
        }
    }
    if (big && showQr && payload != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { big = false }) {
            Column(
                Modifier.clip(RoundedCornerShape(20.dp)).background(paper)
                    .huClickable(label = "Close") { big = false }.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QrCode(payload, Modifier.size(360.dp))
                Spacer(Modifier.height(8.dp))
                HuText(cell.hotspotName, HuTheme.type.title3, color = QrInk, maxLines = 1)
                if (cell.hotspotPassword.isNotEmpty()) {
                    HuText(cell.hotspotPassword, HuTheme.type.body, color = QrInkSecondary, maxLines = 1)
                }
                HuText("Tap to close", HuTheme.type.caption, color = QrInkSecondary, maxLines = 1)
            }
        }
    }
}

/** QR paper and ink: off-white from the light ramp, and its label colours (iOS label / secondaryLabel). */
private val QrPaper = androidx.compose.ui.graphics.Color(0xFFE9E9E6)
private val QrInk = androidx.compose.ui.graphics.Color(0xFF000000)
private val QrInkSecondary = androidx.compose.ui.graphics.Color(0xFF3C3C43).copy(alpha = 0.78f)

/** A QR code drawn as black squares on what's behind it (put it on white). */
@Composable
private fun QrCode(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        com.google.zxing.qrcode.QRCodeWriter().encode(
            text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 0),
        )
    }
    androidx.compose.foundation.Canvas(modifier) {
        val n = matrix.width
        val cellPx = size.minDimension / n
        for (y in 0 until n) for (x in 0 until n) {
            if (matrix[x, y]) drawRect(
                QrInk,
                topLeft = androidx.compose.ui.geometry.Offset(x * cellPx, y * cellPx),
                // A hair wider so neighbouring cells don't show seams.
                size = androidx.compose.ui.geometry.Size(cellPx + 0.5f, cellPx + 0.5f),
            )
        }
    }
}

/** A stadium the height of the round buttons: icon, plus the connected name (or "Connecting…") under it. */
@Composable
private fun ConnectButton(
    icon: Int, name: String?, connected: Boolean, busy: Boolean, what: String, pulse: Boolean = false,
    busyLabel: String = "Connecting…", label: String? = null, badge: Int = 0, filled: Boolean = true, onClick: () -> Unit,
) {
    val c = HuTheme.colors
    val a11y = label
    val label = when { busy -> busyLabel; connected && !pulse -> name; else -> null }
    val reduce = HuTheme.reduceMotion
    val beat = if (pulse && !reduce) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 1f, targetValue = 0.35f, animationSpec =
            androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "beat",
        ).value
    } else 1f
    val tint by animateColorAsState(if (connected) c.green else c.labelSecondary, HuMotion.fade(HuTheme.reduceMotion), label = "connectTint")
    Column(
        Modifier
            .height(84.dp)
            .widthIn(min = 84.dp, max = 176.dp)
            .clip(HuShapes.pill)
            .background(if (filled) c.fill else androidx.compose.ui.graphics.Color.Transparent)
            .huClickable(
                label = a11y ?: when {
                    busy -> "Connecting $what"
                    connected -> "$what connected to ${name ?: "a device"}. Change"
                    else -> "Connect $what"
                },
                onClick = onClick,
            )
            .padding(horizontal = if (label != null) 24.dp else 0.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box {
            HuIcon(icon, null, size = HuDimens.iconSmall, tint = tint,
                modifier = Modifier.graphicsLayer { alpha = beat; scaleX = 0.9f + 0.1f * beat; scaleY = scaleX })
            // A count over the icon's top-right corner (e.g. devices on the hotspot).
            if (badge > 0) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-12).dp)
                    .widthIn(min = 24.dp).height(24.dp).clip(HuShapes.pill)
                    .background(c.labelPrimary.copy(alpha = 0.24f)) // A step above the button's own fill.
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { HuText(if (badge > 9) "9+" else "$badge", HuTheme.type.caption, color = c.labelPrimary, maxLines = 1) }
        }
        if (label != null) HuText(label, HuTheme.type.caption, color = if (connected) c.labelPrimary else c.labelSecondary, maxLines = 1)
    }
}
