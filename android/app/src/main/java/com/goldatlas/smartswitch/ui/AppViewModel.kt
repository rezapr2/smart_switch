package com.goldatlas.smartswitch.ui

import android.app.Application
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Controller
import com.goldatlas.smartswitch.data.Home
import com.goldatlas.smartswitch.data.HomeStore
import com.goldatlas.smartswitch.data.Room
import com.goldatlas.smartswitch.data.Scene
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.data.SwitchKey
import com.goldatlas.smartswitch.device.DeviceClient
import com.goldatlas.smartswitch.device.DeviceException
import com.goldatlas.smartswitch.device.DeviceStatus
import com.goldatlas.smartswitch.device.DeviceTime
import com.goldatlas.smartswitch.device.Endpoint
import com.goldatlas.smartswitch.device.LanNetwork
import com.goldatlas.smartswitch.device.ProbeResult
import com.goldatlas.smartswitch.device.RelayPattern
import com.goldatlas.smartswitch.device.Schedule
import com.goldatlas.smartswitch.device.SwitchSchedules
import com.goldatlas.smartswitch.device.findControllers
import com.goldatlas.smartswitch.device.scanForControllers
import com.goldatlas.smartswitch.voice.VoiceCommand
import com.goldatlas.smartswitch.voice.VoiceCommandParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What is known of a controller right now. */
data class Live(
    val status: DeviceStatus? = null,
    /** [SystemClock.elapsedRealtime] when [status] arrived. */
    val statusAt: Long = 0,
    /** Why the last status request failed; null if it worked. */
    val error: DeviceException.Reason? = null,
    val schedules: List<Schedule>? = null,
    val scheduleLimit: Int? = null,
    val schedulesError: DeviceException.Reason? = null,
    /** Being looked for on the Wi-Fi network, as it no longer answers at its address. */
    val searching: Boolean = false,
) {
    val online: Boolean get() = status != null && error == null

    /** The device clock now, estimated from the last status. */
    fun deviceTime(now: Long = SystemClock.elapsedRealtime()): Long? =
        status?.takeIf { it.timeValid }?.let { it.time + (now - statusAt) / 1000 }
}

data class AppState(
    val loaded: Boolean = false,
    val home: Home = Home(),
    val live: Map<String, Live> = emptyMap(),
    val pending: Map<SwitchKey, Boolean> = emptyMap(),
) {
    fun isOn(key: SwitchKey): Boolean = pending[key] ?: live[key.controllerId]?.status?.isOn(key.relay) ?: false

    fun isOnline(controllerId: String): Boolean = live[controllerId]?.online == true

    /** Not yet heard from since the app started. */
    fun isConnecting(controllerId: String): Boolean = live[controllerId] == null
}

/** A message for the snackbar. */
data class UiMessage(@param:StringRes val text: Int, val args: List<Any> = emptyList())

data class ScanState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val found: List<ProbeResult> = emptyList(),
)

sealed interface ConnectResult {
    data object Saved : ConnectResult
    data class Failed(val reason: DeviceException.Reason) : ConnectResult
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = HomeStore(application.filesDir)
    private val lan = LanNetwork(application)
    private val client = DeviceClient(lan)

    private val home = MutableStateFlow(Home())
    private val loaded = MutableStateFlow(false)
    private val live = MutableStateFlow<Map<String, Live>>(emptyMap())
    private val pending = MutableStateFlow<Map<SwitchKey, Boolean>>(emptyMap())
    private var secrets: Map<String, String> = emptyMap()

    val state: StateFlow<AppState> = combine(loaded, home, live, pending) { l, h, v, p -> AppState(l, h, v, p) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppState())

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private val scanState = MutableStateFlow(ScanState())
    val scan: StateFlow<ScanState> = scanState
    private var scanJob: Job? = null

    /** One request at a time per controller: it is a small device, and commands must keep their order. */
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val saves = Channel<Unit>(Channel.CONFLATED)
    private var pollJob: Job? = null

    init {
        viewModelScope.launch {
            val (savedHome, savedSecrets) = store.load()
            home.value = savedHome
            secrets = savedSecrets
            loaded.value = true
            for (request in saves) store.save(home.value)
        }
    }

