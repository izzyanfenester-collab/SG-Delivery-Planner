package com.izzyan.sgdeliveryplanner

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import org.junit.Assert.*
import org.junit.Test

/** Replay uses a virtual monotonic clock. "Actual" here is the independent
 * position of the simulated vehicle at the fake player's STARTED event. */
class VoiceTiming905Test {
    private data class Scenario(
        val label: String, val type: String, val modifier: String, val clip: String,
        val speed: Double = 12.0, val interval: Long = 500, val processing: Long = 70,
        val latency: Long = 120, val exit: Int? = null
    )
    private val cases = listOf(
        Scenario("left","turn","left","turn_left"),
        Scenario("right","turn","right","turn_right"),
        Scenario("u-turn","turn","uturn","u_turn",8.0),
        Scenario("slow","turn","right","turn_right",2.0,1000,150,220),
        Scenario("fast-exit","off ramp","right","take_exit",25.0,500,90,150),
        Scenario("roundabout-3","roundabout","right","roundabout_exit_3",9.0,500,80,140,3),
        Scenario("keep-left","keep","left","keep_left",18.0),
        Scenario("keep-right","keep","right","keep_right",18.0),
        Scenario("slight-left","turn","slight left","slight_left"),
        Scenario("slight-right","turn","slight right","slight_right"),
        Scenario("sharp-left","turn","sharp left","sharp_left"),
        Scenario("sharp-right","turn","sharp right","sharp_right"),
        Scenario("merge-left","merge","slight left","merge_left"),
        Scenario("merge-right","merge","right","merge_right"),
        Scenario("fork-left","fork","left","fork_keep_left"),
        Scenario("fork-right","fork","right","fork_keep_right"),
        Scenario("slip-road","on ramp","slight right","keep_right",16.0),
        Scenario("slow-GPS","turn","right","turn_right",13.0,1400,230,140),
        Scenario("slow-audio","turn","left","turn_left",14.0,500,110,400),
        Scenario("straight","continue","straight","continue_straight",19.0),
        Scenario("slip-left","slip road","left","keep_left"),
        Scenario("slip-right","sliproad","right","keep_right"),
        Scenario("ramp-left","on ramp","slight left","keep_left",17.0),
        Scenario("exit-left","off ramp","left","take_exit",20.0),
        Scenario("roundabout-exit","exit roundabout","left","roundabout_exit_2",10.0,exit=2),
        Scenario("roundabout-2","roundabout","left","roundabout_exit_2",9.0,exit=2),
        Scenario("merge","merge","","merge",16.0),
        Scenario("destination","arrive","right","approaching_destination",10.0)
    )

    private fun phrase(c: Scenario, stage: VoiceStage): VoicePhrase {
        val text = if (c.exit != null) "Enter the roundabout" else "Follow route"
        val cue = NavigationPanelSigns.cue(c.type,c.modifier,text,RouteSignMetadata(roundaboutExit=c.exit))
        return requireNotNull(PandaVoiceMapper.guidance(c.type,c.modifier,text,cue,stage))
    }

    private fun point(x: Double, y: Double = 0.0) =
        GpsPoint(1.3 + y / 111195, 103.8 + x / (111195 * cos(Math.toRadians(1.3))))

    private fun sample(d: Double, ms: Long, v: Double = 10.0, step: Int = 1) =
        VoiceProgress(step,d,ms,v,5.0,0.0,0.0)

