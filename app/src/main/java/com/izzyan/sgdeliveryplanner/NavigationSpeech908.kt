package com.izzyan.sgdeliveryplanner

import java.util.Locale

/** Turn, road and alert are all rendered as a single English utterance. */
internal object NavigationSpeech908 {
    private val plain = mapOf(
        "start_navigation" to "Navigation started",
        "wrong_turn" to "Recalculating route",
        "new_route_ready" to "New route ready",
        "new_route_calculated" to "New route ready",
        "rerouting" to "Recalculating route",
        "arrived" to "You have arrived at your destination",
        "continue_straight" to "Continue straight",
        "merge" to "Merge",
        "u_turn" to "Make a U-turn when safe",
        "approaching_destination" to "Approaching your destination",
        "next_delivery" to "Proceed to the next delivery",
        "delivery_complete" to "All deliveries completed",
        "gps_restored" to "GPS signal restored",
        "traffic_ahead" to "Traffic ahead",
        "stay_alert" to "Stay alert",
        "speed_camera_ahead" to "Speed camera ahead",
        "speed_camera_advance" to "Speed camera ahead",
        "speed_camera_near" to "Speed camera just ahead",
        "speed_limit_reminder" to "Follow the posted speed limit",
        "red_light_camera_ahead" to "Red-light camera ahead",
        "red_light_camera_advance" to "Red-light camera ahead",
        "red_light_camera_near" to "Red-light camera just ahead",
        "red_light_camera_safety" to "Be ready to stop safely",
        "mobile_speed_camera" to "Possible mobile speed enforcement ahead",
        "mobile_speed_reminder" to "Follow the posted speed limit",
        "police_speed_laser" to "Published speed enforcement location ahead",
        "average_speed_zone_ahead" to "Average speed enforcement zone ahead",
        "average_speed_zone_enter" to "Entering an average speed enforcement zone",
        "average_speed_zone_exit" to "Leaving the average speed enforcement zone",
        "speed_limit_prefix" to "Speed limit is",
        "kilometres_per_hour" to "kilometres per hour",
        "overspeed_warning" to "You are above the verified speed limit. Slow down safely",
        "speed_limit_unknown" to "Speed camera ahead. Check the posted speed limit",
        "red_light_possible_speed" to "Red-light camera ahead. Watch the traffic signal and your speed",
        "multiple_camera_warning" to "Multiple traffic enforcement cameras ahead",
        "speed_camera_short" to "Speed camera ahead",
        "red_light_camera_short" to "Red-light camera ahead",
        "average_speed_zone_short" to "Average speed enforcement zone ahead",
        "traffic_light_camera_short" to "Traffic-light camera ahead"
    )

