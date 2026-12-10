package com.afdalah.headunit.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The SIM's mobile service and the Mobile Hotspot. Android 13 lets no ordinary app switch any of them, so this
 * flips One UI's own switches through the head unit's accessibility service ([LockScreenService]):
 *  - mobile service: Flight mode on Settings › Connections. One UI refuses to turn off the only SIM in SIM
 *    manager, so Flight mode is the one way to power the cellular radio down. With `airplane_mode_radios` set
 *    to `cell,nfc,wimax` (adb, once; README) Wi-Fi stays on; Bluetooth goes off regardless, so it's switched
 *    straight back on from the same page, or the car couldn't connect to bring the SIM back;
 *  - mobile data (before the hotspot starts): the Internet panel's `mobile_toggle` switch;
 *  - hotspot: Settings › Mobile Hotspot and Tethering, the switch on the "Mobile Hotspot" row.
 * Reading the states needs no permission: Settings.Global, and the sticky WIFI_AP_STATE_CHANGED broadcast.
 * Nothing is tapped when a switch is already where it should be.
 */
object CellularLink {

    enum class Outcome { DONE, NO_SERVICE, FAILED }

    private val _dataOn = MutableStateFlow(false)
    val dataOn: StateFlow<Boolean> = _dataOn.asStateFlow()

    private val _flightMode = MutableStateFlow(false)
    /** Flight mode on: the SIM's service is off. */
    val flightMode: StateFlow<Boolean> = _flightMode.asStateFlow()

    private val _bluetoothOn = MutableStateFlow(true)

    private val _hotspotOn = MutableStateFlow(false)
    val hotspotOn: StateFlow<Boolean> = _hotspotOn.asStateFlow()

    private val _clients = MutableStateFlow(0)
    /**
     * Devices on the hotspot, from `dumpsys wifi` (needs `adb shell pm grant com.afdalah.headunit
     * android.permission.DUMP`, once). 0 without it.
     */
    val clients: StateFlow<Int> = _clients.asStateFlow()

    private val _busy = MutableStateFlow(false)
    /** Switching: the hotspot button shows "Turning on…". */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val lock = Mutex()

    private const val AP_ACTION = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val AP_ENABLED = 13

