package com.izzyan.sgdeliveryplanner

import java.util.Locale

internal enum class NavigationVoice(val label:String) { ANDROID_ENGLISH("Android English (offline)") }
internal enum class VoicePriority(val rank:Int) { PREVIEW(0), CHARACTER(1), STATUS(2), CAMERA(3), ADVANCE(4), CRITICAL(5) }
internal data class VoicePart(val clip:String, val description:String, val segment:PandaSegment = PandaSegment.FULL)
internal data class VoicePhrase(val key:String,val priority:VoicePriority,val parts:List<VoicePart>,
                                val road:RoadTarget907? = null)
internal object PandaVoiceMapper {
    private fun norm(s:String?)=s.orEmpty().lowercase(Locale.ROOT).replace('_',' ').replace('-',' ').trim()
    private fun base(type:String?,modifier:String?,cue:NavigationPanelCue):String? {
        val t=norm(type);val m=norm(modifier)
        // Unknown types are not inferred from the straight-arrow default.
        // Use explicit panel metadata when the SDK omits the modifier.
        fun fromSign():String?=when(cue.sign){
            NavigationSign.TURN_LEFT->"turn_left";NavigationSign.TURN_RIGHT->"turn_right"
            NavigationSign.SLIGHT_LEFT->"slight_left";NavigationSign.SLIGHT_RIGHT->"slight_right"
            NavigationSign.SHARP_LEFT->"sharp_left";NavigationSign.SHARP_RIGHT->"sharp_right"
            NavigationSign.KEEP_LEFT->"keep_left";NavigationSign.FORK_LEFT->"fork_keep_left"
            NavigationSign.KEEP_RIGHT->"keep_right";NavigationSign.FORK_RIGHT->"fork_keep_right"
            NavigationSign.MERGE_LEFT->"merge_left"
            NavigationSign.RAMP_LEFT->"keep_left"
            NavigationSign.MERGE_RIGHT->"merge_right"
            NavigationSign.RAMP_RIGHT->"keep_right"
            NavigationSign.EXIT_LEFT->"exit_left";NavigationSign.EXIT_RIGHT->"exit_right"
            NavigationSign.UTURN->"u_turn"
            else->null
        }
        if(cue.sign == NavigationSign.UTURN) return "u_turn"
        if(t.isBlank()) return fromSign()
        if(t in setOf("on ramp","ramp","enter motorway","enter highway","slip road","sliproad")) return fromSign() ?: "merge"
        if(m.isBlank() && t in setOf("turn","continue","new name","end of road","notification")) return fromSign()
        if("roundabout" in t || "rotary" in t) return cue.roundaboutExit?.let { if(it in 1..10) "roundabout_exit_$it" else "roundabout" }
            ?: if(cue.roundaboutExit==null && t in setOf("roundabout","rotary","roundabout turn")) "roundabout" else null
        if(t in setOf("arrive","arrival")) return when(m){"left"->"destination_left";"right"->"destination_right";else->"arrived"}
        if("u turn" in m || m=="uturn" || "u turn" in t || t=="uturn") return "u_turn"
        if(t=="merge") return when(m){"left","slight left"->"merge_left";"right","slight right"->"merge_right";else->"merge"}
        if(t in setOf("off ramp","exit","exit ramp","motorway exit")) return when(cue.sign){
            NavigationSign.EXIT_LEFT->"exit_left";NavigationSign.EXIT_RIGHT->"exit_right";else->"take_exit"}
        if(t in setOf("keep","keep left","keep right","fork")) return when(cue.sign){
            NavigationSign.KEEP_LEFT->"keep_left";NavigationSign.FORK_LEFT->"fork_keep_left"
            NavigationSign.KEEP_RIGHT->"keep_right";NavigationSign.FORK_RIGHT->"fork_keep_right";else->null}
        if(t in setOf("turn","continue","new name","end of road","notification","depart")) return when(m){
            "left"->"turn_left";"right"->"turn_right";"slight left"->"slight_left";"slight right"->"slight_right"
            "sharp left"->"sharp_left";"sharp right"->"sharp_right";"straight"->"continue_straight"
            else->if(t=="depart" || t=="continue") "continue_straight" else null}
        return fromSign()
    }
    private val standalone = setOf(10,20,30,40,60,70,80,90,150,250,400,600,700,900,1000,2000,3000,4000,5000,6000,7000,8000,9000,10000,15000,20000,25000,30000,40000,50000)
    private fun numeric(n:Int):List<String> = when {
        n in 0..20 || n in setOf(30,40,50,60,70,80,90,100) -> listOf("number_$n")
        n in 21..99 -> numeric(n/10*10)+numeric(n%10)
        else -> emptyList()
    }
    /** Spoken distances are ALWAYS integer km or integer metres. The exact
     * route distance is never rounded or changed. No word_point or decimal
     * kilometre clips are constructed anywhere in navigation.
     */
    private fun distanceParts(m:Int):List<String> {
        if(m<=0) return emptyList()
        if(m>=1000) {
            if(m%1000!=0 || m>100_000) return emptyList()
            if(m in standalone) return listOf("distance_in_${m/1000}km")
            val integerKm=m/1000
            val numbers=numeric(integerKm)
            return if(numbers.isNotEmpty()) listOf("word_in")+numbers+listOf("unit_kilometres")
                else emptyList()
        }
        if(m in standalone) return listOf("distance_in_${m}m")
        // Original number_100 recording says "One hundred", NOT "hundred".
        // Combining "number_8"+"number_100" would wrongly speak
        // "Eight one hundred metres". Only use exact recordings.
        // Other hundred-metre marks are provided by combined direction clips
        // (e.g. turn_right_800m, exit_left_500m) or independent
        // distance_in_*m recordings already present in the original pack.
        if(m==100 || m==50) return emptyList()
        if(m in 200..900 && m%100==0) return emptyList()
        val numbers=numeric(m)
        return if(numbers.isNotEmpty() && m!=1) listOf("word_in")+numbers+listOf("unit_metres")
            else emptyList()
    }
    private fun full(base:String,m:Int):String? {
        val suffix=if(m>=1000 && m%1000==0) "${m/1000}km" else "${m}m"
        return when {
            base in setOf("turn_left","turn_right") && m in setOf(200,300,500,800,1000,2000)->"${base}_$suffix"
            base in setOf("exit_left","exit_right") && m in setOf(200,500,1000)->"${base}_$suffix"
            base in setOf("keep_left","keep_right","u_turn") && m==200->"${base}_200m"
            base=="continue_straight" && m in setOf(1000,2000)->"continue_$suffix"
            else->null
        }
    }
    private fun exitParts(value:String?):List<String> {
        val match=Regex("^([0-9]{1,3})([A-D]?)$").matchEntire(value.orEmpty())?:return emptyList()
        val num=match.groupValues[1].toIntOrNull()?:return emptyList()
        val nums=numeric(num);if(nums.isEmpty())return emptyList()
        return listOf("take_exit_number")+nums+match.groupValues[2].lowercase(Locale.ROOT).takeIf{it.isNotEmpty()}?.let{listOf("letter_$it")}.orEmpty()
    }
    private fun roadClip(road:String?):String? {
        val key=norm(road)
        return mapOf("pie" to "pie","pan island expressway" to "pie","bke" to "bke","bukit timah expressway" to "bke","kje" to "kje","kranji expressway" to "kje","sle" to "sle","seletar expressway" to "sle","tpe" to "tpe","tampines expressway" to "tpe","cte" to "cte","central expressway" to "cte","ecp" to "ecp","east coast parkway" to "ecp","aye" to "aye","ayer rajah expressway" to "aye","kpe" to "kpe","kallang paya lebar expressway" to "kpe","mce" to "mce","marina coastal expressway" to "mce")[key]?.let{"road_$it"}
    }
    fun composeAtDistance(type:String?,modifier:String?,instruction:String,road:String?,cue:NavigationPanelCue,metres:Int):List<String> {
        if(metres==100 || metres==50) return emptyList()
        val t=norm(type)
        val b=base(type,modifier,cue)
        val text=norm(instruction)
        if(b in setOf("arrived","destination_left","destination_right")) return if(metres==200)listOf("arrive_200m")else emptyList()
        val exit=if(t in setOf("off ramp","exit","exit ramp","motorway exit"))exitParts(cue.expresswayExit)else emptyList()
        val direction=if(exit.isNotEmpty())exit else listOfNotNull(b)
        val explicit=when {
            text.startsWith("follow the signs towards woodlands checkpoint")->"follow_woodlands"
            text.startsWith("follow the signs towards tuas checkpoint")->"follow_tuas"
            text.startsWith("proceed towards singapore")->"proceed_singapore"
            text.startsWith("proceed towards johor bahru")->"proceed_johor_bahru"
            text.startsWith("continue onto the expressway")->"continue_onto_expressway"
            text.startsWith("stay on the main road")->"stay_main_road"
            text.startsWith("take the next exit")->"take_next_exit"
            text.startsWith("take the next left")->"take_next_left"
            text.startsWith("take the next right")->"take_next_right"
            text.startsWith("enter the roundabout")->"enter_roundabout"
            text.startsWith("go straight through the roundabout")->"roundabout_straight"
            text in setOf("take the left lane","use the left lane")->"lane_left"
            text in setOf("take the right lane","use the right lane")->"lane_right"
            text=="use the middle lane"->"lane_middle"
            else->null
        }
        val command=if(explicit!=null)listOf(explicit)else direction
        if(command.isEmpty())return emptyList()
        val roadId=roadClip(road)
        val roadTail=if(roadId!=null && text.contains("onto") && b in setOf("turn_left","turn_right","keep_left","keep_right","fork_keep_left","fork_keep_right","continue_straight"))listOf("word_onto",roadId)else emptyList()
        if(metres<=0)return command+roadTail
        if(exit.isEmpty()&&explicit==null&&roadTail.isEmpty()&&b!=null)full(b,metres)?.let{return listOf(it)}
        val prefix=distanceParts(metres)
        if(prefix.isEmpty())return emptyList()
        return prefix+command+roadTail
    }
    // Full names have genuine Panda recordings. Abbreviations must be spelled out.
    fun recordedName(road: RoadTarget907): String? = road.label.takeIf { it.length > 3 }?.let(::roadClip)

