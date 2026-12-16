package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.*
import okhttp3.OkHttpClient
import okhttp3.Request

internal enum class LtaMode905 { OFF, DEMO, LIVE, TOMTOM }
internal data class LtaSpeed905(val from: GpsPoint, val to: GpsPoint, val band: Int)
internal data class LtaIncident905(val at: GpsPoint, val type: String, val message: String)
internal data class LtaBand905(val from: GpsPoint, val to: GpsPoint, val band: Int)
internal data class LtaAlert905(val incident: LtaIncident905, val ahead: Double)

internal fun ltaRows905(json: String): JsonArray =
    JsonParser.parseString(json).asJsonObject.getAsJsonArray("value")
        ?: throw IOException("Unexpected traffic response")

private fun JsonObject.field905(key: String): String =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

private fun JsonObject.ltaPoint905(lat: String, lon: String): GpsPoint? {
    val y = field905(lat).toDoubleOrNull() ?: return null
    val x = field905(lon).toDoubleOrNull() ?: return null
    return GpsPoint(y, x).takeIf { y in 1.10..1.50 && x in 103.55..104.15 }
}

internal fun ltaSpeeds905(rows: JsonArray): List<LtaSpeed905> = rows.mapNotNull { value ->
    if (!value.isJsonObject) return@mapNotNull null
    val row = value.asJsonObject
    val a = row.ltaPoint905("StartLat", "StartLon") ?: return@mapNotNull null
    val b = row.ltaPoint905("EndLat", "EndLon") ?: return@mapNotNull null
    val band = row.field905("SpeedBand").toIntOrNull()?.takeIf { it in 1..8 } ?: return@mapNotNull null
    if (a == b) null else LtaSpeed905(a, b, band)
}

internal fun ltaIncidents905(rows: JsonArray): List<LtaIncident905> = rows.mapNotNull { value ->
    if (!value.isJsonObject) return@mapNotNull null
    val row = value.asJsonObject
    val point = row.ltaPoint905("Latitude", "Longitude") ?: return@mapNotNull null
    val type = row.field905("Type").trim().take(45)
    val message = row.field905("Message").trim().take(220)
    if (type.isBlank() || message.isBlank()) null else LtaIncident905(point, type, message)
}

internal class LtaClient905 {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(7, TimeUnit.SECONDS).readTimeout(9, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).build()
    private fun page(path: String, key: String, offset: Int): JsonArray {
        val req = Request.Builder()
            .url("https://datamall2.mytransport.sg/ltaodataservice/$path?%24skip=$offset")
            .header("Accept", "application/json").header("AccountKey", key).build()
        http.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException(when (response.code) {
                401, 403 -> "AccountKey rejected"
                429 -> "Traffic service rate limited"
                else -> "Traffic service unavailable"
            })
            val body = response.body ?: throw IOException("Empty traffic response")
            if (body.source().request(2_000_001)) throw IOException("Traffic response too large")
            return ltaRows905(body.string())
        }
    }
    fun incidents(key: String) = ltaIncidents905(page("TrafficIncidents", key, 0))
    fun speeds(key: String): List<LtaSpeed905> = buildList {
        for (i in 0 until 120) {
            val rows = page("v4/TrafficSpeedBands", key, i * 500)
            addAll(ltaSpeeds905(rows))
            if (rows.size() < 500) break
        }
    }
}

private data class V905(val x: Double, val y: Double) {
    operator fun minus(b: V905) = V905(x - b.x, y - b.y)
    fun dot(b: V905) = x * b.x + y * b.y
    fun len() = hypot(x, y)
}
private fun GpsPoint.v905() = V905(lon * 111_160.0, lat * 111_195.0)
private fun floorCell905(value: Double) = floor(value / 120.0).toInt()
private fun project905(p: V905, a: V905, b: V905): Pair<Double, Double> {
    val d = b - a
    val denom = d.dot(d)
    val t = if (denom < 1) 0.0 else ((p - a).dot(d) / denom).coerceIn(0.0, 1.0)
    return hypot(p.x - a.x - d.x * t, p.y - a.y - d.y * t) to t
}
private fun mid905(a: GpsPoint, b: GpsPoint) = GpsPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)

/** Match only short, overlapping, same-direction pieces. Unmatched routes retain the original blue. */
internal fun matchLta905(shape: List<GpsPoint>, links: List<LtaSpeed905>): List<LtaBand905> {
    val grid = HashMap<Pair<Int, Int>, MutableList<LtaSpeed905>>()
    for (link in links) {
        val a = link.from.v905()
        val b = link.to.v905()
        if ((b - a).len() > 2_000) continue
        for (x in floorCell905(min(a.x,b.x)-14)..floorCell905(max(a.x,b.x)+14))
            for (y in floorCell905(min(a.y,b.y)-14)..floorCell905(max(a.y,b.y)+14))
                grid.getOrPut(x to y) { mutableListOf() }.add(link)
    }
    return shape.zipWithNext().mapNotNull { (from,to) ->
        val a = from.v905()
        val b = to.v905()
        val d = b - a
        val length = d.len()
        if (length !in 2.0..160.0) return@mapNotNull null
        val center = mid905(from,to).v905()
        val candidates = grid[floorCell905(center.x) to floorCell905(center.y)].orEmpty()
        val best = candidates.mapNotNull { link ->
            val la = link.from.v905()
            val lb = link.to.v905()
            val ld = lb - la
            if (d.dot(ld) < length * ld.len() * .86) return@mapNotNull null
            val score = project905(center, la, lb).first
            if (score > 11 || project905(a,la,lb).first > 18 ||
                project905(b,la,lb).first > 18) null else score to link.band
        }.sortedBy { it.first }
        val hit = best.firstOrNull() ?: return@mapNotNull null
        if (best.any { it.first - hit.first < 3 && it.second != hit.second }) null
        else LtaBand905(from, to, hit.second)
    }.take(550)
}

internal fun ltaNearbyAhead905(shape: List<GpsPoint>, position: GpsPoint?, incidents: List<LtaIncident905>): LtaAlert905? {
    if (shape.size < 2 || position == null || incidents.isEmpty()) return null
    val points = shape.map { it.v905() }
    val travelled = DoubleArray(points.size)
    for (i in 1 until points.size) travelled[i] = travelled[i - 1] + (points[i] - points[i - 1]).len()
    fun along(p: GpsPoint): Pair<Double, Double> {
        val v = p.v905()
        var best = Double.POSITIVE_INFINITY
        var mark = 0.0
        for (i in 1 until points.size) {
            val (d,t) = project905(v,points[i-1],points[i])
            if (d < best) {
                best = d
                mark = travelled[i-1] + (travelled[i]-travelled[i-1])*t
            }
        }
        return best to mark
    }
    val (error, current) = along(position)
    if (error > 35) return null
    return incidents.mapNotNull {
        val (dist, mark) = along(it.at)
        val ahead = mark - current
        if (dist <= 30 && ahead in 35.0..5_000.0) LtaAlert905(it,ahead) else null
    }.minByOrNull { it.ahead }
}

internal fun ltaDemo905(shape: List<GpsPoint>): List<LtaBand905> =
    shape.zipWithNext().mapIndexed { i, (from, to) ->
        val ratio = i.toDouble() / (shape.size - 1).coerceAtLeast(1)
        LtaBand905(from,to,if (ratio < .33) 8 else if (ratio < .65) 4 else 2)
    }.take(550)
