package com.izzyan.sgdeliveryplanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import org.maplibre.android.MapLibre
import org.maplibre.navigation.core.location.engine.LocationEngine
import org.maplibre.navigation.core.models.DirectionsRoute
import org.maplibre.navigation.core.navigation.AndroidMapLibreNavigation
import org.maplibre.navigation.core.navigation.MapLibreNavigationOptions
import org.maplibre.navigation.core.routeprogress.RouteProgress
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal fun builtInNavigationIntent(context: Context, plan: Plan): Intent? =
    plan.stops.getOrNull(plan.current)?.let { builtInNavigationIntent(context, it) }

/** Label data is bound to the selected order, including duplicate-postal orders. */
internal fun builtInNavigationIntent(context:Context,stop:Stop):Intent =
    builtInNavigationIntent(context,stop.place)
        .putExtra(NAV_DELIVERY_ADDRESS_873,selectedDeliveryAddress873(stop))
        .putExtra(NAV_DELIVERY_ORDER_873,stop.orderId)

/** Single destination snapshot; the activity gets its origin from live device GPS. */
internal fun builtInNavigationIntent(context: Context, stop: Place): Intent =
    Intent(context, BuiltInNavigationActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("postal", stop.postal).putExtra("address", stop.address)
        .putExtra("lat", stop.lat).putExtra("lon", stop.lon)
        .apply { destinationHeading870(stop).block?.let { putExtra("block", it) } }

/** Foreground-only navigation. This activity has no access to delivery-status or schedule writes. */
class BuiltInNavigationActivity : ComponentActivity() {
    private var currentDestination873 by mutableStateOf<NavigationDestinationSnapshot873?>(null)
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(englishAppContext(newBase))
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentDestination873=navigationDestinationSnapshot873(intent)?:run{finish();return}
        MapLibre.getInstance(this)
        setContent {
            IzzDeliveryTheme(true) {
                currentDestination873?.let{NavigationContent(it)}
            }
        }
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        val next=navigationDestinationSnapshot873(intent)?:return
        setIntent(intent)
        currentDestination873=next
    }

    @Composable
    private fun NavigationContent(snapshot:NavigationDestinationSnapshot873) {
        val stop=snapshot.place
        val session = remember(snapshot.sessionKey) { NavigationSession(this@BuiltInNavigationActivity, stop) }
        val erp = rememberErpNavigation876(session.location)
        var permitted by remember { mutableStateOf(hasPreciseLocation()) }
        var retry by remember { mutableIntStateOf(0) }
        var requestedPermission by remember { mutableStateOf(false) }
        var showCameras by remember { mutableStateOf(false) }
        var showLocalTrafficConsent by remember { mutableStateOf(false) }
        var showLive909 by remember { mutableStateOf(false) }
        var showGpsSettings by remember { mutableStateOf(false) }
        val mapAppearanceStore = remember {
            NavigationMapAppearanceStore(this@BuiltInNavigationActivity)
        }
        var mapAppearance by remember { mutableStateOf(mapAppearanceStore.read()) }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permitted = hasPreciseLocation(); requestedPermission = true
        }
        fun requestPermission() = permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        LaunchedEffect(Unit) { if (!permitted) requestPermission() }
        DisposableEffect(session) { onDispose { session.close() } }
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) permitted = hasPreciseLocation()
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(permitted, retry, session) {
            if (permitted) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                try { session.run() } finally { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
        }
        val displayedRoute=session.route
        // Log when Compose commits the new direction state. This is not a GPU frame timestamp.
        SideEffect { if (!session.offRoute) session.directionRendered(displayedRoute) }
        val navigationScreenWidth = LocalConfiguration.current.screenWidthDp
        // Measure the real opaque panels, including wrapping road names and
        // accessibility font scales. Controls fit between them on small phones.
        var topPanelHeightPx by remember { mutableIntStateOf(0) }
        var bottomPanelHeightPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val topInset = if (topPanelHeightPx > 0)
            with(density) { topPanelHeightPx.toDp() } + 6.dp else 156.dp
        val bottomInset = if (bottomPanelHeightPx > 0)
            with(density) { bottomPanelHeightPx.toDp() } + 6.dp else 162.dp
        Scaffold(containerColor = PremiumNavy) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                // Full-screen vector map: UI panels overlay the road view without shrinking it.
                NavigationMap(session, Modifier.matchParentSize(), permitted, mapAppearance, erp)

                Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .onSizeChanged { topPanelHeightPx = it.height }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if(!session.live.blocked) NavigationGuidanceHeader885(session.visualGuidance885) {
                        NavigationPrimaryInstruction885(
                            if (session.arrived) NavigationPanelCue(NavigationSign.ARRIVE) else session.panelCue,
                            session.arrived, session.offRoute, session.turnMeters, session.instruction,
                            session.street, navigationScreenWidth, session.panelRoads907)
                    }
                    if (session.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = PremiumGold)
                    session.message?.let { message ->
                        Surface(color = PremiumNavy.copy(alpha = 0.95f), shape = RoundedCornerShape(10.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(message, Modifier.weight(1f), color = SGColors.Warning, fontSize = 13.sp)
                                if (!session.loading && !session.arrived)
                                    TextButton(onClick = { retry++ }) { Text("Retry", color = PremiumGold) }
                            }
                        }
                    }
                }

                if (!permitted) {
                    Surface(Modifier.align(Alignment.Center).padding(16.dp), color = PremiumNavy,
                        shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (requestedPermission) "Precise GPS permission is needed. Allow location in Android settings if blocked."
                                else "Allow precise location to start 3D navigation.", color = Color.White)
                            Button(onClick = { requestPermission() }, modifier = Modifier.fillMaxWidth()) { Text("Allow location / Retry") }
                            if (requestedPermission) TextButton(onClick = {
                                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:$packageName")))
                            }) { Text("Open app settings") }
                        }
                    }
                }

                // B881: controls only on the map. Both speed meters have been
                // relocated INSIDE NavigationDestinationPanel873 at the bottom.
                // Preserve every compact B880 control and its action.
                Column(
                    Modifier.align(Alignment.TopEnd).fillMaxHeight()
                        .padding(top=topInset,bottom=bottomInset)
                        .padding(end=GpsCompactLayout880.RAIL_END_PADDING_DP.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment=Alignment.End,
                    verticalArrangement=Arrangement.spacedBy(GpsCompactLayout880.CONTROL_GAP_DP.dp)
                ) {
                    GpsControl(Icons.Filled.MyLocation, "Follow", session.cameraMode=="follow") {
                        session.recenter()
                    }
                    GpsControl(Icons.Filled.Map, "Route", session.cameraMode=="overview") {
                        session.cameraMode="overview";session.cameraRequest++
                    }
                    GpsControl(Icons.Filled.Add, "Zoom +") { session.adjustZoom(0.5) }
                    GpsControl(Icons.Filled.Remove, "Zoom −") { session.adjustZoom(-0.5) }
                    GpsControl(Icons.Filled.Traffic, "Traffic", session.live.enabled || session.localTrafficVisible) { showLive909=true }
                    GpsControl(Icons.Filled.Settings, "Settings") { showGpsSettings=true }
                }

                // Camera advisory card remains in its original bottom-left area.
                Column(Modifier.align(Alignment.BottomStart).padding(start=12.dp,bottom=bottomInset),
                    verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    session.upcomingEnforcementCamera?.let { camera ->
                        if(session.cameraPreferences.master) {
                            Surface(color=PremiumNavy.copy(alpha=0.90f),
                                shape=RoundedCornerShape(8.dp),
                                border=BorderStroke(1.dp,SGColors.Gold.copy(alpha=0.7f))) {
                                Column(Modifier.widthIn(max=190.dp)
                                    .padding(horizontal=8.dp,vertical=6.dp)) {
                                    Text(when(camera.camera.category){
                                        "RED_LIGHT_CAMERA"->"RED-LIGHT CAMERA"
                                        "MOBILE_ENFORCEMENT_LOCATION"->"MOBILE CAMERA LOCATION"
                                        "POLICE_LASER_LOCATION"->"POLICE LASER LOCATION"
                                        "AVERAGE_SPEED_ZONE"->"AVERAGE SPEED ZONE"
                                        else->"SPEED CAMERA"
                                    },color=SGColors.Gold,fontSize=10.sp,
                                        fontWeight=FontWeight.Bold,maxLines=1)
                                    Text(if(camera.directionConfirmed)
                                        "${camera.routeMetresAhead.toInt()}m along route"
                                        else "Direction not verified",
                                        color=Color.White,fontSize=10.sp,maxLines=1)
                                    if(!camera.directionConfirmed){
                                        Text("Map location only · no voice alert",
                                            color=SGColors.Silver,fontSize=9.sp,maxLines=1)
                                    }
                                }
                            }
                        }
                    }
                }

                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onSizeChanged { bottomPanelHeightPx = it.height }.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TrafficStatus909(session.live)
                    Text("© OpenStreetMap contributors · OpenFreeMap", color = Color.White, fontSize = 10.sp,
                        modifier = Modifier.background(PremiumNavy.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp))
                    Surface(color = PremiumNavy, shape = RoundedCornerShape(SGDimensions.RadiusCard)) {
                        val remaining = session.remainingSeconds
                        val eta = if (remaining != null) Instant.ofEpochMilli(
                            navigationEta(System.currentTimeMillis(), remaining))
                            .atZone(ZoneId.of("Asia/Singapore"))
                            .format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)) else "--:--"
                        val trafficLabel=if(session.localTrafficVisible)when(session.trafficState.ahead) {
                            LocalTrafficLevel.SMOOTH -> "Local traffic estimate: Smooth"
                            LocalTrafficLevel.SLOW -> "Local traffic estimate: Slow"
                            LocalTrafficLevel.JAMMED -> "Local traffic estimate: Jammed"
                            LocalTrafficLevel.UNKNOWN -> "Local traffic: insufficient GPS data"
                        } else null
                        NavigationDestinationPanel873(
                            heading=snapshot.heading,eta=eta,
                            remainingSummary="${session.remainingMeters?.let { metricDistance(it) } ?: "-- km"}  ·  ${remaining?.let { duration(it) } ?: "-- min"}",
                            trafficLabel=trafficLabel,onDelivery={finish()},
                            speedMeters={
                                val liveKmh=session.location?.takeIf { it.hasSpeed() }
                                    ?.speed?.coerceAtLeast(0f)?.times(3.6f)?.roundToInt()
                                val red879=session.cameraPreferences.overspeed &&
                                    session.redSpeedFontEnabled878 && session.overspeedVisualState879.red
                                NavigationBottomSpeedMeters881(
                                    currentSpeedKmh=liveKmh,
                                    speedLimit=session.roadSpeedLimitState875,
                                    redOverspeed=red879,
                                    showSpeedLimit=session.cameraPreferences.speedLimitDisplay
                                )
                            })

                    }
                }
            }
        }
        if (showGpsSettings) {
            AlertDialog(
                onDismissRequest = { showGpsSettings = false },
                containerColor = PremiumNavy,
                title = {
                    Text("Navigation Settings", color = SGColors.Gold,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp)
                },
                text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(15.dp)) {
                        NavigationSettingsChoices(
                            "Map Display", listOf("2D", "3D"),
                            if (session.threeDimensional) "3D" else "2D"
                        ) { session.setDimension(it == "3D") }
                        NavigationVoiceSettings(session)
                        CameraSafetySettingsPanel(session)
                        ErpSettingsPanel876(erp)
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Smart Auto Zoom", Modifier.weight(1f), color = SGColors.White)
                            Switch(checked = session.smartAutoZoomEnabled,
                                onCheckedChange = { session.updateSmartAutoZoomEnabled(it) })
                        }
                        NavigationSettingsChoices(
                            "Display Mode", listOf("Day", "Night", "Auto Day/Night"),
                            when (mapAppearance) {
                                NavigationMapAppearance.DAY -> "Day"
                                NavigationMapAppearance.NIGHT -> "Night"
                                NavigationMapAppearance.AUTO -> "Auto Day/Night"
                            }
                        ) { selected ->
                            val choice = when (selected) {
                                "Day" -> NavigationMapAppearance.DAY
                                "Night" -> NavigationMapAppearance.NIGHT
                                else -> NavigationMapAppearance.AUTO
                            }
                            mapAppearanceStore.save(choice)
                            mapAppearance = choice
                        }
                        TextButton(onClick = {
                            showGpsSettings = false
                            showCameras = true
                        }) {
                            Icon(Icons.Filled.PhotoCamera, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Traffic cameras", color = Color.White)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showGpsSettings = false }) {
                        Text("Done", color = SGColors.Gold, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
        ErpInformationCard876(erp)
        if (showCameras) TrafficCameraDialog(session) { showCameras = false }
        if(showLive909) TrafficSettings909(session,{showLive909=false}){
            showLive909=false
            if(session.localTrafficVisible)session.toggleLocalTraffic() else showLocalTrafficConsent=true
        }
        TrafficDetail909(session)
        if (showLocalTrafficConsent) {
            AlertDialog(
                onDismissRequest = { showLocalTrafficConsent = false },
                title = { Text("Local traffic estimates") },
                text = { Text("Use your phone's driving GPS speed to estimate traffic on roads you travel. " +
                    "Measurements remain on this phone only, are not uploaded, and are not " +
                    "Singapore-wide live traffic. Unknown roads remain uncolored. " +
                    "Stopping for deliveries is excluded.") },
                confirmButton = {
                    TextButton(onClick = {
                        session.toggleLocalTraffic()
                        showLocalTrafficConsent = false
                    }) { Text("Enable local estimates") }
                },
                dismissButton = {
                    TextButton(onClick = { showLocalTrafficConsent = false }) { Text("Cancel") }
                }
            )
        }
    }

    @Composable
    private fun NavigationSettingsChoices(
        title: String, options: List<String>, selected: String, onSelect: (String) -> Unit
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = SGColors.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                options.forEach { option ->
                    val active = option == selected
                    FilledTonalButton(
                        onClick = { onSelect(option) },
                        modifier = Modifier.weight(1f).height(39.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (active) PremiumGold else SGColors.SecondaryBackground,
                            contentColor = if (active) PremiumNavy else Color.White
                        )
                    ) {
                        Text(option, fontWeight = FontWeight.Bold,
                            fontSize = if (option.length > 8) 10.sp else 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    private fun hasPreciseLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}

/** Chamfered yellow sign, shown only for a provider-supplied expressway exit. */
@Composable
internal fun ExitRoadSign(number: String, modifier: Modifier = Modifier) {
    val shape = remember {
        GenericShape { size, _ ->
            val c = minOf(size.height * 0.30f, size.width * 0.12f)
            moveTo(c, 0f); lineTo(size.width - c, 0f); lineTo(size.width, c)
            lineTo(size.width, size.height - c); lineTo(size.width - c, size.height)
            lineTo(c, size.height); lineTo(0f, size.height - c); lineTo(0f, c); close()
        }
    }
    Surface(modifier = modifier, color = Color(0xFFFFD21F), shape = shape) {
        BoxWithConstraints(Modifier.padding(horizontal = 9.5.dp, vertical = 3.5.dp)) {
            val label = "EXIT $number"
            val preferred = NavigationPanelSizing.EXIT_FONT_SP
            val measure = rememberTextMeasurer()
            val available = with(LocalDensity.current) { maxWidth.toPx() }
            val measured = measure.measure(AnnotatedString(label),
                style = TextStyle(fontSize = preferred.sp, fontWeight = FontWeight.Bold),
                maxLines = 1, softWrap = false).size.width
            val font = NavigationPanelSizing.fitTextSp(preferred, available, measured)
            Text(label, color = Color(0xFF111111), fontSize = font.sp,
                lineHeight = (font * 1.5f).sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false)
        }
    }
}

@Composable
internal fun GpsControl(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier
            .width(GpsCompactLayout880.CONTROL_WIDTH_DP.dp)
            .height(GpsCompactLayout880.CONTROL_HEIGHT_DP.dp),
        contentPadding = PaddingValues(0.dp), shape = RoundedCornerShape(SGDimensions.RadiusSmall),
        colors = ButtonDefaults.filledTonalButtonColors(
            // Reuse the speedometer/speed-limit host alpha on the surface only.
            containerColor = if (active) PremiumGold.copy(alpha = SGColors.Card.alpha) else SGColors.Card,
            contentColor = if (active) PremiumNavy else Color.White)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Icon(icon, contentDescription = label,
                modifier = Modifier.size(GpsCompactLayout880.CONTROL_ICON_DP.dp))
            Text(label, fontSize = GpsCompactLayout880.CONTROL_LABEL_SP.sp,
                fontWeight = FontWeight.SemiBold, maxLines=1, softWrap=false)
        }
    }
}

/** Existing primary instruction layout shared with the DEBUG-only GPS replay host. */
@Composable
internal fun NavigationPrimaryInstruction885(cue:NavigationPanelCue, arrived:Boolean, offRoute:Boolean,
    turnMeters:Double?, instruction:String, street:String?, navigationScreenWidth:Int,
    roads:PanelRoads907 = PanelRoads907(RoadGuidance907.english(street), RoadGuidance907.fromInstruction(instruction))) {
    val primaryRoad = RoadGuidance907.label(cue, arrived, offRoute, instruction, roads.target)
    val compactNavHeader = navigationScreenWidth < 385
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Image(
            painter = painterResource(cue.sign.drawable),
            contentDescription = if (cue.sign == NavigationSign.UTURN)
                if (cue.mirrorHorizontally) "Left U-turn" else "Right U-turn"
            else cue.sign.name.lowercase(Locale.ROOT).replace('_', ' '),
            modifier = Modifier.size(NavigationPanelSizing.directionIconDp(navigationScreenWidth).dp)
                .graphicsLayer { scaleX = if (cue.mirrorHorizontally) -1f else 1f },
            contentScale = ContentScale.Fit
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val exitMaxWidth = maxWidth * NavigationPanelSizing.EXIT_MAX_WIDTH_FRACTION
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val distance = if (arrived) "Arrived" else if(offRoute) "—" else turnMeters?.let { metricDistance(it) } ?: "GPS"
                        val preferred = if (compactNavHeader) 32f else 38f
                        val measure = rememberTextMeasurer()
                        val available = with(LocalDensity.current) { maxWidth.toPx() }
                        val measured = measure.measure(AnnotatedString(distance),
                            style = TextStyle(fontSize = preferred.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1, softWrap = false).size.width
                        val font = NavigationPanelSizing.fitTextSp(preferred, available, measured)
                        Text(distance, color = SGColors.White, fontSize = font.sp,
                            lineHeight = (font * 1.18f).sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    cue.expresswayExit?.let {
                        ExitRoadSign(it, Modifier.widthIn(max = exitMaxWidth))
                    }
                }
            }
            Text(primaryRoad,
                color = SGColors.White,
                fontSize = if (compactNavHeader) 19.sp else 22.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                lineHeight = if (compactNavHeader) 22.sp else 26.sp,
                fontWeight = FontWeight.SemiBold)
            roads.current?.takeIf {
                !arrived && !offRoute && it.isNotBlank() && !primaryRoad.equals(it, ignoreCase = true)
            }?.let { currentStreet ->
                Text("Current: $currentStreet", color = SGColors.Silver,
                    fontSize = if (compactNavHeader) 12.sp else 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            cue.roundaboutExit?.let { exit ->
                Text("Roundabout exit $exit", color = SGColors.Gold,
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

internal fun metricDistance(meters: Double): String = if (meters < 1000) "${meters.coerceAtLeast(0.0).toInt()} m" else String.format(Locale.ENGLISH, "%.1f km", meters / 1000)

private class SessionLocationEngine : LocationEngine {
    val updates = MutableSharedFlow<org.maplibre.navigation.core.location.Location>(replay = 1, extraBufferCapacity = 2)
    override fun listenToLocation(request: LocationEngine.Request) = updates.asSharedFlow()
    override suspend fun getLastLocation() = updates.replayCache.lastOrNull()
}

internal class NavigationSession(private val context: Context, initialDestination: Place) : AutoCloseable {
    var destination by mutableStateOf(initialDestination); private set
    var route by mutableStateOf<DirectionsRoute?>(null); private set
    var shape: List<GpsPoint> = emptyList(); private set
    var location by mutableStateOf<Location?>(null); private set
    var instruction by mutableStateOf("Waiting for GPS…"); private set
    var panelCue by mutableStateOf(NavigationPanelCue()); private set
    private var routeSignMetadata: List<RouteSignMetadata> = emptyList()
    var panelRoads907 by mutableStateOf(PanelRoads907()); private set
    private var targets907: List<RoadTarget907?> = emptyList()
    private fun updateRoads907(current: Int, upcoming: Int, nextName: String?) {
        panelRoads907=RoadGuidance907.panel(routeSignMetadata,targets907,current,upcoming,
            street,nextName,instruction,panelCue)
        if (!muted && active && voiceVolume > 0f) prepareVoice908()
    }
    private fun prepareVoice908() {
        val sign = routeSignMetadata.getOrNull(cameraManeuverIndex)
        val type = sign?.type ?: cameraManeuverType
        val modifier = sign?.modifier ?: cameraManeuverModifier908
        val target = panelRoads907.target
        val stages = VoiceStage.entries.filter { stage ->
            turnMeters?.let { it >= stage.metres - 65 } != false
        }.ifEmpty { listOf(VoiceStage.FINAL) }
        voiceAudio.prepareGuidance(stages.sortedBy { it.metres }.let { eligible ->
            val next = eligible.lastOrNull()
            listOfNotNull(next, VoiceStage.FINAL).plus(eligible.asReversed()).distinct()
        }.mapNotNull { stage -> PandaVoiceMapper.guidance(type, modifier, instruction, panelCue, stage, target) })
    }

    private var cameraManeuverModifier908: String? = null
    private var visualRoute885: VisualGuidanceRoute885? = null
    var visualGuidance885 by mutableStateOf(VisualGuidanceState885()); private set
    private fun clearVisualGuidance885() { visualGuidance885 = VisualGuidanceState885() }
    private fun updateVisualGuidance885(currentRoute:DirectionsRoute, primaryIndex:Int, distance:Double?) {
        val next = visualRoute885?.state(currentRoute, primaryIndex, distance,
            offRoute || SystemClock.elapsedRealtime() - lastFix > 15_000 ||
                location?.accuracy?.let { !it.isFinite() || it > 30f } != false, arrived)
            ?: VisualGuidanceState885()
        if (next != visualGuidance885) {
            visualGuidance885 = next
            android.util.Log.d("SGGuidance885", "primary=$primaryIndex lanes=${next.lanes?.lanes?.size ?: 0} " +
                "valid=${next.lanes?.lanes?.mapIndexedNotNull { i, lane -> i.takeIf { lane.valid } }} " +
                "then=${next.then?.maneuverIndex} missing=${visualRoute885?.missingLaneReasons?.get(primaryIndex)}")
        }
    }

    var turnMeters by mutableStateOf<Double?>(null); private set
    var remainingMeters by mutableStateOf<Double?>(null); private set
    var remainingSeconds by mutableStateOf<Double?>(null); private set
    var street by mutableStateOf<String?>(null); private set
    var arrived by mutableStateOf(false); private set
    var loading by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    private val gpsModePreferences = GpsNavigationModePreferences(context)
    var muted by mutableStateOf(!gpsModePreferences.isSoundEnabled()); private set
    var cameraMode by mutableStateOf("follow")
    var cameraRequest by mutableIntStateOf(0)
    var zoomOverride by mutableStateOf<Double?>(null); private set
    var cameraDisplayedZoom: Double? = null
    var smartAutoZoomEnabled by mutableStateOf(gpsModePreferences.isSmartAutoZoomEnabled()); private set
    fun updateSmartAutoZoomEnabled(enabled: Boolean) {
        smartAutoZoomEnabled = enabled
        gpsModePreferences.setSmartAutoZoomEnabled(enabled)
        zoomOverride = null
        cameraRequest++
    }
    var cameraRoadName by mutableStateOf<String?>(null); private set
    var cameraManeuverType by mutableStateOf<String?>(null); private set
    var cameraManeuverIndex by mutableIntStateOf(0); private set
    var followingTurnMeters by mutableStateOf<Double?>(null); private set
    var threeDimensional by mutableStateOf(gpsModePreferences.is3dEnabled()); private set
    var localTrafficVisible by mutableStateOf(false); private set
    var trafficState by mutableStateOf(LocalTrafficState.EMPTY); private set
    fun toggleDimension() = setDimension(!threeDimensional)
    fun setDimension(enabled: Boolean) {
        if (threeDimensional == enabled) return
        threeDimensional = enabled
        gpsModePreferences.set3dEnabled(enabled)
        cameraMode = "follow"
        cameraRequest++
    }
    fun toggleLocalTraffic() {
        localTrafficVisible = !localTrafficVisible
        // Delete any in-memory traffic observations whenever consent changes.
        localTraffic.reset(shape, route?.distance ?: 0.0, route?.duration ?: 0.0)
        trafficState = LocalTrafficState.EMPTY
    }
    var mapMessage by mutableStateOf<String?>(null)
    private val cameraStore=CameraSafetyStore(context)
    private val speedReferenceStore868=SpeedLimitReferenceStore868(context)
    private val speedLimitTracker868=SpeedLimitTracker868()
    private val cameraPrefsStore=CameraSafetyPrefs(context)
    private val cameraVoicePlanner=CameraVoicePlanner865()
    private val cameraRouteRecovery872=CameraRouteRecovery872()
    private var currentCameraApproaches872:List<CameraApproach> = emptyList()
    private var activeCameraCue872:CameraVoiceCue865?=null
    // Short-lived session token only; never persist raw location history.
    private val cameraAudioSession866=java.lang.Long.toHexString(SystemClock.elapsedRealtimeNanos())

    private var lastCameraScanMs=0L
    var cameraPreferences by mutableStateOf(cameraPrefsStore.get()); private set
    var enforcementCameras by mutableStateOf<List<EnforcementCamera>>(emptyList()); private set
    private var speedRows868:List<SpeedLimitRow868> = emptyList()
    var speedLimitSourceCount868 by mutableIntStateOf(0); private set
    var speedLimitState868 by mutableStateOf(SpeedLimitState868()); private set
    private val roadSpeedStore875=RoadSpeedStore875(context)
    private val roadSpeedTracker875=RoadSpeedLimitTracker875()
    private val overspeedMonitor878=OverspeedSafetyMonitor878()
    private val overspeedVisualMonitor879=OverspeedVisualMonitor879()
    var overspeedVisualState879 by mutableStateOf(OverspeedVisualState879()); private set
    var overspeedDiagnostic879 by mutableStateOf("Waiting for GPS and current road"); private set
    private val overspeedPrefs878=OverspeedPreferences878(context)
    var redSpeedFontEnabled878 by mutableStateOf(overspeedPrefs878.redSpeedFont()); private set
    var overspeedVoiceCooldownSeconds878 by mutableIntStateOf(overspeedPrefs878.cooldownSeconds()); private set
    var overspeedState878 by mutableStateOf(OverspeedState878()); private set
    fun setRedSpeedFont878(enabled:Boolean) {
        redSpeedFontEnabled878=enabled;overspeedPrefs878.setRedSpeedFont(enabled)
    }
    fun setOverspeedCooldown878(seconds:Int) {
        overspeedPrefs878.setCooldownSeconds(seconds)
        overspeedVoiceCooldownSeconds878=seconds
    }
    private var roadSpeedLookup875:Job?=null
    private var roadSpeedGeneration875=0L
    var roadSpeedLimitState875 by mutableStateOf(RoadSpeedState875()); private set
    var roadSpeedCatalogInfo875 by mutableStateOf("Loading offline road catalog…"); private set
    private var coordinateReferenceIds867:Set<String> = emptySet()
    var coordinateCatalogMatchCount by mutableIntStateOf(0); private set
    var cameraDatabaseVersion by mutableStateOf("Not loaded"); private set
    var cameraLastUpdated by mutableStateOf("Never"); private set
    var cameraRefreshMessage by mutableStateOf<String?>(null); private set
    var cameraVoiceDiagnostic by mutableStateOf("No active camera check yet"); private set
    var cameraRefreshBusy by mutableStateOf(false); private set
    var upcomingEnforcementCamera by mutableStateOf<CameraApproach?>(null); private set
    var cameraMarkerBucket by mutableStateOf(""); private set
    val cameraAudioAvailable get()=voiceAudio.available209
    fun updateCameraPreferences(newPrefs:CameraAlertPreferences){
        val previousOverspeedEnabled=cameraPreferences.overspeed
        cameraPreferences=newPrefs;cameraPrefsStore.save(newPrefs)
        if(!newPrefs.overspeed) {
            overspeedMonitor878.reset()
            overspeedState878=OverspeedState878()
            overspeedVisualMonitor879.reset("Overspeed Warning disabled in Settings")
            overspeedVisualState879=overspeedVisualMonitor879.state
        } else if(!previousOverspeedEnabled) {
            // Preferences have just become ON; reevaluate on the next real fix.
            overspeedVisualMonitor879.reset("Waiting for a new GPS fix after enabling warnings")
        }
        if((!newPrefs.verifiedOverspeedVoice || !newPrefs.overspeed) &&
            voiceAudio.activePhraseKey?.startsWith("overspeed-878-")==true)
            voiceAudio.stop("overspeed-settings-disabled")
        if(!newPrefs.master)upcomingEnforcementCamera=null
        activeCameraCue872?.let { if(!cameraCueRelevant872(it))voiceAudio.stop("camera-settings-disabled") }
    }
    private suspend fun loadCameraStore() {
        val (cameras,meta,reference)=withContext(Dispatchers.IO) {
            cameraStore.ensureBundled()
            val list=cameraStore.cameras()
            Triple(list,cameraStore.metadata(),
                runCatching{CameraCoordinateCatalog867.load(context,list)}
                    .onFailure{android.util.Log.e("SGCamera867","Reference catalog validation failed; route-aware database camera alerts remain enabled",it)}
                    .getOrNull())
        }
        enforcementCameras=cameras
        cameraDatabaseVersion=meta.first
        cameraLastUpdated=meta.second
        coordinateReferenceIds867=reference?.eligibleSpeedIds.orEmpty()
        coordinateCatalogMatchCount=reference?.size?:0
    }
    private suspend fun loadSpeedReference868(){
        try {
            val loaded=withContext(Dispatchers.IO){
                val rows=speedReferenceStore868.all()
                speedReferenceStore868.verifyCoordinates(rows,enforcementCameras)
                rows
            }
            speedRows868=loaded
            speedLimitSourceCount868=loaded.size
            android.util.Log.i("SGSpeed868","100 source rows loaded locally; 91 provisional, 9 unknown")
        }catch(e:Exception){
            speedRows868=emptyList()
            speedLimitSourceCount868=0
            speedLimitState868=SpeedLimitState868(diagnostics="Speed reference database unavailable")
            android.util.Log.e("SGSpeed868","Failed to validate speed reference SQLite",e)
        }
    }

    /** Uses route-matched SPF cameras ONLY as proximity references, not whole-road legal limits. */
    private fun updateSpeedLimit868(fix:Location){
        if(!active || offRoute || route==null || shape.size<2 ||
            speedRows868.size!=100 || enforcementCameras.isEmpty()){
            speedLimitTracker868.reset()
            speedLimitState868=SpeedLimitState868(
                diagnostics="No verified road segment / route unavailable")
            return
        }
        val road=street?.takeIf{it.isNotBlank()} ?: cameraRoadName
        val upcoming=route?.legs?.firstOrNull()?.steps.orEmpty()
            .drop((cameraManeuverIndex-1).coerceAtLeast(0))
            .take(12).mapNotNull{it.name}
        val speedIds=speedRows868.map{it.cameraId}.toHashSet()
        val matched=CameraApproachLogic.find(
            GpsPoint(fix.latitude,fix.longitude),shape,road,upcoming,fix.accuracy,
            enforcementCameras.filter{it.id in speedIds},
            fix.speed.takeIf{fix.hasSpeed()},
            fix.bearing.takeIf{fix.hasBearing()}?.toDouble(),
            fix.bearingAccuracyDegrees.takeIf{fix.hasBearingAccuracy()})
        // None of the 91 numeric workbook entries proves a direction-specific road
        // segment's legally posted limit. They may only be shown as provisional REF.
        speedLimitState868=speedLimitTracker868.observe(
            matched,speedRows868,fix.accuracy,
            fix.speed.takeIf{fix.hasSpeed()},
            fix.speedAccuracyMetersPerSecond.takeIf{fix.hasSpeedAccuracy()},
            authoritativeSegmentMatch=false
        )
    }

    private fun clearRoadSpeed875(reason:String) {
        roadSpeedGeneration875++;roadSpeedLookup875?.cancel()
        roadSpeedLimitState875=roadSpeedTracker875.invalidate(reason)
        overspeedVisualMonitor879.reset(reason)
        overspeedVisualState879=overspeedVisualMonitor879.state
        overspeedDiagnostic879=reason
        overspeedMonitor878.reset()
        overspeedState878=OverspeedState878()
        if(voiceAudio.activePhraseKey?.startsWith("overspeed-878-")==true)
            voiceAudio.stop("speed-limit-unavailable")
    }
    /** Evaluate EXACTLY the currently displayed GPS speed against the same
     * map-matched road state that supplies the existing 90/80/... limit circle.
     * Never couple the UI RED state to offline MP3 availability or voice events.
     */
    private fun updateOverspeedVisual879(fix:Location):OverspeedVisualState879 {
        val sample=RoadSpeedFix875(GpsPoint(fix.latitude,fix.longitude),
            fix.elapsedRealtimeNanos/1_000_000L,fix.accuracy,
            fix.bearing.takeIf { fix.hasBearing() },
            fix.speed.takeIf{fix.hasSpeed()},
            fix.speedAccuracyMetersPerSecond.takeIf{fix.hasSpeedAccuracy()})
        val visual=overspeedVisualMonitor879.observe(roadSpeedLimitState875,sample,
            cameraPreferences.overspeed)
        overspeedVisualState879=visual
        overspeedDiagnostic879="Speed=${visual.shownSpeedKmh ?: "?"} km/h; " +
            "Limit=${visual.applicableLimitKmh ?: "?"} km/h; " +
            "Source=${visual.limitSource?.label ?: "UNKNOWN"}; " +
            "Road=${visual.roadSegmentId ?: "UNMATCHED"}; " +
            "Accuracy=${fix.accuracy}m; speedAccuracy=" +
            "${if(fix.hasSpeedAccuracy()) fix.speedAccuracyMetersPerSecond.toString() else "ABSENT"}; " +
            "Visual=${visual.red}; FontEnabled=${redSpeedFontEnabled878}; " +
            "VoiceEligible=${overspeedState878.confirmed}; " +
            "Reason=${visual.diagnostic}"
        android.util.Log.d("SGOverspeed879",overspeedDiagnostic879)
        return visual
    }

    /** All safety audio goes through the real Panda V2 player. Real STARTED is the
     * only event that consumes a cooldown; blocked/deferred alerts can retry. */
    private fun warnOverspeed878() {
        if(!active || arrived || offRoute || muted || !cameraPreferences.overspeed ||
            !cameraPreferences.verifiedOverspeedVoice || !overspeedState878.voiceDue ||
            !overspeedState878.confirmed || !voiceAudio.available209 ||
            !voiceAudio.supports("overspeed_warning") ||
            SystemClock.elapsedRealtime()-lastFix>6_000L) return
        if((voiceAudio.activePriority?.rank ?: -1) >= VoicePriority.CAMERA.rank)return
        val segment=overspeedState878.roadSegmentId?:return
        val at=SystemClock.elapsedRealtime()
        val phrase=VoicePhrase("overspeed-878-$segment-$at",VoicePriority.CAMERA,
            listOf(VoicePart("overspeed_warning","Verified road overspeed warning")))
        if (voiceConflict(phrase)) return
        val accepted=voiceAudio.play(phrase,stillRelevant={
            active && !arrived && !offRoute && !muted && cameraPreferences.overspeed &&
                cameraPreferences.verifiedOverspeedVoice && overspeedState878.confirmed &&
                overspeedState878.roadSegmentId==segment &&
                SystemClock.elapsedRealtime()-lastFix<6_000L
        }) { event ->
            if(event.state==PandaPlaybackState866.STARTED)
                overspeedMonitor878.playbackStarted(event.elapsedMs)
            else if(event.state in setOf(PandaPlaybackState866.INTERRUPTED,
                    PandaPlaybackState866.CANCELLED,PandaPlaybackState866.FAILED))
                overspeedMonitor878.playbackNotStarted()
            android.util.Log.i("SGOverspeed878",
                "audio=${event.state} clip=overspeed_warning.mp3 reason=${event.reason} road=$segment")
        }
        if(accepted) {
            overspeedMonitor878.markRequested(at)
            android.util.Log.i("SGOverspeed878","voice accepted, awaiting MediaPlayer STARTED road=$segment")
        } else android.util.Log.d("SGOverspeed878","voice deferred; audio priority or focus unavailable")
    }

    /** Read-only lookup runs off the GPS/rerouting path; no camera setting gates it. */
    private fun updateRoadSpeed875(fix:Location) {
        val owner=scope?:return
        val generation=++roadSpeedGeneration875
        roadSpeedLookup875?.cancel()
        val sample=RoadSpeedFix875(GpsPoint(fix.latitude,fix.longitude),fix.elapsedRealtimeNanos/1_000_000,
            fix.accuracy,fix.bearing.takeIf{fix.hasBearing() && (!fix.hasBearingAccuracy() || fix.bearingAccuracyDegrees<=35)},
            fix.speed.takeIf{fix.hasSpeed()},fix.speedAccuracyMetersPerSecond.takeIf{fix.hasSpeedAccuracy()},
            street?.takeIf{!offRoute && it.isNotBlank()})
        val routeShape=shape.takeIf{!offRoute}.orEmpty()
        roadSpeedLookup875=owner.launch {
            try {
                val loaded=withContext(Dispatchers.IO){
                    val meta=roadSpeedStore875.ensureBundled()
                    val roads=roadSpeedStore875.candidates(sample.point)
                    val routeMatch=NavigationRoadMatcher.match(sample.point,routeShape,sample.accuracy,sample.speed,sample.heading)
                    Triple(meta,roads,routeMatch?.bearingDegrees)
                }
                if(!active || generation!=roadSpeedGeneration875)return@launch
                if(SystemClock.elapsedRealtime()-sample.timeMs>6000){clearRoadSpeed875("GPS sample stale; check signs");return@launch}
                roadSpeedCatalogInfo875="${loaded.first.ways} road ways · ${loaded.first.knownDirections} mapped directional limits · ${loaded.first.checkedDate}"
                roadSpeedLimitState875=roadSpeedTracker875.observe(sample.copy(routeBearing=loaded.third),loaded.second,cameraPreferences.overspeed)
                // Publish red/white independently of Panda audio. The speed
                // circle can show MAP DATA 90 while official-only voice stays OFF.
                val visualForSample=updateOverspeedVisual879(fix)
                overspeedMonitor878.requestTimedOut(SystemClock.elapsedRealtime())
                overspeedState878=overspeedMonitor878.observe(roadSpeedLimitState875,sample,
                    cameraPreferences.overspeed,sample.timeMs,
                    overspeedVoiceCooldownSeconds878*1_000L,
                    validatedFallbackSpeed=visualForSample.speedReliable &&
                        visualForSample.roadSegmentId==roadSpeedLimitState875.segmentId)
                warnOverspeed878()
                // Road lookup is asynchronous: if the UI speed already moved on
                // to a newer GPS fix, calculate the colour from that same fix.
                location?.takeIf{it.elapsedRealtimeNanos>fix.elapsedRealtimeNanos}
                    ?.let{updateOverspeedVisual879(it)}
                android.util.Log.d("SGRoadSpeed875","gps=${sample.point.lat},${sample.point.lon} accuracy=${sample.accuracy} heading=${sample.heading} ${roadSpeedLimitState875.diagnostics}")
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(generation==roadSpeedGeneration875){
                    clearRoadSpeed875("Offline road catalog unavailable; check signs")
                    roadSpeedCatalogInfo875="Catalog unavailable; previous data retained"
                }
                android.util.Log.e("SGRoadSpeed875","Road-speed lookup failed",e)
            }
        }
    }

    suspend fun refreshCameraSnapshot(){
        if(cameraRefreshBusy)return
        cameraRefreshBusy=true
        try {
            withContext(Dispatchers.IO) { cameraStore.replace(CameraSafetyRemote.download()) }
            loadCameraStore()
            voiceAudio.stopObsoleteCameraForRouteChange()
            cameraVoicePlanner.reset(); cameraRouteRecovery872.reset(); currentCameraApproaches872=emptyList()
        speedLimitTracker868.reset(); speedLimitState868=SpeedLimitState868()
            cameraRefreshMessage="Camera snapshot verified and updated."
        }catch(e:Exception){
            cameraRefreshMessage="Camera update not available; retaining previous verified offline snapshot."
        }finally{cameraRefreshBusy=false}
    }
    private fun scanCameraSafety(fix:Location,now:Long) {
        cameraMarkerBucket="${(fix.latitude*100).toInt()}:${(fix.longitude*100).toInt()}"
        if(now-lastCameraScanMs<1000) return
        lastCameraScanMs=now
        if(!cameraPreferences.master) {
            cameraVoiceDiagnostic="Master Camera Alerts is OFF"
            upcomingEnforcementCamera=null
            currentCameraApproaches872=emptyList()
            voiceAudio.stopObsoleteCameraForRouteChange()
            return
        }
        if(offRoute || route==null) {
            cameraVoiceDiagnostic="Waiting for active GPS navigation route (or rerouting)"
            upcomingEnforcementCamera=null
            currentCameraApproaches872=emptyList()
            voiceAudio.stopObsoleteCameraForRouteChange()
            return
        }
        val currentRoad=street?.takeIf{it.isNotBlank()}
            ?:cameraRoadName?.takeIf{it.isNotBlank()}
        val upcoming=route?.legs?.firstOrNull()?.steps.orEmpty()
            .drop((cameraManeuverIndex-1).coerceAtLeast(0))
            .take(12).mapNotNull{it.name}
        val reliableBearing=fix.bearing.takeIf {
            fix.hasBearing() && (!fix.hasBearingAccuracy() || fix.bearingAccuracyDegrees<=20f)
        }?.toDouble()
        val bearingAccuracy=fix.bearingAccuracyDegrees.takeIf {
            fix.hasBearingAccuracy() && it.isFinite()
        }
        val roadCorridors=CameraRoadCorridor872.from(
            route?.legs?.flatMap{it.steps}.orEmpty().map{it.name.orEmpty() to it.distance},shape)
        // Every supported database category participates. The B867 screenshot
        // catalog validates coordinates but must never act as an alert allow-list.
        val rawApproaches=cameraRouteRecovery872.scan(
            GpsPoint(fix.latitude,fix.longitude),now,shape,currentRoad,upcoming,fix.accuracy,
            fix.speed.takeIf{fix.hasSpeed()},reliableBearing,bearingAccuracy,
            enforcementCameras,roadCorridors)
        val approaches=CameraVoiceGroup867.combine(rawApproaches,enforcementCameras)
        currentCameraApproaches872=approaches
        activeCameraCue872?.let {
            if(!cameraCueRelevant872(it))voiceAudio.stop("camera-no-longer-ahead-or-matched")
        }
        upcomingEnforcementCamera=approaches.firstOrNull{it.routeMetresAhead>0 && cameraPreferences.categoryEnabled(it.camera.category)}
        cameraVoicePlanner.observeVisible(approaches,now)
        if(approaches.isEmpty()) {
            cameraVoiceDiagnostic=if(currentRoad.isNullOrBlank())
                "Waiting for matched road name from navigation"
            else if(coordinateCatalogMatchCount!=100)
                "Coordinate import validation failed: ${coordinateCatalogMatchCount}/100"
            else "No camera matched current road, direction or 2KM route distance"
            return
        }
        if(muted || !cameraPreferences.voice) {
            cameraVoiceDiagnostic="GPS voice or Camera Voice is OFF"
            approaches.forEach{logCameraApproach872(it,fix,null,"SUPPRESSED","navigation-or-camera-voice-disabled")}
            return
        }
        if(!cameraAudioAvailable) {
            cameraVoiceDiagnostic="Offline English voice not ready"
            approaches.forEach{logCameraApproach872(it,fix,null,"FAILED","authentic-209-audio-pack-unavailable")}
            return
        }
        var reason="Camera published nearby; direction not confirmed for voice"
        for(approach in approaches) {
            val planned=cameraVoicePlanner.due(
                approach,cameraPreferences,!muted,cameraAudioAvailable,turnMeters,
                fix.speed.takeIf{fix.hasSpeed()})
            if(planned==null) {
                reason=cameraVoicePlanner.reason(approach,cameraPreferences)
                logCameraApproach872(approach,fix,null,"OBSERVED",reason)
                continue
            }
            logCameraApproach872(approach,fix,planned,"GENERATED","threshold-or-first-observation")
            val deferred=CameraVoicePriority872.deferredReason(turnMeters,voiceAudio.activePriority,cameraManeuverType)
                ?: if (voiceConflict(planned.phrase)) "maneuver-audio-due" else null
            if(deferred!=null) {
                reason="DEFERRED: $deferred; retry next GPS fix while still ahead"
                logCameraApproach872(approach,fix,planned,"DEFERRED",deferred)
                continue
            }
            if(!voiceAudio.supports(planned.clipId)) {
                cameraVoiceDiagnostic="Recorded clip missing: ${planned.clipId}"
                android.util.Log.w("SGCamera865Voice",
                    "missing id=${planned.cameraId} clip=${planned.clipId}")
                continue
            }
            val candidateId=planned.cameraId
            val accepted=voiceAudio.play(planned.phrase,stillRelevant={cameraCueRelevant872(planned)}) { playback ->
                cameraVoicePlanner.playbackEvent(planned,playback)
                if(playback.state!=PandaPlaybackState866.STARTED)activeCameraCue872=null
                val status=playback.state.name
                android.util.Log.i("SGCamera866",
                    "session=$cameraAudioSession866 camera=$candidateId " +
                    "category=${planned.category} stage=${planned.stage} " +
                    "clip=${planned.clipId}.mp3 playback=$status " +
                    "reason=${playback.reason} timestamp=${playback.elapsedMs}")
                cameraVoiceDiagnostic=when(playback.state) {
                    PandaPlaybackState866.STARTED ->
                        "STARTED: ${planned.clipId}.mp3 on Android MediaPlayer"
                    PandaPlaybackState866.COMPLETED ->
                        "COMPLETED: ${planned.clipId}.mp3"
                    PandaPlaybackState866.FAILED ->
                        "FAILED: ${planned.clipId}.mp3 (${playback.reason}); will retry if still ahead"
                    PandaPlaybackState866.CANCELLED,
                    PandaPlaybackState866.INTERRUPTED ->
                        "INTERRUPTED: ${planned.clipId}.mp3 (${playback.reason}); will retry when safe"
                }
            }
            android.util.Log.d("SGCamera866",
                "session=$cameraAudioSession866 camera=${planned.cameraId} " +
                "category=${planned.category} publishedRoad=${approach.camera.road} " +
                "publishedDirection=${approach.camera.directionText} currentRoad=$currentRoad " +
                "directionConfirmed=${approach.directionConfirmed} " +
                "genericSafety=${approach.genericSafetyEligible} " +
                "distanceType=${if(approach.coordinateFallbackUsed)"RECOVERED_ROUTE" else "ROUTE"} " +
                "sourceGps=(${approach.camera.point.lat},${approach.camera.point.lon}) " +
                "vehicleGps=(${fix.latitude},${fix.longitude}) accuracy=${fix.accuracy}m " +
                "previousDistance=${planned.previousMetresAhead?.toInt()}m " +
                "cameraRouteDistance=${planned.metresAhead.toInt()}m " +
                "threshold=${planned.warningThresholdMetres?.toInt()}m " +
                "crossed=${planned.crossedThreshold} " +
                "event=GENERATED clip=${planned.clipId}.mp3 accepted=$accepted " +
                "audioPriority=${voiceAudio.activePriority} " +
                "controllerStarted=${voiceAudio.isPlaybackStarted}")
            if(accepted) {
                // Only a pending request until MediaPlayer.start() confirms real playback.
                cameraVoicePlanner.markRequested(planned)
                activeCameraCue872=planned
                reason="PENDING: ${planned.clipId}.mp3; waiting for Android playback STARTED"
            } else {
                reason="DEFERRED: audio controller rejected; rechecking next GPS fix"
                logCameraApproach872(approach,fix,planned,"DEFERRED","controller-busy-focus-or-muted")
            }
        }
        cameraVoiceDiagnostic=reason
    }

    private fun cameraCueRelevant872(cue:CameraVoiceCue865):Boolean {
        if(!active || arrived || offRoute || muted || !cameraPreferences.voice ||
            !cameraPreferences.coordinateCameraAlerts || !cameraPreferences.categoryEnabled(cue.category) ||
            SystemClock.elapsedRealtime()-lastFix>5_000L)return false
        return currentCameraApproaches872.any {
            (it.voiceGroupId?:it.camera.id)==cue.approachId &&
                (it.voiceGroupCategory?:it.camera.category)==cue.stateCategory &&
                if(cue.stage in setOf("enter","exit"))it.routeMetresAhead in -80.0..0.0
                else it.routeMetresAhead>0.0 && it.routeMetresAhead<=2_000.0 &&
                    (it.directionConfirmed || it.genericSafetyEligible)
        }
    }
    private fun logCameraApproach872(a:CameraApproach,fix:Location,cue:CameraVoiceCue865?,
        event:String,reason:String) {
        val previous=cue?.previousMetresAhead?:cameraVoicePlanner.previousDistance(a)
        android.util.Log.i("SGCamera872",
            "session=$cameraAudioSession866 id=${a.camera.id} group=${a.voiceGroupId} category=${a.camera.category} " +
            "cameraGps=(${a.camera.point.lat},${a.camera.point.lon}) gps=(${fix.latitude},${fix.longitude}) " +
            "accuracy=${fix.accuracy} road=${a.matchedRoad} direction=${a.camera.directionText} " +
            "directionConfirmed=${a.directionConfirmed} match=${a.matchReason} previous=$previous " +
            "current=${a.routeMetresAhead} threshold=${cue?.warningThresholdMetres?:2_000.0} " +
            "crossed=${cue?.crossedThreshold?:false} mp3=${cue?.clipId} event=$event reason=$reason")
    }

    var fuelPreview by mutableStateOf<FuelStation?>(null); private set
    val fuelStations = FuelStationClient()

    fun recenter() {
        fuelPreview = null
        zoomOverride = null
        cameraMode = "follow"
        cameraRequest++
    }

    fun previewFuelStation(station: FuelStation) {
        fuelPreview = station
        cameraMode = "fuel"
        cameraRequest++
    }

    fun adjustZoom(step: Double) {
        val baseline = zoomOverride ?: cameraDisplayedZoom?.takeIf { it.isFinite() }
            ?: NavigationDisplayTuning.zoomForSpeed(
                location?.speed?.takeIf { location?.hasSpeed() == true })
        zoomOverride = (baseline + step).coerceIn(13.8, 19.5)
        cameraMode = "follow"
        cameraRequest++
    }
    val trafficCameras = TrafficCameraClient()
    private val adaptiveEta = AdaptiveNavigationEta()
    private val localTraffic = LocalNavigationTraffic()
    val live=LiveTraffic909(context)
    private var path909:Path909?=null
    private var lastSwitch909=-600000L
    private var nextCheck909=0L
    private var previous909:String?=null
    private val spoken909=mutableMapOf<String,Long>()
    private var lastSpoken909=-600000L
    private var pending909:Pair<String,Long>?=null
    private fun stopTrafficVoice909(){
        if(voiceAudio.activePhraseKey?.startsWith("lta-")==true)voiceAudio.stop("traffic-changed")
    }
    fun toggleLive909(){
        live.setLive(!live.enabled)
        if(live.enabled && localTrafficVisible)toggleLocalTraffic()
        if(!live.enabled){
            pending909=null
            stopTrafficVoice909()
            updateEta909(SystemClock.elapsedRealtime())
        }
    }
    private fun updateEta909(now:Long){
        val base=baseRemainingSeconds?:return
        val personal=adaptiveEta.remainingSeconds(base,remainingMeters?:0.0,now)
        remainingSeconds=when {
            live.blocked -> null
            live.ready && !offRoute && (live.impact?.delay?:0.0)>0 -> maxOf(personal,base+(live.impact?.delay?:0.0))
            else -> personal
        }
    }
    private fun announce909(key:String,text:String,now:Long):Boolean {
        if(muted || !active || !voiceFixValid || arrived || loading || offRoute || !live.ready ||
            voiceAudio.activePriority!=null || !voiceAudio.available209 ||
            now-(spoken909[key]?:-600000L)<300000L || now-lastSpoken909<12000L)return false
        val phrase=VoicePhrase("lta-"+key,VoicePriority.CHARACTER,listOf(VoicePart("lta909",text)))
        if(!live.blocked && ((turnMeters?:0.0)<90 || voiceConflict(phrase)))return false
        val original=route
        val accepted=voiceAudio.play(phrase,stillRelevant={
            active && !arrived && !loading && !offRoute && !muted && live.ready && route===original &&
                (live.blocked || (turnMeters?:0.0)>70)
        })
        if(accepted){
            lastSpoken909=now
            spoken909[key]=now
        }
        return accepted
    }
    private suspend fun trafficLoop909()=coroutineScope {
        launch{live.follow{active && !arrived}}
        var evaluated=0L
        var version=0L
        var lastPoint:GpsPoint?=null
        var check:Job?=null
        var wasReady=false
        while(isActive){
            delay(1000)
            val now=SystemClock.elapsedRealtime()
            val fix=latestReliableFix
            live.now=System.currentTimeMillis()
            if(live.enabled)live.updateConnection()
            live.fixAvailable=fix!=null && now-fix.timeMs in 0..5000 && fix.accuracy<=30 && !arrived
            live.outside=fix!=null && !inSg909(fix.point)
            val net=live.speeds.data
            if(live.visible && fix!=null && net!=null &&
                (lastPoint?.let{navigationDistance(it,fix.point)>75}!=false || version!=live.speeds.time+live.incidents.time)){
                live.covered=withContext(Dispatchers.Default){net.covers(fix.point)}
                lastPoint=fix.point
            }
            val r=route
            val path=path909
            val sites=live.incidents.data
            if(!live.ready || !voiceFixValid || fix==null || net==null || sites==null ||
                r==null || path==null || loading || arrived || offRoute || now-fix.timeMs>2200) {
                if(!live.visible || !live.ready || offRoute || arrived){
                    stopTrafficVoice909()
                    check?.cancel()
                    pending909=null
                    if(live.outside || !live.enabled || arrived || offRoute || !live.blocked){
                        live.impact=null
                        live.warning=null
                    }
                    if(!live.visible || !live.enabled)lastPoint=null
                    if(wasReady)updateEta909(now)
                    wasReady=false
                }
                continue
            }
            val stamp=live.speeds.time+live.incidents.time
            val remaining=remainingMeters?:continue
            val base=baseRemainingSeconds?:continue
            pending909?.let{(text,until)->
                if(now>until || announce909("switch",text,now))pending909=null
            }
            if(wasReady && live.impact!=null && stamp==version && now-evaluated<10000)continue
            val result=withContext(Dispatchers.Default) {
                evaluate909(path.ahead(remaining),net,sites,base)
            }
            if(route!==r || !live.ready || offRoute || loading || arrived || live.speeds.time+live.incidents.time!=stamp)continue
            val previous=live.impact
            wasReady=true
            evaluated=now
            version=stamp
            live.impact=result
            if(previous?.key!=result.key && pending909==null)stopTrafficVoice909()
            if(result.blocked && previous?.blocked!=true){
                invalidateVoice()
                nextCheck909=0
            }
            live.warning=when{
                result.blocked -> "Road closed ahead. Follow signs and stop safely if needed."
                result.uncertain -> "Possible closure nearby. Check road signs."
                else -> result.alert
            }
            updateEta909(now)
            if(pending909==null){
                if(result.alert==null && previous?.alert!=null && result.matched>=30)
                    announce909("improved","Traffic conditions have improved.",now)
                result.spoken?.let{announce909(result.key,it,now)}
            }
            if(!result.affected || check?.isActive==true || now<nextCheck909 || fix.accuracy>15 ||
                !reroute.requestAllowed(now) || (!result.blocked && (now-lastSwitch909<180000 ||
                    (turnMeters?:0.0)<100 || result.matched<30 || result.uncertain)))continue
            nextCheck909=now+if(result.blocked)60000L else 120000L
            val target=GpsPoint(destination.lat,destination.lon)
            check=launch {
                try {
                    val options=client.alternatives909(fix.point,target,fix.bearing?.takeIf{(fix.speed?:0f)>=3},result.closures)
                    val pairs=withContext(Dispatchers.Default){
                        options.filter {
                            it.route.geometry!=r.geometry && (result.blocked || it.route.geometry!=previous909) &&
                                safeOption909(it,fix,target,result.closures)
                        }.map { option ->
                            val candidate=Path909(option.route,option.shape)
                            option to evaluate909(candidate.edges,net,sites,option.route.duration)
                        }
                    }
                    val latest=latestReliableFix?:return@launch
                    val t=SystemClock.elapsedRealtime()
                    val wall=System.currentTimeMillis()
                    val fresh=live.ready && live.speeds.valid(wall) && live.incidents.valid(wall) &&
                        stamp==live.speeds.time+live.incidents.time
                    val safe=active && !loading && !offRoute && !arrived && voiceFixValid && latest.accuracy<=15 &&
                        route===r && t-latest.timeMs in 0..2000 && t-fix.timeMs<10000 &&
                        navigationDistance(fix.point,latest.point)<30 && inSg909(latest.point) &&
                        (result.blocked || (turnMeters?:0.0)>=100)
                    val chosen=choose909(result,pairs.map{it.second},t-lastSwitch909,fresh,safe)
                    if(chosen!=null){
                        val (candidate,cost)=pairs[chosen]
                        if(!routeFitsLatestFix(candidate.shape,latest))return@launch
                        val first=candidate.route.legs.single().steps.first().distance
                        if(first-navigationDistance(fix.point,latest.point)<maxOf(60.0,(latest.speed?:0f)*5.0))return@launch
                        requestRoute(fix,RerouteDecision("traffic",t),Accepted909(candidate,cost,switched909(result,cost)))
                    }
                }catch(e:CancellationException){throw e}
                catch(e:NavigationRateLimited){nextCheck909=maxOf(nextCheck909,SystemClock.elapsedRealtime()+e.retryMs)}
                catch(_:Exception){ /* A failed comparison never invalidates an existing legal route. */ }
            }
        }
    }
    private var baseRemainingSeconds: Double? = null
    private val feed = SessionLocationEngine()
    private val sdk = AndroidMapLibreNavigation(context, locationEngine = feed, options = MapLibreNavigationOptions(
        defaultMilestonesEnabled = false, enableOffRouteDetection = false, enableFasterRouteDetection = false,
        manuallyEndNavigationUponCompletion = true, isDebugLoggingEnabled = false
    ))
    private val client = ValhallaClient()
    private val reroute = ReroutePolicy()
    private val instantDetector = InstantRerouteDetector()
    private val requestGate = RerouteRequestGate()
    var offRoute by mutableStateOf(false); private set
    private var latestReliableFix: RerouteFix? = null
    private var latency: RerouteLatency? = null
    private var latencyRoute: DirectionsRoute? = null
    private data class RerouteLatency(val id: Long, val fix: Long, val detected: Long, val requested: Long,
        var response: Long = 0, var applied: Long = 0, var line: Long = 0, var direction: Long = 0)
    private fun recordLatency(event: String, at: Long, trace: RerouteLatency? = latency) {
        trace ?: return
        android.util.Log.d("SGReroute851", "id=${trace.id} phase=$event elapsedMs=$at sinceFixMs=${at-trace.fix}")
    }
    fun routeLineRendered(rendered: DirectionsRoute?) {
        val trace=latency ?: return
        if(rendered != null && rendered === latencyRoute && trace.line == 0L) {
            trace.line=SystemClock.elapsedRealtime(); recordLatency("line-submitted",trace.line,trace)
        }
    }
    fun directionRendered(rendered: DirectionsRoute?) {
        val trace=latency ?: return
        if(rendered != null && rendered === latencyRoute && trace.direction == 0L) {
            trace.direction=SystemClock.elapsedRealtime(); recordLatency("direction-composed",trace.direction,trace)
        }
    }
    private var arrival = ArrivalDetector()
    private val gpsSanityFilter = NavigationGpsSanityFilter()
    private val main = android.os.Handler(Looper.getMainLooper())
    private var active = false
    private val voiceAudio = NavigationVoiceAudio(context)
    private val voiceTiming = WholeDistanceVoiceScheduler()
    private var voiceTimer: Runnable? = null
    private var voiceFixValid = false
    var voiceVolume by mutableStateOf(gpsModePreferences.voiceVolume()); private set
    val englishVoiceReady get() = voiceAudio.available209
    val previewingVoice get() = voiceAudio.previewing
    private var gpsWasLost=false
    private var startAnnounced=false
    private var unavailableAnnounced=false
    fun changeVoiceVolume(value:Float) {
        voiceVolume=value.coerceIn(0f,1f);gpsModePreferences.setVoiceVolume(voiceVolume)
        voiceAudio.setVolume(voiceVolume)
    }
    fun previewVoice() {
        if(!active || muted || !englishVoiceReady) return
        voiceAudio.play(VoicePhrase("preview", VoicePriority.PREVIEW,
            PandaVoiceMapper.composeAtDistance("turn","right","Turn right",null,NavigationPanelCue(NavigationSign.TURN_RIGHT),3000).map { VoicePart(it,"Preview") }))
    }
    fun previewCameraVoice(clipId:String) {
        if(!active || muted || !cameraAudioAvailable || clipId !in CameraVoiceAssetIds865.ALL) return
        if(!voiceAudio.supports(clipId)) return
        voiceAudio.play(VoicePhrase("preview-camera-$clipId",VoicePriority.PREVIEW,
            listOf(VoicePart(clipId,"Camera voice preview"))))
    }
    fun stopVoicePreview()=voiceAudio.stopPreview()
    private var requestJob: Job? = null
    private var lastFix = 0L
    private var scope: CoroutineScope? = null

    init {
        CameraSafetyUpdateScheduler.schedule(context)
        RoadSpeedUpdateScheduler875.schedule(context)
        sdk.addProgressChangeListener { snapped, p ->
            main.post {
                if (active && !arrived && !offRoute && p.directionsRoute == route) updateProgress(p, snapped)
            }
        }
        voiceAudio.setVolume(voiceVolume)
    }

    suspend fun run(): Unit = coroutineScope {
        gpsModePreferences.voice(); voiceVolume = gpsModePreferences.voiceVolume(); voiceAudio.setVolume(voiceVolume)
        if (!muted) voiceAudio.warmVoice()
        try { loadCameraStore() } catch (_:Exception) {
            cameraRefreshMessage="No validated camera snapshot available."
        }
        loadSpeedReference868()
        roadSpeedTracker875.reset();roadSpeedLimitState875=RoadSpeedState875()
        overspeedVisualMonitor879.reset()
        overspeedVisualState879=overspeedVisualMonitor879.state
        overspeedMonitor878.reset()
        overspeedState878=OverspeedState878()
        active = true; scope = this; startAnnounced=false; adaptiveEta.reset(); arrival = ArrivalDetector(); reroute.resetDrift(); instantDetector.reset(); requestGate.clear(); invalidateVoice(); gpsSanityFilter.reset()
        try {
            launch{trafficLoop909()}
            launch {
                while(isActive){
                    delay(1000)
                    val expired=roadSpeedTracker875.expire(SystemClock.elapsedRealtime())
                    if(expired!=roadSpeedLimitState875) {
                        roadSpeedLimitState875=expired
                        overspeedVisualMonitor879.reset("Current speed limit expired; check signs")
                        overspeedVisualState879=overspeedVisualMonitor879.state
                        overspeedMonitor878.reset()
                        overspeedState878=OverspeedState878()
                    }
                }
            }
            if (!GpsPoint(destination.lat, destination.lon).valid()) {
                message = "Resolving destination…"
                destination = Repository(context.applicationContext as android.app.Application).resolve(destination.postal)
                require(GpsPoint(destination.lat, destination.lon).valid())
            }
            route?.takeIf { !arrived }?.let { sdk.startNavigation(it); startAnnounced=true; speakStatus("start_navigation","Start navigation.",VoicePriority.CHARACTER) }
            launch {
                while (isActive) {
                    delay(5_000)
                    if (!arrived && (lastFix == 0L || SystemClock.elapsedRealtime() - lastFix > 15_000)) {
                        clearVisualGuidance885()
                        message = "GPS signal unavailable. Enable location and move to an open area."
                        reroute.resetDrift(); instantDetector.reset(); arrival = ArrivalDetector(); adaptiveEta.reset(); remainingSeconds = baseRemainingSeconds
                        if(!gpsWasLost) {
                            gpsWasLost=true; invalidateVoice(rejectFix = true); voiceAudio.stop()
                            speakStatus("gps_lost","GPS signal lost. Keep following road signs.")
                        }
                    }
                }
            }
            fusedLocations(context).collect { fix ->
                val now = SystemClock.elapsedRealtime()
                if (!GpsPoint(fix.latitude, fix.longitude).valid() || now - fix.elapsedRealtimeNanos / 1_000_000 > 15_000 || !fix.hasAccuracy() || !fix.accuracy.isFinite() || fix.accuracy < 0 || fix.accuracy > 50) {
                    clearVisualGuidance885()
                    invalidateVoice(rejectFix = true)
                    clearRoadSpeed875("GPS accuracy or timestamp invalid; check signs")
                    message = "GPS accuracy is low. Waiting for a precise location…"
                    reroute.resetDrift(); instantDetector.reset(); arrival = ArrivalDetector(); return@collect
                }
                // Accept raw GPS coordinates as truth only after rejecting an
                // impossible one-sample jump. Reacquisition after a gap is allowed.
                if (!gpsSanityFilter.accept(NavigationGpsSample(
                        GpsPoint(fix.latitude, fix.longitude),
                        fix.elapsedRealtimeNanos / 1_000_000L,
                        fix.accuracy, fix.speed.takeIf { fix.hasSpeed() }))) {
                    clearVisualGuidance885()
                    message = "GPS position jump ignored. Checking the next fix…"
                    invalidateVoice(rejectFix = true)
                    clearRoadSpeed875("GPS jump rejected; check signs")
                    return@collect
                }
                lastFix = now; location = fix
                voiceFixValid = fix.accuracy in 0.1f..20f && now - fix.elapsedRealtimeNanos / 1_000_000L in 0..1_800L
                if (!voiceFixValid) invalidateVoice()
                updateOverspeedVisual879(fix)
                scanCameraSafety(fix,now)
                updateRoadSpeed875(fix)
                if(gpsWasLost) { gpsWasLost=false; speakStatus("gps_restored","GPS signal restored.") }
                val reliable = RerouteFix(GpsPoint(fix.latitude,fix.longitude),fix.accuracy,
                    fix.speed.takeIf { fix.hasSpeed() },
                    fix.bearing.takeIf { fix.hasBearing() && (!fix.hasBearingAccuracy() || fix.bearingAccuracyDegrees <= 35f) },
                    fix.elapsedRealtimeNanos / 1_000_000L)
                latestReliableFix = reliable
                adaptiveEta.observe(if (fix.hasSpeed()) fix.speed.toDouble() else null, fix.accuracy.toDouble(), fix.elapsedRealtimeNanos / 1_000_000,
                    if (fix.hasSpeedAccuracy()) fix.speedAccuracyMetersPerSecond.toDouble() else null)
                updateEta909(now)
                if (message?.startsWith("GPS") == true) message = null
                if (arrived) return@collect
                val point = GpsPoint(fix.latitude, fix.longitude)
                if (localTrafficVisible && shape.size >= 2) {
                    val matched = NavigationRoadMatcher.match(point, shape, fix.accuracy,
                        fix.speed.takeIf { fix.hasSpeed() }, fix.bearing.takeIf { fix.hasBearing() })
                    localTraffic.observe(matched?.segmentIndex,
                        fix.speed.takeIf { fix.hasSpeed() }, fix.accuracy, now,
                        navigationDistance(point, GpsPoint(destination.lat, destination.lon)),
                        driving = active && !arrived && !loading)
                    val updatedTraffic = localTraffic.snapshot(now, matched?.segmentIndex)
                    if (updatedTraffic != trafficState) trafficState = updatedTraffic
                }
                if (!offRoute && arrival.update(navigationDistance(point, GpsPoint(destination.lat, destination.lon)), fix.accuracy, remainingMeters)) {
                    arrived = true; clearVisualGuidance885(); instruction = "Arrived"; remainingMeters = 0.0; baseRemainingSeconds = 0.0; remainingSeconds = 0.0
                    requestJob?.cancel(); sdk.stopNavigation(); invalidateVoice(); voiceAudio.stop()
                    speakStatus("arrived","You have arrived at the destination.",VoicePriority.CRITICAL)
                    return@collect
                }
                if (route == null && !loading && reliable.accuracy <= 35 && now - reliable.timeMs <= 2_500 &&
                    reroute.requestAllowed(now)) requestRoute(reliable)
                else if (route != null) {
                    val decision = if (now - reliable.timeMs <= 2_500) instantDetector.observe(reliable,shape)
                    else { instantDetector.reset(); null }
                    if (decision != null) {
                        if (!offRoute) {
                            offRoute = true; arrival = ArrivalDetector()
                            instruction = "Recalculating route…"; street = null; turnMeters = null
                            panelCue = NavigationPanelCue(); clearVisualGuidance885(); invalidateVoice(); voiceAudio.stop()
                            // Start playback asynchronously; the routing coroutine never waits for it.
                            val statusClip=if(decision.reason=="missed-junction") "wrong_turn" else "rerouting"
                            // Dispatch the routing request in this GPS callback before
                            // opening audio focus or preparing a status MP3.
                            main.post { if(active && offRoute && !arrived)
                                speakStatus(statusClip,"Recalculating route.") }
                        }
                        if (!loading && reroute.requestAllowed(now)) requestRoute(reliable,decision)
                        else if (loading && requestGate.shouldSupersede(reliable) && reroute.requestAllowed(now))
                            requestRoute(reliable,decision)
                    } else if (offRoute && loading && now - reliable.timeMs <= 2_500 &&
                        requestGate.shouldSupersede(reliable) && reroute.requestAllowed(now)) {
                        requestRoute(reliable,RerouteDecision("changed-heading",reliable.timeMs))
                    } else if (offRoute && !loading && reroute.requestAllowed(now) && now - reliable.timeMs <= 2_500 &&
                        reliable.accuracy<=25 && (reliable.speed?:0f)>=3) {
                        requestRoute(reliable,RerouteDecision("retry-latest",reliable.timeMs))
                    }
                }
                feed.updates.emit(org.maplibre.navigation.core.location.Location(
                    latitude = fix.latitude, longitude = fix.longitude, accuracyMeters = fix.accuracy,
                    speedMetersPerSeconds = if (fix.hasSpeed()) fix.speed else null,
                    bearing = if (fix.hasBearing()) fix.bearing else null, timeMilliseconds = fix.time, provider = fix.provider
                ))
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "GPS or destination unavailable. Please retry." }
        finally { clearVisualGuidance885(); active = false; roadSpeedLookup875?.cancel();roadSpeedStore875.close();requestGate.clear(); requestJob?.cancel(); requestJob = null; loading = false; sdk.stopNavigation(); invalidateVoice(); voiceAudio.stop(); scope = null }
    }

    private fun requestRoute(fix: RerouteFix, decision: RerouteDecision? = null, accepted:Accepted909?=null) {
        val owner=scope ?: return
        val now=SystemClock.elapsedRealtime()
        if (!reroute.requestAllowed(now) || !active || arrived) return
        // Invalidate before cancelling; an old coroutine's finally must not
        // clear the newer request's loading state or apply its route/signs.
        clearVisualGuidance885()
        invalidateVoice()
        panelRoads907=PanelRoads907()
        targets907=emptyList()
        val id=requestGate.begin(fix)
        stopTrafficVoice909()
        requestJob?.cancel()
        upcomingEnforcementCamera=null
        voiceAudio.stopObsoleteCameraForRouteChange()
        cameraVoicePlanner.reset(); cameraRouteRecovery872.reset(); currentCameraApproaches872=emptyList()
        reroute.requested(now); loading=true
        message=if(decision!=null || offRoute) "Recalculating route…" else null
        val trace=decision?.let { RerouteLatency(id,it.confirmingFixMs,now,SystemClock.elapsedRealtime()) }
        latency=trace; latencyRoute=null
        trace?.let { recordLatency("detected",it.detected,it); recordLatency("request-start",it.requested,it) }
        val target=GpsPoint(destination.lat,destination.lon)
        requestJob=owner.launch(start=CoroutineStart.UNDISPATCHED) {
            try {
                val heading=fix.bearing?.takeIf { (fix.speed?:0f)>=3 && fix.accuracy<=20 }
                val result=accepted?.result?:client.routeResult(fix.point,target,heading)
                val newPath=withContext(Dispatchers.Default){ Path909(result.route,result.shape) }
                if(accepted!=null && (!live.ready || offRoute))return@launch
                if (!active || arrived || !requestGate.isCurrent(id)) return@launch
                trace?.let { it.response=SystemClock.elapsedRealtime(); recordLatency("response-parsed",it.response,it) }
                val latest=latestReliableFix
                if (latest!=null && latest.timeMs>fix.timeMs && latest.accuracy<=20 &&
                    navigationDistance(fix.point,latest.point)>12 && !routeFitsLatestFix(result.shape,latest)) {
                    // The vehicle missed this response too. Never paint obsolete instructions.
                    offRoute=true
                    requestRoute(latest,RerouteDecision("stale-route",latest.timeMs))
                    return@launch
                }
                val newRoute=result.route
                path909=newPath
                if(accepted!=null){
                    previous909=route?.geometry
                    lastSwitch909=SystemClock.elapsedRealtime()
                    lastSpoken909=lastSwitch909-13000L
                    spoken909.remove("switch")
                } else previous909=null
                pending909=accepted?.phrase?.let{it to (SystemClock.elapsedRealtime()+15000L)}
                live.impact=accepted?.impact
                live.warning=null
                nextCheck909=0L
                shape=result.shape
                localTraffic.reset(shape,newRoute.distance,newRoute.duration)
                trafficState=LocalTrafficState.EMPTY
                routeSignMetadata=result.signs
                targets907=result.signs.indices.map { RoadGuidance907.resolve(result.signs, it) }
                visualRoute885=result.visualGuidance
                val steps=newRoute.legs.single().steps
                val current=steps.first()
                val next=steps.getOrNull(1) ?: current
                street=current.name
                cameraRoadName=current.name
                cameraManeuverIndex=if(steps.size>1) 1 else 0
                cameraManeuverType=next.maneuver.type?.toString()
                cameraManeuverModifier908=next.maneuver.modifier?.toString()
                followingTurnMeters=if(steps.size>2) next.distance.coerceAtLeast(0.0) else null
                turnMeters=current.distance.coerceAtLeast(0.0)
                instruction=next.maneuver.instruction?.takeIf { it.isNotBlank() }
                    ?: current.bannerInstructions?.firstOrNull()?.primary?.text
                    ?: "Continue on the route"
                panelCue=NavigationPanelSigns.cue(next.maneuver.type?.toString(),next.maneuver.modifier?.toString(),
                    instruction,routeSignMetadata.getOrNull(if(steps.size>1) 1 else 0),routeSignMetadata.firstOrNull())
                updateRoads907(0,cameraManeuverIndex,next.name)
                adaptiveEta.reset(); baseRemainingSeconds=newRoute.duration
                remainingMeters=newRoute.distance; remainingSeconds=accepted?.impact?.eta?:newRoute.duration
                instantDetector.reset(); reroute.succeeded(); offRoute=false; message=null
                cancelVoiceTimer()
                voiceTiming.resetRoute()
                voiceAudio.stop()
                unavailableAnnounced=false
                latencyRoute=newRoute; route=newRoute
                updateVisualGuidance885(newRoute,cameraManeuverIndex,turnMeters)
                sdk.startNavigation(newRoute)
                if (trace != null) {
                    trace.applied=SystemClock.elapsedRealtime(); recordLatency("route-applied",trace.applied,trace)
                } else if (!startAnnounced) {
                    startAnnounced=true
                    if ((turnMeters ?: 0.0) > 50)
                        speakStatus("start_navigation","Start navigation.",VoicePriority.CHARACTER)
                }
                // Re-submit the most recent fix immediately. The SDK projects it onto
                // the new route, so even the first short step uses current progress
                // instead of the original, potentially stale request's full length.
                location?.let { currentFix ->
                    feed.updates.tryEmit(org.maplibre.navigation.core.location.Location(
                        latitude=currentFix.latitude,longitude=currentFix.longitude,accuracyMeters=currentFix.accuracy,
                        speedMetersPerSeconds=currentFix.speed.takeIf { currentFix.hasSpeed() },
                        bearing=currentFix.bearing.takeIf { currentFix.hasBearing() },
                        timeMilliseconds=currentFix.time,provider=currentFix.provider))
                }
            } catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(requestGate.isCurrent(id)) {
                    reroute.failed(SystemClock.elapsedRealtime(),(e as? NavigationRateLimited)?.retryMs)
                    message=ROUTE_UNAVAILABLE
                    if(!unavailableAnnounced) { unavailableAnnounced=true
                        speakStatus("route_unavailable","Route unavailable. Please follow road signs.") }
                }
            } finally { if(requestGate.isCurrent(id)) loading=false }
        }
    }

    private fun updateProgress(p: RouteProgress, snapped: org.maplibre.navigation.core.location.Location) {
        remainingMeters = p.distanceRemaining.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        baseRemainingSeconds = p.durationRemaining.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        updateEta909(SystemClock.elapsedRealtime())
        turnMeters = p.stepDistanceRemaining.coerceAtLeast(0.0)
        val current = p.currentLegProgress.currentStepProgress
        val next = current.nextStep ?: current.step
        street = current.step.name
        instruction = next.maneuver.instruction?.takeIf { it.isNotBlank() }
            ?: current.step.bannerInstructions?.firstOrNull()?.primary?.text
            ?: listOfNotNull(next.maneuver.type?.toString()?.replace('_', ' '), next.maneuver.modifier?.toString()?.replace('_', ' ')).joinToString(" ").ifBlank { "Continue on the route" }
        // The next SDK step, not GPS heading or a road number, drives the panel.
        val nextIndex = p.stepIndex + if (current.nextStep != null) 1 else 0
        cameraManeuverIndex=nextIndex
        cameraManeuverType=next.maneuver.type?.toString()
        cameraManeuverModifier908=next.maneuver.modifier?.toString()
        cameraRoadName=current.step.name
        val cameraSteps=p.directionsRoute.legs.single().steps
        followingTurnMeters=if(nextIndex+1<cameraSteps.size)
            cameraSteps.getOrNull(nextIndex)?.distance?.takeIf { it.isFinite() && it>=0.0 }
            else null
        panelCue = NavigationPanelSigns.cue(
            next.maneuver.type?.toString(), next.maneuver.modifier?.toString(), instruction,
            routeSignMetadata.getOrNull(nextIndex),
            if (current.nextStep != null) routeSignMetadata.getOrNull(p.stepIndex) else null
        )
        updateRoads907(p.stepIndex,nextIndex,next.name)
        updateVisualGuidance885(p.directionsRoute,nextIndex,turnMeters)
        if (live.blocked || muted || !voiceFixValid || snapped.timeMilliseconds != location?.time) return
        val raw = latestReliableFix ?: return
        val now = SystemClock.elapsedRealtime()
        if (current.nextStep == null || p.currentStepPoints.size < 2) {
            invalidateVoice()
            return
        }
        val sign = routeSignMetadata.getOrNull(nextIndex)
        // SDK snap distance and heading are confidence checks only. The trigger
        // uses the path length remaining on this step, never the chord to the turn.
        val headingError = raw.bearing?.let { heading ->
            snapped.bearing?.let { NavigationRoadMatcher.angleDifference(heading, it).toDouble() }
        }
        val progress = VoiceProgress(nextIndex, p.stepDistanceRemaining, raw.timeMs,
            raw.speed?.toDouble() ?: voiceTiming.estimateSpeed(nextIndex, p.stepDistanceRemaining, raw.timeMs),
            raw.accuracy.toDouble(), navigationDistance(raw.point, GpsPoint(snapped.latitude, snapped.longitude)),
            headingError)
        scheduleVoice(progress, now, sign?.type ?: next.maneuver.type?.toString(),
            sign?.modifier ?: next.maneuver.modifier?.toString(), panelCue, instruction)
    }
    fun toggleMute() = setSoundEnabled(muted)
    fun setSoundEnabled(enabled: Boolean) {
        if (muted == !enabled) return
        muted = !enabled
        gpsModePreferences.setSoundEnabled(enabled)
        if (muted) { invalidateVoice(); voiceAudio.stop() }
        else { voiceAudio.warmVoice(); prepareVoice908() }
    }
    private fun speakStatus(id:String,fallback:String,priority:VoicePriority=VoicePriority.STATUS) {
        if(active && !muted)
            voiceAudio.play(VoicePhrase(id,priority,listOf(VoicePart(id,fallback))))
    }
    private fun cancelVoiceTimer() {
        voiceTimer?.let { main.removeCallbacks(it) }
        voiceTimer = null
    }

    private fun invalidateVoice(rejectFix: Boolean = false) {
        if (rejectFix) voiceFixValid = false
        cancelVoiceTimer()
        voiceTiming.invalidate()
        if (voiceAudio.activePhraseKey?.startsWith("step-") == true)
            voiceAudio.stop("obsolete-maneuver")
    }

    private fun scheduleVoice(progress: VoiceProgress, now: Long, type: String?, modifier: String?,
                              cue: NavigationPanelCue, text: String) {
        cancelVoiceTimer()
        if (!voiceTiming.observe(progress, now)) {
            invalidateVoice(rejectFix = true)
            return
        }
        voiceAudio.stopObsoleteManeuver(progress.step)
        voiceTiming.pending?.let { prior ->
            if (!voiceTiming.canStart(prior, now)) {
                voiceTiming.cancel(prior)
                if (voiceAudio.activePhraseKey?.startsWith("step-") == true)
                    voiceAudio.stop("maneuver-window-expired")
            }
        }
        val request = voiceTiming.plan(now) ?: return
        val routeAtRequest = route
        val target = panelRoads907.target
        val phrase = PandaVoiceMapper.guidance(type, modifier, text, cue, request.stage, target) ?: return
        val stepPhrase = phrase.copy(key="step-${progress.step}-${phrase.key}")
        fun current() = active && !muted && !offRoute && !arrived && voiceFixValid &&
            route === routeAtRequest && cameraManeuverIndex == progress.step && panelRoads907.target == target
        val timer = Runnable {
            voiceTimer = null
            val requested = SystemClock.elapsedRealtime()
            if (!current() || latestReliableFix?.timeMs != progress.fixMs ||
                !voiceTiming.reserve(request, requested)) return@Runnable
            val accepted = voiceAudio.play(stepPhrase, stillRelevant = {
                current() && voiceTiming.canStart(request, SystemClock.elapsedRealtime())
            }) { event ->
                if (event.state == PandaPlaybackState866.STARTED) {
                    val latency = event.elapsedMs - requested
                    val estimate = voiceTiming.started(request, event.elapsedMs, latency)
                    android.util.Log.i("SGVoice905", "STARTED step=${progress.step} type=$type modifier=$modifier " +
                        "targetM=${request.stage.metres} sdkRemainingM=$turnMeters estimatedStartM=$estimate " +
                        "latencyMs=$latency fixAgeMs=${event.elapsedMs - (latestReliableFix?.timeMs ?: event.elapsedMs)}")
                } else voiceTiming.cancel(request)
            }
            if (!accepted) voiceTiming.cancel(request)
        }
        val wait = request.requestAtMs - SystemClock.elapsedRealtime()
        if (wait <= 0L) timer.run() else {
            voiceTimer = timer
            main.postDelayed(timer, wait)
        }
    }

    private fun voiceConflict(phrase: VoicePhrase): Boolean {
        val seconds = voiceAudio.estimatedSeconds(phrase)
        return voiceTiming.conflicts(SystemClock.elapsedRealtime(), seconds)
    }

    override fun close() { clearVisualGuidance885();active=false;invalidateVoice();requestJob?.cancel();sdk.onDestroy();voiceAudio.close();cameraStore.close() }
}

@SuppressLint("MissingPermission") // Called only after fine-location runtime permission is granted.
private fun fusedLocations(context: Context): Flow<Location> = kotlinx.coroutines.flow.callbackFlow {
    val client = LocationServices.getFusedLocationProviderClient(context)
    // Foreground navigation only: request shorter, non-batched fixes for smoother puck animation.
    val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 500)
        .setMinUpdateIntervalMillis(250).setMaxUpdateDelayMillis(0)
        .setWaitForAccurateLocation(false).build()
    val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach { trySend(it) } }
    }
    try { client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { close(it) } }
    catch (e: SecurityException) { close(e) }
    awaitClose { client.removeLocationUpdates(callback) }
}.buffer(kotlinx.coroutines.channels.Channel.CONFLATED)
