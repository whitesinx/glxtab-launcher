package com.afdalah.headunit.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.afdalah.headunit.system.LockScreenService
import com.afdalah.headunit.system.SystemActions
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.app
import com.afdalah.headunit.debug.DebugHooks
import com.afdalah.headunit.mode.ActivationSource
import com.afdalah.headunit.mode.Mode
import com.afdalah.headunit.ui.components.OverlayWindow
import com.afdalah.headunit.ui.components.canDrawOverlays
import com.afdalah.headunit.ui.dashboard.Dashboard
import com.afdalah.headunit.ui.library.AppLibraryScreen
import com.afdalah.headunit.ui.lyrics.KaraokeScreen
import com.afdalah.headunit.ui.overlays.CallOverlay
import com.afdalah.headunit.ui.overlays.HeadUnitDisabledScreen
import com.afdalah.headunit.ui.overlays.HintBanner
import com.afdalah.headunit.ui.overlays.ModeMenu
import com.afdalah.headunit.ui.overlays.NotificationBannerHost
import com.afdalah.headunit.ui.overlays.StandbyScreen
import com.afdalah.headunit.ui.overlays.FarewellSplash
import com.afdalah.headunit.ui.overlays.WelcomeSplash
import com.afdalah.headunit.ui.settings.SettingsScreen
import com.afdalah.headunit.ui.sidebar.Sidebar
import com.afdalah.headunit.ui.theme.HuMotion
import com.afdalah.headunit.ui.theme.HuTheme
import com.afdalah.headunit.ui.theme.HuBackground
import com.afdalah.headunit.ui.theme.ThemeStyle
import com.afdalah.headunit.ui.theme.resolveColors

enum class Screen { DASHBOARD, LIBRARY, SETTINGS, KARAOKE }

/** Actions the screens need, so they stay free of app/singleton lookups. */
class HeadUnitActions(
    val openScreen: (Screen) -> Unit,
    val launchApp: (String) -> Unit,
    val showHint: (String) -> Unit,
    val openModeMenu: () -> Unit,
    val toggleDebug: () -> Unit,
    /** Long-press on a sidebar shortcut: pick another app for that slot from the App Library. */
    val pickSidebarApp: (slot: Int) -> Unit,
    /** Sidebar Home: dashboard, and hides a video window opened beside the sidebar. */
    val goHome: () -> Unit,
)

