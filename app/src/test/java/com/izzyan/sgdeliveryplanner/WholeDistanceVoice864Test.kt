package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test

/** B905 keeps the voice pack formatter but replaces the old live checkpoint ladder. */
class WholeDistanceVoice864Test {
    private val cue = NavigationPanelCue(NavigationSign.TURN_RIGHT)

    @Test fun wholeKilometresAreStillAvailableForPreviewWithoutDecimals() {
        for (km in listOf(25,19,10,5,3,2,1)) {
            val ids = PandaVoiceMapper.composeAtDistance("turn","right","Turn right",null,cue,km*1000)
            assertTrue(ids.isNotEmpty())
            assertFalse(ids.any { it == "word_point" || it.contains("decimal") })
        }
        for (d in listOf(1900,3700,10500))
            assertTrue(PandaVoiceMapper.composeAtDistance("turn","right","Turn right",null,cue,d).isEmpty())
    }

    @Test fun preciseProgressIsUnchangedAndNonTargetsStaySilent() {
        for (d in listOf(50000.0,19000.0,3700.0,3000.0,1900.75,990.0,900.0,800.0,490.0,
            300.0,250.0,150.0,100.0,90.0,10.0,0.0)) {
            val s = WholeDistanceVoiceScheduler()
            val input = VoiceProgress(1,d,0,10.0,5.0,2.0,null)
            assertTrue(s.observe(input,0))
            assertNull("unexpected cue at $d",s.plan(0))
            assertEquals(d,input.metres,0.0)
        }
    }

    @Test fun crossedWithoutExactFixAndNoDuplicateAfterGpsJitter() {
        val s = WholeDistanceVoiceScheduler()
        val heard = mutableListOf<Int>()
        for ((i,d) in listOf(210,204,198,201,196,181,160,140,119,100,80,61,54,48,52,47,35,16,0,3).withIndex()) {
            val now = i * 1500L
            val input = VoiceProgress(3,d.toDouble(),now,12.0,5.0,0.0,null)
            assertTrue(s.observe(input,now))
            val r = s.plan(now) ?: continue
            assertTrue(s.reserve(r,r.requestAtMs))
            assertNull(s.plan(r.requestAtMs))
            assertTrue(s.canStart(r,r.requestAtMs + 100))
            s.started(r,r.requestAtMs+100,100)
            heard += r.stage.metres
        }
        assertEquals(listOf(200,50),heard)
    }

    @Test fun distanceDoesNotRoundUpAfterRerouting() {
        val s = WholeDistanceVoiceScheduler()
        for (m in listOf(3700.0,5700.0,10500.0,1900.0,132.0,100.0,80.0)) {
            s.resetRoute()
            assertTrue(s.observe(VoiceProgress(6,m,0,20.0,5.0,0.0,null),0))
            assertNull(s.plan(0))
        }
    }

    @Test fun lateOrPassedCommandsArePermanentlyClosedForTheStep() {
        for (d in listOf(0.0,9.0,15.0,29.0)) {
            val s = WholeDistanceVoiceScheduler()
            assertTrue(s.observe(VoiceProgress(1,d,0,20.0,5.0,0.0,null),0))
            assertNull(s.plan(0))
            assertTrue(s.observe(VoiceProgress(1,48.0,4000,5.0,5.0,0.0,null),4000))
            assertNull(s.plan(4000))
        }
    }

    @Test fun oldStepAndOldRouteRequestsDoNotConsumeNewTrigger() {
        val s = WholeDistanceVoiceScheduler()
        val p = VoiceProgress(2,48.0,0,10.0,5.0,0.0,null)
        assertTrue(s.observe(p,0))
        val r1 = requireNotNull(s.plan(0))
        assertTrue(s.reserve(r1,0))
        assertTrue(s.observe(p.copy(step=3,fixMs=90),90))
        assertFalse(s.canStart(r1,100))
        val r2 = requireNotNull(s.plan(100))
        assertTrue(s.reserve(r2,100))
        s.resetRoute()
        assertTrue(s.observe(p.copy(step=3,fixMs=105),105))
        assertFalse(s.canStart(r2,110))
        assertFalse(s.reserve(r2,110))
        val r3 = requireNotNull(s.plan(110))
        assertTrue(s.reserve(r3,110))
        assertNull(s.started(r2,160,60))
        assertTrue(s.canStart(r3,170))
        assertNotNull(s.started(r3,170,60))
        assertNull(s.plan(180))
    }

