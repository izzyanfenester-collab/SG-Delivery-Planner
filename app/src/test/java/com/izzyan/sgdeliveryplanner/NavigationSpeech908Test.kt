package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test

class NavigationSpeech908Test {
    private val transcripts = mapOf(
        "turn_right" to "Turn right!",
        "turn_right_200m" to "In two hundred metres, turn right.",
        "gps_lost" to "GPS signal lost. Keep following road signs.",
        "roundabout_exit_3" to "At the roundabout, take the third exit.",
        "enter_roundabout" to "Enter the roundabout."
    )
    private fun sentence(phrase: VoicePhrase) = NavigationSpeech908.sentence(phrase, transcripts::get)

    @Test fun fullNamedTurnAndRoadAreOneSentence() {
        val cue = NavigationPanelCue(NavigationSign.TURN_RIGHT)
        val target = RoadTarget907("Pasir Ris Street 11")
        val advance = PandaVoiceMapper.guidance("turn", "right", "", cue, VoiceStage.ADVANCE, target)!!
        val final = PandaVoiceMapper.guidance("turn", "right", "", cue, VoiceStage.FINAL, target)!!
        assertEquals("In two hundred metres, turn right onto Pasir Ris Street Eleven.", sentence(advance))
        assertEquals("Turn right onto Pasir Ris Street Eleven.", sentence(final))
        assertEquals("Turn right.", sentence(final.copy(road = null)))
    }

    @Test fun slicesRenderOnlyWhatTheDistanceAndActionRequire() {
        val phrase = VoicePhrase("turn", VoicePriority.ADVANCE, listOf(
            VoicePart("turn_left_500m", "", PandaSegment.IN_500_METRES),
            VoicePart("u_turn_200m", "", PandaSegment.MAKE_U_TURN)
        ))
        assertEquals("In five hundred metres, make a U-turn.", sentence(phrase))
        assertEquals(listOf(5000, 2000, 1000, 500, 200, 50), VoiceStage.entries.map { it.metres })
    }

    @Test fun expresswayAbbreviationAndCameraAlertUseSameFormat() {
        val turn = VoicePhrase("turn", VoicePriority.CRITICAL, listOf(VoicePart("turn_right", "")), RoadTarget907("PIE"))
        assertEquals("Turn right onto P I E.", sentence(turn))
        assertTrue(CameraVoiceAssetIds865.ALL.all(NavigationSpeech908::supports))
        val camera = VoicePhrase("speed", VoicePriority.CAMERA, listOf(
            VoicePart("overspeed_warning", "ignored")
        ))
        assertEquals("You are above the verified speed limit. Slow down safely.", sentence(camera))
    }

    @Test fun neverReadUnknownClipIdsAndPreserveGpsStatus() {
        val unknown = VoicePhrase("unknown", VoicePriority.STATUS, listOf(VoicePart("bogus", "Untrusted description")))
        assertNull(sentence(unknown))
        assertEquals("GPS signal lost. Keep following road signs.",
            sentence(unknown.copy(parts = listOf(VoicePart("gps_lost", "")))))
    }
}
