package com.izzyan.sgdeliveryplanner

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

private data class TrafficRead905<T>(val values: List<T>, val elapsed: Long, val wall: Long)
internal data class TrafficScreen905(
    val bands: List<LtaBand905> = emptyList(),
    val alert: LtaAlert905? = null,
    val label: String? = null,
    val attribution: String? = null
)

@Composable
internal fun rememberLtaTraffic905(session: NavigationSession, mode: LtaMode905, key: String): TrafficScreen905 {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val client = remember { LtaClient905() }
    var roads by remember(mode,key) { mutableStateOf<TrafficRead905<LtaSpeed905>?>(null) }
    var reports by remember(mode,key) { mutableStateOf<TrafficRead905<LtaIncident905>?>(null) }
    var failedRoads by remember(mode,key) { mutableStateOf<String?>(null) }
    var failedReports by remember(mode,key) { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(lifecycle,mode,key) {
        if (mode != LtaMode905.LIVE || key.isBlank()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                while (true) {
                    try {
                        val rows = runInterruptible(Dispatchers.IO) { client.speeds(key) }
                        roads = TrafficRead905(rows,SystemClock.elapsedRealtime(),System.currentTimeMillis())
                        failedRoads = null
                    } catch (c: CancellationException) { throw c }
                    catch (e: Exception) {
                        failedRoads = if (e.message == "AccountKey rejected") "AccountKey rejected" else "Road speeds unavailable"
                        roads = null
                    }
                    delay(5 * 60_000L)
                }
            }
            launch {
                while (true) {
                    try {
                        val rows = runInterruptible(Dispatchers.IO) { client.incidents(key) }
                        reports = TrafficRead905(rows,SystemClock.elapsedRealtime(),System.currentTimeMillis())
                        failedReports = null
                    } catch (c: CancellationException) { throw c }
                    catch (e: Exception) {
                        failedReports = if (e.message == "AccountKey rejected") "AccountKey rejected" else "Incidents unavailable"
                        reports = null
                    }
                    delay(2 * 60_000L)
                }
            }
            launch {
                while (true) {
                    now = SystemClock.elapsedRealtime()
                    delay(5_000)
                }
            }
        }
    }
    val shape = session.shape
    if (mode == LtaMode905.OFF) return TrafficScreen905()
    if (mode == LtaMode905.DEMO) {
        val demo = remember(shape) { ltaDemo905(shape) }
        val sample = remember(shape) {
            val point = shape.getOrNull((shape.lastIndex * .72).toInt().coerceAtLeast(0))
            if (shape.size < 2 || point == null) null
            else LtaAlert905(LtaIncident905(point,"Demo accident","Sample only, not a real incident"),0.0)
        }
        return TrafficScreen905(demo,sample,"DEMO ONLY • sample traffic")
    }
    if (session.arrived) return TrafficScreen905(label = "LTA • Navigation complete")
    val freshRoads = roads?.takeIf { now - it.elapsed <= 7 * 60_000L }
    val freshReports = reports?.takeIf { now - it.elapsed <= 4 * 60_000L }
    var bands by remember(shape,freshRoads) { mutableStateOf(emptyList<LtaBand905>()) }
    LaunchedEffect(shape,freshRoads) {
        if (shape.size > 1 && freshRoads != null)
            bands = withContext(Dispatchers.Default) { matchLta905(shape,freshRoads.values) }
    }
    val fix = session.location?.takeIf { it.hasAccuracy() && it.accuracy <= 30f }
    val bucket = fix?.let { (it.latitude * 2500).toInt() to (it.longitude * 2500).toInt() }
    val alert = remember(shape,freshReports,bucket,session.offRoute) {
        if (fix == null || freshReports == null || session.offRoute) null
        else ltaNearbyAhead905(shape,GpsPoint(fix.latitude,fix.longitude),freshReports.values)
    }
    val errors = listOfNotNull(failedRoads,failedReports).distinct()
    fun time(value: Long) = Instant.ofEpochMilli(value).atZone(ZoneId.of("Asia/Singapore"))
        .format(DateTimeFormatter.ofPattern("h:mm a",Locale.ENGLISH))
    val label = when {
        errors.isNotEmpty() -> "LTA • " + errors.joinToString(" / ")
        freshRoads != null && freshReports != null -> "LTA • Roads ${time(freshRoads.wall)} · Alerts ${time(freshReports.wall)}"
        roads != null || reports != null -> "LTA • Waiting for fresh traffic data"
        else -> "LTA • Connecting…"
    }
    return TrafficScreen905(bands,alert,label)
}

