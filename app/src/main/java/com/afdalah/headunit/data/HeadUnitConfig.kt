package com.afdalah.headunit.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * User-editable configuration (config.json). Every field has a default so a partial
 * or older file still loads; unknown keys are ignored.
 */
@Serializable
data class HeadUnitConfig(
    val version: Int = 1,
    /** Exact Bluetooth name of the car. Used for the boot-restore rule. */
    val carBluetoothName: String = "[CAR_BLUETOOTH_NAME]",
    /** Global accent; a profile's accentColor overrides it. */
    val accentColor: String = "#0A84FF",
    val navigation: NavigationConfig = NavigationConfig(),
    val dock: List<DockApp> = DEFAULT_DOCK,
    val autoSwitch: AutoSwitchConfig = AutoSwitchConfig(),
    val notifications: NotificationConfig = NotificationConfig(),
    /**
     * Video apps open while the car is moving (for passengers). False brings back the lock:
     * "Video apps are available when parked". The driver must not watch (UU LLAJ).
     */
    val videoWhileMoving: Boolean = true,
    /** Apps treated as video: opened in the area beside the sidebar; blocked while moving if videoWhileMoving is false. */
    val videoPackages: List<String> = listOf(
        "com.google.android.youtube",
        "com.netflix.mediaclient",
        "com.disney.disneyplus",
        "com.amazon.avod.thirdpartyclient",
        "tv.twitch.android.app",
    ),
    val profiles: Profiles = Profiles(),
    val welcome: WelcomeConfig = WelcomeConfig(),
    /** Fuel prices shown on SPBU in the map card. No free price API exists: update monthly (prices change on the 1st). */
    val fuelPrices: FuelPrices = FuelPrices(),
    val obd: ObdConfig = ObdConfig(),
    val cellular: CellularConfig = CellularConfig(),
)

@Serializable
data class NavigationConfig(
    /** "google_maps" or "waze" — used for the Home/Work quick destinations. */
    val preferredApp: String = "google_maps",
    val home: Destination = Destination("Home", "[HOME_ADDRESS]"),
    val work: Destination = Destination("Work", "[WORK_ADDRESS]"),
    /** While Google Maps navigates, show it as a window over the dashboard's map card. */
    val mapsInCard: Boolean = true,
    /**
     * Navigate inside the map card (free: OpenStreetMap routes from the public Valhalla server, no live traffic).
     * Off: Where to?, Home and Work open Google Maps or Waze as before.
     */
    val inCard: Boolean = true,
    /** Spoken prompts for in-card navigation. */
    val voice: Boolean = true,
    /** Toll roads for in-card routes: "prefer" (default), "auto" (no preference) or "avoid". */
    val tolls: String = "prefer",
    /** The car's plate, e.g. "B 1234 XYZ": in-card routes avoid ganjil-genap roads when it may not use them. Empty: off. */
    val plateNumber: String = "",
    val oddEven: OddEvenConfig = OddEvenConfig(),
    /** Keep in-card destinations (on the tablet only) and list the most used in Where to?. */
    val history: Boolean = true,
    /** Places whose name contains one of these words are never kept in the history. */
    val privateWords: List<String> = listOf(
        "spa", "massage", "pijat", "refleksi", "reflexology", "sauna", "bar", "pub", "lounge", "nightclub",
        "night club", "club malam", "diskotek", "discotheque", "karaoke", "casino",
    ),
)

/** Jakarta's odd-even plate rule (Pergub DKI 88/2019 and later changes); edit when the city changes it. */
@Serializable
data class OddEvenConfig(
    /** Restricted hours on weekdays, local time, end exclusive. */
    val hours: List<String> = listOf("06:00-10:00", "16:00-21:00"),
    /** Dates the rule is off (public holidays), e.g. "2026-12-25". Weekends are always off. */
    val holidays: List<String> = emptyList(),
    /** Road names (or the distinctive part); a route road matches when its name contains one. */
    val roads: List<String> = DEFAULT_ODD_EVEN_ROADS,
)

val DEFAULT_ODD_EVEN_ROADS = listOf(
    "Medan Merdeka Barat", "Thamrin", "Sudirman", "Sisingamangaraja", "Panglima Polim", "Fatmawati",
    "Suryopranoto", "Balikpapan", "Kyai Caringin", "Tomang Raya", "S. Parman", "Gatot Subroto", "Haryono",
    "Rasuna Said", "Panjaitan", "Ahmad Yani", "A. Yani", "Pramuka", "Salemba Raya", "Kramat Raya", "Senen Raya",
    "Gunung Sahari", "Gajah Mada", "Hayam Wuruk", "Majapahit", "Pintu Besar Selatan",
)

@Serializable
data class FuelPrice(val product: String, val rupiah: Int)

/** Per-brand fuel prices; brands are matched case-insensitively against the station's map name. */
@Serializable
data class FuelPrices(
    /** ISO date the prices took effect, e.g. "2026-12-01". */
    val asOf: String = "2026-12-01",
    val region: String = "DKI Jakarta",
    val brands: Map<String, List<FuelPrice>> = DEFAULT_FUEL_PRICES,
)

