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
