package com.izzyan.sgdeliveryplanner

import android.content.Context
import com.google.gson.Gson

/** Every route stores its own immutable depot snapshot, independent of later Home changes. */
data class StartLocation(
    val type: String,
    val latitude: Double,
    val longitude: Double,
    val label: String,
    val address: String = "",
    val postalCode: String = ""
) {
    val displayName: String get() = when (type) {
        "WOODLANDS" -> "Woodlands Checkpoint"
        "WOODLANDS_JB" -> "Woodlands Checkpoint towards JB"
        "TUAS" -> "Tuas Checkpoint towards Singapore"
        "TUAS_JB" -> "Tuas Checkpoint towards JB"
        "HOME" -> "Home"
        else -> label.trim().let {
            if ((it.isEmpty() || it == "Custom Location") && address.isNotBlank()) address else it.ifEmpty { "Custom Location" }
        }
    }
    val isFixedCheckpoint: Boolean get() = type in setOf("WOODLANDS", "WOODLANDS_JB", "TUAS", "TUAS_JB")
    val reportLabel: String get() = if (address.isNotBlank() && address != displayName)
        "$displayName — $address" else displayName

    fun isValid(): Boolean = runCatching {
        // Gson can populate nulls from a damaged persisted payload despite Kotlin's types.
        label.trim(); address.trim(); postalCode.trim()
        type in setOf("WOODLANDS", "WOODLANDS_JB", "TUAS", "TUAS_JB", "CUSTOM", "HOME") &&
            latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0
    }.getOrDefault(false)

    fun asPlace(): Place {
        require(isValid()) { "Choose a valid location." }
        return if (type == "WOODLANDS") depot.copy(lat = latitude, lon = longitude) else Place(postalCode, latitude, longitude,
            displayName, if (type == "HOME") "Home" else if (type in setOf("TUAS", "TUAS_JB")) "Tuas" else "Custom Location", address.ifBlank { displayName })
    }
}

/** End choice is stored separately from Start; Last Delivery means no return leg. */
data class EndLocationSelection(val useLastDelivery: Boolean = true, val location: StartLocation? = null) {
    fun isValid(): Boolean = useLastDelivery || location?.isValid() != false // null means legacy End = Start
}

val woodlandsStartLocation = StartLocation("WOODLANDS", depot.lat, depot.lon,
    "Woodlands Checkpoint", "21 Woodlands Crossing, Singapore 738203", depot.postal)

// B903 user-provided JB-bound checkpoint, separate from Singapore-bound start.
val woodlandsEndLocation = StartLocation("WOODLANDS_JB",1.440596,103.768208,"Woodlands Checkpoint towards JB","21 Woodlands Crossing","738203")
// Fixed user-supplied coordinates; do not resolve a postal code for these checkpoints.
val tuasStartLocation = StartLocation("TUAS", 1.348375, 103.637221, "Tuas Checkpoint towards Singapore")
val tuasEndLocation = StartLocation("TUAS_JB", 1.342737, 103.642562, "Tuas Checkpoint towards JB")

internal enum class EndpointChoice904 { WOODLANDS, TUAS, LAST_DELIVERY, SEARCH, COORDINATES }
internal fun endpointChoices904(end: Boolean): List<EndpointChoice904> =
    if (end) listOf(EndpointChoice904.WOODLANDS, EndpointChoice904.TUAS, EndpointChoice904.LAST_DELIVERY, EndpointChoice904.SEARCH, EndpointChoice904.COORDINATES)
    else listOf(EndpointChoice904.WOODLANDS, EndpointChoice904.TUAS, EndpointChoice904.SEARCH, EndpointChoice904.COORDINATES)
internal fun initialEndpointChoice904(end: Boolean, lastDelivery: Boolean, location: StartLocation?): EndpointChoice904 = when {
    end && lastDelivery -> EndpointChoice904.LAST_DELIVERY
    location?.type in setOf("WOODLANDS", "WOODLANDS_JB") -> EndpointChoice904.WOODLANDS
    location?.type in setOf("TUAS", "TUAS_JB") -> EndpointChoice904.TUAS
    location?.type == "CUSTOM" && location.postalCode.isNotBlank() -> EndpointChoice904.SEARCH
    location == null -> EndpointChoice904.WOODLANDS
    else -> EndpointChoice904.COORDINATES
}
internal fun checkpointForChoice904(choice: EndpointChoice904, end: Boolean): StartLocation? = when (choice) {
    EndpointChoice904.WOODLANDS -> if (end) woodlandsEndLocation else woodlandsStartLocation
    EndpointChoice904.TUAS -> if (end) tuasEndLocation else tuasStartLocation
    else -> null
}
internal fun endpointChoiceLabel904(choice: EndpointChoice904, end: Boolean): String = when (choice) {
    EndpointChoice904.WOODLANDS -> if (end) "Woodlands Checkpoint towards JB (Default)" else "Woodlands Checkpoint towards Singapore (Default)"
    EndpointChoice904.TUAS -> if (end) tuasEndLocation.displayName else tuasStartLocation.displayName
    EndpointChoice904.LAST_DELIVERY -> "Last Delivery"
    EndpointChoice904.SEARCH -> "Custom / Search Postal Code"
    EndpointChoice904.COORDINATES -> "Longitude, Latitude / Home"
}

