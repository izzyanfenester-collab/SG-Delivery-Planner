package com.izzyan.sgdeliveryplanner

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class RoadGuidance907Test {
    private val saved = File("build/reports/b907").apply { mkdirs() }
    private val assets = File("src/main/assets/voicepacks/panda_warrior_v2/audio_pcm")
    private fun recorded(id:String) = File(assets,"$id.pcm").readBytes()
    private fun panel(steps:List<RouteSignMetadata>,i:Int):PanelRoads907 {
        val n=steps[i+1]
        return RoadGuidance907.panel(steps,steps.indices.map { RoadGuidance907.resolve(steps,it) },
            i,i+1,null,null,n.instruction.orEmpty(),NavigationPanelSigns.cue(n.type,n.modifier,n.instruction,n))
    }

    @Test fun singaporeProviderFixtureSeparatesExitRoadAndCurrentRoad() {
        val json=requireNotNull(javaClass.getResourceAsStream("/navigation/valhalla-singapore.json"))
            .bufferedReader().use { it.readText() }
        val steps=NavigationPanelSigns.metadata(json)
        assertEquals("Pan-Island Expressway",panel(steps,0).current)
        assertEquals(RoadTarget907("Lornie Highway",true),panel(steps,0).target)
        assertEquals("20B",steps[1].exitNumber)
        assertEquals("Lornie Road",panel(steps,2).target?.label)
        assertEquals("Lornie Highway",panel(steps,2).current)
        assertEquals("Upper Thomson Road",panel(steps,3).target?.label)
        assertNull(panel(steps,steps.lastIndex-1).target)
    }

    @Test fun multilingualStepsAndLanguageIndependentDisplay() {
        val signs=NavigationPanelSigns.metadata("""{"routes":[{"legs":[{"steps":[
            {"name":"Pasir Ris Drive 1; 巴西立1通道; பாசிர் ரிஸ்","maneuver":{"type":"depart"}},
            {"name":"巴西立11街; Wrong Street","name:en":" Pasir Ris   Street 11. ","maneuver":{"type":"turn","modifier":"left","instruction":"左转"}},
            {"name":"Jalan Besar; 惹兰勿刹; ஜாலான் புசார்","maneuver":{"type":"turn","modifier":"right"}},
            {"name":"Tampines St 12 / 淡滨尼12街","maneuver":{"type":"turn","modifier":"right"}},
            {"name":"未知道路","maneuver":{"type":"turn","modifier":"left","instruction":"向左转"}}
        ]}]}]}""")
        assertEquals(5,signs.size)
        assertEquals(PanelRoads907("Pasir Ris Drive 1",RoadTarget907("Pasir Ris Street 11")),panel(signs,0))
        assertEquals("Jalan Besar",panel(signs,1).target?.label)
        assertEquals("Tampines Street Twelve",panel(signs,2).target?.speech)
        assertNull(panel(signs,3).target)
        val cue=NavigationPanelCue(NavigationSign.TURN_LEFT)
        assertEquals("Turn left",RoadGuidance907.label(cue,false,false,"向左转",null))
        assertEquals("Recalculating route…",RoadGuidance907.label(cue,false,true,"重算",panel(signs,1).target))
        assertEquals("Destination reached",RoadGuidance907.label(cue,true,false,"终点",null))
        assertEquals("Sembawang Road",RoadGuidance907.english("三巴旺路 / Sembawang Road. / Sembawang Road"))
        assertEquals("Lorong 8 Toa Payoh",RoadGuidance907.english("Lorong 8 Toa Payoh (大巴窑8巷)"))
        assertEquals("Tampines Avenue 10 (North)",RoadGuidance907.english("Tampines Avenue 10 (North)"))
        assertEquals("St. Andrew's Road",RoadGuidance907.fromInstruction("Turn left onto St. Andrew's Road.")?.label)
        for(bad in listOf(null,"","  ","N/A","Null","Unknown Road","Unnamed","未知路","தெரு 2","路 22"))
            assertNull(bad,RoadGuidance907.english(bad))
        assertEquals("Tampines Street 12",RoadGuidance907.fromInstruction(
            "Turn right onto Tampines Street 12/淡滨尼12街 toward Tampines Central 6.")?.label)
    }

    @Test fun roundaboutOnlyUsesItsOwnExitAndNoBorrowingAtConsecutiveTurns() {
        val steps=listOf(RouteSignMetadata(roadName="Current Road"),
            RouteSignMetadata(type="roundabout",roundaboutExit=2,roadName="Circle"),
            RouteSignMetadata(type="exit roundabout",roadName="Sembawang Road"),
            RouteSignMetadata(type="turn",modifier="left"),
            RouteSignMetadata(type="turn",modifier="right",roadName="Tampines Street 12"))
        assertEquals("Sembawang Road",panel(steps,0).target?.label)
        assertNull(panel(steps,2).target)
        assertEquals("Tampines Street 12",panel(steps,3).target?.label)
        assertNull(RoadGuidance907.resolve(steps,0))
        val phrase=PandaVoiceMapper.guidance("roundabout","right","",NavigationPanelCue(
            NavigationSign.ROUNDABOUT,roundaboutExit=2),VoiceStage.FINAL,panel(steps,0).target)!!
        assertEquals("roundabout_exit_2",phrase.parts.single().clip)
        val exit=PandaVoiceMapper.guidance("off ramp","right","",NavigationPanelCue(
            NavigationSign.EXIT_RIGHT,"4B"),VoiceStage.FINAL,RoadTarget907("Tampines Avenue 5",true))!!
        assertEquals(listOf("take_exit_number","number_4","letter_b"),exit.parts.map { it.clip })
        assertEquals("word_towards",exit.road!!.connector)
    }

    @Test fun contextualSpeechExpansionsAndNumberedStreets() {
        val examples=mapOf("Tampines St 12" to "Tampines Street Twelve",
            "Woodlands Ave 5" to "Woodlands Avenue Five","Pasir Ris Dr 1" to "Pasir Ris Drive One",
            "Tampines Central 6" to "Tampines Central Six","Sembawang Rd" to "Sembawang Road",
            "Bedok Cres" to "Bedok Crescent","Nicoll Hwy" to "Nicoll Highway",
            "Tampines Expwy" to "Tampines Expressway","Marina Blvd" to "Marina Boulevard",
            "Jln Besar" to "Jalan Besar","Lor 23 Geylang" to "Lorong Twenty Three Geylang",
            "St Andrew's Rd" to "St Andrew's Road","St. George's Rd" to "St George's Road",
            "Ang Mo Kio St 21A" to "Ang Mo Kio Street Twenty One A","Upper Thomson Rd North" to "Upper Thomson Road North")
        examples.forEach { (label,expected) -> assertEquals(label,expected,RoadGuidance907.pronounce(label)) }
        for(code in listOf("PIE","CTE","KPE","TPE","BKE","AYE","SLE","ECP","KJE","MCE")) {
            assertEquals(code.toList().joinToString(" "),RoadGuidance907.pronounce(code))
            assertNull(PandaVoiceMapper.recordedName(RoadTarget907(code)))
        }
    }

    @Test fun genuineOfflineRecordingAndDynamicNameShareOneWave() {
        val clip=RoadTarget907("Tampines Expressway")
        val cue=NavigationPanelCue(NavigationSign.TURN_RIGHT)
        for(stage in listOf(VoiceStage.ADVANCE,VoiceStage.FINAL)) {
            val phrase=PandaVoiceMapper.guidance("turn","right","",cue,stage,clip)!!
            val direction=phrase.parts.map { it.segment.read(recorded(it.clip)) }
            val full=RoadPcm907.attach(direction,phrase.road,::recorded) { error("TTS not needed") }
            assertEquals(3,full.size)
            val file=File(saved, "Panda-"+stage.metres+".wav")
            file.outputStream().use { PandaWav.write(it,full,32) }
            val decoded=RoadPcm907.decode(file.readBytes())
            assertEquals(file.length()-44,decoded.size.toLong())
            val missing=RoadTarget907("Sembawang Road")
            assertSame(direction,RoadPcm907.attach(direction,missing,::recorded){null})
            val testPcm=recorded("road_tpe")
            val joined=RoadPcm907.attach(direction,missing,::recorded) { key ->
                assertEquals("Sembawang Road",key)
                testPcm
            }
            assertEquals(3,joined.size)
            assertArrayEquals(recorded("road_tpe"),testPcm)
            assertTrue(full.all { bytes -> bytes.any { it>10 } })
        }
        assertTrue(runCatching { RoadPcm907.decode(ByteArray(256)) }.isFailure)
        val out=ByteArrayOutputStream()
        PandaWav.write(out,listOf(recorded("number_12")))
        val wav=out.toByteArray()
        // A 16 kHz phone engine must still render at 24 kHz.
        java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(24,16000)
        assertEquals((wav.size-44)*3/2,RoadPcm907.decode(wav).size)
    }

    @Test fun namedRouteReplayAndPlaybackDeadlines() {
        val cases=listOf(
            Triple("turn","left","Sembawang Road"),Triple("turn","right","Tampines St 12"),
            Triple("turn","uturn","Woodlands Avenue 2"),Triple("keep","left","Pasir Ris Drive 1"),
            Triple("keep","right","Tampines Ave 10"),Triple("turn","slight left","Yishun Avenue 2"),
            Triple("turn","slight right","Sengkang East Road"),Triple("turn","sharp left","Admiralty Road"),
            Triple("turn","sharp right","Upper Thomson Road"),Triple("fork","left","Yishun Ave 3"),
            Triple("fork","right","PIE"),Triple("merge","left","Tampines Expressway"),
            Triple("merge","right","ECP"),Triple("merge","straight","KPE"),
            Triple("off ramp","right","Tampines Avenue 5"),Triple("on ramp","left","BKE"),
            Triple("slip road","right","TPE"),Triple("roundabout","right","Sembawang Road"),
            Triple("exit roundabout","left","Sembawang Road"),Triple("continue","straight","Jalan Besar"),
            Triple("turn","right","Upper Paya Lebar Road North (Airport Logistics Industrial Park)"))
        val rows=mutableListOf("maneuver,modifier,road,nameSpeech,clipIDs,targetM,simulatedStartM,simulatedLatencyMs,speedMps")
        for ((i,c) in cases.withIndex()) {
            val (type,modifier,name)=c
            val speed=if(i==14) 25.0 else if(i==4) 2.0 else 12.0
            val lag=if(i==20) 390L else 125L
            val cue=NavigationPanelSigns.cue(type,modifier,null,RouteSignMetadata(
                exitNumber=if(type=="off ramp") "4B" else null,roundaboutExit=if(type.contains("roundabout")) 2 else null))
            val route=WholeDistanceVoiceScheduler()
            val heard=mutableListOf<Int>()
            val target=RoadTarget907(name,type=="off ramp")
            fun remaining(ms:Long)=5247.0-speed*ms/1000
            var busyUntil=0L
            for (ms in 0L..(5250*1000/speed).toLong() step 500L) {
                if(ms<busyUntil) continue
                val now=ms+65
                assertTrue(route.observe(VoiceProgress(1,remaining(ms).coerceAtLeast(0.0),ms,speed,4.0,1.5,0.0),now))
                val request=route.plan(now) ?: continue
                val play=request.requestAtMs+lag
                assertTrue(route.reserve(request,request.requestAtMs))
                assertTrue(route.conflicts(request.requestAtMs,2.0))
                assertTrue(route.canStart(request,play))
                val start=requireNotNull(route.started(request,play,lag))
                busyUntil=play
                val stage=request.stage
                assertEquals(remaining(play),start,0.01)
                assertTrue(abs(start-stage.metres) < 8.0)
                val phrase=PandaVoiceMapper.guidance(type,modifier,"",cue,stage,target)!!
                assertEquals(target,phrase.road)
                assertTrue(phrase.parts.all { File(assets,it.clip+".pcm").isFile })
                if(stage==VoiceStage.FINAL) {
                    assertEquals(VoicePriority.CRITICAL,phrase.priority)
                    assertFalse(phrase.parts.any { it.clip.startsWith("distance_") || it.clip.contains("_50m") })
                    assertTrue(phrase.parts.none { it.clip.contains("_200m") && it.segment!=PandaSegment.MAKE_U_TURN })
                }
                heard+=stage.metres
                rows+=String.format(Locale.ROOT,"%s,%s,%s,%s,%s,%d,%.2f,%d,%.1f",type,modifier,name,
                    target.speech,phrase.parts.joinToString("+"){it.clip+"/"+it.segment}+"+"+target.connector,stage.metres,start,lag,speed)
            }
            assertEquals(c.toString(),listOf(5000,2000,1000,500,200,50),heard)
        }
        assertEquals(126,rows.size-1)
        File(saved,"timing.csv").writeText(rows.joinToString("\n")+"\n")
    }

    @Test fun rerouteDriftStaleAudioAndCameraPriority() {
        val scheduler=WholeDistanceVoiceScheduler()
        fun fix(d:Double,t:Long)=VoiceProgress(1,d,t,12.0,4.0,1.0,2.0)
        assertTrue(scheduler.observe(fix(53.0,100),100))
        val old=scheduler.plan(100)!!
        assertTrue(scheduler.reserve(old,old.requestAtMs))
        assertTrue(scheduler.conflicts(old.requestAtMs,2.0))
        scheduler.resetRoute()
        assertFalse(scheduler.canStart(old,old.requestAtMs+120))
        assertFalse(scheduler.observe(fix(50.0,800).copy(lateralError=24.0),800))
        assertTrue(scheduler.observe(fix(49.0,1000),1000))
        val fresh=scheduler.plan(1000)!!
        assertTrue(scheduler.reserve(fresh,1000))
        assertTrue(scheduler.canStart(fresh,1120))
        assertNotNull(scheduler.started(fresh,1120,120))
        assertNull(scheduler.plan(1130))
        assertFalse(scheduler.conflicts(1130,1.5))
        scheduler.resetRoute()
        assertTrue(scheduler.observe(fix(0.0,2000),2000))
        assertNull(scheduler.plan(2000))
    }
}
