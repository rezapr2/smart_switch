package com.goldatlas.smartswitch.voice

import com.goldatlas.smartswitch.data.Home
import com.goldatlas.smartswitch.data.Room
import com.goldatlas.smartswitch.data.Scene
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.data.Controller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandTest {
    private val home = Home(
        controllers = listOf(Controller("c", "Home", "x", 6)),
        rooms = listOf(Room("k", "Kitchen"), Room("b", "Bedroom"), Room("l", "Living room")),
        switches = listOf(
            SwitchInfo("c", 1, "Kitchen light", roomId = "k"),
            SwitchInfo("c", 2, "Fan", roomId = "k"),
            SwitchInfo("c", 3, "Bedroom light", roomId = "b"),
            SwitchInfo("c", 4, "Air conditioner", roomId = "l"),
            SwitchInfo("c", 5, "", roomId = null),
            SwitchInfo("c", 6, "چراغ حیاط", roomId = null),
        ),
        scenes = listOf(Scene("s", "Night mood")),
    )

    private fun parse(text: String) = VoiceCommandParser.parse(text, home) { it.name.ifBlank { "Switch ${it.relay}" } }

    private fun relays(c: VoiceCommand) = (c as VoiceCommand.SetSwitches).switches.map { it.relay }

    @Test
    fun namedSwitch() {
        val c = parse("Turn on the kitchen light")
        assertEquals(listOf(1), relays(c))
        assertTrue((c as VoiceCommand.SetSwitches).on)
        assertEquals(listOf(4), relays(parse("switch the air conditioner off")))
        assertEquals(false, (parse("switch the air conditioner off") as VoiceCommand.SetSwitches).on)
    }

    @Test
    fun switchInARoom() {
        assertEquals(listOf(3), relays(parse("turn off the bedroom light")))
        assertEquals(listOf(2), relays(parse("kitchen fan on")))
    }

    @Test
    fun wholeRoom() {
        val c = parse("turn off the kitchen") as VoiceCommand.SetSwitches
        assertEquals(listOf(1, 2), c.switches.map { it.relay })
        assertEquals("k", c.room?.id)
    }

    @Test
    fun ambiguousAndAll() {
        assertTrue(parse("turn on the light") is VoiceCommand.Ambiguous)
        assertEquals(listOf(1, 3), relays(parse("turn on all the lights")))
        val everything = parse("turn everything off") as VoiceCommand.SetSwitches
        assertTrue(everything.everything)
        assertEquals(6, everything.switches.size)
    }

    @Test
    fun defaultNamesAndNumbers() {
        assertEquals(listOf(5), relays(parse("turn on switch 5")))
        assertEquals(listOf(5), relays(parse("turn on switch five")))
    }

    @Test
    fun scenes() {
        assertEquals("s", (parse("night mood") as VoiceCommand.RunScene).scene.id)
        assertEquals("s", (parse("turn on night mood") as VoiceCommand.RunScene).scene.id)
    }

    @Test
    fun persian() {
        assertEquals(listOf(6), relays(parse("چراغ حیاط رو روشن کن")))
        assertEquals(false, (parse("چراغ حیاط خاموش") as VoiceCommand.SetSwitches).on)
    }

    @Test
    fun notUnderstood() {
        assertEquals(VoiceCommand.NoAction, parse("kitchen light"))
        assertEquals(VoiceCommand.NoTarget, parse("turn on the garage"))
    }

    @Test
    fun firstOnOrOffWins() {
        assertEquals(false, (parse("turn off the light on the kitchen") as VoiceCommand.SetSwitches).on)
    }
}