@Composable
fun HeadUnitRoot(
    showDisabledPrompt: Boolean,
    homeSignal: Int,
    onDismissDisabledPrompt: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val modeState by app.modeManager.state.collectAsStateWithLifecycle()
    val settings by app.modeManager.settings.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val driving by app.driving.state.collectAsStateWithLifecycle()
    val welcomePending by app.modeManager.welcomePending.collectAsStateWithLifecycle()
    val farewell by app.modeManager.farewell.collectAsStateWithLifecycle()

    val mode = modeState.mode
    val profile = app.configRepository.profileFor(mode)
    val colors = resolveColors(profile, config.accentColor, settings.accentOverride, settings.darkTheme, settings.highContrast, ThemeStyle.fromId(settings.themeStyle))
    val moving = driving.isMoving

    var screen by rememberSaveable { mutableStateOf(Screen.DASHBOARD) }
    var menuOpen by remember { mutableStateOf(false) }
    var debugVisible by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var pickSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    // Screen px of the area beside the sidebar; video apps open as a window exactly over it.
    val contentBounds = remember { arrayOfNulls<Rect>(1) }
    val view = LocalView.current
    val videoWindowOpen = remember { booleanArrayOf(false) }

    // HOME pressed while already in the head unit -> back to the dashboard.
    LaunchedEffect(homeSignal) { screen = Screen.DASHBOARD; menuOpen = false; pickSlot = null }

    // A greeting that can't be shown now (moving, or turned off) is dropped, not deferred.
    LaunchedEffect(welcomePending, moving, config.welcome.enabled) {
        if (welcomePending && (moving || !config.welcome.enabled)) app.modeManager.consumeWelcome()
    }

    // Distraction rule: no keyboard while moving.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(moving) { if (moving) { keyboard?.hide(); menuOpen = false; pickSlot = null } }
    LaunchedEffect(screen) { if (screen != Screen.LIBRARY) pickSlot = null }

    // Always consume BACK: on the dashboard it must not finish the HOME activity.
    BackHandler(enabled = mode.isHeadUnit) {
        if (menuOpen) menuOpen = false else screen = Screen.DASHBOARD
    }

    RequestCorePermissionsOnce(enabled = mode.isHeadUnit && !moving)

    val actions = remember {
        HeadUnitActions(
            openScreen = { screen = it },
            launchApp = { pkg ->
                if (app.driving.state.value.isMoving && app.apps.isVideo(pkg) && !app.configRepository.config.value.videoWhileMoving) {
                    hint = "Video apps are available when parked"
                } else if ((app.apps.isVideo(pkg) || mapsWindowShown(app)) &&
                    contentBounds[0]?.let { SystemActions.openInBounds(context, pkg, it) } == true
                ) {
                    // Like karaoke: the app fills the area beside the sidebar, which stays usable. While Maps sits in
                    // the map card as a pop-up, every app opens this way: One UI keeps pop-ups above fullscreen apps,
                    // so a fullscreen launch would land behind Maps and look like the tap did nothing.
                    videoWindowOpen[0] = true
                    app.modeManager.pushRecent(pkg)
                } else if (app.apps.launch(pkg)) {
                    app.modeManager.pushRecent(pkg)
                } else {
                    hint = "App not installed"
                }
            },
            showHint = { hint = it },
            openModeMenu = {
                if (app.driving.state.value.isMoving) hint = "Mode menu is available when parked" else menuOpen = true
            },
            toggleDebug = { if (DebugHooks.ENABLED) debugVisible = !debugVisible },
            goHome = {
                screen = Screen.DASHBOARD
                // Our own activity can't come in front of a pop-up window; a system HOME minimizes it.
                if (videoWindowOpen[0] && LockScreenService.home()) videoWindowOpen[0] = false
            },
            pickSidebarApp = { slot ->
                if (app.driving.state.value.isMoving) {
                    hint = "Change shortcuts when parked"
                } else {
                    pickSlot = slot
                    screen = Screen.LIBRARY
                }
            },
        )
    }

    HuTheme(colors = colors, isMoving = moving, highContrast = settings.highContrast) {
        val c = HuTheme.colors
        Box(Modifier.fillMaxSize()) {
            HuBackground()
            when {
                mode == Mode.TABLET && showDisabledPrompt -> HeadUnitDisabledScreen(
                    onEnable = {
                        // Switch mode before dismissing, otherwise the activity passes through to One UI Home.
                        app.modeManager.setHeadUnitDisabled(false)
                        app.modeManager.request(Mode.DRIVE, ActivationSource.MANUAL)
                        onDismissDisabledPrompt()
                    },
                    onStayInTablet = onDismissDisabledPrompt,
                )
                mode == Mode.STANDBY -> StandbyScreen(
                    onResume = { app.modeManager.request(modeState.lastHeadUnitMode, ActivationSource.MANUAL) },
                    onExitToTablet = { app.modeManager.request(Mode.TABLET, ActivationSource.MANUAL) },
                )
                else -> Row(Modifier.fillMaxSize()) {
                    Sidebar(mode = mode, moving = moving, speedKmh = driving.speedKmh, actions = actions, modifier = Modifier.fillMaxHeight())
                    val snapScreens = HuTheme.reduceMotion || moving
                    AnimatedContent(
                        targetState = screen,
                        modifier = Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { coords ->
                            val r = coords.boundsInWindow()
                            val origin = IntArray(2).also { view.getLocationOnScreen(it) }
                            contentBounds[0] = Rect(
                                origin[0] + r.left.roundToInt(), origin[1] + r.top.roundToInt(),
                                origin[0] + r.right.roundToInt(), origin[1] + r.bottom.roundToInt(),
                            ).takeIf { it.width() > 0 }
                        },
                        transitionSpec = {
                            fadeIn(HuMotion.fade(snapScreens)) togetherWith fadeOut(HuMotion.fade(snapScreens))
                        },
                        label = "screen",
                    ) { s ->
                        when (s) {
                            Screen.DASHBOARD -> Dashboard(moving = moving, speedKmh = driving.speedKmh, actions = actions)
                            Screen.LIBRARY -> AppLibraryScreen(
                                moving = moving,
                                actions = actions,
                                pickingSlot = pickSlot,
                                onPicked = { pkg ->
                                    pickSlot?.let { app.modeManager.setSidebarApp(it, pkg) }
                                    pickSlot = null
                                    screen = Screen.DASHBOARD
                                },
                            )
                            Screen.SETTINGS -> SettingsScreen(moving = moving, actions = actions)
                            Screen.KARAOKE -> KaraokeScreen(actions = actions)
                        }
                    }
                }
            }

            if (mode.isHeadUnit && mode != Mode.STANDBY) NotificationBannerHost(moving = moving)
            HintBanner(hint) { hint = null }
            if (menuOpen && !moving) ModeMenu(current = mode, onSelect = { target ->
                menuOpen = false
                app.modeManager.request(target, ActivationSource.MANUAL)
            }, onDismiss = { menuOpen = false }, onOpenSettings = {
                menuOpen = false
                screen = Screen.SETTINGS
            })
            // Car-start greeting; never shown while moving (it would hide the dashboard).
            if (welcomePending && config.welcome.enabled && !moving && mode.isHeadUnit && mode != Mode.STANDBY) {
                FullScreenLayer { WelcomeSplash(config.welcome, onDone = app.modeManager::consumeWelcome) }
            }
            CallOverlay()
            if (farewell) FullScreenLayer { FarewellSplash(config.welcome) }
            DebugHooks.Overlay(visible = debugVisible)
        }
    }
}

/** Full-screen overlay window, so the splash also covers Google Maps' pop-up in the map card. */
@Composable
private fun FullScreenLayer(content: @Composable () -> Unit) {
    val context = LocalContext.current
    if (canDrawOverlays(context)) {
        val screen = remember { Rect(context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds) }
        OverlayWindow(screen, content)
    } else {
        content()
    }
}

/** Asks once per process (only when parked) for location, phone, Bluetooth and notification permissions. */
@Composable
private fun RequestCorePermissionsOnce(enabled: Boolean) {
    val context = LocalContext.current
    val app = context.app
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Restart the pieces that silently skipped work without permission.
        app.driving.stop()
        app.driving.start()
        app.calls.start()
        app.status.stop()
        app.status.start()
    }
    LaunchedEffect(enabled) {
        if (!enabled || permissionsAsked) return@LaunchedEffect
        permissionsAsked = true
        val missing = CORE_PERMISSIONS.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }
}

private var permissionsAsked = false

val CORE_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.POST_NOTIFICATIONS,
)

/** Google Maps is navigating inside the map card as a pop-up window (see MapCard). */
private fun mapsWindowShown(app: com.afdalah.headunit.HeadUnitApp): Boolean =
    app.notificationHub.guidance.value != null && app.configRepository.config.value.navigation.mapsInCard