    // ---- Status ----

    /** Polls the controllers while the app is on screen. */
    fun setActive(active: Boolean) {
        pollJob?.cancel()
        if (active) {
            searchAt = 0
            searchWait = SEARCH_FIRST_WAIT_MS
        }
        pollJob = if (!active) null else viewModelScope.launch {
            while (isActive) {
                refreshAll()
                searchForLost()
                delay(POLL_MS)
            }
        }
    }

    suspend fun refreshAll() {
        home.value.controllers.map { c -> viewModelScope.launch { refreshStatus(c.id) } }.joinAll()
    }

    private suspend fun refreshStatus(controllerId: String) {
        try {
            val status = onController(controllerId) { client.status(it) }
            val localNow = LocalDateTime.now()
            val statusAt = SystemClock.elapsedRealtime()
            setLive(controllerId) { it.copy(status = status, statusAt = statusAt, error = null) }
            val controller = home.value.controller(controllerId)
            if (controller != null && status.count > 0 && status.count != controller.relayCount) {
                updateHome { it.withRelayCount(controllerId, status.count) }
            }
            if (controller != null && controller.chipId == null && status.chipId != null) {
                updateHome { it.withChipId(controllerId, status.chipId) }
            }
            if (DeviceTime.needsSync(status.timeValid, status.time, localNow)) {
                try {
                    onController(controllerId) { client.setClock(it, localNow) }
                    // Show the corrected clock at once instead of waiting for the next poll.
                    setLive(controllerId) { l ->
                        l.copy(
                            status = l.status?.copy(time = DeviceTime.fromLocal(localNow), timeValid = true),
                            statusAt = statusAt,
                        )
                    }
                } catch (_: DeviceException) {
                    // Transient failure: the next poll tries again.
                }
            }
        } catch (e: DeviceException) {
            setLive(controllerId) { it.copy(error = e.reason) }
        }
    }

    // ---- Switching ----

    fun setSwitch(key: SwitchKey, on: Boolean) = setSwitches(listOf(key), on)

    fun setSwitches(keys: Collection<SwitchKey>, on: Boolean) = apply(keys.associateWith { on })

    fun runScene(scene: Scene) = apply(scene.actions.associate { it.key to it.on })

    fun runVoice(command: VoiceCommand) {
        when (command) {
            is VoiceCommand.SetSwitches -> setSwitches(command.switches.map { it.key }, command.on)
            is VoiceCommand.RunScene -> runScene(command.scene)
            else -> Unit
        }
    }

    fun parseVoice(text: String): VoiceCommand = VoiceCommandParser.parse(text, home.value, ::switchName)

    /** Shows the change at once, and takes it back if the controller refuses it. */
    private fun apply(changes: Map<SwitchKey, Boolean>) {
        if (changes.isEmpty()) return
        pending.update { it + changes }
        changes.entries.groupBy({ it.key.controllerId }, { it.key.relay to it.value }).forEach { (cid, relays) ->
            viewModelScope.launch {
                val done = mutableMapOf<Int, Boolean>()
                try {
                    onController(cid) { endpoint ->
                        val count = home.value.controller(cid)?.relayCount ?: 0
                        val values = relays.map { it.second }.toSet()
                        if (count > 0 && relays.size == count && values.size == 1) {
                            client.setAll(endpoint, values.first())
                            done.putAll(relays)
                        } else {
                            for ((relay, on) in relays) {
                                client.setRelay(endpoint, relay, on)
                                done[relay] = on
                            }
                        }
                    }
                } catch (e: DeviceException) {
                    send(reasonMessage(e.reason))
                } finally {
                    setLive(cid) { l ->
                        val s = l.status ?: return@setLive l
                        val patched = s.relays.toCharArray()
                        done.forEach { (relay, on) -> if (relay <= patched.size) patched[relay - 1] = if (on) '1' else '0' }
                        l.copy(status = s.copy(relays = String(patched)))
                    }
                    pending.update { p -> p - relays.map { SwitchKey(cid, it.first) }.toSet() }
                }
                refreshStatus(cid)
            }
        }
    }

