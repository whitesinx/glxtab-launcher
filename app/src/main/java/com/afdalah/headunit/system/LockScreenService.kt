package com.afdalah.headunit.system

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.afdalah.headunit.Log
import kotlinx.coroutines.delay

/**
 * Accessibility service used for global actions: lock the screen like the power button does
 * (GLOBAL_ACTION_LOCK_SCREEN, so fingerprint/face unlock keep working), HOME and BACK, plus tapping
 * "Close all" in Recents when the head unit turns off. That button is the only screen content it looks for.
 */
class LockScreenService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        @Volatile private var instance: LockScreenService? = null

        val isEnabled: Boolean get() = instance != null

        fun lock(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false

        /** System HOME: One UI minimizes pop-up windows (e.g. a video beside the sidebar) on HOME. */
        fun home(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        /**
         * Opens Recents and taps One UI's "Close all", which ends every app in the list (the only way left to a
         * normal app: ActivityManager refuses to end other apps' processes). With no recent apps it just goes HOME.
         */
        suspend fun closeAllRecents(): Boolean {
            val s = instance ?: return false
            if (!s.performGlobalAction(GLOBAL_ACTION_RECENTS)) return false
            repeat(15) {
                delay(200)
                val button = s.rootInActiveWindow?.let { findCloseAll(it) }
                if (button != null) {
                    val clicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    Log.i("Recents: Close all ${if (clicked) "tapped" else "not clickable"}")
                    if (clicked) return true
                }
            }
            Log.w("Recents: no Close all button (no recent apps?)")
            s.performGlobalAction(GLOBAL_ACTION_HOME)
            return false
        }

        private fun findCloseAll(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
            root.findAccessibilityNodeInfosByText("Close all")
                .firstNotNullOfOrNull { n -> generateSequence(n) { it.parent }.firstOrNull { it.isClickable } }

        /** BACK to the focused window (used to back out of Google Maps so its pop-up closes). */
        fun back(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        // Android's Wi-Fi panel (Settings.Panel.ACTION_WIFI), as One UI 5.1 lays it out: a Switch, then rows
        // whose title TextView is the network name, and a Done button.

        private fun settingsRoots(): List<AccessibilityNodeInfo> {
            val s = instance ?: return emptyList()
            return runCatching {
                s.windows.mapNotNull { it.root }.filter { it.packageName?.toString() == "com.android.settings" }
            }.getOrDefault(emptyList())
        }

        private fun all(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            yield(root)
            for (i in 0 until root.childCount) root.getChild(i)?.let { yieldAll(all(it)) }
        }

        /** Turns the panel's Wi-Fi switch on; true when it had to (Wi-Fi was off). */
        fun wifiPanelSwitch(on: Boolean): Boolean {
            val sw = settingsRoots().flatMap { all(it).toList() }.firstOrNull { it.className?.toString() == "android.widget.Switch" }
                ?: return false
            if (sw.isChecked == on) return false
            return sw.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        /** Network names listed in the panel. */
        fun wifiPanelNetworks(): Set<String> = settingsRoots().flatMap { all(it).toList() }
            .filter { it.viewIdResourceName?.endsWith("/title") == true }
            .mapNotNull { it.text?.toString() }
            .filter { it != "Wi-Fi" }
            .toSet()

        /** Taps the panel row of network [ssid]. */
        fun wifiPanelTap(ssid: String): Boolean {
            val title = settingsRoots().flatMap { all(it).toList() }
                .firstOrNull { it.viewIdResourceName?.endsWith("/title") == true && it.text?.toString() == ssid } ?: return false
            return generateSequence(title) { it.parent }.firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        }

        // Bluetooth settings (Settings.ACTION_BLUETOOTH_SETTINGS), as One UI 5.1 lays it out: a switch bar whose
        // switch_text reads On/Off, then "Paired devices" rows (title = device name, wrapped in direction marks),
        // then "Available devices".

        private fun foregroundRoots(): List<AccessibilityNodeInfo> {
            val s = instance ?: return emptyList()
            return runCatching {
                s.windows.mapNotNull { it.root }.filter { it.packageName?.toString() != s.packageName }
            }.getOrDefault(emptyList())
        }

        private fun clean(t: CharSequence?) = t?.toString()?.replace(Regex("[\u200E\u200F\u202A-\u202E]"), "")?.trim()

        /** Turns Bluetooth on from its settings screen; true when it had to (it was off). */
        fun bluetoothSwitchOn(): Boolean {
            val nodes = foregroundRoots().flatMap { all(it).toList() }
            val text = nodes.firstOrNull { it.viewIdResourceName?.endsWith("/switch_text") == true } ?: return false
            if (clean(text.text).equals("On", ignoreCase = true)) return false
            val bar = nodes.firstOrNull { it.viewIdResourceName?.endsWith("/switch_bar") == true } ?: return false
            return bar.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        /** Paired device names on the Bluetooth settings screen, in the order shown (One UI: most recent first). */
        fun bluetoothPairedDevices(): List<String> {
            val titles = foregroundRoots().flatMap { all(it).toList() }
                .filter { it.viewIdResourceName?.endsWith("/title") == true }
                .mapNotNull { clean(it.text) }
            val from = titles.indexOf("Paired devices")
            if (from < 0) return emptyList()
            return titles.drop(from + 1).takeWhile { it != "Available devices" }
        }

        /** Taps the paired device [name] (which connects it). */
        fun bluetoothTap(name: String): Boolean {
            val title = foregroundRoots().flatMap { all(it).toList() }
                .firstOrNull { it.viewIdResourceName?.endsWith("/title") == true && clean(it.text) == name } ?: return false
            return generateSequence(title) { it.parent }.firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        }

        // The Internet panel (Settings.Panel.ACTION_INTERNET_CONNECTIVITY) is drawn by System UI on One UI 5.1:
        // the SIM row's switch is com.android.systemui:id/mobile_toggle.

        /** Sets the Internet panel's mobile data switch. Null when the panel isn't on screen yet; true when tapped. */
        fun mobileDataSwitch(on: Boolean): Boolean? {
            val sw = foregroundRoots().flatMap { all(it).toList() }
                .firstOrNull { it.viewIdResourceName?.endsWith("/mobile_toggle") == true } ?: return null
            if (sw.isChecked == on) return false
            return sw.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        /** Closes a System UI or Settings panel with its Done button (or BACK). */
        fun panelDone(): Boolean {
            val done = foregroundRoots().flatMap { all(it).toList() }.firstOrNull {
                it.isClickable && (it.viewIdResourceName?.endsWith("/done") == true || clean(it.text) == "Done")
            }
            return done?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: back()
        }

        // Settings › Mobile Hotspot and Tethering (android.settings.TETHER_SETTINGS) on One UI 5.1: rows with an
        // android:id/title and an android:id/switch_widget; the first row is "Mobile Hotspot".

        /** Sets the Mobile Hotspot switch. Null when its row isn't on screen yet; true when tapped. */
        fun hotspotSwitch(on: Boolean): Boolean? = rowSwitch("Mobile Hotspot", on)

        // Settings › Connections (Settings.ACTION_AIRPLANE_MODE_SETTINGS) on One UI 5.1: rows Wi-Fi, Bluetooth,
        // Airplane mode…, each an android:id/title with an android:id/switch_widget in the same row.

        /** Sets the switch on the Connections row titled [title]. Null when the row isn't on screen yet; true when tapped. */
        fun connectionsSwitch(title: String, on: Boolean): Boolean? = rowSwitch(title, on)

        private fun rowSwitch(title: String, on: Boolean): Boolean? {
            val nodes = foregroundRoots().flatMap { all(it).toList() }
            val t = nodes.firstOrNull { clean(it.text) == title && it.className?.toString() == "android.widget.TextView" }
                ?: return null
            // The row's switch: the Switch level with the title (by screen position, so the tree's shape doesn't matter).
            val tb = android.graphics.Rect().also { t.getBoundsInScreen(it) }
            val sw = nodes.filter { it.className?.toString() == "android.widget.Switch" }.minByOrNull { n ->
                val b = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                if (b.left < tb.right) Int.MAX_VALUE else kotlin.math.abs(b.centerY() - tb.centerY())
            }?.takeIf { n ->
                val b = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                kotlin.math.abs(b.centerY() - tb.centerY()) < tb.height() * 2 + 40
            } ?: return null
            if (sw.isChecked == on) return false
            return sw.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        /** What a page shows, for the log when a switch can't be found. */
        fun describeScreen(): String = foregroundRoots().joinToString(" | ") { r ->
            "${r.packageName}: " + all(r).mapNotNull { clean(it.text)?.takeIf(String::isNotEmpty) }.take(12).joinToString(", ")
        }

        /** Confirms a Settings dialog (its positive button, android:id/button1) if one is open. */
        fun confirmDialog(): Boolean = settingsRoots().flatMap { all(it).toList() }
            .firstOrNull { it.viewIdResourceName == "android:id/button1" && it.isClickable }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false

        /** Closes the panel with its Done button (or BACK). */
        fun wifiPanelDone(): Boolean {
            val done = settingsRoots().flatMap { all(it).toList() }.firstOrNull { it.viewIdResourceName?.endsWith("/done") == true }
            return done?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: back()
        }

        /** Screen bounds of [pkg]'s windows on screen, largest first (a pop-up's content, then its handle strip). */
        private fun windowRects(pkg: String): List<android.graphics.Rect> {
            val s = instance ?: return emptyList()
            return runCatching {
                s.windows.filter { it.root?.packageName?.toString() == pkg }
                    .map { w -> android.graphics.Rect().also { w.getBoundsInScreen(it) } }
                    .sortedByDescending { it.width() * it.height() }
            }.getOrDefault(emptyList())
        }

        /** Screen bounds of [pkg]'s main window (e.g. Google Maps' pop-up), or null when it isn't on screen. */
        fun windowBounds(pkg: String): android.graphics.Rect? = windowRects(pkg).firstOrNull()

        /** A tap at screen point ([x], [y]). */
        suspend fun tap(x: Float, y: Float): Boolean {
            val s = instance ?: return false
            val path = android.graphics.Path().apply { moveTo(x, y) }
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                val ok = s.dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(g: android.accessibilityservice.GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(true)) }
                    override fun onCancelled(g: android.accessibilityservice.GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(false)) }
                }, null)
                if (!ok && cont.isActive) cont.resumeWith(Result.success(false))
            }
        }

        /**
         * Closes [pkg]'s One UI pop-up window with the pop-up's own close button: a tap on the handle at its top
         * shows a button bar (… minimise, full screen, close), and close ends the window and its task, so the next
         * launch gets a fresh window at the bounds asked for. True when the window is gone.
         */
        suspend fun closePopup(pkg: String): Boolean {
            val s = instance ?: return false
            val rects = windowRects(pkg)
            val r = rects.firstOrNull() ?: return true
            val density = s.resources.displayMetrics.density
            // The handle is its own small window above the content; tap it, else the content's top edge.
            val handle = rects.drop(1).firstOrNull { it.width() * it.height() * 20 < r.width() * r.height() }
            if (handle != null) tap(handle.exactCenterX(), handle.exactCenterY()) else tap(r.exactCenterX(), r.top + density)
            delay(600)
            // The bar's close button: by its description when the bar is readable, else at its place on One UI 5.1
            // (the last of six buttons, centred on the window: +111dp across, 11dp down from its top; measured).
            val close = runCatching {
                s.windows.filter { it.root?.packageName?.toString() != pkg }.mapNotNull { it.root }.flatMap { all(it).toList() }
                    .firstOrNull { n ->
                        val d = n.contentDescription?.toString().orEmpty()
                        val b = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                        d.equals("Close", ignoreCase = true) && b.top < r.top + 80 * density && b.centerX() in r.left..r.right
                    }
            }.getOrNull()
            if (close?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                tap(r.exactCenterX() + 111 * density, r.top + 11 * density)
            }
            repeat(10) {
                delay(200)
                if (windowBounds(pkg) == null) return true
            }
            return false
        }

        /** An app's window is on screen (e.g. Google Maps' pop-up in the map card); null when unknown. */
        fun isShowing(pkg: String): Boolean? {
            val s = instance ?: return null
            return runCatching { s.windows.any { w -> w.root?.packageName?.toString() == pkg } }.getOrNull()
        }

        /** The app whose window has focus (e.g. Google Maps' pop-up), or null when unknown. */
        fun focusedPackage(): String? = runCatching { instance?.rootInActiveWindow?.packageName?.toString() }.getOrNull()
    }
}
