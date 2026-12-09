package com.afdalah.headunit.system

import android.content.Intent
import android.provider.Settings
import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Bluetooth button. No ordinary app may connect a Bluetooth device itself, so this opens Bluetooth settings
 * and, through the head unit's accessibility service, turns Bluetooth on if needed and taps paired devices, most
 * used first ([ConnectionHistory]), then the rest in One UI's order, until one connects (at most [TRIES]); then it
 * goes back to the head unit. Without the service, or when none connects, the settings screen stays open.
 */
object BluetoothConnector {

    enum class Outcome { CONNECTED, PICK_BY_HAND, NO_SERVICE }

    private const val TRIES = 3
    private const val WAIT_MS = 10_000L

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    suspend fun connect(app: HeadUnitApp): Outcome {
        if (_busy.value) return Outcome.PICK_BY_HAND
        _busy.value = true
        try {
            openSettings(app)
            if (!LockScreenService.isEnabled) return Outcome.NO_SERVICE
            delay(1_500)
            if (LockScreenService.bluetoothSwitchOn()) delay(3_000)
            var paired = emptyList<String>()
            for (i in 0 until 10) {
                paired = LockScreenService.bluetoothPairedDevices()
                if (paired.isNotEmpty()) break
                delay(400)
            }
            val known = app.btHistory.entries.value.map { it.ssid }
            val order = known.filter { it in paired } + paired.filter { it !in known }
            for (name in order.take(TRIES)) {
                if (!LockScreenService.bluetoothTap(name)) continue
                Log.i("Bluetooth: trying a paired device")
                val ok = withTimeoutOrNull(WAIT_MS) { app.status.state.first { it.bluetooth.connected.isNotEmpty() } } != null
                if (ok) {
                    delay(600)
                    LockScreenService.back()
                    return Outcome.CONNECTED
                }
            }
            Log.i("Bluetooth: nothing connected; settings left open")
            return Outcome.PICK_BY_HAND
        } finally {
            _busy.value = false
        }
    }

    fun openSettings(app: HeadUnitApp) {
        runCatching { app.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w("Bluetooth settings did not open", it) }
    }
}