    @Test fun invalidFixCannotActivateStaleSpeech() {
        val s = WholeDistanceVoiceScheduler()
        val p = VoiceProgress(1,50.0,0,10.0,5.0,0.0,null)
        for (bad in listOf(p.copy(metres=Double.NaN),p.copy(metres=-5.0),
            p.copy(accuracy=35.0),p.copy(speedMps=Double.POSITIVE_INFINITY),p.copy(fixMs=-2000),
            p.copy(lateralError=16.0),p.copy(headingError=175.0))) {
            s.resetRoute()
            assertFalse(s.observe(bad,0))
            assertNull(s.plan(0))
        }
    }

    @Test fun allSixStagesRecoverFromSkippedFixesAndSuppressJitter() {
        val s = WholeDistanceVoiceScheduler()
        val targets = listOf(5000,2000,1000,500,200,50)
        val heard = mutableListOf<Int>()
        var now = 0L
        for (d in targets) {
            // A missing exact-distance fix must not lose the crossing.
            now += 250000L
            val p = VoiceProgress(2,d+19.0,now,15.0,4.0,0.0,0.0)
            assertTrue(s.observe(p,now))
            assertNull(s.plan(now))
            now += 1600L
            assertTrue(s.observe(p.copy(metres=d-5.0,fixMs=now),now))
            val r = requireNotNull(s.plan(now))
            assertTrue(s.reserve(r,now))
            assertTrue(s.canStart(r,now+120))
            assertNotNull(s.started(r,now+120,120))
            heard.add(r.stage.metres)
            s.invalidate()
            for (distance in listOf(d+1.5,d-1.5,d-5.0)) {
                now += 400L
                assertTrue(s.observe(p.copy(metres=distance,fixMs=now),now))
                assertNull(s.plan(now))
            }
        }
        assertEquals(targets,heard)
    }

    @Test fun staleAdvanceDoesNotBlockCloserStageAndRerouteRearmsAllSix() {
        val s = WholeDistanceVoiceScheduler()
        val first = VoiceProgress(1,5000.0,0,12.0,5.0,0.0,null)
        assertTrue(s.observe(first,0))
        val outdated = requireNotNull(s.plan(0))
        assertTrue(s.reserve(outdated,0))
        assertFalse(s.canStart(outdated,3000))
        s.cancel(outdated)
        assertTrue(s.observe(first.copy(metres=800.0,fixMs=360000),360000))
        assertNull(s.plan(360000))
        val heard = mutableListOf<Int>()
        for (route in 0..1) {
            if (route == 1) s.resetRoute()
            val distances = if (route == 0) listOf(500,200,50) else listOf(5000,2000,1000,500,200,50)
            for (d in distances) {
                val now = (route + 1L) * 1000000 + (5000 - d) * 100L
                val input = first.copy(metres=d.toDouble(),fixMs=now)
                assertTrue(s.observe(input,now))
                val r = requireNotNull(s.plan(now))
                assertTrue(s.reserve(r,now))
                assertTrue(s.canStart(r,now+120))
                assertNotNull(s.started(r,now+120,120))
                heard.add(r.stage.metres)
            }
        }
        assertEquals(listOf(500,200,50,5000,2000,1000,500,200,50),heard)
    }

    @Test fun noExactThresholdRequiredAtSlowSpeedAndNothingAtOneHundredOrZero() {
        val marks = listOf(5000,2000,1000,500,200,50)
        assertEquals(marks, VoiceStage.entries.map { it.metres })
        for (d in marks + listOf(100, 0)) {
            val s = WholeDistanceVoiceScheduler()
            assertTrue(s.observe(VoiceProgress(1,d.toDouble(),0,2.0,3.0,0.0,null),0))
            assertEquals(d.takeIf { it in marks },s.plan(0)?.stage?.metres)
        }
    }
}
