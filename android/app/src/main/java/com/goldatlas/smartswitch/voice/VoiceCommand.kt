package com.goldatlas.smartswitch.voice

import com.goldatlas.smartswitch.data.Home
import com.goldatlas.smartswitch.data.Room
import com.goldatlas.smartswitch.data.Scene
import com.goldatlas.smartswitch.data.SwitchInfo
import java.util.Locale

/** What a spoken sentence asks for. */
sealed interface VoiceCommand {
    /** [room] is set when the command named a room rather than switches; [everything] when it named neither. */
    data class SetSwitches(
        val switches: List<SwitchInfo>,
        val on: Boolean,
        val room: Room? = null,
        val everything: Boolean = false,
    ) : VoiceCommand

    data class RunScene(val scene: Scene) : VoiceCommand

    /** Several switches fit equally well. */
    data class Ambiguous(val switches: List<SwitchInfo>, val on: Boolean) : VoiceCommand

    /** Neither "on" nor "off" was heard. */
    data object NoAction : VoiceCommand

    /** Nothing it could apply to was heard. */
    data object NoTarget : VoiceCommand
}

/**
 * Understands short commands such as "turn on the kitchen light", "switch everything off", "turn off the bedroom"
 * or a scene's name, in English, and the Persian words for on, off and all. Names are matched word by word, so a
 * switch or room may be named in any language the phone's speech recognition writes.
 */
object VoiceCommandParser {
    private val ON = setOf("on", "روشن")
    private val OFF = setOf("off", "خاموش")
    private val ALL = setOf("all", "every", "everything", "everywhere", "همه", "تمام", "همهٔ", "همه‌ی")
    private val HOME = setOf("home", "house", "خانه", "خونه")

    /** Never enough on their own to pick a switch. */
    private val FILLER = setOf(
        "turn", "switch", "put", "set", "please", "the", "a", "an", "my", "in", "at", "of", "to", "and", "can",
        "you", "could", "would", "now", "را", "رو", "کن", "لطفا", "در", "و", "رو", "بکن",
    ) + ON + OFF + ALL

    private val NUMBERS = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7",
        "eight" to "8", "nine" to "9", "ten" to "10",
    )

    fun parse(text: String, home: Home, nameOf: (SwitchInfo) -> String): VoiceCommand {
        val words = tokens(text)
        val heard = words.toSet()
        val action = words.firstOrNull { it in ON || it in OFF }?.let { it in ON }
        val all = heard.any { it in ALL }

        // A scene, unless asked to turn something off.
        if (action != false) {
            val scene = home.scenes
                .map { it to significant(tokens(it.name)) }
                .filter { (_, t) -> t.isNotEmpty() && heard.containsAll(t) }
                .maxByOrNull { (_, t) -> t.size }
            if (scene != null) return VoiceCommand.RunScene(scene.first)
        }
        if (action == null) return VoiceCommand.NoAction

        val switches = home.orderedSwitches.filter { !it.hidden }
        val room = home.rooms
            .map { it to significant(tokens(it.name)) }
            .filter { (_, t) -> t.isNotEmpty() && heard.containsAll(t) }
            .maxByOrNull { (_, t) -> t.size }
        val roomWords = room?.second.orEmpty()

        fun match(candidates: List<SwitchInfo>, ignore: Set<String>, fullOnly: Boolean = false): VoiceCommand? {
            val scored = candidates.map { s ->
                val t = significant(tokens(nameOf(s))) - ignore
                Triple(s, t, t.count { it in heard })
            }
            // "All the lights": every switch whose name has a word that was heard.
            if (all && !fullOnly) {
                val any = scored.filter { it.third > 0 }.map { it.first }
                if (any.isNotEmpty()) return VoiceCommand.SetSwitches(any, action)
            }
            val full = scored.filter { (_, t, n) -> t.isNotEmpty() && n == t.size }
            if (full.isNotEmpty()) {
                val best = full.maxOf { it.second.size }
                val chosen = full.filter { it.second.size == best }.map { it.first }
                return if (chosen.size == 1 || all) VoiceCommand.SetSwitches(chosen, action)
                else VoiceCommand.Ambiguous(chosen, action)
            }
            val partial = scored.filter { it.third > 0 }
            if (partial.isEmpty() || fullOnly) return null
            if (all || room != null) return VoiceCommand.SetSwitches(partial.map { it.first }, action)
            val best = partial.maxOf { it.third }
            val chosen = partial.filter { it.third == best }.map { it.first }
            return if (chosen.size == 1) VoiceCommand.SetSwitches(chosen, action)
            else VoiceCommand.Ambiguous(chosen, action)
        }

        if (room != null) {
            val inRoom = switches.filter { it.roomId == room.first.id }
            match(inRoom, roomWords)?.let { return it }
            // Named after the room, but not put in it.
            match(switches, emptySet(), fullOnly = true)?.let { if (it is VoiceCommand.SetSwitches) return it }
            if (inRoom.isNotEmpty()) return VoiceCommand.SetSwitches(inRoom, action, room = room.first)
        } else {
            match(switches, emptySet())?.let { return it }
        }
        if ((all || heard.any { it in HOME }) && switches.isNotEmpty()) {
            return VoiceCommand.SetSwitches(switches, action, everything = true)
        }
        return VoiceCommand.NoTarget
    }

    private fun significant(words: List<String>): Set<String> =
        words.filter { it !in FILLER }.toSet().ifEmpty { words.toSet() }

    /** Lower case words, digits in ASCII, simple plurals made singular. */
    fun tokens(text: String): List<String> {
        val cleaned = buildString {
            for (c in text.replace("‌", "").lowercase(Locale.ROOT)) {
                when {
                    c.isDigit() -> append(Character.getNumericValue(c).coerceAtLeast(0))
                    c.isLetter() -> append(c)
                    else -> append(' ')
                }
            }
        }
        return cleaned.split(' ').filter { it.isNotEmpty() }.map { word ->
            NUMBERS[word] ?: when {
                word.length > 3 && word.endsWith("ها") -> word.dropLast(2)
                word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
                else -> word
            }
        }
    }
}
