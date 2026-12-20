package com.izzyan.sgdeliveryplanner

import java.util.Locale

/** The road on the outgoing route step. "towards" identifies a sign destination,
 * never a claim that an unnamed ramp itself has that name. */
internal data class RoadTarget907(val label: String, val towards: Boolean = false) {
    val speech = RoadGuidance907.pronounce(label)
    val connector get() = if (towards) "word_towards" else "word_onto"
}

internal data class PanelRoads907(val current: String? = null, val target: RoadTarget907? = null)

internal object RoadGuidance907 {
    private val missing = Regex("""(?i)\bn/a\b""")
    private val translated = Regex("""\s*[(（][^()）]*[^\p{IsLatin}0-9\s.'’&\-()][^()）]*[)）]""")
    private val aliases = Regex("""[;；|/，,\n]+""")
    private val nonLatin = Regex("""[^\p{IsLatin}\p{M}0-9 '&’().\-]+""")
    private val letter = Regex("""\p{IsLatin}""")
    private val spaces = Regex("""[\s\p{Z}]+""")
    private val invalid = Regex("""(?i)^(?:unknown|unnamed|unidentified|unmapped|no name|none|null|undefined|n/a|unavailable)(?: (?:road|street|rd|route|way))?$|^(?:road|street|exit|ramp|service road|motorway|link|unnamed road \d+)$""")
    private val imperative = Regex("""(?i)^(?:turn|bear|keep|take|continue|merge|enter|make|exit \d|drive|head|your destination|at the roundabout|go straight|proceed)\b""")
    private val englishRoad = Regex("""(?i)\b(?:road|rd|street|st|drive|dr|avenue|ave|expressway|expwy|motorway|highway|hwy|lane|way|parkway|crescent|cres|boulevard|blvd|central|link|walk|place|close|terrace|north|south|east|west|junction)\b""")
    private val after = Regex("""(?i)\b(onto|towards?|to take|to stay on|to continue on)\s+(.+)$""")
    private val end = Regex("""(?i)\s+(?:towards?|then|and (?:then|take|turn|continue)|for \d|at the|on the (?:left|right))\b|[.!?]\s+(?=then|turn|continue|head|make|keep|bear|drive|take)""")
    private val codes = setOf("PIE","CTE","KPE","TPE","BKE","AYE","SLE","ECP","KJE","MCE")

    // Keep a whole Latin-script name, including local proper names. Never join
    // leftover fragments of a translated alias or keep its detached numbers.
    fun english(raw: String?): String? {
        if (raw.isNullOrBlank() || raw.length > 2048) return null
        val names = raw.replace(missing,"").split(aliases).mapNotNull { part ->
            val clean = spaces.replace(part, " ").trim().trim('.',':',' ','–','-','·')
                .replace(translated, "")
                .trim().trimEnd('.')
            // Some providers put the translated script immediately after the name.
            val label = nonLatin.find(clean)?.let { other ->
                if (other.range.first == 0 || other.value.any { !it.isLetter() && it.category != CharCategory.NON_SPACING_MARK }) ""
                else clean.take(other.range.first).trimEnd(' ','.','(','-')
            } ?: clean
            label.takeIf { it.length in 2..128 && letter.containsMatchIn(it) &&
                !invalid.matches(it) && !imperative.containsMatchIn(it) }
        }
        if (names.size < 2) return names.firstOrNull()
        return names.firstOrNull { englishRoad.containsMatchIn(it) || it.uppercase(Locale.ROOT) in codes }
            ?: names.firstOrNull()
    }

    fun fromInstruction(instruction: String?): RoadTarget907? {
        val match = after.find(instruction.orEmpty()) ?: return null
        val value = match.groupValues[2].split(end, limit=2).first()
        val target = english(value) ?: return null
        return RoadTarget907(target,match.groupValues[1].startsWith("toward",true))
    }

    private fun kind(value: String?) = value.orEmpty().lowercase(Locale.ROOT).replace('_',' ').replace('-',' ')

    /** Resolve once per route. Only a paired roundabout exit may supply a
     * different step's road. Never borrow the next ordinary junction. */
    fun resolve(steps: List<RouteSignMetadata>, i: Int): RoadTarget907? {
        val s=steps.getOrNull(i) ?: return null
        val type=kind(s.type)
        if (i == 0 || type in setOf("arrive","arrival")) return null
        val next=steps.getOrNull(i+1)
        val round=type in setOf("roundabout","rotary")
        if (round && next != null && kind(next.type) in setOf("exit roundabout","exit rotary","roundabout exit","rotary exit")) {
            return resolve(steps,i+1) ?: fromInstruction(s.instruction)
        }
        val exit=type in setOf("off ramp","exit","exit ramp","motorway exit")
        val named=s.roadName
        val explicit=fromInstruction(s.instruction)
        if (exit) {
            val destination=explicit?.takeIf { it.towards }?.label ?: s.destinationName ?: named
            if (destination!=null) return RoadTarget907(destination,true)
        }
        if (round && explicit != null && !explicit.towards) return explicit
        if (named!=null) return RoadTarget907(named)
        return explicit ?: s.destinationName?.takeIf { type in setOf("on ramp","fork","ramp","slip road","merge") }
            ?.let { RoadTarget907(it,true) }
    }