@Composable
internal fun rememberTomTomTraffic906(session: NavigationSession, mode: LtaMode905, key: String): TrafficScreen905 {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val local = remember(context) { TomTomLocal906(context) }
    val client = remember(local) { TomTomClient906(local::reserve) }
    var roads by remember(mode,key) { mutableStateOf<TrafficRead905<LtaSpeed905>?>(null) }
    var reports by remember(mode,key) { mutableStateOf<TrafficRead905<LtaIncident905>?>(null) }
    var info by remember(mode,key) { mutableStateOf("Waiting for a reliable GPS fix") }
    var blocked by remember(mode,key) { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(owner,session,mode,key) {
        if (mode != LtaMode905.TOMTOM || key.isBlank()) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                while (true) { now = SystemClock.elapsedRealtime(); delay(3_000L) }
            }
            while (true) {
                if (blocked || session.arrived) { delay(5_000L); continue }
                val fix = session.location
                val point = fix?.takeIf { it.hasAccuracy() && it.accuracy <= 35f &&
                    SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0L..15_000_000_000L }
                    ?.let { GpsPoint(it.latitude,it.longitude) }
                val shape = session.shape
                if (point == null || shape.size < 2 || session.offRoute || !tomTomRegion906(point)) {
                    info = if (point != null && !tomTomRegion906(point)) "Outside SG/JB test area" else "Waiting for an active route and GPS"
                    roads = null; reports = null; delay(4_000L); continue
                }
                info = "Checking traffic"
                try {
                    val rows = runInterruptible(Dispatchers.IO) { client.reports(key,point) }
                    reports = TrafficRead905(rows,SystemClock.elapsedRealtime(),System.currentTimeMillis())
                    val probes = withContext(Dispatchers.Default) { tomTomProbePoints906(shape,point) }
                    val flows = runInterruptible(Dispatchers.IO) { probes.flatMap { client.flow(key,it) } }
                    roads = TrafficRead905(flows,SystemClock.elapsedRealtime(),System.currentTimeMillis())
                    info = if (flows.isEmpty()) "No speed data matched nearby" else "Live road samples"
                } catch (c: CancellationException) { throw c }
                catch (e: Exception) {
                    roads = null; reports = null
                    info = (e as? TomTomException906)?.ui ?: "Traffic data unavailable"
                    blocked = (e as? TomTomException906)?.stop == true
                }
                delay(TOMTOM_POLL_906)
            }
        }
    }
    if (mode != LtaMode905.TOMTOM) return TrafficScreen905()
    if (session.arrived) return TrafficScreen905(label = "TomTom • Navigation complete",attribution=TOMTOM_SOURCE_906)
    val shape = session.shape
    val freshRoads = roads?.takeIf { !session.offRoute && now-it.elapsed <= 6*60_000L }
    val freshReports = reports?.takeIf { !session.offRoute && now-it.elapsed <= 6*60_000L }
    var bands by remember(freshRoads,shape) { mutableStateOf(emptyList<LtaBand905>()) }
    LaunchedEffect(freshRoads,shape) {
        if (freshRoads != null) bands = withContext(Dispatchers.Default) { matchLta905(shape,freshRoads.values) }
    }
    val current = session.location?.takeIf { it.hasAccuracy() && it.accuracy <= 35f &&
        SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0L..15_000_000_000L }
        ?.let { GpsPoint(it.latitude,it.longitude) }
    val bucket = current?.let { (it.lat * 2500).toInt() to (it.lon * 2500).toInt() }
    val nearby = remember(shape,freshReports,bucket) {
        if (freshReports != null) ltaNearbyAhead905(shape,current,freshReports.values) else null
    }
    val last = listOfNotNull(freshRoads?.wall,freshReports?.wall).minOrNull()
    val time = last?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Singapore"))
        .format(DateTimeFormatter.ofPattern("h:mm a",Locale.ENGLISH)) }
    val line = if (time == null) info else "Updated $time · sampled roads"
    return TrafficScreen905(bands,nearby,"TomTom • $line",TOMTOM_SOURCE_906)
}