    /** Keep the action first at 50 m. Road speech is attached to the same
     * phrase only when the caller supplies a verified outgoing route step. */
    fun guidance(type: String?, modifier: String?, text: String, cue: NavigationPanelCue,
                 stage: VoiceStage, target: RoadTarget907? = null): VoicePhrase? {
        val t = norm(type)
        val m = norm(modifier)
        fun part(id: String, segment: PandaSegment = PandaSegment.FULL) = VoicePart(id, text, segment)
        // Combined recordings have a pause after the distance. Only that
        // introduction is used as a prefix for maneuvers without a full clip.
        val prefix = when (stage) {
            VoiceStage.FIVE_KM -> listOf(part("distance_in_5km"))
            VoiceStage.TWO_KM -> listOf(part("distance_in_2km"))
            VoiceStage.ONE_KM -> listOf(part("distance_in_1km"))
            VoiceStage.FIVE_HUNDRED -> listOf(part("turn_left_500m", PandaSegment.IN_500_METRES))
            VoiceStage.ADVANCE -> listOf(part("turn_right_200m", PandaSegment.IN_200_METRES))
            VoiceStage.FINAL -> emptyList()
        }
        val id = when {
            t in setOf("slip road", "sliproad") && "left" in m -> "keep_left"
            t in setOf("slip road", "sliproad") && "right" in m -> "keep_right"
            else -> base(type, modifier, cue)
        }
        val road = target?.takeUnless { cue.sign == NavigationSign.ARRIVE || t in setOf("arrive","arrival") }
        val parts = when {
            cue.sign == NavigationSign.ARRIVE || t in setOf("arrive", "arrival") -> when (stage) {
                VoiceStage.ADVANCE -> listOf(part("arrive_200m"))
                VoiceStage.FINAL -> listOf(part("approaching_destination"))
                else -> prefix + part("arrive_200m", PandaSegment.ARRIVAL_WORDS)
            }
            "roundabout" in t || "rotary" in t ||
                cue.sign == NavigationSign.ROUNDABOUT || cue.sign == NavigationSign.ROUNDABOUT_EXIT -> {
                val leaving = t.startsWith("exit ") || t.endsWith(" exit")
                val number = cue.roundaboutExit
                val entry = if (leaving) emptyList() else listOf(part("enter_roundabout"))
                val exit = when {
                    number != null && number in 1..10 ->
                        listOf(part("roundabout_exit_$number", PandaSegment.ORDINAL_EXIT))
                    number != null && number in 11..99 ->
                        (listOf("take_exit_number") + numeric(number)).map { part(it) }
                    leaving -> listOf(part("take_exit"))
                    else -> emptyList()
                }
                if (road != null && !leaving && number != null && number in 1..10)
                    prefix + part("roundabout_exit_$number")
                else prefix + entry + exit
            }
            t in setOf("off ramp", "exit", "exit ramp", "motorway exit") ||
                cue.sign in setOf(NavigationSign.EXIT_LEFT, NavigationSign.EXIT_RIGHT) -> {
                val numbered = if (stage == VoiceStage.FINAL && road == null) emptyList() else exitParts(cue.expresswayExit)
                prefix + numbered.ifEmpty { listOf("take_exit") }.map { part(it) }
            }
            id == "u_turn" -> when (stage) {
                VoiceStage.ADVANCE -> listOf(part("u_turn_200m", PandaSegment.ADVANCE_U_TURN))
                VoiceStage.FINAL -> if (road == null) listOf(part("u_turn", PandaSegment.SHORT_U_TURN))
                    else listOf(part("u_turn_200m", PandaSegment.MAKE_U_TURN))
                else -> prefix + part("u_turn_200m", PandaSegment.MAKE_U_TURN)
            }
            // Use just the verb from these originals. Exclude the character
            // asides ("buddy", "nice and easy") between the verb and road.
            id == "merge" && road!=null -> prefix + part("merge_left",PandaSegment.MERGE_ONLY)
            id == "continue_straight" && road!=null -> prefix + part("continue_for",PandaSegment.CONTINUE_ONLY)
            id == "turn_right" || id == "turn_left" || id == "keep_left" || id == "keep_right" -> {
                // Reuse B904's exact combined left/right cues wherever present.
                val recording = if (stage == VoiceStage.FINAL) null else full(id, stage.metres)
                if (recording != null) listOf(part(recording)) else prefix + part(id)
            }
            else -> {
                val commands = if (id != null) listOf(id) else
                    composeAtDistance(type, modifier, text, null, cue, 0)
                if (commands.isEmpty()) return null
                prefix + commands.map { part(it) }
            }
        }
        return VoicePhrase("maneuver-${stage.metres}", stage.priority, parts, road)
    }
}

