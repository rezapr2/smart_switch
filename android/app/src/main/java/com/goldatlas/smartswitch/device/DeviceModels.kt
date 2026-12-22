package com.goldatlas.smartswitch.device

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

/** The reply to `/command?action=get_status`. Fields missing from older firmware take these defaults. */
@Serializable
data class DeviceStatus(
    /** One character per relay, from relay 1: `1` on, `0` off. */
    val relays: String = "",
    val count: Int = relays.length,
    /** Seconds until relay 8 switches itself off, or 0. */
    @SerialName("auto_off") val autoOff: Long = 0,
    /** The device clock: local wall-clock time, counted as if it were UTC (see [DeviceTime]). */
    val time: Long = 0,
    @SerialName("time_valid") val timeValid: Boolean = false,
    /** Whether the device is connected to the home Wi-Fi. */
    val wifi: Boolean = false,
    val ip: String = "",
    /** Tells controllers apart wherever they are on the network. Null from older firmware. */
    @SerialName("chip_id") val chipId: Long? = null,
    val heap: Long = 0,
    @SerialName("heap_low") val heapLow: Long = 0,
    val uptime: Long = 0,
    @SerialName("restart_reason") val restartReason: String = "",
    val restarts: Int = 0,
    val crashes: Int = 0,
    @SerialName("last_crash") val lastCrash: String? = null,
    @SerialName("storage_ok") val storageOk: Boolean = true,
) {
    /** [relay] counts from 1. */
    fun isOn(relay: Int): Boolean = relays.getOrNull(relay - 1) == '1'
}

/** A schedule as stored by the device (`/db`). */
@Serializable
data class Schedule(
    val id: Int = 0,
    /** For [TYPE_ONCE_AT], device time ([DeviceTime]); for [TYPE_TIME_OF_DAY], hour × 100 + minute. */
    val rt: Long,
    val tp: Int,
    /** For [TYPE_TIME_OF_DAY]: 1 every day, 0 once. */
    val rp: Int = 0,
    /** One character per relay: `1` on, `0` off, anything else unchanged. */
    val rl: String,
) {
    val actions: Map<Int, Boolean> get() = RelayPattern.actions(rl)

    val isDaily: Boolean get() = tp == TYPE_TIME_OF_DAY && rp == 1

    companion object {
        const val TYPE_ONCE_AT = 1
        const val TYPE_TIME_OF_DAY = 2

        fun daily(hour: Int, minute: Int, actions: Map<Int, Boolean>, id: Int = 0) =
            Schedule(id, DeviceTime.hhmm(hour, minute), TYPE_TIME_OF_DAY, 1, RelayPattern.build(actions))

        fun onceAtTimeOfDay(hour: Int, minute: Int, actions: Map<Int, Boolean>, id: Int = 0) =
            Schedule(id, DeviceTime.hhmm(hour, minute), TYPE_TIME_OF_DAY, 0, RelayPattern.build(actions))

        fun onceAt(time: LocalDateTime, actions: Map<Int, Boolean>, id: Int = 0) =
            Schedule(id, DeviceTime.fromLocal(time), TYPE_ONCE_AT, 0, RelayPattern.build(actions))
    }
}

/** The `rl` field: what a schedule does to each relay. */
object RelayPattern {
    /** Relay number (from 1) to on/off, for the relays the pattern changes. */
    fun actions(rl: String): Map<Int, Boolean> = buildMap {
        rl.forEachIndexed { i, c ->
            when (c) {
                '1' -> put(i + 1, true)
                '0' -> put(i + 1, false)
            }
        }
    }

    /** Only as long as the last relay it changes: the device leaves the relays after it unchanged. */
    fun build(actions: Map<Int, Boolean>): String {
        val last = actions.keys.maxOrNull() ?: return ""
        require(actions.keys.all { it >= 1 }) { "Relays count from 1" }
        return String(CharArray(last) { i -> actions[i + 1]?.let { if (it) '1' else '0' } ?: 'x' })
    }
}

/**
 * The device clock has no time zone: it is set to local wall-clock time, and reports it as a Unix time as if that
 * were UTC. These convert between it and the phone's local time.
 */
object DeviceTime {
    /** How far the device clock may be from the phone's before the app sets it again. */
    const val SYNC_TOLERANCE_SECONDS = 30L

    fun fromLocal(time: LocalDateTime): Long = time.toEpochSecond(ZoneOffset.UTC)

    fun toLocal(deviceTime: Long): LocalDateTime = LocalDateTime.ofEpochSecond(deviceTime, 0, ZoneOffset.UTC)

    /** Minutes east of UTC at [time] in [zone], sent to the device so its NTP sync gives local time. */
    fun timezoneOffsetMinutes(time: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Int =
        zone.rules.getOffset(time).totalSeconds / 60

    /** Whether the device clock should be set from the phone: not set, or off by more than [toleranceSeconds]. */
    fun needsSync(
        timeValid: Boolean,
        deviceTime: Long,
        phoneTime: LocalDateTime,
        toleranceSeconds: Long = SYNC_TOLERANCE_SECONDS,
    ): Boolean = !timeValid || abs(deviceTime - fromLocal(phoneTime)) >= toleranceSeconds

    fun hhmm(hour: Int, minute: Int): Long = hour * 100L + minute

    fun hour(hhmm: Long): Int = (hhmm / 100).toInt()

    fun minute(hhmm: Long): Int = (hhmm % 100).toInt()
}

/** The schedules that belong to one switch's own controls, among all of its controller's schedules. */
data class SwitchSchedules(
    /** Every day, switches only this relay on. */
    val dailyOn: Schedule?,
    /** Every day, switches only this relay off. */
    val dailyOff: Schedule?,
    /** Once, at a device time, switches only this relay off: the off-timer. The soonest, if there are several. */
    val timer: Schedule?,
    /** Other schedules that change this relay. */
    val others: List<Schedule>,
) {
    companion object {
        fun of(schedules: List<Schedule>, relay: Int): SwitchSchedules {
            val mine = schedules.filter { relay in it.actions }
            fun only(s: Schedule, on: Boolean) = s.actions == mapOf(relay to on)
            val dailyOn = mine.firstOrNull { it.isDaily && only(it, true) }
            val dailyOff = mine.firstOrNull { it.isDaily && only(it, false) }
            val timer = mine.filter { it.tp == Schedule.TYPE_ONCE_AT && only(it, false) }.minByOrNull { it.rt }
            val own = listOfNotNull(dailyOn, dailyOff, timer).map { it.id }.toSet()
            return SwitchSchedules(dailyOn, dailyOff, timer, mine.filter { it.id !in own })
        }
    }
}