@Composable
internal fun TomTomOptions906(onDismiss: () -> Unit, onEnable: (String) -> Unit) {
    val context = LocalContext.current
    val local = remember(context) { TomTomLocal906(context) }
    var key by remember(local) { mutableStateOf(local.readKey()) }
    var save by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("TomTom traffic • TESTING") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Use a Freemium key only. TomTom receives an approximate area and up to three road points near you, not your order details. The phone stops at 1,200 requests per calendar month.")
                OutlinedTextField(value=key,onValueChange={key=it.take(128);error=false},singleLine=true,
                    visualTransformation=PasswordVisualTransformation(),label={Text("TomTom API key")})
                Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
                    verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked=save,onCheckedChange={save=it;error=false})
                    Text("Remember key on this phone")
                }
                TextButton(onClick={local.forgetKey();key="";error=false}) { Text("Forget saved key") }
                if (error) Text("Could not save the key. Uncheck Remember to use it once.",color=MaterialTheme.colorScheme.error)
            }
        },
        confirmButton={
            TextButton(enabled=key.trim().matches(Regex("[A-Za-z0-9_-]{8,128}")),onClick={
                val value=key.trim()
                if (save && !local.saveKey(value)) error=true
                else { if (!save) local.forgetKey(); onEnable(value) }
            }) { Text("Enable TomTom") }
        },
        dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}}
    )
}

@Composable
internal fun LtaTrafficOptions905(
    mode: LtaMode905,
    local: Boolean,
    onDismiss: () -> Unit,
    onMode: (LtaMode905, String) -> Unit,
    onLocal: () -> Unit,
    onTomTom: () -> Unit
) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GPS traffic") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LTA DataMall covers Singapore roads. Live mode needs internet and your AccountKey. It stays in memory for this GPS session and is only sent to LTA.")
                OutlinedTextField(value = key, onValueChange = { key = it.take(128) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    label = { Text("LTA AccountKey") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onTomTom) { Text("Use TomTom · SG & JB") }
                TextButton(onClick = { onMode(LtaMode905.DEMO,"") }) { Text("Try demo traffic (no key)") }
                TextButton(onClick = onLocal) { Text(if (local) "Disable local GPS estimates" else "Use local GPS estimates") }
                if (mode != LtaMode905.OFF) TextButton(onClick = { onMode(LtaMode905.OFF,"") }) { Text("Turn live traffic off") }
            }
        },
        confirmButton = {
            TextButton(enabled = key.trim().matches(Regex("[A-Za-z0-9+/=_-]{8,128}")),
                onClick = { onMode(LtaMode905.LIVE,key.trim()) }) { Text("Enable LTA live") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun LtaTrafficHeader905(state: TrafficScreen905, mode: LtaMode905) {
    val label = state.label ?: return
    Surface(color = PremiumNavy.copy(alpha = .95f), shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp)) {
            Text(label, color = PremiumGold, fontSize = 12.sp)
            state.attribution?.let { Text(it,color=Color.White,fontSize=10.sp) }
            if (state.bands.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("● Clear", color = Color(0xff55df82), fontSize = 11.sp)
                Text("● Slow", color = Color(0xffffd73f), fontSize = 11.sp)
                Text("● Jam", color = Color(0xffff7373), fontSize = 11.sp)
            }
            state.alert?.let { alert ->
                Text(if (mode == LtaMode905.DEMO) "⚠ Demo accident · not live"
                     else "⚠ ${alert.incident.type} near route · ${metricDistance(alert.ahead)} ahead",
                    color = Color(0xffff9393), fontSize = 13.sp)
            }
        }
    }
}
