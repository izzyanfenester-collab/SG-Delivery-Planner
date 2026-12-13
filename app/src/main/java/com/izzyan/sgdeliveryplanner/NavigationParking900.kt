package com.izzyan.sgdeliveryplanner

/** User-confirmed vehicle access is not the customer's address or an authoritative
 * parking dataset. Never silently fall back to the building coordinate for blocks. */
internal object NavigationParking900 {
    const val WARNING = "Block parking location could not be verified. When safely parked, long-press a legal drop-off point on the map."
    fun requiresAccess(place: Place) = destinationHeading870(place).let { it.postal != null && it.block != null }
    fun candidateAllowed(building: GpsPoint, candidate: GpsPoint): Boolean =
        building.valid() && candidate.valid() && navigationDistance(building,candidate) in 5.0..350.0
    fun endpointMatches(candidate: GpsPoint, shape: List<GpsPoint>): Boolean =
        candidate.valid() && shape.lastOrNull()?.let { it.valid() && navigationDistance(candidate,it) <= 10.0 } == true
    fun arrivalAllowed(point: GpsPoint,target: GpsPoint,shape: List<GpsPoint>,accuracy: Float,
        speed: Float?,remaining: Double?): Boolean =
        accuracy.isFinite() && accuracy in 0f..12f && speed != null && speed.isFinite() &&
        speed in 0f..2f && remaining != null && remaining in 0.0..20.0 &&
        endpointMatches(target,shape) && navigationDistance(point,target) <= 15.0 &&
        distanceFromNavigationRoute(point,shape) <= 8.0
}
