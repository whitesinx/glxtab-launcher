package com.afdalah.headunit.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import com.afdalah.headunit.ui.theme.HuMotion
import android.annotation.SuppressLint
import android.location.Location
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
import com.afdalah.headunit.ui.components.HuIcon
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.R
import org.maplibre.android.location.OnCameraTrackingChangedListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.Log
import com.afdalah.headunit.app
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng as MlLatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The map card's map, moving the way a car navigation map does: the car arrow glides between GPS fixes, the map turns
 * to the direction of travel, and during a trip it tilts in 3D with the car low on the card so more road shows ahead,
 * zooming out with speed. Parked with no trip it is flat and north-up. MapLibre with free OpenFreeMap tiles (no key).
 * It takes no touches: the card's own overlay handles taps.
 */
@Composable
fun NavMap(
    guiding: Boolean,
    moving: Boolean,
    onTap: () -> Unit,
    /** Go from the SPBU card: navigate to that station. */
    onNavigate: (com.afdalah.headunit.nav.InCardNavigation.Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.app
    val c = HuTheme.colors
    val trip by app.inCardNav.trip.collectAsStateWithLifecycle()
    val prices = app.configRepository.config.collectAsStateWithLifecycle().value.fuelPrices
    val restPlaces by app.restAreas.places.collectAsStateWithLifecycle()
    /** SPBU the driver tapped: its name, for the price card. */
    var fuelCard by remember { mutableStateOf<com.afdalah.headunit.nav.InCardNavigation.Place?>(null) }
    val onTapState = androidx.compose.runtime.rememberUpdatedState(onTap)
    LaunchedEffect(fuelCard) { if (fuelCard != null) { kotlinx.coroutines.delay(15_000); fuelCard = null } }
    val speedKmh = app.driving.location.collectAsStateWithLifecycle().value?.let { it.speed * 3.6f } ?: 0f

    val view = remember {
        // Texture mode: the map clips to the card's rounded corners and Compose can draw over it.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var height by remember { mutableStateOf(0) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        // Adding the observer replays CREATE/START/RESUME up to the current state.
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        view.getMapAsync { m ->
            m.uiSettings.apply {
                // Drag, pinch and rotate move the map off the car; Recenter (or 12 s idle while driving) brings it back.
                setAllGesturesEnabled(true)
                isTiltGesturesEnabled = false
                isCompassEnabled = false
                isLogoEnabled = false
                isAttributionEnabled = false // Shown as text below.
            }
            // Jakarta until the first fix arrives.
            m.cameraPosition = CameraPosition.Builder().target(MlLatLng(-6.2, 106.816)).zoom(15.5).build()
            map = m
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }

    // Style per theme; the route layer and car arrow are added again after each style change.
    val dark = c.isDark
    val accent = c.accent.toArgb()
    LaunchedEffect(map, dark, accent, prices) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(if (dark) STYLE_NIGHT else STYLE_DAY)) { s ->
            if (dark) MapLayers.neutralizeDark(s)
            MapLayers.addBuildings(s, dark)
            s.addSource(GeoJsonSource(ROUTE_SOURCE))
            // Casing under the line, like Google's route.
            s.addLayer(LineLayer(ROUTE_CASING, ROUTE_SOURCE).withProperties(
                PropertyFactory.lineColor(if (dark) 0xFF0B2A4A.toInt() else 0xFF1A4F8B.toInt()),
                PropertyFactory.lineWidth(13f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ))
            s.addLayer(LineLayer(ROUTE_LINE, ROUTE_SOURCE).withProperties(
                PropertyFactory.lineColor(accent),
                PropertyFactory.lineWidth(9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ))
            MapLayers.addPlaces(context, s, dark, prices)
            activateCar(context, m, s, accent)
            style = s
        }
    }

    // Route line.
    val route = trip?.route
    LaunchedEffect(style, route) {
        val src = style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE) ?: return@LaunchedEffect
        if (route == null) {
            src.setGeoJson(LineString.fromLngLats(emptyList()))
        } else {
            src.setGeoJson(LineString.fromLngLats(route.points.map { Point.fromLngLat(it.lng, it.lat) }))
        }
    }

    LaunchedEffect(style, restPlaces) { style?.let { MapLayers.setRestAreas(it, restPlaces) } }

    // Car position: during a trip, moved onto the route and pointed along the road (as Google does).
    LaunchedEffect(style) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        combine(app.driving.location.filterNotNull(), app.inCardNav.trip) { loc, t -> loc to t }.collect { (loc, t) ->
            val p = t?.progress
            val shown = if (p?.snapped != null && p.offRouteM < SNAP_M) {
                Location(loc).apply {
                    latitude = p.snapped.lat
                    longitude = p.snapped.lng
                    if (loc.speed > 1.5f) bearing = p.roadBearing
                }
            } else loc
            runCatching { m.locationComponent.forceLocationUpdate(shown) }
            app.restAreas.update(loc.latitude, loc.longitude)
        }
    }

    // Camera: tilted and heading-up during a trip, heading-up when driving, flat north-up when parked.
    val zoom = when {
        !guiding -> if (moving) 16.0 else 15.5
        speedKmh < 30 -> 17.3
        speedKmh < 60 -> 16.6
        speedKmh < 90 -> 16.0
        else -> 15.4
    }
    val hasFix = app.driving.location.collectAsStateWithLifecycle().value != null
    // Moved by hand: the camera stops following the car until Recenter.
    var free by remember { mutableStateOf(false) }
    var recenter by remember { mutableStateOf(0) }
    var lastGesture by remember { mutableStateOf(0L) }
    DisposableEffect(map, style) {
        val m = map
        val lc = m?.locationComponent?.takeIf { style != null && it.isLocationComponentActivated }
        val tracking = object : OnCameraTrackingChangedListener {
            override fun onCameraTrackingDismissed() { free = true }
            override fun onCameraTrackingChanged(currentMode: Int) { if (currentMode != CameraMode.NONE) free = false }
        }
        val moveStarted = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) lastGesture = System.currentTimeMillis()
        }
        // Taps: an SPBU shows its prices, anywhere else does the card's action (search, or Google Maps).
        val click = MapLibreMap.OnMapClickListener { at ->
            val p = m!!.projection.toScreenLocation(at)
            val r = 28 * context.resources.displayMetrics.density
            val box = android.graphics.RectF(p.x - r, p.y - r, p.x + r, p.y + r)
            // SPBU first, then coffee, jogging tracks (badge or the track itself), then any other place on the map.
            val (hit, kind) = listOf(
                MapLayers.FUEL to "SPBU", MapLayers.COFFEE to "Coffee",
                MapLayers.JOG to "Jogging track", "${MapLayers.JOG}-poi" to "Jogging track", MapLayers.JOG_LINE to "Jogging track",
            ).firstNotNullOfOrNull { (layer, kind) -> m.queryRenderedFeatures(box, layer).firstOrNull()?.let { it to kind } }
                ?: m.queryRenderedFeatures(box, *MapLayers.GENERAL_LAYERS.toTypedArray()).firstOrNull()?.let { f ->
                    f to MapLayers.kindLabel(if (f.hasNonNullValueForProperty("class")) f.getStringProperty("class") else null)
                }
                ?: (null to "")
            val point = hit?.geometry() as? org.maplibre.geojson.Point
            if (hit != null) {
                val name = if (hit.hasNonNullValueForProperty("name")) hit.getStringProperty("name") else kind
                // The place's own position; the tap point for a track (an area) or if the tile gave none.
                fuelCard = com.afdalah.headunit.nav.InCardNavigation.Place(
                    name, kind, point?.latitude() ?: at.latitude, point?.longitude() ?: at.longitude,
                )
            } else {
                onTapState.value()
            }
            true
        }
        lc?.addOnCameraTrackingChangedListener(tracking)
        m?.addOnCameraMoveStartedListener(moveStarted)
        m?.addOnMapClickListener(click)
        onDispose {
            lc?.removeOnCameraTrackingChangedListener(tracking)
            m?.removeOnCameraMoveStartedListener(moveStarted)
            m?.removeOnMapClickListener(click)
        }
    }
    // While driving, a moved map goes back to the car after 12 s untouched.
    LaunchedEffect(free, lastGesture, guiding, moving) {
        if (free && (guiding || moving)) {
            kotlinx.coroutines.delay(12_000)
            recenter++
        }
    }
    LaunchedEffect(style, guiding, moving, height, hasFix, recenter) {
        val m = map ?: return@LaunchedEffect
        if (style == null || !hasFix) return@LaunchedEffect
        val lc = m.locationComponent
        if (!lc.isLocationComponentActivated) return@LaunchedEffect
        val h = height.toDouble()
        // The card's top row of chips covers the map's top: keep the car (and the view's centre) below it.
        val overlay = (context.resources.displayMetrics.density * OVERLAY_TOP_DP).toDouble()
        // Heading-up with the car low on the card while driving; flat, north-up and centred when parked.
        val (mode, tilt, top) = when {
            guiding -> Triple(CameraMode.TRACKING_GPS, TILT, maxOf(h * 0.5, overlay))
            moving -> Triple(CameraMode.TRACKING_GPS, 0.0, maxOf(h * 0.3, overlay))
            else -> Triple(CameraMode.TRACKING, 0.0, overlay)
        }
        lc.renderMode = if (mode == CameraMode.TRACKING) RenderMode.NORMAL else RenderMode.GPS
        // Zoom and tilt go with the mode change; padding only once it finishes (ignored while transitioning).
        lc.setCameraMode(mode, 1_200, zoom, if (mode == CameraMode.TRACKING) 0.0 else null, tilt,
            object : OnLocationCameraTransitionListener {
                override fun onLocationCameraTransitionFinished(cameraMode: Int) {
                    Log.d("Map camera: mode $cameraMode ready (tilt $tilt, top $top, zoom $zoom)")
                    lc.paddingWhileTracking(doubleArrayOf(0.0, top, 0.0, 0.0), 800)
                    lc.tiltWhileTracking(tilt, 800)
                }
                override fun onLocationCameraTransitionCanceled(cameraMode: Int) {
                    Log.d("Map camera: mode $cameraMode change cancelled")
                }
            })
    }
    LaunchedEffect(zoom) {
        val lc = map?.locationComponent ?: return@LaunchedEffect
        if (lc.isLocationComponentActivated && lc.cameraMode != CameraMode.NONE) lc.zoomWhileTracking(zoom, 1_500)
    }

    Box(modifier.onSizeChanged { if (it.height > 0) height = it.height }) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        val reduce = HuTheme.reduceMotion
        AnimatedVisibility(free && hasFix, Modifier.align(Alignment.CenterEnd).padding(16.dp), enter = HuMotion.enterPop(reduce), exit = HuMotion.exitPop(reduce)) {
            MapChip(R.drawable.ic_locate_fixed, "Recenter") { recenter++ }
        }
        val shownCard = remember { mutableStateOf(fuelCard) }.apply { if (fuelCard != null) value = fuelCard }.value // Kept while it leaves.
        AnimatedVisibility(fuelCard != null, Modifier.align(Alignment.BottomStart).padding(16.dp), enter = HuMotion.enterPop(reduce), exit = HuMotion.exitPop(reduce)) {
        shownCard?.let { place ->
            if (place.subtitle == "SPBU") {
                FuelPriceCard(
                    place.title, prices,
                    onGo = { fuelCard = null; onNavigate(place) },
                    onClose = { fuelCard = null },
                    modifier = Modifier,
                )
            } else {
                PlaceCard(
                    place,
                    onGo = { fuelCard = null; onNavigate(place) },
                    onClose = { fuelCard = null },
                    modifier = Modifier,
                )
            }
        }
        }
        // Required attribution for OpenFreeMap / OpenMapTiles / OpenStreetMap. Shown when the map appears, then folded
        // into an (i) after 5 s (OSM's attribution guidelines allow this for apps); tapping (i) shows it again.
        var credit by remember { mutableStateOf(true) }
        LaunchedEffect(credit) { if (credit) { kotlinx.coroutines.delay(5_000); credit = false } }
        androidx.compose.animation.Crossfade(credit, Modifier.align(Alignment.BottomEnd), label = "attribution") { shown ->
            if (shown) {
                HuText(
                    "© OpenFreeMap · OpenMapTiles · OpenStreetMap",
                    HuTheme.type.caption,
                    color = c.labelSecondary,
                    maxLines = 1,
                    modifier = Modifier.padding(8.dp)
                        .clip(HuShapes.pill).background(Color.Black.copy(alpha = 0.25f)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            } else {
                Box(
                    Modifier.size(56.dp).huClickable(label = "Map credits") { credit = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.clip(HuShapes.pill).background(Color.Black.copy(alpha = 0.25f)).padding(4.dp)) {
                        HuIcon(R.drawable.ic_info, null, size = 24.dp, tint = c.labelSecondary)
                    }
                }
            }
        }
    }
}

