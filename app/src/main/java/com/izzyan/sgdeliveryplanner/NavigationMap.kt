package com.izzyan.sgdeliveryplanner

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.os.SystemClock
import java.time.ZonedDateTime
import java.time.ZoneId
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.annotations.*
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
 import kotlin.math.abs

 /** GPS and camera animations happen in MapLibre's native location layer, not on Compose frames. */
@Composable
internal fun NavigationMap(
    session: NavigationSession,
    modifier: Modifier,
    locationPermitted: Boolean,
    appearance: NavigationMapAppearance,
    erp: ErpNavigationState876? = null
) {
    val context = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var minuteTick by remember { mutableIntStateOf(0) }
    val localNow = remember(minuteTick) { ZonedDateTime.now(ZoneId.of("Asia/Singapore")) }
    val nightMode = NavigationMapThemeLogic.isNightAtLocation(
        appearance, localNow, session.location?.latitude, session.location?.longitude)
    var styleRetry by remember { mutableIntStateOf(0) }
    var destinationMarker by remember { mutableStateOf<Marker?>(null) }
    var fuelMarker by remember { mutableStateOf<Marker?>(null) }
    val fills910 = remember(map) { mutableListOf<Polyline>() }
    val route910=session.route
    val net910=session.live.displayNetwork?.takeIf { session.live.connected && session.live.speeds.valid(session.live.now) }
    val shape910=session.shape
    val length910=remember(route910){shape910.zipWithNext{a,b->navigationDistance(a,b)}.sum()}
    var spans910 by remember(route910,net910){mutableStateOf(emptyList<Span910>())}
    fun paint910(native:MapLibreMap, points:List<GpsPoint>, at:Double){
        val parts=split910(points,at,length910,spans910)
        parts.forEachIndexed { index,(rgb,section)->
            val color=android.graphics.Color.parseColor(rgb)
            val line=fills910.getOrNull(index)
            val coords=section.map{LatLng(it.lat,it.lon)}
            if(line==null)fills910.add(native.addPolyline(PolylineOptions().addAll(coords).color(color).width(11f)))
            else if(line.color!=color || line.points!=coords){
                line.color=color
                line.points=coords
                native.updatePolyline(line)
            }
        }
        while(fills910.size>parts.size)native.removePolyline(fills910.removeAt(fills910.lastIndex))
    }
    var routeOutline by remember { mutableStateOf<Polyline?>(null) }
    var traveledLine by remember { mutableStateOf<Polyline?>(null) }
    val routeProgress = remember { NavigationRouteProgressTracker() }
    val trafficPolylines = remember { mutableListOf<Polyline>() }
    val enforcementMarkers=remember { mutableMapOf<String,Marker>() }
    var enforcementStyleVersion by remember { mutableIntStateOf(0) }
    val markerStyleVersion=remember { intArrayOf(-1) }
    val cameraSites=remember(session.enforcementCameras) {
        CameraMarkerSites872.group(session.enforcementCameras)
    }
    val cameraIcons=remember(context) {
        CameraSafetySnapshotParser.categories.associateWith {
            CameraSafetyMapIcons.icon(context,it)
        }
    }
    // One camera director owns zoom/pitch transitions. MapLibre LocationComponent
    // owns interpolated heading/position, eliminating competing camera animators.
    val cameraDirector = remember { NavigationCameraDirector() }
    var lastSmartPaddingFraction by remember { mutableDoubleStateOf(0.44) }
    val visualTracker = remember { NavigationVisualTracker() }
    val nativeTarget = remember { NavigationNativeTarget901() }
    var lastPaintedProgress by remember { mutableDoubleStateOf(Double.NaN) }
    var mapHeightPixels by remember { mutableIntStateOf(0) }
    var mapWidthPixels by remember { mutableIntStateOf(0) }
    var routePaintEpoch by remember { mutableIntStateOf(0) }

    ErpMapIntegration876(map,styleReady,erp,routePaintEpoch)
    TrafficLayer909(map,styleReady,session.live)

    LaunchedEffect(session.route) {
        // Rerouting starts a fresh travelled/remaining division; map style changes do not.
        routeProgress.reset(session.shape)
        visualTracker.clearRouteMatch()
        nativeTarget.reset()
        cameraDirector.reset()
        lastSmartPaddingFraction = 0.44
        lastPaintedProgress = Double.NaN
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            minuteTick++
        }
    }

    DisposableEffect(view, lifecycle) {
        var started = false
        var resumed = false
        fun sync() {
            val shouldStart = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            val shouldResume = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (resumed && !shouldResume) { view.onPause(); resumed = false }
            if (started && !shouldStart) { view.onStop(); started = false }
            if (!started && shouldStart) { view.onStart(); started = true }
            if (!resumed && shouldResume) { view.onResume(); resumed = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            sync()
            if (event == Lifecycle.Event.ON_RESUME) {
                // Device time/timezone changes while suspended are reflected on resume.
                minuteTick++
            }
        }
        lifecycle.addObserver(observer)
        sync()
        val failure = MapView.OnDidFailLoadingMapListener {
            session.mapMessage = "Map unavailable. Check the connection and retry navigation."
        }
        view.addOnDidFailLoadingMapListener(failure)
        view.getMapAsync { native ->
            map = native
            native.uiSettings.isAttributionEnabled = true
            native.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE)
                    session.cameraMode = "free"
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            view.removeOnDidFailLoadingMapListener(failure)
            if (resumed) view.onPause()
            if (started) view.onStop()
            map = null
            view.onDestroy()
        }
    }

    // Basemap loads once; theme changes alter paint properties in-place without
    // reloading tiles, losing camera/tracking state, or interrupting the route.
    LaunchedEffect(map, styleRetry, locationPermitted) {
        val native = map ?: return@LaunchedEffect
        styleReady = false
        if (!locationPermitted) {
            session.mapMessage = "Allow precise location to use built-in GPS."
            return@LaunchedEffect
        }
        native.setStyle(Style.Builder().fromUri(NavigationMapPalette.DAY_BASE_STYLE)) { style ->
            try {
                val locationComponent = native.locationComponent
                locationComponent.activateLocationComponent(
                    LocationComponentActivationOptions.builder(context, style)
                        .useDefaultLocationEngine(false).build())
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED) {
                    locationComponent.isLocationComponentEnabled = true
                } else {
                    session.mapMessage = "Allow precise location to use built-in GPS."
                    return@setStyle
                }
                locationComponent.applyStyle(LocationComponentOptions.builder(context)
                    // Transparent blue bevelled arrow for 3D mode, existing blue
                    // chevron for 2D. The drawable points north; MapLibre GPS
                    // rendering supplies geographic bearing exactly once.
                    .gpsDrawable(if (session.threeDimensional)
                        R.drawable.ic_gps_blue_arrow_3d else R.drawable.ic_gps_vehicle_3d)
                    .foregroundDrawable(R.drawable.ic_gps_transparent)
                    .backgroundDrawable(R.drawable.ic_gps_transparent)
                    .bearingDrawable(R.drawable.ic_gps_transparent)
                    .foregroundDrawableStale(R.drawable.ic_gps_transparent)
                    .backgroundDrawableStale(R.drawable.ic_gps_transparent)
                    .accuracyAlpha(0f)
                    .pulseEnabled(false)
                    .elevation(0f)
                    .enableStaleState(false)
                    .minZoomIconScale(if (session.threeDimensional) 1.0f else 1.8f)
                    .maxZoomIconScale(if (session.threeDimensional) 1.0f else 1.8f).build())
                locationComponent.renderMode = RenderMode.GPS
                // Native location animation owns the per-frame interpolation;
                // actual refresh rate remains hardware and scheduler dependent.
                locationComponent.setMaxAnimationFps(view.display?.refreshRate?.toInt()?.coerceIn(30, 120) ?: 60)
                nativeTarget.reset()
                cameraDirector.reset()
                lastPaintedProgress = Double.NaN
                NavigationMapPalette.apply(style, nightMode)
                styleReady = true
                enforcementStyleVersion++
                session.mapMessage = null
            } catch (_: Exception) {
                session.mapMessage = "GPS display could not start. Try reopening navigation."
            }
        }
    }

    // Switching DAY / NIGHT / AUTO changes existing MapLibre paint properties.
    // No setStyle(), new sources, camera reset or GPS re-activation is involved.
    LaunchedEffect(styleReady, nightMode) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        native.style?.let { NavigationMapPalette.apply(it, nightMode) }
    }

    // Switching 2D/3D changes both the physical vehicle icon and the map pitch.
    // Reconfigure only the GPS drawable; do not reload the map or interrupt the route.
    LaunchedEffect(styleReady, session.threeDimensional) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val component = native.locationComponent
        val scale = if (session.threeDimensional) 1.0f else 1.8f
        component.applyStyle(component.locationComponentOptions.toBuilder()
            .gpsDrawable(if (session.threeDimensional)
                R.drawable.ic_gps_blue_arrow_3d else R.drawable.ic_gps_vehicle_3d)
            .minZoomIconScale(scale).maxZoomIconScale(scale).build())
        component.renderMode = RenderMode.GPS
    }

    LaunchedEffect(styleReady, session.route, session.destination) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        destinationMarker?.let { runCatching { native.removeMarker(it) } }
        destinationMarker = null
        val dest = session.destination
        if (GpsPoint(dest.lat, dest.lon).valid()) {
            destinationMarker = native.addMarker(MarkerOptions().position(LatLng(dest.lat, dest.lon))
                .title("${dest.postal} • ${dest.address}"))
            if (session.location == null) native.moveCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(dest.lat, dest.lon), 14.0))
        }
    }

    // Route annotations are recreated only when geometry/style actually changes,
    // NOT every time a traffic band or GPS speed sample changes.
    LaunchedEffect(styleReady, session.route, session.live.blocked) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        fills910.forEach { runCatching { native.removePolyline(it) } }
        routeOutline?.let { runCatching { native.removePolyline(it) } }
        traveledLine?.let { runCatching { native.removePolyline(it) } }
        fills910.clear()
        routeOutline = null
        traveledLine = null
        lastPaintedProgress = Double.NaN
        if(session.live.blocked)return@LaunchedEffect
        val frame = routeProgress.current()
        val smoothRemaining = NavigationRenderGeometry901.render(frame?.remaining ?: session.shape)
        traveledLine = refreshRouteSection(native, null, NavigationRenderGeometry901.render(frame?.traveled.orEmpty()),
            android.graphics.Color.rgb(128, 128, 128))
        routeOutline = refreshRouteSection(native, null, smoothRemaining,
            android.graphics.Color.rgb(4, 51, 123), 17f)
        paint910(native,smoothRemaining,frame?.progressedMeters ?: 0.0)
        session.routeLineRendered(session.route)
        // Route annotations may be installed after ERP's initial GeoJSON layer.
        // Reassert ERP-above-blue-line ordering once the real line exists.
        routePaintEpoch++
    }

    LaunchedEffect(styleReady,route910,net910,session.live.blocked){
        val native=map ?: return@LaunchedEffect
        if(!styleReady || session.live.blocked || route910==null)return@LaunchedEffect
        spans910=if(net910==null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){
            runCatching { bands910(Path909(route910,shape910).edges,net910) }.getOrDefault(emptyList())
        }
        val f=routeProgress.current()
        paint910(native,NavigationRenderGeometry901.render(f?.remaining ?: shape910),f?.progressedMeters ?: 0.0)
    }

    // Local, opt-in traffic overlays are updated separately. Keep the solid
    // route geometry in place during traffic changes, avoiding blue-line flicker.
    LaunchedEffect(styleReady, session.trafficState, session.localTrafficVisible,
        session.route) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        trafficPolylines.forEach { runCatching { native.removePolyline(it) } }
        trafficPolylines.clear()
        if (session.localTrafficVisible) {
            for (band in session.trafficState.bands) {
                val routePoints = session.shape.drop(band.fromIndex)
                    .take(band.toIndex - band.fromIndex + 1)
                if (routePoints.size < 2) continue
                val color = when (band.level) {
                    LocalTrafficLevel.SMOOTH -> android.graphics.Color.argb(120, 34, 197, 94)
                    LocalTrafficLevel.SLOW -> android.graphics.Color.argb(120, 250, 204, 21)
                    LocalTrafficLevel.JAMMED -> android.graphics.Color.argb(120, 239, 68, 68)
                    LocalTrafficLevel.UNKNOWN -> continue
                }
                trafficPolylines += native.addPolyline(PolylineOptions()
                    .addAll(routePoints.map { LatLng(it.lat, it.lon) })
                    .color(color).width(15f))
            }
        }
    }

    // B865 camera markers are a separate annotation layer, independent of the
    // road line, traveled-line split and native cinematic camera animation.
    // Refresh only on style change, new validated snapshot, icon toggle or ~1km tile change.
    LaunchedEffect(styleReady,enforcementStyleVersion,session.enforcementCameras,
        session.cameraMarkerBucket,session.cameraPreferences) {
        val native=map ?: return@LaunchedEffect
        if(!styleReady) {
            enforcementMarkers.values.forEach { runCatching { native.removeMarker(it) } }
            enforcementMarkers.clear()
            return@LaunchedEffect
        }
        if(markerStyleVersion[0]!=enforcementStyleVersion) {
            enforcementMarkers.values.forEach { runCatching { native.removeMarker(it) } }
            enforcementMarkers.clear()
            markerStyleVersion[0]=enforcementStyleVersion
        }
        if(!session.cameraPreferences.master || !session.cameraPreferences.icons) {
            enforcementMarkers.values.forEach { runCatching { native.removeMarker(it) } }
            enforcementMarkers.clear()
            return@LaunchedEffect
        }
        val center=session.location?.let { GpsPoint(it.latitude,it.longitude) }
            ?: GpsPoint(session.destination.lat,session.destination.lon)
        if(!center.valid())return@LaunchedEffect
        val wanted=cameraSites.filter {
            abs(it.camera.point.lat-center.lat)<=0.035 && abs(it.camera.point.lon-center.lon)<=0.04 &&
                session.cameraPreferences.categoryEnabled(it.camera.category)
        }
        val wantedIds=wanted.map{it.camera.id}.toSet()
        for(id in enforcementMarkers.keys.toList()) {
            if(id !in wantedIds)enforcementMarkers.remove(id)?.let { native.removeMarker(it) }
        }
        // Retain existing annotations through GPS bucket changes. Zoom, bearing
        // and camera animations never recreate or rescale these marker objects.
        for(site in wanted) {
            val camera=site.camera
            enforcementMarkers[camera.id]?.let { existing ->
                val point=LatLng(camera.point.lat,camera.point.lon)
                if(existing.position!=point)existing.position=point
                if(existing.icon!=cameraIcons.getValue(camera.category))
                    existing.icon=cameraIcons.getValue(camera.category)
            }
            if(camera.id in enforcementMarkers)continue
            val subtext=buildString {
                append(camera.category.replace('_',' '))
                if(site.recordCount>1)append(" • ${site.recordCount} published approaches")
                append(" • ")
                append(camera.directionText ?: "direction not verified")
                append(" • ")
                append(camera.speedLimitKmh?.let { "Verified ${it} km/h" }
                    ?: "Speed limit not verified")
                if(camera.isRedLight)append(if(camera.verifiedDualEnforcement)
                    " • verified speed-enforcement capability" else " • speed capability unverified")
            }
            enforcementMarkers[camera.id] = native.addMarker(MarkerOptions()
                .position(LatLng(camera.point.lat,camera.point.lon))
                .icon(cameraIcons.getValue(camera.category))
                .title(camera.name)
                .snippet(subtext))
        }
    }

    LaunchedEffect(styleReady, session.fuelPreview) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        fuelMarker?.let { runCatching { native.removeMarker(it) } }
        fuelMarker = null
        session.fuelPreview?.let { station ->
            fuelMarker = native.addMarker(MarkerOptions()
                .position(LatLng(station.point.lat, station.point.lon))
                .title("Petrol: ${station.name}"))
        }
    }

    // The displayed puck is gently snapped to a compatible route segment. Raw FusedLocation
    // fixes remain untouched in NavigationSession for off-route detection, ETA and arrival.
    // Updating when session.route changes also reprojects the existing fix on a fresh route.
    LaunchedEffect(styleReady, session.location, session.route, session.offRoute, session.smartAutoZoomEnabled) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val fix = session.location ?: return@LaunchedEffect
        val visual = visualTracker.update(
            GpsPoint(fix.latitude, fix.longitude), if(session.offRoute) emptyList() else session.shape,
            fix.accuracy, fix.speed.takeIf { fix.hasSpeed() },
            fix.bearing.takeIf { fix.hasBearing() },
            fix.elapsedRealtimeNanos / 1_000_000L)
        val frame = routeProgress.advance(visual.routeMatch,
            fix.speed.takeIf { fix.hasSpeed() }, fix.elapsedRealtimeNanos / 1_000_000L)
        // Both arrow and blue/grey route use the SAME geographic progress boundary.
        // On a real wrong turn, display measured GPS instead of falsely snapping
        // the user to the planned route.
        val puckPosition = if (frame?.trustedMatch == true &&
            visual.routeMatch != null) frame.boundary else visual.position
        val displayed = Location(fix).apply {
            latitude = puckPosition.lat
            longitude = puckPosition.lon
            visual.bearingDegrees?.let { bearing = it }
        }
        // MapLibre RenderMode.GPS rotates the *north-pointing drawable* from
        // displayed.bearing. TRACKING_GPS rotates the camera from that same
        // geographic heading. Never subtract camera bearing or rotate the
        // drawable again: MapLibre performs the screen transform itself.
        if (nativeTarget.changed(displayed.latitude, displayed.longitude,
                displayed.bearing.takeIf { displayed.hasBearing() }, displayed.accuracy,
                displayed.speed.takeIf { displayed.hasSpeed() })) {
            native.locationComponent.forceLocationUpdate(displayed)
        }
        session.cameraDisplayedZoom = native.cameraPosition.zoom
        // Keep the route split tied to the same trusted puck boundary, but
        // avoid rebuilding a long polyline for sub-meter GPS noise.
        if (!session.live.blocked && frame != null && (lastPaintedProgress.isNaN() ||
            abs(frame.progressedMeters - lastPaintedProgress) >= 0.75)) {
            val smoothRemaining = NavigationRenderGeometry901.render(frame.remaining)
            traveledLine = refreshRouteSection(native, traveledLine, NavigationRenderGeometry901.render(frame.traveled),
                android.graphics.Color.rgb(128, 128, 128))
            routeOutline = refreshRouteSection(native, routeOutline, smoothRemaining,
                android.graphics.Color.rgb(4, 51, 123), 17f)
            paint910(native,smoothRemaining,frame?.progressedMeters ?: 0.0)
            lastPaintedProgress = frame.progressedMeters
        }
        if (session.cameraMode == "follow" &&
            native.locationComponent.cameraMode == CameraMode.TRACKING_GPS &&
            session.route != null && !session.offRoute) {
            val corner = NavigationCornerForecast.next(session.shape, visual.routeMatch)
            val command = cameraDirector.choose(
                nowMs = SystemClock.elapsedRealtime(),
                currentZoom = native.cameraPosition.zoom,
                currentPitch = native.cameraPosition.tilt,
                speedMps = fix.speed.takeIf { fix.hasSpeed() },
                turnMeters = session.turnMeters,
                instruction = session.instruction,
                remainingMeters = session.remainingMeters,
                corner = corner,
                threeDimensional = session.threeDimensional,
                manualZoom = session.zoomOverride,
                roadName = session.cameraRoadName,
                maneuverType = session.cameraManeuverType,
                followingTurnMeters = session.followingTurnMeters,
                maneuverIndex = session.cameraManeuverIndex,
                progressedMeters = frame?.progressedMeters,
                trustedMatch = frame?.trustedMatch == true,
                gpsAccuracyMeters = fix.accuracy,
                screenWidthDp = (mapWidthPixels / density).takeIf { mapWidthPixels > 0 },
                screenHeightDp = (mapHeightPixels / density).takeIf { mapHeightPixels > 0 },
                offRoute = session.offRoute,
                smartEnabled = session.smartAutoZoomEnabled
            )
            when {
                // Exactly one native, frame-interpolated zoom animation directly
                // to the FULL target. The coordinator ignores identical GPS updates.
                // MapLibre continues animating heading/position independently.
                command?.zoom != null ->
                    native.locationComponent.zoomWhileTracking(
                        command.zoom, command.durationMs,
                        object : MapLibreMap.CancelableCallback {
                            override fun onFinish() {
                                cameraDirector.onNativeZoomResult(command.token, false)
                            }
                            override fun onCancel() {
                                cameraDirector.onNativeZoomResult(command.token, true)
                            }
                        })
                command?.pitch != null ->
                    native.locationComponent.tiltWhileTracking(command.pitch, command.durationMs)
                // Padding shifts the vehicle lower so junction geometry is visible ahead.
                command == null && mapHeightPixels > 0 &&
                    session.smartAutoZoomEnabled && session.zoomOverride == null &&
                    abs(cameraDirector.focusFraction - lastSmartPaddingFraction) > 0.025 -> {
                    native.locationComponent.paddingWhileTracking(
                        doubleArrayOf(0.0, mapHeightPixels * cameraDirector.focusFraction, 0.0, 0.0), 350)
                    lastSmartPaddingFraction = cameraDirector.focusFraction
                }
            }
        } else if (session.offRoute) {
            cameraDirector.reset(native.cameraPosition.zoom, native.cameraPosition.tilt)
        }
    }

    LaunchedEffect(styleReady, session.cameraMode, session.cameraRequest,
        session.threeDimensional, session.fuelPreview, mapHeightPixels, session.smartAutoZoomEnabled) {
        val native = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val component = native.locationComponent
        // Manual Zoom / Route Overview / Smart Zoom OFF explicitly relinquish
        // the previous native auto zoom, preventing any outstanding animation
        // from fighting user camera controls. No change to route or GPS state.
        if (session.zoomOverride != null || session.cameraMode != "follow" ||
            !session.smartAutoZoomEnabled) {
            component.cancelZoomWhileTrackingAnimation()
        }
        when (session.cameraMode) {
            "follow" -> {
                val fix = session.location
                val zoom = session.zoomOverride ?: if (session.smartAutoZoomEnabled)
                    NavigationCameraPolicy.targetZoom(
                        fix?.speed?.takeIf { fix.hasSpeed() }, session.turnMeters,
                        session.instruction, session.remainingMeters)
                    else NavigationDisplayTuning.zoomForSpeed(
                        fix?.speed?.takeIf { fix.hasSpeed() })
                val desiredPitch = if (session.threeDimensional) 54.0 else 0.0
                val padding = NavigationDisplayTuning.trackingPadding(mapHeightPixels)
                val alreadyTracking = component.cameraMode == CameraMode.TRACKING_GPS
                // Do not restart tracking on every new route or GPS sample:
                // existing MapLibre native heading-up animations remain active.
                cameraDirector.reset(native.cameraPosition.zoom, native.cameraPosition.tilt)
                lastSmartPaddingFraction = 0.44
                if (!alreadyTracking) {
                    component.setCameraMode(CameraMode.TRACKING_GPS, 750, zoom, null,
                        desiredPitch, object : OnLocationCameraTransitionListener {
                            override fun onLocationCameraTransitionFinished(cameraMode: Int) {
                                if (cameraMode == CameraMode.TRACKING_GPS &&
                                    session.cameraMode == "follow" && mapHeightPixels > 0)
                                    component.paddingWhileTracking(padding, 350)
                            }
                            override fun onLocationCameraTransitionCanceled(cameraMode: Int) = Unit
                        })
                } else {
                    if (mapHeightPixels > 0) component.paddingWhileTracking(padding, 350)
                    // Manual zoom wins until Recenter; do not compete with pitch
                    // animations by requesting both in the same frame.
                    if (session.zoomOverride != null &&
                        abs(native.cameraPosition.zoom - zoom) > 0.12)
                        component.zoomWhileTracking(zoom, 600)
                    else if (abs(native.cameraPosition.tilt - desiredPitch) > 2.0)
                        component.tiltWhileTracking(desiredPitch, 650)
                }
            }
            "overview" -> {
                component.cameraMode = CameraMode.NONE
                if (session.shape.size >= 2) native.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(
                        LatLngBounds.Builder().includes(session.shape.map { LatLng(it.lat, it.lon) }).build(), 60), 700)
            }
            "fuel" -> {
                component.cameraMode = CameraMode.NONE
                session.fuelPreview?.let { station ->
                    native.animateCamera(CameraUpdateFactory.newLatLngZoom(
                        LatLng(station.point.lat, station.point.lon), 17.8), 700)
                }
            }
            else -> component.cameraMode = CameraMode.NONE
        }
    }

    Box(modifier) {
        AndroidView(factory = { view }, modifier = Modifier.matchParentSize()
            .onSizeChanged { mapHeightPixels = it.height; mapWidthPixels = it.width })
        session.mapMessage?.let { error ->
            Surface(Modifier.align(Alignment.Center).padding(12.dp), color = PremiumNavy) {
                Column(Modifier.padding(12.dp)) {
                    Text(error, color = PremiumGold)
                    TextButton(onClick = { styleRetry++ }) { Text("Retry map") }
                }
            }
        }
    }
}


/** Update existing map annotations in place (no remove/add flicker for each GPS fix). */
private fun refreshRouteSection(
    map: MapLibreMap,
    existing: Polyline?,
    points: List<GpsPoint>,
    color: Int,
    width: Float = 9f
): Polyline? {
    if (points.size < 2) {
        existing?.let { map.removePolyline(it) }
        return null
    }
    val latLngs = points.map { LatLng(it.lat, it.lon) }
    if (existing == null) return map.addPolyline(
        PolylineOptions().addAll(latLngs).color(color).width(width))
    existing.points = latLngs
    map.updatePolyline(existing)
    return existing
}