    fun init(context: Context) {
        val cr = context.contentResolver
        fun readData() { _dataOn.value = Settings.Global.getInt(cr, "mobile_data", 0) == 1 }
        fun readFlight() { _flightMode.value = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }
        fun readBt() { _bluetoothOn.value = Settings.Global.getInt(cr, Settings.Global.BLUETOOTH_ON, 0) == 1 }
        readData(); readFlight(); readBt()
        fun watch(name: String, read: () -> Unit) = cr.registerContentObserver(Settings.Global.getUriFor(name), false,
            object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) = read() })
        watch("mobile_data", ::readData)
        watch(Settings.Global.AIRPLANE_MODE_ON, ::readFlight)
        watch(Settings.Global.BLUETOOTH_ON, ::readBt)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                _hotspotOn.value = i.getIntExtra("wifi_state", 0) == AP_ENABLED
            }
        }
        // A system broadcast; exported so it reaches us on Android 13. The sticky copy gives the state now.
        val sticky = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, IntentFilter(AP_ACTION), Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, IntentFilter(AP_ACTION))
        }
        sticky?.let { _hotspotOn.value = it.getIntExtra("wifi_state", 0) == AP_ENABLED }
    }

    /**
     * Hotspot state and clients, polled: One UI doesn't deliver WIFI_AP_STATE_CHANGED to ordinary apps, so the
     * hotspot counts as on while its interface (swlan0 on One UI, ap0/softap0 elsewhere) is up with an address.
     */
    suspend fun monitor() {
        var tick = 0
        while (true) {
            val on = withContext(Dispatchers.IO) { apInterfaceUp() }
            _hotspotOn.value = on
            if (!on) _clients.value = 0
            else if (tick % 3 == 0) withContext(Dispatchers.IO) { readClients() }?.let { _clients.value = it }
            tick++
            delay(if (_busy.value) 500 else 2_000)
        }
    }

    private fun apInterfaceUp(addressNeeded: Boolean = true): Boolean = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { n ->
            (n.name == "swlan0" || n.name.startsWith("ap") || n.name.startsWith("softap")) &&
                n.isUp && (!addressNeeded || n.interfaceAddresses.any { it.address is java.net.Inet4Address })
        }
    }.getOrDefault(false)

    private var dumpWarned = false

    /** The running hotspot's client count from `dumpsys wifi`: the SoftApManager block whose interface is up. */
    private fun readClients(): Int? = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "wifi"))
        var up = false
        var count: Int? = null
        var n = 0
        val head = StringBuilder()
        p.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (n++ < 3) head.append(line.take(160)).append(" / ")
                val l = line.trim()
                if (l.startsWith("mIfaceIsUp:")) up = l.endsWith("true")
                else if (l.startsWith("getConnectedClientList().size():") && up) {
                    count = l.substringAfter(':').trim().toIntOrNull()
                    up = false
                }
            }
        }
        p.waitFor()
        if (count == null && !dumpWarned) {
            dumpWarned = true
            val err = p.errorStream.bufferedReader().readText().take(300)
            Log.w("Hotspot clients: no count from dumpsys ($n lines: $head err: $err)")
        }
        count
    }.getOrNull()

    /**
     * The SIM's whole mobile service: [on] = Flight mode off. Turning it off also turns Bluetooth back on, which
     * Flight mode switches off on One UI 5.1 whatever `airplane_mode_radios` says.
     */
    suspend fun setMobileService(app: HeadUnitApp, on: Boolean): Outcome = lock.withLock {
        val needBt = !on // After Flight mode: Bluetooth must be on.
        if (_flightMode.value == !on && (!needBt || _bluetoothOn.value)) return Outcome.DONE
        if (!LockScreenService.isEnabled) return Outcome.NO_SERVICE
        app.startActivity(
            Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        var shown = false
        for (i in 0 until 15) {
            delay(300)
            if (LockScreenService.connectionsSwitch("Airplane mode", !on) != null) { shown = true; break }
        }
        var reached = shown && withTimeoutOrNull(8_000) { _flightMode.first { it == !on } } != null
        if (reached && needBt) {
            // Bluetooth drops a moment after Flight mode starts: wait for that, then switch it back on.
            withTimeoutOrNull(4_000) { _bluetoothOn.first { !it } }
            LockScreenService.connectionsSwitch("Bluetooth", true)
            reached = withTimeoutOrNull(8_000) { _bluetoothOn.first { it } } != null
            if (!reached) Log.w("Flight mode: Bluetooth didn't come back on; the car can't reconnect")
        }
        delay(300)
        LockScreenService.back()
        Log.i("Mobile service ${if (on) "on" else "off"}: ${if (reached) "done" else "not confirmed"}")
        return if (reached) Outcome.DONE else Outcome.FAILED
    }

    /** Turns the SIM's mobile data on or off with the Internet panel's switch. */
    suspend fun setMobileData(app: HeadUnitApp, on: Boolean): Outcome = lock.withLock {
        if (_dataOn.value == on) return Outcome.DONE
        if (!LockScreenService.isEnabled) return Outcome.NO_SERVICE
        app.startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var tapped = false
        for (i in 0 until 15) {
            delay(300)
            // Null until the panel is drawn; then it taps the switch unless it's already there.
            if (LockScreenService.mobileDataSwitch(on) != null) { tapped = true; break }
        }
        val reached = tapped && withTimeoutOrNull(8_000) { _dataOn.first { it == on } } != null
        delay(300)
        LockScreenService.panelDone()
        Log.i("Mobile data ${if (on) "on" else "off"}: ${if (reached) "done" else "not confirmed"}")
        return if (reached) Outcome.DONE else Outcome.FAILED
    }

    /**
     * Turns the Mobile Hotspot on or off from its settings page, then leaves the page. Turning it on switches
     * mobile data on first (a hotspot without data shares nothing). One UI drops a Wi-Fi connection when the
     * hotspot starts.
     */
    suspend fun setHotspot(app: HeadUnitApp, on: Boolean): Outcome {
        if (_hotspotOn.value == on) return Outcome.DONE
        if (!LockScreenService.isEnabled) return Outcome.NO_SERVICE
        _busy.value = true
        try {
            if (on && _flightMode.value) setMobileService(app, true).also { if (it == Outcome.DONE) delay(3_000) }
            if (on && !_dataOn.value) setMobileData(app, true)
            return lock.withLock {
                app.startActivity(
                    Intent("android.settings.TETHER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
                // On the tablet Settings opens two-pane through a deep link first: allow it time to draw.
                // Tap once only: One UI's switch keeps reporting its old state to accessibility for a while, and
                // a second tap would turn the hotspot straight back off (seen on the device).
                var tapped = false
                var found = false
                for (i in 0 until 40) {
                    delay(250)
                    val r = LockScreenService.hotspotSwitch(on) ?: continue
                    found = true
                    tapped = r
                    break
                }
                if (!found) Log.w("Hotspot: switch not found. Screen: ${LockScreenService.describeScreen()}")
                // Then watch the hotspot's interface, confirming a dialog if One UI asks first.
                val reached = found && withTimeoutOrNull(if (tapped) 10_000L else 3_000L) {
                    while (apInterfaceUp(addressNeeded = false) != on) {
                        LockScreenService.confirmDialog()
                        delay(250)
                    }
                } != null
                LockScreenService.back()
                _hotspotOn.value = apInterfaceUp(addressNeeded = false)
                Log.i("Hotspot ${if (on) "on" else "off"}: ${if (reached) "done" else if (found) "not confirmed" else "switch not found"}")
                if (reached) Outcome.DONE else Outcome.FAILED
            }
        } finally {
            _busy.value = false
        }
    }

    /** Standard Wi-Fi QR payload (what phone cameras read): `WIFI:T:WPA;S:<name>;P:<password>;;`. */
    fun wifiQrPayload(ssid: String, password: String): String {
        fun esc(s: String) = s.replace(Regex("""([\\;,:"])"""), """\\$1""")
        return if (password.isEmpty()) "WIFI:T:nopass;S:${esc(ssid)};;"
        else "WIFI:T:WPA;S:${esc(ssid)};P:${esc(password)};;"
    }
}