    @Test fun replayGpsAndPlaybackAcrossAllManeuvers() {
        val path = listOf(point(0.0),point(5300.0))
        for (c in cases + Scenario("start-800","turn","left","turn_left")) {
            val initial = if (c.label == "start-800") 800.0 else 5247.0
            val scheduler = WholeDistanceVoiceScheduler()
            val heard = mutableListOf<Int>()
            var timer: VoiceRequest? = null
            var playbackAt = Long.MAX_VALUE
            var requestAt = 0L
            fun truth(ms: Long) = initial - c.speed * ms / 1000.0
            for (ms in 0L..((initial + 3.0) * 1000 / c.speed).toLong() step 5L) {
                val fixMs = ms - c.processing
                if (fixMs >= 0 && fixMs % c.interval == 0L) {
                    val raw = point(5300 - truth(fixMs), if (fixMs % 1000 == 0L) 1.5 else -1.5)
                    val match = requireNotNull(NavigationRoadMatcher.match(raw,path,5f,c.speed.toFloat(),90f))
                    val d = navigationDistance(match.point,path.last())
                    val progress = sample(d,fixMs,c.speed).copy(lateralError=match.distanceMeters)
                    assertTrue(c.label,scheduler.observe(progress,ms))
                    timer = scheduler.plan(ms)
                }
                val due = timer
                if (due != null && ms >= due.requestAtMs) {
                    assertTrue(c.label,scheduler.reserve(due,ms))
                    requestAt = ms
                    playbackAt = ms + c.latency
                    timer = null
                }
                if (ms == playbackAt) {
                    val r = requireNotNull(scheduler.pending)
                    assertTrue(c.label,scheduler.canStart(r,ms))
                    val start = requireNotNull(scheduler.started(r,ms,ms-requestAt))
                    val actual = truth(ms)
                    val mark = r.stage.metres
                    val clips = phrase(c,r.stage).parts
                    assertEquals(c.label,actual,start,0.05)
                    assertTrue("${c.label} at $actual",abs(mark-actual) <= 8.0)
                    assertFalse(clips.any { it.clip.contains("_100m") || it.clip.contains("_50m") })
                    verifySpokenParts(c,r.stage,clips)
                    heard.add(mark)
                    println(String.format(Locale.ROOT,
                        "VOICE905|%s|%.1f|%d|%d|%d|%.2f|%.2f|%d|%s",
                        c.label,c.speed,c.interval,c.processing,mark,truth(requestAt),actual,ms-requestAt,
                        clips.joinToString("+") { if (it.segment == PandaSegment.FULL) it.clip else it.segment.name + "/" + it.clip }))
                }
            }
            val required = if (initial == 800.0) listOf(500,200,50) else listOf(5000,2000,1000,500,200,50)
            assertEquals(c.label,required,heard)
        }
    }

    /** Verify the spoken direction and prefix independently of scheduler
     * timing. A matched distance without the correct direction must fail. */
    private fun verifySpokenParts(c: Scenario, stage: VoiceStage, clips: List<VoicePart>) {
        val mark = stage.metres
        val msg = "${c.label} at $mark m"
        val last = clips.last()
        if (stage == VoiceStage.FINAL) {
            assertEquals(msg,c.clip,last.clip)
            assertTrue(msg,clips.none { it.clip.startsWith("distance_") || it.clip.endsWith("m") })
            if (c.clip == "u_turn") assertEquals(PandaSegment.SHORT_U_TURN,last.segment)
            if (c.type !in setOf("roundabout","rotary")) assertEquals(msg,1,clips.size)
            return
        }
        val suffix = if (mark >= 1000) "${mark/1000}km" else "${mark}m"
        if (clips.size == 1) {
            val stem = if (c.type == "arrive") "arrive" else c.clip
            assertEquals(msg,"${stem}_$suffix",last.clip)
            if (stem == "u_turn") assertEquals(PandaSegment.ADVANCE_U_TURN,last.segment)
            return
        }
        val first = clips.first()
        when (mark) {
            500 -> assertEquals(msg,PandaSegment.IN_500_METRES,first.segment)
            200 -> assertEquals(msg,PandaSegment.IN_200_METRES,first.segment)
            else -> assertEquals(msg,"distance_in_$suffix",first.clip)
        }
        when (c.type) {
            "arrive" -> assertEquals(msg,PandaSegment.ARRIVAL_WORDS,last.segment)
            else -> if (c.clip == "u_turn") assertEquals(msg,PandaSegment.MAKE_U_TURN,last.segment)
                else assertEquals(msg,c.clip,last.clip)
        }
    }