/** Sample windows in the pinned B904 24 kHz mono pack. Source files remain
 * intact. Distance prefixes stop in the pause before the direction. */
internal enum class PandaSegment(private val startMs: Int = 0, private val endMs: Int? = null) {
    FULL, IN_500_METRES(0, 1470), IN_200_METRES(0, 1400), SHORT_U_TURN(410, 1040),
    ADVANCE_U_TURN(0, 2440), MAKE_U_TURN(1405, 2440), ARRIVAL_WORDS(1360), ORDINAL_EXIT(1060),
    MERGE_ONLY(0,420), CONTINUE_ONLY(0,675);

    fun read(pcm: ByteArray): ByteArray {
        if (this == FULL) return pcm
        val bytesPerMs = PandaWav.SAMPLE_RATE * 2 / 1000
        val from = startMs * bytesPerMs
        val to = endMs?.times(bytesPerMs) ?: pcm.size
        require(from < to && to <= pcm.size)
        val result = pcm.copyOfRange(from, to)
        // Short ramps suppress clicks at voiced cuts without changing pitch.
        val samples = java.nio.ByteBuffer.wrap(result).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val fade = 12 * PandaWav.SAMPLE_RATE / 1000
        for (i in 0 until fade) {
            val j = samples.limit() - i - 1
            if (from > 0) samples.put(i, (samples[i] * i / fade).toShort())
            if (to < pcm.size) samples.put(j, (samples[j] * i / fade).toShort())
        }
        return result
    }
}
