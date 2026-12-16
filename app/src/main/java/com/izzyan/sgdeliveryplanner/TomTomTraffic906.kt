package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val TOMTOM_CAP_906 = 1200
internal const val TOMTOM_POLL_906 = 5 * 60_000L
internal const val TOMTOM_SOURCE_906 = "© TomTom"
internal fun tomTomQuota906(previousMonth: String, count: Int, currentMonth: String): Int? {
    val used = if (currentMonth > previousMonth) 0 else count.coerceAtLeast(0)
    return if (used < TOMTOM_CAP_906) used + 1 else null
}

private fun JsonElement?.number906(): Double? = this?.takeIf { it.isJsonPrimitive }
    ?.asString?.toDoubleOrNull()?.takeIf { it.isFinite() }
private fun JsonElement?.obj906() = this?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonElement?.arr906() = this?.takeIf { it.isJsonArray }?.asJsonArray
private fun JsonElement?.str906() = this?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
internal fun tomTomRegion906(p: GpsPoint) = p.lat in 1.12..1.85 && p.lon in 103.42..104.21
private fun ttPoint906(lat: Double?, lon: Double?): GpsPoint? =
    if (lat == null || lon == null) null else GpsPoint(lat, lon).takeIf(::tomTomRegion906)

internal fun tomTomFlow906(json: JsonObject): List<LtaSpeed905> {
    val row = json["flowSegmentData"].obj906() ?: return emptyList()
    val confidence = row["confidence"].number906() ?: return emptyList()
    val now = row["currentSpeed"].number906() ?: return emptyList()
    val free = row["freeFlowSpeed"].number906() ?: return emptyList()
    if (confidence !in .60..1.0 || now !in 0.0..160.0 || free !in 5.0..160.0) return emptyList()
    val closed = row["roadClosure"].str906() == "true"
    val band = when {
        closed || now / free < .40 -> 2
        now / free < .75 -> 4
        else -> 8
    }
    val coordinates = row["coordinates"].obj906()?.get("coordinate").arr906() ?: return emptyList()
    return coordinates.take(250).zipWithNext().mapNotNull { (u,v) ->
        val a = u.obj906()?.let { ttPoint906(it["latitude"].number906(), it["longitude"].number906()) }
        val b = v.obj906()?.let { ttPoint906(it["latitude"].number906(), it["longitude"].number906()) }
        if (a == null || b == null || a == b) null else LtaSpeed905(a,b,band)
    }
}

private fun geoPoint906(array: JsonArray?) =
    if (array == null || array.size() < 2) null
    else ttPoint906(array[1].number906(),array[0].number906())

internal fun tomTomReports906(json: JsonObject): List<LtaIncident905> {
    val rows = json["incidents"].arr906() ?: throw IOException("Unexpected traffic response")
    return rows.take(120).flatMap { item ->
        val row = item.obj906() ?: return@flatMap emptyList()
        val props = row["properties"].obj906() ?: return@flatMap emptyList()
        val type = when (props["iconCategory"].number906()?.toInt()) {
            1 -> "Accident"; 3 -> "Hazard"; 6 -> "Traffic jam"; 7 -> "Lane closed"
            8 -> "Road closed"; 9 -> "Road works"; 11 -> "Flooding"; 14 -> "Vehicle breakdown"
            else -> return@flatMap emptyList()
        }
        val message = props["events"].arr906()?.firstOrNull().obj906()?.get("description").str906()
            .take(180).ifBlank { type }
        val geo = row["geometry"].obj906() ?: return@flatMap emptyList()
        val coordinates = geo["coordinates"].arr906() ?: return@flatMap emptyList()
        val pts = when (geo["type"].str906().lowercase(Locale.ROOT)) {
            "point" -> listOfNotNull(geoPoint906(coordinates))
            "linestring" -> coordinates.take(45).mapNotNull { geoPoint906(it.arr906()) }
            else -> emptyList()
        }
        pts.map { LtaIncident905(it,type,message) }
    }
}

