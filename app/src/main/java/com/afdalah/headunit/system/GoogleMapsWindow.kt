package com.afdalah.headunit.system

import com.afdalah.headunit.HeadUnitApp
import com.afdalah.headunit.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Google Maps pop-up the head unit places in the map card. Android lets no app close another app's window,
 * so closing does what a person would: Maps' own "Exit navigation", then focus Maps and press BACK until it is gone
 * (through the accessibility service).
 */
object GoogleMapsWindow {

    private val _open = MutableStateFlow(false)
    /** The head unit put Maps in the card and hasn't closed it since. */
    val open: StateFlow<Boolean> = _open.asStateFlow()

    fun opened() { _open.value = true }

    /** Ends Maps navigation and closes its window. False when the window couldn't be closed (accessibility off). */
    suspend fun close(app: HeadUnitApp): Boolean {
        if (app.notificationHub.exitNavigation()) {
            // Wait for Maps to drop its navigation notification, or the dashboard would put Maps back in the card.
            withTimeoutOrNull(3_000) { while (app.notificationHub.guidance.value != null) delay(100) }
        }
        val closed = closeWindow(app)
        // Without the accessibility service the window stays: keep the close button for another try.
        if (closed) _open.value = false
        Log.i("Google Maps: closed by the head unit (window ${if (closed) "closed" else "left open"})")
        return closed
    }

    /** Focus Maps, then BACK out of route preview and the app. */
    suspend fun closeWindow(app: HeadUnitApp): Boolean {
        if (!LockScreenService.isEnabled || !SystemActions.openMaps(app)) return false
        delay(700)
        repeat(3) {
            LockScreenService.back()
            delay(450)
        }
        return true
    }
}
