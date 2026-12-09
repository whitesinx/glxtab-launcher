package com.afdalah.headunit.ui.sidebar

import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.R
import com.afdalah.headunit.app
import com.afdalah.headunit.mode.Mode
import com.afdalah.headunit.sensors.NetworkType
import com.afdalah.headunit.ui.HeadUnitActions
import com.afdalah.headunit.ui.Screen
import com.afdalah.headunit.ui.components.AppIcon
import com.afdalah.headunit.ui.components.AppGlyphButton
import com.afdalah.headunit.ui.components.CircleButton
import com.afdalah.headunit.ui.components.HuIcon
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.ui.theme.HuDimens
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import com.afdalah.headunit.system.SystemActions
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import com.afdalah.headunit.ui.components.Gps
import com.afdalah.headunit.ui.components.rememberGps
import androidx.compose.runtime.mutableStateOf

/** CarPlay-style persistent left sidebar: status, quick app switcher, home. */
@Composable
fun Sidebar(mode: Mode, moving: Boolean, speedKmh: Float?, actions: HeadUnitActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.app
    val c = HuTheme.colors
    val status by app.status.state.collectAsStateWithLifecycle()
    val settings by app.modeManager.settings.collectAsStateWithLifecycle()

    Column(
        modifier
            .width(HuDimens.sidebarWidth)
            .background(c.glassFill)
            .padding(vertical = 24.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Three groups, split by hairlines: what's happening (time, status, mode), apps, controls (theme, home).
        Clock()
        Spacer(Modifier.height(20.dp))

        // Status: signal, Bluetooth, GPS (sized to fit the 108dp column: 3 × 28 + 2 × 8).
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val net = status.network
            when (net.type) {
                NetworkType.WIFI -> HuIcon(R.drawable.ic_wifi, "Wi-Fi, ${net.wifiLevel} of 4 bars", size = STATUS_ICON,
                    tint = if (net.wifiLevel <= 1) c.labelSecondary else c.labelPrimary)
                NetworkType.CELLULAR -> HuIcon(signalIcon(net.cellLevel), "LTE, ${net.cellLevel} of 4 bars", size = STATUS_ICON)
                NetworkType.NONE -> HuIcon(R.drawable.ic_wifi_off, "No network", size = STATUS_ICON, tint = c.labelSecondary)
            }
            val bt = status.bluetooth
            HuIcon(
                if (bt.connected.isNotEmpty()) R.drawable.ic_bluetooth_connected else if (bt.enabled) R.drawable.ic_bluetooth else R.drawable.ic_bluetooth_off,
                if (bt.connected.isNotEmpty()) "Bluetooth connected to ${bt.connected.joinToString()}" else "Bluetooth not connected",
                size = STATUS_ICON,
                tint = if (bt.connected.isNotEmpty()) c.labelPrimary else c.labelSecondary,
            )
            GpsStatus()
        }
        if (status.battery.overheating) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.clip(HuShapes.pill).background(c.orange.copy(alpha = 0.2f)).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HuIcon(R.drawable.ic_thermometer, "Battery hot", size = STATUS_ICON, tint = c.orange)
                HuText("${status.battery.tempC.roundToInt()}°", HuTheme.type.caption, color = c.orange, maxLines = 1)
            }
        }

        Spacer(Modifier.height(16.dp))
        ModePill(mode, onTap = actions.toggleDebug, onLongPress = actions.openModeMenu)

        SidebarDivider()
        // Pinned shortcuts (Netflix, YouTube, Spotify by default), as many as fit. Long-press to change one.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val count = ((maxHeight.value + 14) / (HuDimens.minTarget.value + 14)).toInt().coerceIn(0, settings.sidebarApps.size)
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                settings.sidebarApps.take(count).forEachIndexed { slot, pkg ->
                    if (app.apps.isInstalled(pkg)) {
                        val label = appLabel(context, pkg)
                        // Drawn like the sidebar's own buttons (one-colour glyph on a round fill), not as brand icons.
                        AppGlyphButton(
                            pkg,
                            label,
                            size = HuDimens.minTarget,
                            modifier = Modifier
                                .huClickable(label = "Open $label", onLongClick = { actions.pickSidebarApp(slot) }) { actions.launchApp(pkg) }
                                .semantics { contentDescription = label },
                        )
                    } else {
                        CircleButton(R.drawable.ic_layout_grid, "Empty shortcut. Choose an app", size = HuDimens.minTarget) {
                            actions.pickSidebarApp(slot)
                        }
                    }
                }
            }
        }

        SidebarDivider()
        // Controls: theme, then Home. Excluded from the system back gesture so the left edge doesn't eat taps.
        Column(
            Modifier.systemGestureExclusion(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ThemeToggle(mode, dark = settings.darkTheme) { app.modeManager.setDarkTheme(it) }
            CircleButton(R.drawable.ic_house, "Dashboard", size = 88.dp, onClick = actions.goHome)
        }
    }
}