    // ---- Schedules ----

    fun loadSchedules(controllerId: String) {
        viewModelScope.launch { fetchSchedules(controllerId) }
    }

    private suspend fun fetchSchedules(controllerId: String) {
        try {
            val (list, limit) = onController(controllerId) { e ->
                client.schedules(e) to (live.value[controllerId]?.scheduleLimit ?: client.scheduleLimit(e))
            }
            setLive(controllerId) { it.copy(schedules = list, scheduleLimit = limit, schedulesError = null) }
        } catch (e: DeviceException) {
            setLive(controllerId) { it.copy(schedulesError = e.reason) }
        }
    }

    /** Adds the schedule, or replaces the one with its id. Calls [onDone] with whether it worked. */
    fun saveSchedule(controllerId: String, schedule: Schedule, onDone: (Boolean) -> Unit = {}) =
        changeSchedules(controllerId, onDone) { e ->
            if (schedule.id == 0) client.addSchedule(e, schedule) else client.updateSchedule(e, schedule)
        }

    fun deleteSchedule(controllerId: String, id: Int, onDone: (Boolean) -> Unit = {}) =
        changeSchedules(controllerId, onDone) { e -> client.deleteSchedule(e, id) }

    private fun changeSchedules(
        controllerId: String,
        onDone: (Boolean) -> Unit,
        change: suspend (Endpoint) -> Unit,
    ) {
        viewModelScope.launch {
            val ok = try {
                onController(controllerId) { change(it) }
                true
            } catch (e: DeviceException) {
                send(reasonMessage(e.reason))
                false
            }
            onDone(ok)
            // The device saves changes a moment after accepting them.
            delay(SCHEDULE_SETTLE_MS)
            fetchSchedules(controllerId)
        }
    }

    /** Keeps the switch on, and has the controller switch it off after [minutes]. */
    fun startTimer(key: SwitchKey, minutes: Int) {
        val l = live.value[key.controllerId]
        val now = l?.deviceTime()
        if (l == null || now == null) {
            send(UiMessage(R.string.message_clock_not_set))
            return
        }
        val existing = l.schedules?.let { SwitchSchedules.of(it, key.relay).timer }
        if (!state.value.isOn(key)) setSwitch(key, true)
        val schedule = Schedule(
            id = existing?.id ?: 0,
            rt = now + minutes * 60L,
            tp = Schedule.TYPE_ONCE_AT,
            rl = RelayPattern.build(mapOf(key.relay to false)),
        )
        saveSchedule(key.controllerId, schedule)
    }

    /** Turns the daily on and off times of a switch on (with these times) or off. */
    fun setDailySchedule(key: SwitchKey, enabled: Boolean, onAt: Pair<Int, Int>, offAt: Pair<Int, Int>) {
        val mine = live.value[key.controllerId]?.schedules?.let { SwitchSchedules.of(it, key.relay) } ?: return
        viewModelScope.launch {
            try {
                onController(key.controllerId) { e ->
                    if (enabled) {
                        if (mine.dailyOn == null) client.addSchedule(e, Schedule.daily(onAt.first, onAt.second, mapOf(key.relay to true)))
                        if (mine.dailyOff == null) client.addSchedule(e, Schedule.daily(offAt.first, offAt.second, mapOf(key.relay to false)))
                    } else {
                        listOfNotNull(mine.dailyOn, mine.dailyOff).forEach { client.deleteSchedule(e, it.id) }
                    }
                }
            } catch (e: DeviceException) {
                send(reasonMessage(e.reason))
            }
            delay(SCHEDULE_SETTLE_MS)
            fetchSchedules(key.controllerId)
        }
    }

    /** Sets when a switch goes [on] or off every day. */
    fun setDailyTime(key: SwitchKey, on: Boolean, hour: Int, minute: Int) {
        val mine = live.value[key.controllerId]?.schedules?.let { SwitchSchedules.of(it, key.relay) } ?: return
        val existing = if (on) mine.dailyOn else mine.dailyOff
        saveSchedule(key.controllerId, Schedule.daily(hour, minute, mapOf(key.relay to on), id = existing?.id ?: 0))
    }

