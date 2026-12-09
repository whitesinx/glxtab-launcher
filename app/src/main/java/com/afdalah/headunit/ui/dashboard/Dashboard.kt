package com.afdalah.headunit.ui.dashboard

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HuDimens.gutter)) {
            Column(Modifier.weight(0.92f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(HuDimens.gutter)) {
                // Nothing playing: Now Playing folds to one row and Lyrics takes the space.
                val app = LocalContext.current.app
                val idle = app.media.nowPlaying.collectAsStateWithLifecycle().value == null &&
                    app.notificationHub.listenerConnected.collectAsStateWithLifecycle().value
                NowPlayingCard(moving, actions, if (idle) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth())
                LyricsCard(actions, Modifier.weight(1f).fillMaxWidth())
            }
            MapCard(moving, actions, Modifier.weight(1.25f).fillMaxHeight())
        }
        TripBar(speedKmh, moving, actions)
    }
}

@Composable
internal fun CardHeader(icon: Int, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HuIcon(icon, null, size = HuDimens.iconSmall, tint = HuTheme.colors.labelSecondary)
        HuText(title, HuTheme.type.headline, color = HuTheme.colors.labelSecondary, maxLines = 1)
    }
}

// ---------------------------------------------------------------- Now Playing

@Composable
private fun NowPlayingCard(moving: Boolean, actions: HeadUnitActions, modifier: Modifier) {
    val context = LocalContext.current
    val app = context.app
    val np by app.media.nowPlaying.collectAsStateWithLifecycle()
    val hasAccess by app.notificationHub.listenerConnected.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val c = HuTheme.colors
    GlassPanel(modifier) {
        val current = np
        if (current == null && hasAccess) {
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                background = c.accent, tint = c.onAccent,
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
            val b = status.battery
            BarStat(
                if (b.plugged) R.drawable.ic_battery_charging else R.drawable.ic_battery_medium,
                "${b.level}%",
                if (b.plugged) "Charging" else "Battery",
                tint = if (b.plugged) c.green else c.labelPrimary,
            )
            BarDivider()
            val gps = com.afdalah.headunit.ui.components.rememberGps()
            BarStat(
                if (gps.state == com.afdalah.headunit.ui.components.Gps.State.OFF) R.drawable.ic_locate_off else R.drawable.ic_locate_fixed,
                gps.value,
                "GPS",
                tint = when (gps.state) {
                    com.afdalah.headunit.ui.components.Gps.State.FIX -> c.green
                    com.afdalah.headunit.ui.components.Gps.State.SEARCHING -> c.orange
                    com.afdalah.headunit.ui.components.Gps.State.OFF -> c.red
                },
            )
            // While navigating the arrival time needs the room: the tablet's temperature shows then only when it's hot.
            if (guidance == null || b.overheating) {
                BarDivider()
                BarStat(
                    R.drawable.ic_thermometer,
                    "${b.tempC.roundToInt()}°C",
                    if (b.overheating) "Tablet is hot" else "Tablet",
                    tint = if (b.overheating) c.orange else c.labelPrimary,
                )
            }
            // AQI sits under the map's weather pill, sunrise/sunset under the sidebar's date.
            val g = guidance
            if (g != null && g.eta.isNotBlank()) {
                BarDivider()
                BarStat(R.drawable.ic_clock_3, g.eta, "Arrival", modifier = Modifier.weight(1f))
            }
            if (config.obd.enabled) {
                BarDivider()
                BarStat(R.drawable.ic_gauge, "—", "RPM (phase 2)")
            }
            if (g == null || g.eta.isBlank()) Spacer(Modifier.weight(1f))
            // Google Maps navigating, or its window still in the map card: close it from here.
            val mapsOpen by com.afdalah.headunit.system.GoogleMapsWindow.open.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) {
                while (true) { com.afdalah.headunit.system.GoogleMapsWindow.refresh(); kotlinx.coroutines.delay(1_500) }
            }
            val mapsNavigating = app.notificationHub.guidance.collectAsStateWithLifecycle().value != null
            if (mapsOpen || mapsNavigating) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                CircleButton(R.drawable.ic_x, "Close Google Maps", size = 84.dp) {
                    scope.launch {
                        if (!com.afdalah.headunit.system.GoogleMapsWindow.close(app)) {
                            actions.showHint("Turn on the head unit's accessibility service to close Google Maps")
                        }
                    }
                }
            }
            WifiButton(actions)
            // Always present (locked while moving) so targets never shift position.
            CircleButton(
                if (moving) R.drawable.ic_lock else R.drawable.ic_layout_grid, "App Library", size = 84.dp,
            ) { actions.openScreen(Screen.LIBRARY) }
            CircleButton(
                if (moving) R.drawable.ic_lock else R.drawable.ic_settings, "Settings", size = 84.dp,
            ) { actions.openScreen(Screen.SETTINGS) }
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
    val c = HuTheme.colors
    val net = app.status.state.collectAsStateWithLifecycle().value.network
    val busy by com.afdalah.headunit.system.WifiConnector.busy.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val connected = net.type == com.afdalah.headunit.sensors.NetworkType.WIFI
    val name = net.wifiName
    val label = when {
        busy -> "Connecting…"
        connected -> name ?: "Wi-Fi"
        else -> null
    }
    Column(
        Modifier
            .height(84.dp)
            .widthIn(min = 84.dp, max = 168.dp)
            .clip(HuShapes.button)
            .background(c.fill)
            .huClickable(
                label = when {
                    busy -> "Connecting to Wi-Fi"
                    connected -> "Wi-Fi connected to ${name ?: "a network"}. Change network"
                    else -> "Connect to Wi-Fi"
                },
            ) {
                if (connected) com.afdalah.headunit.system.WifiConnector.openPanel(app)
                else scope.launch {
                    when (com.afdalah.headunit.system.WifiConnector.connect(app)) {
                        com.afdalah.headunit.system.WifiConnector.Outcome.NO_SERVICE ->
                            actions.showHint("Turn on the head unit's accessibility service to join Wi-Fi automatically")
                        com.afdalah.headunit.system.WifiConnector.Outcome.PICK_BY_HAND ->
                            actions.showHint("No known Wi-Fi in range. Pick a network")
                        com.afdalah.headunit.system.WifiConnector.Outcome.CONNECTED -> Unit
                    }
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        HuIcon(
            if (connected || busy) R.drawable.ic_wifi else R.drawable.ic_wifi_off,
            null,
            size = HuDimens.iconSmall,
            tint = if (connected) c.green else c.labelSecondary,
        )
        if (label != null) HuText(label, HuTheme.type.caption, color = if (connected) c.labelPrimary else c.labelSecondary, maxLines = 1)
    }
}