    @Test fun officialPandaAudioWindowsAndExitNumbers() {
        val root = File("src/main/assets/voicepacks/panda_warrior_v2/audio_pcm")
        val expected = mapOf("turn_right_200m" to 112560,"u_turn" to 87360,"u_turn_200m" to 149040,
            "turn_left_500m" to 110400, "arrive_200m" to 157680)
        for (c in cases + (1..10).map { Scenario("rotary","rotary","left","roundabout_exit_$it",exit=it) }) {
            for (stage in VoiceStage.entries) {
                val parts = phrase(c,stage).parts
                if (c.exit != null) assertEquals("roundabout_exit_${c.exit}",parts.last().clip)
                verifySpokenParts(c,stage,parts)
                if (c.label == "u-turn" && stage == VoiceStage.FINAL)
                    assertEquals(PandaSegment.SHORT_U_TURN,parts.single().segment)
                val blocks = parts.map {
                    val bytes = File(root,"${it.clip}.pcm").readBytes()
                    expected[it.clip]?.let { size -> assertEquals(size,bytes.size) }
                    val played = it.segment.read(bytes)
                    assertTrue(played.size > 12000 && played.size % 2 == 0)
                    assertTrue(played.any { b -> b > 10 })
                    played
                }
                val wav = ByteArrayOutputStream()
                PandaWav.write(wav,blocks)
                assertEquals(44 + blocks.sumOf { it.size } + 3120 * (blocks.size - 1),wav.size())
            }
        }
        val noExit = phrase(Scenario("no-exit","roundabout","left","enter_roundabout"),VoiceStage.FINAL)
        assertEquals("enter_roundabout",noExit.parts.single().clip)
        val eleven = phrase(Scenario("eleven","roundabout","right","number_11",exit=11),VoiceStage.FINAL)
        assertEquals("number_11",eleven.parts.last().clip)
    }

    @Test fun numberedMotorwayExitAndUnknownDirectionDoNotFallBackToRight() {
        val cue = NavigationPanelSigns.cue("off ramp","left","Take exit 17B")
        for (stage in VoiceStage.entries) {
            val spoken = requireNotNull(PandaVoiceMapper.guidance("off ramp","left","Take exit 17B",cue,stage))
            if (stage == VoiceStage.FINAL) assertEquals("take_exit",spoken.parts.single().clip)
            else assertEquals(listOf("take_exit_number","number_17","letter_b"),spoken.parts.drop(1).map { it.clip })
            assertNull(PandaVoiceMapper.guidance("unknown",null,"",NavigationPanelCue(),stage))
        }
    }

    @Test fun curvedRouteUsesPathLengthNotDistanceToJunction() {
        val path = listOf(point(0.0),point(90.0),point(90.0,20.0),point(0.0,20.0))
        val raw = point(0.0)
        val matched = requireNotNull(NavigationRoadMatcher.match(raw,path,4f,10f,90f))
        val along = navigationDistance(matched.point,path[1]) + navigationDistance(path[1],path[2]) +
            navigationDistance(path[2],path[3])
        assertTrue(navigationDistance(raw,path.last()) < 50)
        assertTrue(along > 180)
        val s = WholeDistanceVoiceScheduler()
        assertTrue(s.observe(sample(along,100),100))
        assertEquals(VoiceStage.ADVANCE,s.plan(100)?.stage)
    }

    @Test fun skippedThresholdIsRecoveredOnlyWithRoom() {
        val s = WholeDistanceVoiceScheduler()
        assertTrue(s.observe(sample(68.0,0),0))
        assertNull(s.plan(0))
        assertTrue(s.observe(sample(42.0,2600),2600))
        val r = requireNotNull(s.plan(2600))
        assertEquals(2600L,r.requestAtMs)
        assertTrue(s.reserve(r,2600))
        assertTrue(s.canStart(r,2750))
        assertEquals(40.5,requireNotNull(s.started(r,2750,150)),0.001)
        println("VOICE905|skipped-fix|10.0|2600|0|50|42.00|40.50|150|turn_right")
        s.resetRoute()
        assertTrue(s.observe(sample(14.0,3000),3000))
        assertNull(s.plan(3000))
    }