@SuppressLint("MissingPermission") // The head unit asks for location before the dashboard is used.
private fun activateCar(context: android.content.Context, m: MapLibreMap, s: Style, accent: Int) {
    runCatching {
        val lc = m.locationComponent
        lc.activateLocationComponent(
            LocationComponentActivationOptions.Builder(context, s)
                .useDefaultLocationEngine(false) // Fed from the app's own GPS tracker.
                .locationComponentOptions(
                    LocationComponentOptions.builder(context)
                        .bearingTintColor(accent)
                        .gpsDrawable(com.afdalah.headunit.R.drawable.ic_car_arrow)
                        .accuracyAlpha(0f)
                        .pulseEnabled(false)
                        .trackingGesturesManagement(false)
                        .build(),
                )
                .build(),
        )
        lc.isLocationComponentEnabled = true
        lc.setMaxAnimationFps(30)
    }.onFailure { Log.w("Map: car position unavailable", it) }
}

/** Height of the map card's top row (16dp padding + 76dp chips). */
private const val OVERLAY_TOP_DP = 92

private const val STYLE_DAY = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_NIGHT = "https://tiles.openfreemap.org/styles/fiord"
private const val ROUTE_SOURCE = "hu-route"
private const val ROUTE_LINE = "hu-route-line"
private const val ROUTE_CASING = "hu-route-casing"
private const val TILT = 50.0
/** Within this distance of the route the car is drawn on it. */
private const val SNAP_M = 30.0

