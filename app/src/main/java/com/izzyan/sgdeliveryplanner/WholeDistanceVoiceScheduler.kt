package com.izzyan.sgdeliveryplanner

import kotlin.math.max
import kotlin.math.roundToLong

/** The SDK has already measured the current step along its polyline. Distances
 * projected here belong exclusively to speech, never to the panel or rerouter. */
internal data class VoiceProgress(
    val step: Int, val metres: Double, val fixMs: Long, val speedMps: Double,
    val accuracy: Double, val lateralError: Double, val headingError: Double?
) {
    fun trusted(nowMs: Long) = step >= 0 && metres.isFinite() && metres >= 0 &&
        nowMs - fixMs in 0..1_800L && speedMps in 0.0..60.0 && accuracy in 0.1..20.0 &&
        lateralError in 0.0..(accuracy * 1.3).coerceIn(7.0, 14.0) &&
        (speedMps < 3 || headingError == null || headingError in 0.0..55.0)

    fun distanceAt(ms: Long) = metres - speedMps * (ms - fixMs).coerceAtLeast(0) / 1000.0
    // Suppress late catch-up, especially following a gap or a short reroute.
    fun enoughRoom(distance: Double) = distance >= maxOf(15.0, accuracy * 1.25, speedMps * 1.5)
}

internal enum class VoiceStage(val metres: Int, val priority: VoicePriority) {
    ADVANCE(200, VoicePriority.ADVANCE), FINAL(50, VoicePriority.CRITICAL)
}

internal data class VoiceRequest(val route: Long, val step: Int, val stage: VoiceStage, val requestAtMs: Long)

/** One session, one active step, one in-flight request. All times are elapsed
 * realtime in ms, including the timestamps of the original raw fixes. */
internal class WholeDistanceVoiceScheduler {
    private var epoch = 0L
    private var step = -1
    private var previous: VoiceProgress? = null
    private var latest: VoiceProgress? = null
    private var advanceDone = false
    private var finalDone = false
    private var preparationMs = 120.0
    private var lastFixMs = -1L
    var pending: VoiceRequest? = null
        private set

    fun resetRoute() {
        epoch++
        step = -1
        lastFixMs = -1L
        previous = null
        invalidate()
    }

    /** Muting or losing a fix must not re-arm a phrase that already started. */
    fun invalidate() {
        latest = null
        pending = null
    }

    fun estimateSpeed(index: Int, remaining: Double, fixMs: Long): Double {
        val old = previous ?: return 0.0
        val dt = fixMs - old.fixMs
        if (old.step != index || dt !in 250..3_500L) return 0.0
        return ((old.metres - remaining) * 1000 / dt).coerceIn(0.0, 45.0)
    }

    fun observe(input: VoiceProgress, nowMs: Long): Boolean {
        if (input.step < step || input.fixMs < lastFixMs) return false
        if (input.step != step) {
            invalidate()
            previous = null
            step = input.step
            advanceDone = false
            finalDone = false
        }
        lastFixMs = input.fixMs
        if (!input.trusted(nowMs)) {
            invalidate()
            return false
        }
        val old = previous
        val seconds = if (old == null) 0.0 else (input.fixMs - old.fixMs) / 1000.0
        if (old != null && seconds in 0.0..3.5) {
            val change = old.metres - input.metres
            val noise = max(10.0, old.accuracy + input.accuracy)
            val fastest = max(old.speedMps, input.speedMps)
            if (change < -noise || change > noise + (fastest + 5.0) * seconds) {
                invalidate()
                return false
            }
        }
        previous = input
        latest = input
        val remaining = input.distanceAt(nowMs)
        if (remaining < MIN_ADVANCE) advanceDone = true
        if (!input.enoughRoom(remaining)) finalDone = true
        return true
    }

    private fun nextStage(): VoiceStage? = when {
        finalDone -> null
        !advanceDone -> VoiceStage.ADVANCE
        else -> VoiceStage.FINAL
    }

    /** Predict only across a short interval. A new fix replaces this timer.
     * A skipped threshold can still be spoken inside its useful window. */
    fun plan(nowMs: Long): VoiceRequest? {
        val fix = latest ?: return null
        val stage = nextStage() ?: return null
        if (pending != null || !fix.trusted(nowMs)) return null
        val delta = fix.distanceAt(nowMs) - stage.metres
        val speed = fix.speedMps
        val wait = when {
            delta <= 0 -> 0L
            speed < 0.5 -> return null
            else -> ((delta * 1000 / speed) - preparationMs.coerceAtMost(6000 / speed))
                .roundToLong().coerceAtLeast(0)
        }
        if (wait > 900L || nowMs + wait - fix.fixMs > 1_500L) return null
        val request = VoiceRequest(epoch, step, stage, nowMs + wait)
        return request.takeIf { valid(it, it.requestAtMs + preparationMs.roundToLong()) }
    }

    private fun valid(request: VoiceRequest, nowMs: Long): Boolean {
        val fix = latest ?: return false
        if (request.route != epoch || request.step != step || request.stage != nextStage() ||
            !fix.trusted(nowMs) || nowMs < request.requestAtMs) return false
        val distance = fix.distanceAt(nowMs)
        return distance <= request.stage.metres + 7.0 && when (request.stage) {
            VoiceStage.ADVANCE -> distance >= MIN_ADVANCE
            VoiceStage.FINAL -> fix.enoughRoom(distance)
        }
    }

    fun reserve(request: VoiceRequest, nowMs: Long): Boolean {
        if (pending != null || !valid(request, nowMs)) return false
        pending = request
        return true
    }

    fun canStart(request: VoiceRequest, nowMs: Long) = pending === request && valid(request, nowMs)

    fun cancel(request: VoiceRequest) {
        if (pending === request) pending = null
    }

    /** Called only from the player's STARTED event, never on acceptance. */
    fun started(request: VoiceRequest, nowMs: Long, latencyMs: Long): Double? {
        if (pending !== request) return null
        pending = null
        val fix = latest ?: return null
        preparationMs = (0.25 * preparationMs + 0.75 * latencyMs).coerceIn(20.0, 600.0)
        advanceDone = true
        if (request.stage == VoiceStage.FINAL) finalDone = true
        return fix.distanceAt(nowMs)
    }

    /** Camera/overspeed events are still generated. Defer their audio until
     * the next fix if the recording would collide with the next instruction. */
    fun conflicts(nowMs: Long, seconds: Double): Boolean {
        val fix = latest ?: return false
        val stage = nextStage() ?: return false
        if (!fix.trusted(nowMs)) return false
        val delta = fix.distanceAt(nowMs) - stage.metres
        return pending != null || (delta >= 0 && fix.speedMps >= 0.5 &&
            delta / fix.speedMps <= seconds + preparationMs / 1000.0 + 0.25)
    }

    private companion object { const val MIN_ADVANCE = 180.0 }
}
