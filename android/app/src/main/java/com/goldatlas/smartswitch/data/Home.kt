package com.goldatlas.smartswitch.data

import kotlinx.serialization.Serializable

/** Everything the app remembers about the home, other than access passwords (see [HomeStore]). */
@Serializable
data class Home(
    val userName: String = "",
    val controllers: List<Controller> = emptyList(),
    val switches: List<SwitchInfo> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val scenes: List<Scene> = emptyList(),
) {
    fun controller(id: String) = controllers.firstOrNull { it.id == id }

    fun switch(key: SwitchKey) = switches.firstOrNull { it.key == key }

    fun room(id: String?) = id?.let { rooms.firstOrNull { r -> r.id == it } }

    fun scene(id: String) = scenes.firstOrNull { it.id == id }

    /** In controller order, then by relay. */
    fun switchesOf(controllerId: String) = switches.filter { it.controllerId == controllerId }.sortedBy { it.relay }

    val orderedSwitches: List<SwitchInfo>
        get() = controllers.flatMap { switchesOf(it.id) }

    /**
     * Adds a switch for each relay a controller has gained, and removes those it no longer has (when its number of
     * relay modules changes).
     */
    fun withRelayCount(controllerId: String, count: Int): Home {
        val controller = controller(controllerId) ?: return this
        val existing = switchesOf(controllerId).map { it.relay }.toSet()
        val added = (1..count).filter { it !in existing }.map { relay ->
            SwitchInfo(controllerId, relay, name = "", icon = SwitchIcon.LIGHT)
        }
        if (added.isEmpty() && existing.all { it <= count } && controller.relayCount == count) return this
        return copy(
            controllers = controllers.map { if (it.id == controllerId) it.copy(relayCount = count) else it },
            switches = switches.filter { it.controllerId != controllerId || it.relay <= count } + added,
            scenes = scenes.map { s ->
                s.copy(actions = s.actions.filter { it.controllerId != controllerId || it.relay <= count })
            },
        )
    }

    /** Moves each controller whose chip ID is in [addresses] to the address given for it. */
    fun withAddresses(addresses: Map<Long, String>) = copy(
        controllers = controllers.map { c -> c.chipId?.let(addresses::get)?.let { c.copy(address = it) } ?: c },
    )

    fun withChipId(controllerId: String, chipId: Long) = copy(
        controllers = controllers.map { if (it.id == controllerId) it.copy(chipId = chipId) else it },
    )

    fun withoutController(controllerId: String) = copy(
        controllers = controllers.filter { it.id != controllerId },
        switches = switches.filter { it.controllerId != controllerId },
        scenes = scenes.map { s -> s.copy(actions = s.actions.filter { it.controllerId != controllerId }) },
    )

    fun withoutRoom(roomId: String) = copy(
        rooms = rooms.filter { it.id != roomId },
        switches = switches.map { if (it.roomId == roomId) it.copy(roomId = null) else it },
        scenes = scenes.map { if (it.roomId == roomId) it.copy(roomId = null) else it },
    )
}

@Serializable
data class Controller(
    val id: String,
    val name: String,
    /** `192.168.1.40`, or with a port: `192.168.1.40:8080`. */
    val address: String,
    val relayCount: Int = 0,
    /**
     * Learnt from the controller once it answers; null until then, and for older firmware. Requests carry it, so that
     * another controller that has taken over the address refuses them, and the app finds this one again by it.
     */
    val chipId: Long? = null,
)

@Serializable
data class SwitchKey(val controllerId: String, val relay: Int)

@Serializable
data class SwitchInfo(
    val controllerId: String,
    /** Counts from 1. */
    val relay: Int,
    /** Empty until the user names it: shown as "Switch [relay]". */
    val name: String,
    val roomId: String? = null,
    val icon: SwitchIcon = SwitchIcon.LIGHT,
    /** Kept off the home screen and out of voice commands. */
    val hidden: Boolean = false,
) {
    val key: SwitchKey get() = SwitchKey(controllerId, relay)
}

@Serializable
data class Room(val id: String, val name: String)

@Serializable
data class Scene(
    val id: String,
    val name: String,
    val icon: SceneIcon = SceneIcon.SPARKLE,
    /** Shown with this room; null: with every room. */
    val roomId: String? = null,
    val actions: List<SceneAction> = emptyList(),
)

@Serializable
data class SceneAction(val controllerId: String, val relay: Int, val on: Boolean) {
    val key: SwitchKey get() = SwitchKey(controllerId, relay)
}

@Serializable
enum class SwitchIcon { LIGHT, CEILING_LIGHT, LAMP, FAN, AIR_CONDITIONER, HEATER, TV, OUTLET, WATER_HEATER, PUMP, GARDEN, GARAGE, DOOR, SPEAKER, KITCHEN, WINDOW }

@Serializable
enum class SceneIcon { MORNING, NIGHT, RELAX, FOCUS, MOVIE, DINNER, PARTY, AWAY, SPARKLE }
