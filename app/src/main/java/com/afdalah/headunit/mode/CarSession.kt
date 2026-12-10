package com.afdalah.headunit.mode

import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import com.afdalah.headunit.system.CellularLink
import com.afdalah.headunit.system.LockScreenService
import com.afdalah.headunit.system.SystemActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reacts to the car's Bluetooth directly (no routine needed, routines become a backup):
 *  - connected: Drive (Night after sunset), screen on, launcher in front with the welcome splash.
 *    The SIM's mobile service comes on (Flight mode off; config `cellular.autoMobileService`) once the
 *    welcome splash is gone.
 *  - disconnected: end Google Maps navigation and close its window, goodbye splash with the Honda logo,
 *    hotspot off and the SIM's service off (Flight mode, Bluetooth kept on), lock the screen, then Tablet underneath, so the next unlock lands on a
 *    clean One UI Home.
 */
class CarSession(private val app: HeadUnitApp) {

    private var farewellJob: Job? = null
    private var dataJob: Job? = null

    fun onCarConnected() {
        val mm = app.modeManager
        farewellJob?.cancel()
        mm.setFarewell(false)
        if (mm.settings.value.headUnitDisabled) return
        if (!mm.state.value.mode.isHeadUnit) mm.request(Mode.DRIVE, ActivationSource.BLUETOOTH)
        Log.i("Car connected: opening the head unit")
        SystemActions.showDashboard(app)
        if (app.configRepository.config.value.cellular.autoMobileService && CellularLink.flightMode.value) {
            dataJob?.cancel()
            dataJob = app.scope.launch {
                // After the welcome splash, so the Internet panel doesn't cover it.
                delay(app.configRepository.config.value.welcome.durationMs.coerceIn(1_500, 6_000).toLong() + 1_000)
                if (CellularLink.setMobileService(app, true) == CellularLink.Outcome.NO_SERVICE) {
                    Log.w("Mobile service: enable Head Unit under Accessibility to switch it with the car")
                }
            }
        }
    }

    /** Google Maps' pop-up (in the map card) would otherwise float over One UI Home; runs under the goodbye screen. */
    private suspend fun closeMapsWindow() { com.afdalah.headunit.system.GoogleMapsWindow.closeWindow(app) }

    fun onCarDisconnected() {
        val mm = app.modeManager
        if (!mm.state.value.mode.isHeadUnit || farewellJob?.isActive == true) return
        Log.i("Car disconnected: goodbye screen, then lock")
        farewellJob = app.scope.launch {
            mm.setFarewell(true)
            // End the trip in Google Maps too (its "Exit navigation" button), then close it once it's hidden.
            val started = System.currentTimeMillis()
            app.inCardNav.stop()
            val wasNavigating = app.notificationHub.exitNavigation()
            if (wasNavigating) closeMapsWindow()
            dataJob?.cancel()
            CellularLink.setHotspot(app, false)
            if (app.configRepository.config.value.cellular.autoMobileService) CellularLink.setMobileService(app, false)
            SystemActions.showDashboard(app)
            val shown = app.configRepository.config.value.welcome.durationMs.coerceIn(1_500, 6_000).toLong() + 400
            delay((shown - (System.currentTimeMillis() - started)).coerceAtLeast(800))
            if (!LockScreenService.lock()) Log.w("Screen lock unavailable: enable Head Unit under Accessibility")
            // Let the screen go dark before the activity hands over to One UI Home.
            delay(800)
            mm.request(Mode.TABLET, ActivationSource.BLUETOOTH)
            mm.setFarewell(false)
            // Now in the background: let its process go too.
            if (wasNavigating) {
                delay(1_500)
                SystemActions.closeMaps(app)
            }
        }
    }
}
