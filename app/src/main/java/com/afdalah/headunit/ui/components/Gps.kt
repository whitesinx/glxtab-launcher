package com.afdalah.headunit.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.app
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** GPS connection as the sidebar and trip bar show it. */
data class Gps(val state: State, val accuracyM: Int?) {
    enum class State { OFF, SEARCHING, FIX }

    /** Short value: "±5 m", "Searching", "Off". */
    val value: String get() = when (state) {
        State.FIX -> accuracyM?.let { "±$it m" } ?: "Fixed"
        State.SEARCHING -> "Searching"
        State.OFF -> "Off"
    }

    val description: String get() = when (state) {
        State.FIX -> "GPS fix" + (accuracyM?.let { ", accurate to $it meters" } ?: "")
        State.SEARCHING -> "GPS searching"
        State.OFF -> "GPS off"
    }
}

/**
 * Re-checked every 2 seconds: OFF when location is off or not allowed, FIX with a satellite fix under 10 s old,
 * SEARCHING otherwise.
 */
@Composable
fun rememberGps(): Gps {
    val context = LocalContext.current
    val location by context.app.driving.location.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    val lm = remember { context.getSystemService(LocationManager::class.java) }
    return remember(tick, location) {
        val allowed = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val on = allowed && runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val loc = location
        val ageS = loc?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000_000 }
        when {
            !on -> Gps(Gps.State.OFF, null)
            loc != null && loc.provider == LocationManager.GPS_PROVIDER && ageS != null && ageS < 10 ->
                Gps(Gps.State.FIX, if (loc.hasAccuracy()) loc.accuracy.roundToInt() else null)
            else -> Gps(Gps.State.SEARCHING, null)
        }
    }
}