private fun d906(a: GpsPoint,b: GpsPoint) = hypot((a.lat-b.lat)*111_195,(a.lon-b.lon)*111_160)

/** Samples up to three road points near the driver, never the delivery stop or entire route. */
internal fun tomTomProbePoints906(shape: List<GpsPoint>, gps: GpsPoint): List<GpsPoint> {
    if (!tomTomRegion906(gps) || shape.size < 2) return emptyList()
    var best = Double.POSITIVE_INFINITY
    var bestIndex = -1
    var projected = gps
    for ((i, edge) in shape.zipWithNext().withIndex()) {
        val (a,b) = edge
        val dy = b.lat-a.lat; val dx = b.lon-a.lon
        val len2 = dx*dx+dy*dy
        if (len2 < 1e-14) continue
        val t = (((gps.lat-a.lat)*dy+(gps.lon-a.lon)*dx)/len2).coerceIn(0.0,1.0)
        val p = GpsPoint(a.lat+dy*t,a.lon+dx*t)
        val dist = d906(gps,p)
        if (dist < best) { best=dist; bestIndex=i; projected=p }
    }
    if (bestIndex == -1 || best > 35) return emptyList()
    val ahead = listOf(120.0,420.0,850.0)
    var from = projected
    var covered = 0.0
    var next = 0
    val selected = mutableListOf<GpsPoint>()
    for (i in bestIndex+1 until shape.size) {
        val to = shape[i]
        val length = d906(from,to)
        while (next < ahead.size && length > 0.1 && covered+length >= ahead[next]) {
            val t = (ahead[next]-covered)/length
            val p = GpsPoint(from.lat+(to.lat-from.lat)*t,from.lon+(to.lon-from.lon)*t)
            if (tomTomRegion906(p) && d906(p,shape.last()) > 100) selected.add(p)
            next++
        }
        if (next == ahead.size) break
        from=to; covered+=length
    }
    return selected
}

internal class TomTomException906(val ui: String, val stop: Boolean = false) : IOException(ui)
internal class TomTomClient906(private val reserve: () -> Boolean) {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(7,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS)
        .callTimeout(10,TimeUnit.SECONDS).build()
    private fun fetch(path: String,key: String,params: Map<String,String>): JsonObject {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (!reserve()) throw TomTomException906("Testing limit reached on this phone",true)
        val url = "https://api.tomtom.com/$path".toHttpUrl().newBuilder().addQueryParameter("key",key)
            .apply { params.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
        val req = Request.Builder().url(url).header("Accept","application/json").build()
        http.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw when(response.code) {
                401,403 -> TomTomException906("Key rejected or Traffic API not enabled",true)
                429 -> TomTomException906("Provider limit reached; traffic paused",true)
                else -> TomTomException906("Traffic data unavailable")
            }
            val body = response.body ?: throw TomTomException906("Empty traffic response")
            if (body.source().request(1_000_001)) throw TomTomException906("Traffic response too large")
            return JsonParser.parseString(body.string()).asJsonObject
        }
    }
    fun reports(key: String,gps: GpsPoint): List<LtaIncident905> {
        // Round the center; the server receives an area rather than the GPS fix or destination.
        val x = kotlin.math.round(gps.lon*100)/100
        val y = kotlin.math.round(gps.lat*100)/100
        val bbox = listOf(x-.055,y-.055,x+.055,y+.055).joinToString(",") { String.format(Locale.US,"%.4f",it) }
        return tomTomReports906(fetch("traffic/services/5/incidentDetails",key,
            mapOf("bbox" to bbox,"timeValidityFilter" to "present","language" to "en-GB",
                "fields" to "{incidents{geometry{type,coordinates},properties{iconCategory,events{description}}}}")))
    }
    fun flow(key: String,p: GpsPoint): List<LtaSpeed905> =
        tomTomFlow906(fetch("traffic/services/4/flowSegmentData/absolute/18/json",key,
            mapOf("point" to String.format(Locale.US,"%.5f,%.5f",p.lat,p.lon))))
}