    fun panel(steps:List<RouteSignMetadata>, targets:List<RoadTarget907?>, current:Int, upcoming:Int,
              currentStreet:String?, nextStreet:String?, instruction:String, cue:NavigationPanelCue): PanelRoads907 {
        val currentName = steps.getOrNull(current)?.roadName ?: english(currentStreet)
        val target = if (upcoming <= current || cue.sign == NavigationSign.ARRIVE) null
            else targets.getOrNull(upcoming) ?: english(nextStreet)?.let { RoadTarget907(it) }
                ?: fromInstruction(instruction)
        return PanelRoads907(currentName,target)
    }

    fun label(cue: NavigationPanelCue, arrived: Boolean, offRoute: Boolean,
              instruction: String, target: RoadTarget907?): String {
        if (arrived) return "Destination reached"
        if (offRoute) return "Recalculating route…"
        if (cue.sign == NavigationSign.ARRIVE) return "Approaching destination"
        if (target!=null) return target.label
        if (instruction == "Waiting for GPS…" || instruction == "Recalculating route…") return instruction
        return when (cue.sign) {
            NavigationSign.TURN_LEFT -> "Turn left"
            NavigationSign.TURN_RIGHT -> "Turn right"
            NavigationSign.SLIGHT_LEFT -> "Bear left"
            NavigationSign.SLIGHT_RIGHT -> "Bear right"
            NavigationSign.SHARP_LEFT -> "Make a sharp left turn"
            NavigationSign.SHARP_RIGHT -> "Make a sharp right turn"
            NavigationSign.UTURN -> "Make a U-turn"
            NavigationSign.KEEP_LEFT, NavigationSign.FORK_LEFT, NavigationSign.RAMP_LEFT -> "Keep left"
            NavigationSign.KEEP_RIGHT, NavigationSign.FORK_RIGHT, NavigationSign.RAMP_RIGHT -> "Keep right"
            NavigationSign.EXIT_LEFT, NavigationSign.EXIT_RIGHT -> "Take the exit"
            NavigationSign.MERGE_LEFT -> "Merge left"
            NavigationSign.MERGE_RIGHT -> "Merge right"
            NavigationSign.ROUNDABOUT -> "Enter the roundabout"
            NavigationSign.ROUNDABOUT_EXIT -> "Exit the roundabout"
            NavigationSign.ARRIVE -> "Approaching destination"
            NavigationSign.STRAIGHT -> if (cue.expresswayExit!=null) "Take the exit" else "Continue on the route"
        }
    }

    private val words = mapOf("rd" to "Road", "st" to "Street", "ave" to "Avenue", "dr" to "Drive",
        "cres" to "Crescent", "hwy" to "Highway", "expwy" to "Expressway", "blvd" to "Boulevard",
        "jln" to "Jalan", "lor" to "Lorong")
    private val belowTwenty = "Zero One Two Three Four Five Six Seven Eight Nine Ten Eleven Twelve Thirteen Fourteen Fifteen Sixteen Seventeen Eighteen Nineteen".split(" ")
    private val tens = "Zero Ten Twenty Thirty Forty Fifty Sixty Seventy Eighty Ninety".split(" ")
    private fun number(n:Int):String = when {
        n < 20 -> belowTwenty[n]
        n < 100 -> tens[n/10] + if(n%10==0) "" else " "+number(n%10)
        else -> number(n/100)+" Hundred"+if(n%100==0) "" else " "+number(n%100)
    }
    private val numeric = Regex("""(\d{1,3})([A-Za-z]?)""")
    private val suffix = Regex("""(?i)(?:\d{1,3}[a-z]?|north|south|east|west|[NSEW]|extension|ext)""")
    fun pronounce(label:String):String {
        val tokens=label.split(' ')
        return tokens.mapIndexed { index, raw ->
            val token=raw.trim('(',')','.')
            val key=token.lowercase(Locale.ROOT)
            val value=numeric.matchEntire(token)
            when {
                token.uppercase(Locale.ROOT) in codes -> token.uppercase(Locale.ROOT).toList().joinToString(" ")
                value!=null -> {
                    val digits=value.groupValues[1]
                    val spoken=if(digits.length>1 && digits.startsWith('0')) digits.map { number(it.digitToInt()) }.joinToString(" ")
                        else number(digits.toInt())
                    (spoken+" "+value.groupValues[2].uppercase(Locale.ROOT)).trim()
                }
                key in setOf("jln","lor") && index<tokens.lastIndex -> words.getValue(key)
                index>0 && key in words && (index==tokens.lastIndex ||
                    suffix.matches(tokens.getOrNull(index+1).orEmpty())) -> words.getValue(key)
                else -> token
            }
        }.joinToString(" ")
    }
}
