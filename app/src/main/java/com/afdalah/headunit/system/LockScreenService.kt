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

        /** Closes the panel with its Done button (or BACK). */
        fun wifiPanelDone(): Boolean {
            val done = settingsRoots().flatMap { all(it).toList() }.firstOrNull { it.viewIdResourceName?.endsWith("/done") == true }
            return done?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: back()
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