/** Prices for the tapped SPBU's brand, with the date they are from. */
/** A tapped coffee place or jogging track: its name and kind, Go and Close. */
@Composable
private fun PlaceCard(place: com.afdalah.headunit.nav.InCardNavigation.Place, onGo: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val c = HuTheme.colors
    androidx.compose.foundation.layout.Row(
        modifier.widthIn(max = 600.dp).clip(HuShapes.card).background(c.background.copy(alpha = 0.94f))
            .border(1.dp, c.glassBorder, HuShapes.card).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            HuText(place.title, HuTheme.type.headline, maxLines = 2)
            if (place.title != place.subtitle) HuText(place.subtitle, HuTheme.type.callout, color = c.labelSecondary, maxLines = 1)
        }
        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            MapChip(com.afdalah.headunit.R.drawable.ic_navigation, "Go", onClick = onGo)
            MapChip(com.afdalah.headunit.R.drawable.ic_x, "Close", onClick = onClose)
        }
    }
}

@Composable
private fun FuelPriceCard(name: String, prices: com.afdalah.headunit.data.FuelPrices, onGo: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val c = HuTheme.colors
    val brand = com.afdalah.headunit.nav.FuelBrands.brandOf(name)
    val list = prices.brands[brand].orEmpty()
    androidx.compose.foundation.layout.Column(
        modifier.widthIn(max = 600.dp).clip(HuShapes.card).background(c.background.copy(alpha = 0.94f))
            .border(1.dp, c.glassBorder, HuShapes.card).padding(20.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                HuText(name, HuTheme.type.headline, maxLines = 2)
                HuText(com.afdalah.headunit.nav.FuelBrands.displayName(brand), HuTheme.type.callout, color = c.labelSecondary, maxLines = 1)
            }
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                MapChip(com.afdalah.headunit.R.drawable.ic_navigation, "Go", onClick = onGo)
                MapChip(com.afdalah.headunit.R.drawable.ic_x, "Close", onClick = onClose)
            }
        }
        if (list.isEmpty()) HuText("No prices for this brand in config", HuTheme.type.body, color = c.labelSecondary)
        list.forEach { p ->
            androidx.compose.foundation.layout.Row {
                HuText(p.product, HuTheme.type.body, modifier = Modifier.weight(1f), maxLines = 1)
                HuText(com.afdalah.headunit.nav.FuelBrands.rupiah(p.rupiah), HuTheme.type.headline, maxLines = 1)
            }
        }
        HuText(com.afdalah.headunit.nav.FuelBrands.asOfLine(prices), HuTheme.type.caption, color = c.labelSecondary)
    }
}