private val STATUS_ICON = 28.dp

/** Hairline between the sidebar's groups, with equal space above and below. */
@Composable
private fun SidebarDivider() {
    Box(Modifier.padding(vertical = 20.dp).width(56.dp).height(1.dp).background(HuTheme.colors.glassBorder))
}

/** Dark/light switch. Night Drive and Standby are always dark, so it is dimmed there. */
@Composable
private fun ThemeToggle(mode: Mode, dark: Boolean, onChange: (Boolean) -> Unit) {
    val alwaysDark = mode == Mode.NIGHT || mode == Mode.STANDBY
    CircleButton(
        icon = if (dark || alwaysDark) R.drawable.ic_moon else R.drawable.ic_sun,
        contentDescription = when {
            alwaysDark -> "Dark mode, always on in ${mode.label}"
            dark -> "Dark mode on. Switch to light mode"
            else -> "Light mode on. Switch to dark mode"
        },
        size = HuDimens.minTarget,
        enabled = !alwaysDark,
    ) { onChange(!dark) }
}

@Composable
private fun Clock() {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            now = System.currentTimeMillis()
        }
    }
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    androidx.compose.foundation.layout.Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HuText(SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now)), HuTheme.type.title3, maxLines = 1, textAlign = TextAlign.Center)
        // e.g. "Thu 10 Dec" (in the tablet's language).
        HuText(
            SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now)),
            HuTheme.type.caption, color = HuTheme.colors.labelSecondary, maxLines = 1, textAlign = TextAlign.Center,
        )
        // Next sunrise or sunset (when the theme turns), e.g. sun icon + "05:31".
        context.app.autoMode.nextSunTransition()?.let { (sunrise, at) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = (if (sunrise) "Sunrise " else "Sunset ") + SimpleDateFormat(pattern, Locale.getDefault()).format(Date(at))
                },
            ) {
                HuIcon(if (sunrise) R.drawable.ic_sun else R.drawable.ic_moon, null, size = 20.dp, tint = HuTheme.colors.labelSecondary)
                HuText(SimpleDateFormat(pattern, Locale.getDefault()).format(Date(at)), HuTheme.type.caption, color = HuTheme.colors.labelSecondary, maxLines = 1)
            }
        }
    }
}

/** Subtle mode pill. 5 taps = debug overlay (debug builds), long-press = mode menu (parked only). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModePill(mode: Mode, onTap: () -> Unit, onLongPress: () -> Unit) {
    val c = HuTheme.colors
    val view = LocalView.current
    val taps = remember { mutableListOf<Long>() }
    Box(
        Modifier
            .defaultMinSize(minWidth = 96.dp, minHeight = 44.dp)
            .clip(HuShapes.pill)
            .background(c.fill)
            .border(1.dp, c.glassBorder, HuShapes.pill)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onLongPress()
                },
                onClick = {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    val t = System.currentTimeMillis()
                    taps.removeAll { t - it > 2_000 }
                    taps += t
                    if (taps.size >= 5) {
                        taps.clear()
                        onTap()
                    }
                },
            )
            .semantics {
                contentDescription = "Mode: ${mode.label}"
                onLongClick(label = "Change mode") { onLongPress(); true }
            }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        HuText(if (mode == Mode.NIGHT) "Night" else mode.label, HuTheme.type.caption, color = c.labelSecondary, maxLines = 1)
    }
}

private fun signalIcon(level: Int) = when (level) {
    0 -> R.drawable.ic_signal_zero
    1 -> R.drawable.ic_signal_low
    2 -> R.drawable.ic_signal_medium
    3 -> R.drawable.ic_signal_high
    else -> R.drawable.ic_signal
}

private fun appLabel(context: android.content.Context, pkg: String) = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

/** GPS: primary label colour with a live satellite fix, grey while searching, red crossed out when location is off or not allowed. */
@Composable
private fun GpsStatus() {
    val c = HuTheme.colors
    val gps = rememberGps()
    when (gps.state) {
        Gps.State.OFF -> HuIcon(R.drawable.ic_locate_off, gps.description, size = STATUS_ICON, tint = c.red)
        Gps.State.FIX -> HuIcon(R.drawable.ic_locate_fixed, gps.description, size = STATUS_ICON, tint = c.labelPrimary)
        Gps.State.SEARCHING -> HuIcon(R.drawable.ic_locate_fixed, gps.description, size = STATUS_ICON, tint = c.labelSecondary)
    }
}