fun coordinateLocation(lat:String,lon:String):StartLocation? {
    val a=lat.trim().toDoubleOrNull()?:return null
    val b=lon.trim().toDoubleOrNull()?:return null
    return StartLocation("CUSTOM",a,b,"GPS coordinates","$a, $b").takeIf{it.isValid()}
}
fun isSupportedCoordinateRegion(point:StartLocation):Boolean =
    (point.latitude in 0.8..7.5 && point.longitude in 99.5..105.0) ||
    (point.latitude in 0.8..7.5 && point.longitude in 109.0..119.5)

class StartLocationSettings(context: Context) {
    private val prefs = context.getSharedPreferences("start_end_locations", Context.MODE_PRIVATE)
    private val gson = Gson()
    // Only Home selections adopt updated defaults; saved Plan snapshots are untouched.
    private fun currentDefault(location: StartLocation): StartLocation = when (location.type) {
        "WOODLANDS" -> woodlandsStartLocation
        "WOODLANDS_JB" -> woodlandsEndLocation
        "TUAS" -> tuasStartLocation
        "TUAS_JB" -> tuasEndLocation
        else -> location
    }
    fun selected(): StartLocation = read("selected")?.let(::currentDefault) ?: woodlandsStartLocation
    fun home(): StartLocation? = read("home")?.takeIf { it.type == "HOME" }
    fun selectedEnd(): EndLocationSelection = if (!prefs.contains("end_mode")) EndLocationSelection(false,woodlandsEndLocation) else if (prefs.getString("end_mode", "LAST_DELIVERY") == "FIXED") {
        read("end_selected")?.let { EndLocationSelection(false, currentDefault(it)) } ?: EndLocationSelection()
    } else EndLocationSelection()
    fun selectEndLastDelivery() {
        if (!prefs.edit().putString("end_mode", "LAST_DELIVERY").commit())
            throw PlannerError("Could not save the end location. Please try again.")
    }
    fun selectEndLocation(location: StartLocation) {
        checkLocation(location)
        if (!prefs.edit().putString("end_mode", "FIXED").putString("end_selected", gson.toJson(location)).commit())
            throw PlannerError("Could not save the end location. Please try again.")
    }
    fun select(location: StartLocation) {
        checkLocation(location)
        if (!prefs.edit().putString("selected", gson.toJson(location)).commit())
            throw PlannerError("Could not save the start location. Please try again.")
    }
    fun saveHome(location: StartLocation): StartLocation = synchronized(UserDataWriteLock) {
        checkLocation(location)
        val home = location.copy(type = "HOME", label = "Home",
            address = location.address.ifBlank { location.displayName })
        val snapshot = gson.toJson(home)
        if (!prefs.edit().putString("home", snapshot).commit())
            throw PlannerError("Could not save your Home location. Please try again.")
        home
    }
    private fun read(key: String): StartLocation? = runCatching {
        gson.fromJson(prefs.getString(key, null), StartLocation::class.java)?.takeIf { it.isValid() }
    }.getOrNull()
    private fun checkLocation(location: StartLocation) {
        if (!location.isValid()) throw PlannerError("Select valid coordinates before saving this location.")
    }
}

/** Coordinate-scoped road keys prevent one custom depot from reusing another depot's legs. */
fun roadCacheKey(endpoint: String, from: Place, to: Place): String =
    "$endpoint|${from.postal}@${from.lat},${from.lon}|${to.postal}@${to.lat},${to.lon}"

class ScreenHistory {
    private val screens = mutableListOf<String>()
    var current: String = "Home"
        private set
    val canGoBack: Boolean get() = screens.isNotEmpty() || current != "Home"
    fun navigate(screen: String) {
        if (screen == current) return
        screens += current
        current = screen
    }
    fun back(): String {
        current = if (screens.isEmpty()) "Home" else screens.removeAt(screens.lastIndex)
        return current
    }
}
