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

    /**
     * Google Maps keeps one task, and Android keeps an existing pop-up's size when Maps is opened again; so a
     * window left from a smaller card would stay small. A moment after opening Maps in [card], check its window;
     * if it doesn't fill the card, close the pop-up and open Maps again ([reopen]), which then fits.
     */
    suspend fun fitToCard(card: android.graphics.Rect, reopen: () -> Boolean) {
        delay(1_400)
        val w = LockScreenService.windowBounds(SystemActions.GOOGLE_MAPS) ?: return
        val fits = kotlin.math.abs(w.width() - card.width()) < FIT_PX && kotlin.math.abs(w.height() - card.height()) < FIT_PX &&
            kotlin.math.abs(w.left - card.left) < FIT_PX
        if (fits) return
        Log.i("Google Maps: window $w does not fit the card $card; reopening")
        if (!LockScreenService.closePopup(SystemActions.GOOGLE_MAPS)) {
            Log.w("Google Maps: could not close the old pop-up")
            return
        }
        delay(700)
        if (reopen()) opened()
    }

    private const val FIT_PX = 48

    /**
     * Whether a Maps window is on screen, from the accessibility service (falls back to what the head unit
     * remembers). Polled by the trip bar's close button.
     */
    fun refresh() {
        LockScreenService.isShowing(SystemActions.GOOGLE_MAPS)?.let { _open.value = it }
    }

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

    /**
     * Focus Maps, then BACK one screen at a time (navigation, route preview, directions, search, Explore…) until
     * Maps no longer has focus: how many screens Maps has open differs. At most [MAX_BACKS] presses.
     */
    suspend fun closeWindow(app: HeadUnitApp): Boolean {
        if (!LockScreenService.isEnabled || !SystemActions.openMaps(app)) return false
        // Wait for Maps to take focus (it may be minimised or behind).
        for (i in 0 until 10) {
            if (LockScreenService.focusedPackage() == SystemActions.GOOGLE_MAPS) break
            delay(150)
        }
        delay(300)
        var presses = 0
        while (presses < MAX_BACKS) {
            val focused = LockScreenService.focusedPackage()
            if (focused != null && focused != SystemActions.GOOGLE_MAPS) break
            LockScreenService.back()
            presses++
            delay(450)
        }
        val gone = LockScreenService.focusedPackage() != SystemActions.GOOGLE_MAPS
        Log.i("Google Maps: $presses BACK presses, ${if (gone) "closed" else "still open"}")
        return gone
    }

    private const val MAX_BACKS = 8
}