    @Test fun audioDelaysJumpsAndMissingSignalsDoNotReleaseStaleSpeech() {
        val s = WholeDistanceVoiceScheduler()
        assertTrue(s.observe(sample(50.0,0,20.0),0))
        val first = requireNotNull(s.plan(0))
        assertTrue(s.reserve(first,0))
        assertFalse(s.canStart(first,1100))
        assertFalse(s.canStart(first,2000))
        s.invalidate()
        assertNull(s.plan(90))
        s.resetRoute()
        assertTrue(s.observe(sample(170.0,1000),1000))
        assertFalse(s.observe(sample(47.0,1300),1300))
        assertNull(s.plan(1300))
        assertFalse(s.observe(sample(52.0,2000).copy(lateralError=23.0),2000))
        assertFalse(s.observe(sample(50.0,2300).copy(headingError=135.0),2300))
        assertFalse(s.observe(sample(45.0,2600).copy(accuracy=40.0),2600))
        assertNull(s.plan(2600))
    }

    @Test fun consecutiveJunctionsAndShortRerouteUseOnlyCurrentDirection() {
        val s = WholeDistanceVoiceScheduler()
        for ((i,d) in listOf(50.0,37.0,26.0).withIndex()) {
            val at = i * 6000L
            val fix = sample(d,at,8.0,i+1)
            assertTrue(s.observe(fix,at))
            val request = requireNotNull(s.plan(at))
            assertTrue(s.reserve(request,at))
            assertTrue(s.canStart(request,at+120))
            assertNotNull(s.started(request,at+120,120))
            assertNull(s.plan(at+130))
            assertTrue(s.observe(fix.copy(metres=0.0,fixMs=at+5500),at+5500))
            assertNull(s.plan(at+5500))
        }
        s.resetRoute()
        assertTrue(s.observe(sample(36.0,20000,8.0),20000))
        assertEquals(VoiceStage.FINAL,s.plan(20000)?.stage)
        s.resetRoute()
        assertTrue(s.observe(sample(30.0,21000,25.0),21000))
        assertNull(s.plan(21000))
    }

    @Test fun simultaneousSafetyAlertsWaitAndFailedPlaybackCanRetry() {
        val s = WholeDistanceVoiceScheduler()
        assertTrue(s.observe(sample(220.0,0),0))
        assertTrue(s.conflicts(0,4.0))
        assertTrue(s.conflicts(0,5.41))
        assertTrue(s.observe(sample(200.0,2000),2000))
        val warning = requireNotNull(s.plan(2000))
        assertTrue(s.reserve(warning,2000))
        assertTrue(s.canStart(warning,2120))
        s.started(warning,2120,120)
        assertFalse(s.conflicts(2200,5.41))
        assertTrue(s.observe(sample(50.0,17000),17000))
        val direct = requireNotNull(s.plan(17000))
        assertTrue(s.reserve(direct,17000))
        assertTrue(s.conflicts(17000,5.41))
        assertTrue(direct.stage.priority.rank > VoicePriority.CAMERA.rank)
        assertNotNull(CameraVoicePriority872.deferredReason(50.0,direct.stage.priority,"turn"))
        s.cancel(direct)
        assertTrue(s.observe(sample(46.0,17400),17400))
        val retry = requireNotNull(s.plan(17400))
        assertTrue(s.reserve(retry,17400))
        assertTrue(s.canStart(retry,17520))
        s.started(retry,17520,120)
        assertNull(s.plan(17550))
        assertFalse(s.conflicts(17600,5.41))
        assertNull(CameraVoicePriority872.deferredReason(260.0,null,"turn"))
    }
}
