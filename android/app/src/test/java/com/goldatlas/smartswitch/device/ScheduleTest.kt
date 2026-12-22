package com.goldatlas.smartswitch.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleTest {
    @Test
    fun patternRoundTrips() {
        assertEquals("x1x0", RelayPattern.build(mapOf(2 to true, 4 to false)))
        assertEquals(mapOf(2 to true, 4 to false), RelayPattern.actions("x1x0xxxx"))
        assertEquals("", RelayPattern.build(emptyMap()))
        // The device sends unchanged relays as 'x', older ones may send anything else.
        assertEquals(mapOf(1 to true), RelayPattern.actions("1?-x"))
    }

    @Test
    fun dailyTimesAreHhmm() {
        val s = Schedule.daily(7, 5, mapOf(1 to true))
        assertEquals(705L, s.rt)
        assertEquals(Schedule.TYPE_TIME_OF_DAY, s.tp)
        assertEquals(1, s.rp)
        assertEquals(15L, Schedule.daily(0, 15, mapOf(1 to true)).rt)
    }

    @Test
    fun deviceTimeIsWallClockAsUtc() {
        val t = LocalDateTime.of(2027, 3, 5, 7, 4, 9)
        assertEquals(t, DeviceTime.toLocal(DeviceTime.fromLocal(t)))
        assertEquals(1804230249L, DeviceTime.fromLocal(t))
    }

    @Test
    fun timezoneOffsetIsMinutesEastOfUtc() {
        val winter = LocalDateTime.of(2027, 1, 15, 12, 0)
        val summer = LocalDateTime.of(2027, 7, 15, 12, 0)
        assertEquals(210, DeviceTime.timezoneOffsetMinutes(winter, ZoneId.of("Asia/Tehran")))
        assertEquals(-300, DeviceTime.timezoneOffsetMinutes(winter, ZoneId.of("America/New_York")))
        assertEquals(-240, DeviceTime.timezoneOffsetMinutes(summer, ZoneId.of("America/New_York")))
        assertEquals(0, DeviceTime.timezoneOffsetMinutes(winter, ZoneId.of("UTC")))
    }

    @Test
    fun clockIsSyncedWhenUnsetOrOff() {
        val phone = LocalDateTime.of(2027, 3, 5, 7, 4, 9)
        val device = DeviceTime.fromLocal(phone)
        assertTrue(DeviceTime.needsSync(timeValid = false, deviceTime = device, phoneTime = phone))
        assertFalse(DeviceTime.needsSync(timeValid = true, deviceTime = device, phoneTime = phone))
        assertFalse(DeviceTime.needsSync(timeValid = true, deviceTime = device + 20, phoneTime = phone))
        assertTrue(DeviceTime.needsSync(timeValid = true, deviceTime = device + 60, phoneTime = phone))
        assertTrue(DeviceTime.needsSync(timeValid = true, deviceTime = device - 60, phoneTime = phone))
    }

    @Test
    fun findsASwitchsOwnSchedules() {
        val all = listOf(
            Schedule(1, 1800, 2, 1, "xx1"),          // daily on, relay 3 only
            Schedule(2, 2300, 2, 1, "xx0"),          // daily off, relay 3 only
            Schedule(3, 5000, 1, 0, "xx0"),          // timer
            Schedule(4, 4000, 1, 0, "xx0"),          // sooner timer
            Schedule(5, 700, 2, 1, "111"),           // shared with others
            Schedule(6, 700, 2, 0, "xx1"),           // once, not daily
            Schedule(7, 700, 2, 1, "1"),             // another relay
        )
        val mine = SwitchSchedules.of(all, 3)
        assertEquals(1, mine.dailyOn?.id)
        assertEquals(2, mine.dailyOff?.id)
        assertEquals(4, mine.timer?.id)
        assertEquals(listOf(3, 5, 6), mine.others.map { it.id })

        val none = SwitchSchedules.of(all, 2)
        assertNull(none.dailyOn)
        assertNull(none.timer)
        assertEquals(listOf(5), none.others.map { it.id })
    }
}