    /** Text only: no MP3, PCM, player or recorded fallback. */
    private val directions = mapOf(
        "turn_left_200m" to "In two hundred metres, turn left.",
        "turn_left" to "Turn left!",
        "turn_right" to "Turn right!",
        "keep_left" to "Keep left!",
        "keep_right" to "Keep right!",
        "slight_left" to "Bear left!",
        "slight_right" to "Bear right!",
        "sharp_left" to "Make a sharp left turn!",
        "sharp_right" to "Make a sharp right turn!",
        "merge_left" to "Merge to the left!",
        "merge_right" to "Merge to the right!",
        "exit_left" to "Take the exit on the left!",
        "exit_right" to "Take the exit on the right!",
        "roundabout" to "Roundabout ahead!",
        "destination_left" to "Your destination is on the left.",
        "destination_right" to "Your destination is on the right.",
        "gps_lost" to "GPS signal lost. Keep following road signs.",
        "route_unavailable" to "Route unavailable. Please follow road signs.",
        "then_turn_left" to "Then turn left.",
        "then_turn_right" to "Then turn right.",
        "then_keep_left" to "Then keep left.",
        "then_keep_right" to "Then keep right.",
        "turn_left_50m" to "In fifty metres, turn left.",
        "turn_right_50m" to "In fifty metres, turn right.",
        "turn_left_100m" to "In one hundred metres, turn left.",
        "turn_right_100m" to "In one hundred metres, turn right.",
        "turn_right_200m" to "In two hundred metres, turn right.",
        "turn_left_300m" to "In three hundred metres, turn left.",
        "turn_right_300m" to "In three hundred metres, turn right.",
        "turn_left_500m" to "In five hundred metres, turn left.",
        "turn_right_500m" to "In five hundred metres, turn right.",
        "turn_left_800m" to "In eight hundred metres, turn left.",
        "turn_right_800m" to "In eight hundred metres, turn right.",
        "turn_left_1km" to "In one kilometre, turn left.",
        "turn_right_1km" to "In one kilometre, turn right.",
        "turn_left_2km" to "In two kilometres, turn left.",
        "turn_right_2km" to "In two kilometres, turn right.",
        "roundabout_exit_1" to "At the roundabout, take the first exit.",
        "roundabout_exit_2" to "At the roundabout, take the second exit.",
        "roundabout_exit_3" to "At the roundabout, take the third exit.",
        "roundabout_exit_4" to "At the roundabout, take the fourth exit.",
        "roundabout_exit_5" to "At the roundabout, take the fifth exit.",
        "roundabout_exit_6" to "At the roundabout, take the sixth exit.",
        "exit_left_200m" to "In two hundred metres, take the exit on the left.",
        "exit_right_200m" to "In two hundred metres, take the exit on the right.",
        "exit_left_500m" to "In five hundred metres, take the exit on the left.",
        "exit_right_500m" to "In five hundred metres, take the exit on the right.",
        "exit_left_1km" to "In one kilometre, take the exit on the left.",
        "exit_right_1km" to "In one kilometre, take the exit on the right.",
        "keep_left_200m" to "In two hundred metres, keep left.",
        "keep_right_200m" to "In two hundred metres, keep right.",
        "continue_1km" to "Continue for one kilometre.",
        "continue_2km" to "Continue for two kilometres.",
        "u_turn_200m" to "In two hundred metres, make a U-turn when safe.",
        "arrive_200m" to "In two hundred metres, you will arrive at your destination.",
        "distance_in_10m" to "In ten metres.",
        "distance_in_20m" to "In twenty metres.",
        "distance_in_30m" to "In thirty metres.",
        "distance_in_40m" to "In forty metres.",
        "distance_in_60m" to "In sixty metres.",
        "distance_in_70m" to "In seventy metres.",
        "distance_in_80m" to "In eighty metres.",
        "distance_in_90m" to "In ninety metres.",
        "distance_in_150m" to "In one hundred and fifty metres.",
        "distance_in_250m" to "In two hundred and fifty metres.",
        "distance_in_400m" to "In four hundred metres.",
        "distance_in_600m" to "In six hundred metres.",
        "distance_in_700m" to "In seven hundred metres.",
        "distance_in_900m" to "In nine hundred metres.",
        "distance_in_1km" to "In one kilometre.",
        "distance_in_2km" to "In two kilometres.",
        "distance_in_3km" to "In three kilometres.",
        "distance_in_4km" to "In four kilometres.",
        "distance_in_5km" to "In five kilometres.",
        "distance_in_6km" to "In six kilometres.",
        "distance_in_7km" to "In seven kilometres.",
        "distance_in_8km" to "In eight kilometres.",
        "distance_in_9km" to "In nine kilometres.",
        "distance_in_10km" to "In ten kilometres.",
        "distance_in_15km" to "In fifteen kilometres.",
        "distance_in_20km" to "In twenty kilometres.",
        "distance_in_25km" to "In twenty-five kilometres.",
        "distance_in_30km" to "In thirty kilometres.",
        "distance_in_40km" to "In forty kilometres.",
        "distance_in_50km" to "In fifty kilometres.",
        "number_0" to "Zero.",
        "number_1" to "One.",
        "number_2" to "Two.",
        "number_3" to "Three.",
        "number_4" to "Four.",
        "number_5" to "Five.",
        "number_6" to "Six.",
        "number_7" to "Seven.",
        "number_8" to "Eight.",
        "number_9" to "Nine.",
        "number_10" to "Ten.",
        "number_11" to "Eleven.",
        "number_12" to "Twelve.",
        "number_13" to "Thirteen.",
        "number_14" to "Fourteen.",
        "number_15" to "Fifteen.",
        "number_16" to "Sixteen.",
        "number_17" to "Seventeen.",
        "number_18" to "Eighteen.",
        "number_19" to "Nineteen.",
        "number_20" to "Twenty.",
        "number_30" to "Thirty.",
        "number_40" to "Forty.",
        "number_50" to "Fifty.",
        "number_60" to "Sixty.",
        "number_70" to "Seventy.",
        "number_80" to "Eighty.",
        "number_90" to "Ninety.",
        "number_100" to "One hundred.",
        "word_point" to "Point.",
        "unit_metres" to "Metres.",
        "unit_kilometres" to "Kilometres.",
        "word_in" to "In.",
        "continue_for" to "Continue for.",
        "take_exit_number" to "Take exit.",
        "word_exit" to "Exit.",
        "letter_a" to "A.",
        "letter_b" to "B.",
        "letter_c" to "C.",
        "letter_d" to "D.",
        "take_exit" to "Take the exit.",
        "take_next_exit" to "Take the next exit.",
        "take_next_left" to "Take the next left.",
        "take_next_right" to "Take the next right.",
        "stay_main_road" to "Stay on the main road.",
        "continue_this_road" to "Continue on this road.",
        "continue_onto_expressway" to "Continue onto the expressway.",
        "fork_keep_left" to "Keep left at the fork.",
        "fork_keep_right" to "Keep right at the fork.",
        "lane_left" to "Take the left lane.",
        "lane_right" to "Take the right lane.",
        "lane_middle" to "Use the middle lane.",
        "follow_signs" to "Follow the signs.",
        "enter_roundabout" to "Enter the roundabout.",
        "roundabout_exit_7" to "At the roundabout, take the seventh exit.",
        "roundabout_exit_8" to "At the roundabout, take the eighth exit.",
        "roundabout_exit_9" to "At the roundabout, take the ninth exit.",
        "roundabout_exit_10" to "At the roundabout, take the tenth exit.",
        "roundabout_straight" to "Go straight through the roundabout.",
        "then_exit_left" to "Then take the exit on the left.",
        "then_exit_right" to "Then take the exit on the right.",
        "then_u_turn" to "Then make a U-turn when safe.",
        "destination_straight" to "Your destination is straight ahead.",
        "delivery_destination_reached" to "You have reached your delivery destination.",
        "continue_until_instruction" to "Continue straight until the next instruction.",
        "road_pie" to "Pan Island Expressway.",
        "road_bke" to "Bukit Timah Expressway.",
        "road_kje" to "Kranji Expressway.",
        "road_sle" to "Seletar Expressway.",
        "road_tpe" to "Tampines Expressway.",
        "road_cte" to "Central Expressway.",
        "road_ecp" to "East Coast Parkway.",
        "road_aye" to "Ayer Rajah Expressway.",
        "road_kpe" to "Kallang-Paya Lebar Expressway.",
        "road_mce" to "Marina Coastal Expressway.",
        "checkpoint_woodlands" to "Woodlands Checkpoint.",
        "checkpoint_tuas" to "Tuas Checkpoint.",
        "place_johor_bahru" to "Johor Bahru.",
        "place_singapore" to "Singapore.",
        "word_towards" to "Towards.",
        "word_onto" to "Onto.",
        "follow_woodlands" to "Follow the signs towards Woodlands Checkpoint.",
        "follow_tuas" to "Follow the signs towards Tuas Checkpoint.",
        "proceed_singapore" to "Proceed towards Singapore.",
        "proceed_johor_bahru" to "Proceed towards Johor Bahru."
    )
    fun transcript(clip: String): String? = directions[clip]
    fun supports(clip: String) = clip in plain
    private fun fragment(part: VoicePart, transcript: (String) -> String?): String? {
        val raw = when (part.segment) {
            PandaSegment.FULL -> plain[part.clip] ?: transcript(part.clip)
            PandaSegment.IN_500_METRES -> "In five hundred metres,"
            PandaSegment.IN_200_METRES -> "In two hundred metres,"
            PandaSegment.SHORT_U_TURN -> "U-turn"
            PandaSegment.ADVANCE_U_TURN -> "In two hundred metres, make a U-turn"
            PandaSegment.MAKE_U_TURN -> "Make a U-turn"
            PandaSegment.ARRIVAL_WORDS -> "You will arrive at your destination"
            PandaSegment.ORDINAL_EXIT -> transcript(part.clip)?.substringAfter(", ", "")?.takeIf { it.isNotBlank() }
            PandaSegment.MERGE_ONLY -> "Merge"
            PandaSegment.CONTINUE_ONLY -> "Continue straight"
        } ?: return null
        return when {
            part.clip.startsWith("letter_") -> raw.trimEnd('!', '.').uppercase(Locale.ROOT)
            part.clip.startsWith("distance_in_") -> raw.trimEnd('!', '.') + ","
            else -> raw.trimEnd('!', '.')
        }
    }

    fun sentence(phrase: VoicePhrase, transcript: (String) -> String?): String? {
        if(phrase.key.startsWith("lta-") && phrase.parts.singleOrNull()?.clip=="lta909")
            return phrase.parts.first().description.takeIf { it.isNotBlank() }
        var line = buildString {
            for ((i, part) in phrase.parts.withIndex()) {
                val text = fragment(part, transcript) ?: return null
                val newSentence = i == 0 || part.clip == "speed_limit_prefix"
                if (i > 0) append(if (newSentence) ". " else " ")
                append(when {
                    newSentence -> text.replaceFirstChar { it.uppercaseChar() }
                    part.clip.startsWith("letter_") -> text
                    else -> text.replaceFirstChar { it.lowercaseChar() }
                })
            }
        }.trim()
        if (line.isBlank()) return null
        phrase.road?.let { road ->
            val connector = when {
                road.towards -> "towards"
                line.endsWith("roundabout", ignoreCase = true) -> "towards"
                line.endsWith("straight", ignoreCase = true) -> "on"
                else -> "onto"
            }
            line += " $connector ${road.speech}"
        }
        return "$line."
    }
}