/** December 2026, DKI Jakarta (operators' published price lists, as reported 1–6 Dec 2026). */
val DEFAULT_FUEL_PRICES: Map<String, List<FuelPrice>> = linkedMapOf(
    "pertamina" to listOf(
        FuelPrice("Pertalite", 10_000), FuelPrice("Pertamax", 15_950), FuelPrice("Pertamax Green 95", 19_150),
        FuelPrice("Pertamax Turbo", 19_600), FuelPrice("Biosolar", 6_800), FuelPrice("Dexlite", 23_700),
        FuelPrice("Pertamina Dex", 25_200),
    ),
    "shell" to listOf(FuelPrice("V-Power Nitro+", 19_600), FuelPrice("V-Power Diesel", 25_420)),
    "bp" to listOf(FuelPrice("BP 92", 16_130), FuelPrice("BP Ultimate", 19_330), FuelPrice("BP Ultimate Diesel", 25_420)),
    "vivo" to listOf(FuelPrice("Revvo 92", 16_130), FuelPrice("Revvo 95", 19_330), FuelPrice("Diesel Primus", 25_420)),
)

@Serializable
data class Destination(val label: String, val address: String) {
    val isConfigured: Boolean get() = address.isNotBlank() && !address.startsWith("[")
}

@Serializable
data class DockApp(val label: String, @SerialName("package") val packageName: String)

@Serializable
data class AutoSwitchConfig(
    /** Above this GPS speed the vehicle is "moving" (distraction rules on). */
    val movingSpeedKmh: Float = 8f,
    /** Moving -> stopped only after the speed stays below the threshold this long. */
    val stoppedDebounceSec: Int = 5,
    /** Drive -> Parked after being stopped this long. 0 disables the auto switch. */
    val parkAfterStoppedSec: Int = 120,
    /** Switch Drive <-> Night Drive at sunset/sunrise. */
    val sunBasedNight: Boolean = true,
    /** Head-unit modes only: enter Standby when external power is lost. */
    val standbyOnPowerLoss: Boolean = true,
)

@Serializable
data class NotificationConfig(
    val bannerSeconds: Int = 6,
    val maxTextChars: Int = 80,
    val blockedPackages: List<String> = emptyList(),
)

@Serializable
data class Profiles(
    val tablet: ModeProfile = ModeProfile(),
    val drive: ModeProfile = ModeProfile(theme = "auto", keepScreenOn = true, immersive = true),
    val night: ModeProfile = ModeProfile(
        theme = "dark", palette = "night", accentColor = "#FF9F0A",
        brightness = 0.35f, keepScreenOn = true, immersive = true,
    ),
    val parked: ModeProfile = ModeProfile(theme = "auto", keepScreenOn = true, immersive = true),
    val standby: ModeProfile = ModeProfile(
        theme = "dark", palette = "night", brightness = 0.02f,
        keepScreenOn = true, immersive = true, sleepAfterSec = 120,
    ),
)

@Serializable
data class ModeProfile(
    /** "auto" (follows the sidebar dark/light toggle, dark by default), "dark" or "light". */
    val theme: String = "auto",
    /** "standard" or "night" (dimmer, warmer). */
    val palette: String = "standard",
    val accentColor: String? = null,
    /** Window brightness 0..1, or null to follow the system. */
    val brightness: Float? = null,
    val keepScreenOn: Boolean = false,
    val immersive: Boolean = false,
    /** Standby only: release keep-screen-on after this many seconds so the device can sleep. */
    val sleepAfterSec: Int = 0,
)

@Serializable
data class WelcomeConfig(
    /** Splash shown when the head unit starts from Tablet (car connected, routine, deep link), and on disconnect. */
    val enabled: Boolean = true,
    /** "honda" (official H mark + wordmark) or "none". */
    val logo: String = "honda",
    val title: String = "Welcome, Habibi",
    /** Shown when the car disconnects, before the screen locks. */
    val farewellTitle: String = "Goodbye, Habibi",
    val durationMs: Int = 2_600,
)

@Serializable
data class ObdConfig(
    /** Phase 2: ELM327 over Bluetooth. The dashboard card slot exists already. */
    val enabled: Boolean = false,
    val adapterName: String = "OBDII",
)

@Serializable
data class CellularConfig(
    /**
     * The SIM's mobile service follows the car: Flight mode off when the car connects, on when it disconnects
     * (Wi-Fi and Bluetooth stay on). Needs the accessibility service and `airplane_mode_radios` set (README).
     */
    val autoMobileService: Boolean = true,
    /**
     * The Mobile Hotspot's name and password, for the QR code beside the hotspot button. Android doesn't let an app
     * read them: copy them from Settings › Connections › Mobile Hotspot and Tethering › Mobile Hotspot. Empty: no QR.
     */
    val hotspotName: String = "",
    val hotspotPassword: String = "",
)

/** Sidebar shortcuts until the user picks their own (long-press a sidebar icon while parked). */
val DEFAULT_SIDEBAR_APPS = listOf(
    "com.netflix.mediaclient",
    "com.google.android.youtube",
    "com.spotify.music",
)

val DEFAULT_DOCK = listOf(
    DockApp("Maps", "com.google.android.apps.maps"),
    DockApp("Spotify", "com.spotify.music"),
    DockApp("Phone", "com.samsung.android.dialer"),
    DockApp("Messages", "com.samsung.android.messaging"),
    DockApp("Podcasts", "au.com.shiftyjelly.pocketcasts"),
    DockApp("Camera", "com.sec.android.app.camera"),
)
