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
        // Three groups, split by hairlines: time and mode, apps, the tablet's state (battery, GPS, temperature).
        // Home, theme, Wi-Fi and Bluetooth live in the bottom bar.
        Clock()

        Spacer(Modifier.height(16.dp))
        ModePill(mode, onTap = actions.toggleDebug, onLongPress = actions.openModeMenu)

        SidebarDivider()
        // Pinned shortcuts (Netflix, YouTube, Spotify by default), as many as fit, then App Library. Long-press a
        // shortcut to change it.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val fit = ((maxHeight.value + 12) / (HuDimens.minTarget.value + 12)).toInt()
            val count = (fit - 1).coerceIn(0, settings.sidebarApps.size) // One place kept for App Library.
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
                CircleButton(R.drawable.ic_layout_grid, "App Library", size = HuDimens.minTarget) { actions.openScreen(Screen.LIBRARY) }
            }
        }

        SidebarDivider()
        // The tablet's state, stacked: icon, value, label. Colour only when it means something.
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val b = status.battery
            SideStat(
                if (b.plugged) R.drawable.ic_battery_charging else R.drawable.ic_battery_medium,
                "${b.level}%", if (b.plugged) "Charging" else "Battery",
                tint = if (b.plugged) c.green else c.labelPrimary,
            )
            val gps = rememberGps()
            SideStat(
                if (gps.state == Gps.State.OFF) R.drawable.ic_locate_off else R.drawable.ic_locate_fixed,
                gps.value, "GPS",
                tint = when (gps.state) { Gps.State.FIX -> c.green; Gps.State.SEARCHING -> c.orange; Gps.State.OFF -> c.red },
            )
            SideStat(
                R.drawable.ic_thermometer, "${b.tempC.roundToInt()}°C", if (b.overheating) "Hot" else "Tablet",
                tint = if (b.overheating) c.orange else c.labelPrimary,
            )
        }
    }
}

@Composable
private fun SideStat(icon: Int, value: String, label: String, tint: androidx.compose.ui.graphics.Color) {
    Column(
        Modifier.semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HuIcon(icon, null, size = STATUS_ICON, tint = tint)
        // The icon carries the state's colour; the figure stays primary, so no stat shouts.
        HuText(value, HuTheme.type.headline, maxLines = 1, textAlign = TextAlign.Center)
        HuText(label, HuTheme.type.caption, color = HuTheme.colors.labelSecondary, maxLines = 1, textAlign = TextAlign.Center)
    }
}

private val STATUS_ICON = 28.dp

/** Hairline between the sidebar's groups, with equal space above and below. */
@Composable
private fun SidebarDivider() {
    Box(Modifier.padding(vertical = 16.dp).width(56.dp).height(1.dp).background(HuTheme.colors.glassBorder))
}

/** Dark/light switch. Night Drive and Standby are always dark, so it is dimmed there. */
@Composable
internal fun ThemeToggle(mode: Mode, dark: Boolean, size: androidx.compose.ui.unit.Dp = HuDimens.minTarget, onChange: (Boolean) -> Unit) {
    val alwaysDark = mode == Mode.NIGHT || mode == Mode.STANDBY
    CircleButton(
        icon = if (dark || alwaysDark) R.drawable.ic_moon else R.drawable.ic_sun,
        contentDescription = when {
            alwaysDark -> "Dark mode, always on in ${mode.label}"
            dark -> "Dark mode on. Switch to light mode"
            else -> "Light mode on. Switch to dark mode"
        },
        size = size,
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


private fun appLabel(context: android.content.Context, pkg: String) = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