    fun syncClock(controllerId: String) {
        viewModelScope.launch {
            val localNow = LocalDateTime.now()
            try {
                onController(controllerId) { client.setClock(it, localNow) }
                setLive(controllerId) { l ->
                    l.copy(
                        status = l.status?.copy(time = DeviceTime.fromLocal(localNow), timeValid = true),
                        statusAt = SystemClock.elapsedRealtime(),
                    )
                }
                send(UiMessage(R.string.message_clock_set))
            } catch (e: DeviceException) {
                send(reasonMessage(e.reason))
            }
            delay(SCHEDULE_SETTLE_MS)
            refreshStatus(controllerId)
        }
    }

    // ---- The home ----

    fun setUserName(name: String) = updateHome { it.copy(userName = name.take(40)) }

    fun updateSwitch(info: SwitchInfo) = updateHome { h ->
        h.copy(switches = h.switches.map { if (it.key == info.key) info else it })
    }

    fun addRoom(name: String): String {
        val id = UUID.randomUUID().toString()
        updateHome { it.copy(rooms = it.rooms + Room(id, name.trim())) }
        return id
    }

    fun renameRoom(id: String, name: String) = updateHome { h ->
        h.copy(rooms = h.rooms.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun deleteRoom(id: String) = updateHome { it.withoutRoom(id) }

    fun saveScene(scene: Scene) = updateHome { h ->
        if (scene.id.isEmpty()) h.copy(scenes = h.scenes + scene.copy(id = UUID.randomUUID().toString()))
        else h.copy(scenes = h.scenes.map { if (it.id == scene.id) scene else it })
    }

    fun deleteScene(id: String) = updateHome { h -> h.copy(scenes = h.scenes.filter { it.id != id }) }

    fun accessKey(controllerId: String): String = secrets[controllerId].orEmpty()

    /**
     * Adds a controller, or changes one ([id] set). Unless [check] is false, only once it has answered with this
     * address and password.
     */
    suspend fun saveController(id: String?, name: String, address: String, key: String, check: Boolean): ConnectResult {
        val status = if (!check) null else try {
            client.status(Endpoint(address.trim(), key))
        } catch (e: DeviceException) {
            return ConnectResult.Failed(e.reason)
        }
        val controllerId = id ?: UUID.randomUUID().toString()
        secrets = secrets + (controllerId to key)
        store.saveSecrets(secrets)
        updateHome { h ->
            val existing = h.controller(controllerId)
            val chipId = when {
                status != null -> status.chipId
                existing?.address == address.trim() -> existing.chipId
                else -> null  // another address may be another controller: learnt when it answers
            }
            val controller = Controller(controllerId, name.trim(), address.trim(), existing?.relayCount ?: 0, chipId)
            val updated = if (existing == null) h.copy(controllers = h.controllers + controller)
            else h.copy(controllers = h.controllers.map { if (it.id == controllerId) controller else it })
            val count = status?.count ?: controller.relayCount.takeIf { it > 0 } ?: 0
            if (count > 0) updated.withRelayCount(controllerId, count) else updated
        }
        if (status != null) {
            setLive(controllerId) { it.copy(status = status, statusAt = SystemClock.elapsedRealtime(), error = null) }
            if (DeviceTime.needsSync(status.timeValid, status.time, LocalDateTime.now())) {
                viewModelScope.launch { refreshStatus(controllerId) }
            }
        } else {
            viewModelScope.launch { refreshStatus(controllerId) }
        }
        return ConnectResult.Saved
    }

    fun removeController(id: String) {
        updateHome { it.withoutController(id) }
        live.update { it - id }
        secrets = secrets - id
        viewModelScope.launch { store.saveSecrets(secrets) }
    }

    fun startScan() {
        scanJob?.cancel()
        val addresses = lan.candidateAddresses()
        scanState.value = ScanState(running = true, total = addresses.size)
        scanJob = viewModelScope.launch {
            try {
                scanForControllers(
                    client, addresses,
                    onProgress = { done, total -> scanState.update { it.copy(done = done, total = total) } },
                    onFound = { found -> scanState.update { it.copy(found = it.found + found) } },
                )
            } finally {
                scanState.update { it.copy(running = false) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
    }

    // ---- Finding controllers that moved ----

    private var searchJob: Job? = null
    private var searchAt = 0L
    private var searchWait = SEARCH_FIRST_WAIT_MS

    /**
     * Looks on the Wi-Fi network, by chip ID, for the controllers that no longer answer at their address (the router
     * gave them another, maybe to another controller), and keeps their new address. Waits longer and longer between
     * searches while none has moved.
     */
    private fun searchForLost() {
        if (searchJob?.isActive == true || SystemClock.elapsedRealtime() < searchAt) return
        val lost = home.value.controllers.filter { c ->
            val error = live.value[c.id]?.error
            c.chipId != null && (error == DeviceException.Reason.UNREACHABLE || error == DeviceException.Reason.OTHER_DEVICE)
        }
        val addresses = lan.searchAddresses(lost.map { it.address })
        if (addresses.isEmpty()) return
        searchJob = viewModelScope.launch {
            lost.forEach { c -> setLive(c.id) { it.copy(searching = true) } }
            val found = try {
                findControllers(client, addresses, lost.mapNotNull { it.chipId }.toSet())
            } finally {
                lost.forEach { c -> setLive(c.id) { it.copy(searching = false) } }
            }
            val moved = lost.filter { c -> c.chipId?.let(found::get).let { it != null && it != c.address } }
            if (moved.isNotEmpty()) {
                updateHome { it.withAddresses(found) }
                searchWait = SEARCH_FIRST_WAIT_MS
            }
            searchAt = SystemClock.elapsedRealtime() + searchWait
            if (moved.isEmpty()) searchWait = minOf(searchWait * 2, SEARCH_MAX_WAIT_MS)
            moved.map { c -> launch { refreshStatus(c.id) } }.joinAll()
        }
    }

    fun switchName(info: SwitchInfo): String =
        info.name.ifBlank { getApplication<Application>().getString(R.string.switch_default_name, info.relay) }

    // ---- Helpers ----

    private fun updateHome(change: (Home) -> Home) {
        home.update(change)
        saves.trySend(Unit)
    }

    private fun setLive(controllerId: String, change: (Live) -> Live) {
        live.update { all -> all + (controllerId to change(all[controllerId] ?: Live())) }
    }

    private suspend fun <T> onController(controllerId: String, block: suspend (Endpoint) -> T): T {
        val controller = home.value.controller(controllerId)
            ?: throw DeviceException(DeviceException.Reason.NOT_FOUND, "No such controller")
        val lock = locks.getOrPut(controllerId) { Mutex() }
        return lock.withLock {
            // As it is now: the address may have changed while waiting.
            val c = home.value.controller(controllerId) ?: controller
            block(Endpoint(c.address, secrets[controllerId].orEmpty(), c.chipId))
        }
    }

    private fun send(message: UiMessage) {
        messageChannel.trySend(message)
    }

    companion object {
        private const val POLL_MS = 3_000L
        private const val SCHEDULE_SETTLE_MS = 400L
        private const val SEARCH_FIRST_WAIT_MS = 30_000L
        private const val SEARCH_MAX_WAIT_MS = 5 * 60_000L

        fun reasonMessage(reason: DeviceException.Reason) = UiMessage(reasonText(reason))

        @StringRes
        fun reasonText(reason: DeviceException.Reason): Int = when (reason) {
            DeviceException.Reason.UNREACHABLE -> R.string.error_unreachable
            DeviceException.Reason.WRONG_PASSWORD -> R.string.error_wrong_password
            DeviceException.Reason.BUSY -> R.string.error_busy
            DeviceException.Reason.TOO_MANY_SCHEDULES -> R.string.error_too_many_schedules
            DeviceException.Reason.NOT_FOUND -> R.string.error_not_found
            DeviceException.Reason.OTHER_DEVICE -> R.string.error_other_device
            DeviceException.Reason.REFUSED -> R.string.error_refused
        }
    }
}

/** The time of day a daily schedule runs, as (hour, minute). */
fun Schedule.timeOfDay(): Pair<Int, Int> = DeviceTime.hour(rt) to DeviceTime.minute(rt)
