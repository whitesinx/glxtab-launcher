package com.afdalah.headunit.system

import android.content.Intent
import android.provider.Settings
import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import com.afdalah.headunit.sensors.NetworkType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

/**
 * The Wi-Fi button. Android lets no ordinary app join a network itself, so this opens Android's Wi-Fi panel and,
 * through the head unit's accessibility service, turns Wi-Fi on if needed and taps the most used known network
 * on the list ([WifiHistory]), then closes the panel once connected. Without the service, or when no known
 * network is in range, the panel stays open to pick one by hand.
 */
object WifiConnector {

    enum class Outcome { CONNECTED, PICK_BY_HAND, NO_SERVICE }

    private val _busy = MutableStateFlow(false)
    /** Connecting: the button shows "Connecting…". */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    suspend fun connect(app: HeadUnitApp): Outcome {
        if (_busy.value) return Outcome.PICK_BY_HAND
        _busy.value = true
        try {
            openPanel(app)
            if (!LockScreenService.isEnabled) return Outcome.NO_SERVICE
            delay(1_200)
            // Wi-Fi off: flip the panel's switch, then give it time to scan.
            if (LockScreenService.wifiPanelSwitch(on = true)) delay(5_000)
            val known = app.wifiHistory.entries.value.map { it.ssid }
            var target: String? = null
            for (i in 0 until 16) {
                val listed = LockScreenService.wifiPanelNetworks()
                target = known.firstOrNull { it in listed }
                if (target != null) break
                delay(500)
            }
            if (target == null) {
                Log.i("Wi-Fi: no known network in range; panel left open")
                return Outcome.PICK_BY_HAND
            }
            if (app.status.state.value.network.wifiName == target) {
                LockScreenService.wifiPanelDone()
                return Outcome.CONNECTED
            }
            LockScreenService.wifiPanelTap(target)
            Log.i("Wi-Fi: joining the most used network in range")
            val joined = withTimeoutOrNull(20_000) {
                app.status.state.first { it.network.type == NetworkType.WIFI && it.network.wifiName == target }
            } != null
            if (joined) LockScreenService.wifiPanelDone()
            return if (joined) Outcome.CONNECTED else Outcome.PICK_BY_HAND
        } finally {
            _busy.value = false
        }
    }

    fun openPanel(app: HeadUnitApp) {
        runCatching {
            app.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            app.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
