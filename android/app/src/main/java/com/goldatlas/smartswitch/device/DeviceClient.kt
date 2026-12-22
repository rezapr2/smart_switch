package com.goldatlas.smartswitch.device

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDateTime

/**
 * Where a controller is, and its access password ("" if it has none). With [chipId], only that controller acts on
 * requests: another one that has taken over the address refuses them.
 */
data class Endpoint(val address: String, val key: String = "", val chipId: Long? = null)

class DeviceException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason {
        /** No reply: switched off, another network, or a wrong address. */
        UNREACHABLE,

        /** The access password is missing or wrong (401). */
        WRONG_PASSWORD,

        /** Still busy after retrying (503). */
        BUSY,

        /** The device keeps no more schedules (409). */
        TOO_MANY_SCHEDULES,

        /** The schedule is gone (404). */
        NOT_FOUND,

        /** Another controller answers at the address (412, or a status without the expected chip ID). */
        OTHER_DEVICE,

        /** Any other refusal, or a reply that makes no sense. */
        REFUSED,
    }
}

/** Opens connections: on Android through the Wi-Fi network (see [com.goldatlas.smartswitch.device.LanNetwork]). */
fun interface Connector {
    fun open(url: URL): HttpURLConnection
}

/**
 * The firmware's HTTP API, as described in the project README. Every call runs on [Dispatchers.IO] and throws
 * [DeviceException] on failure.
 */
class DeviceClient(
    private val connector: Connector = Connector { it.openConnection() as HttpURLConnection },
    private val connectTimeoutMs: Int = 4_000,
    private val readTimeoutMs: Int = 8_000,
    private val busyRetries: Int = 4,
    private val busyDelayMs: Long = 350,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    suspend fun status(endpoint: Endpoint): DeviceStatus {
        val status = decode<DeviceStatus>(post(endpoint, "/command", "action" to "get_status"))
        // Firmware that knows its chip ID refuses requests meant for another device; older firmware reports none.
        if (endpoint.chipId != null && status.chipId != endpoint.chipId) {
            throw DeviceException(DeviceException.Reason.OTHER_DEVICE, "Chip ID ${status.chipId}, not ${endpoint.chipId}")
        }
        return status
    }

    /** [relay] counts from 1. */
    suspend fun setRelay(endpoint: Endpoint, relay: Int, on: Boolean) =
        expectTrue(post(endpoint, "/command", "action" to onOff(on), "value" to relay.toString()))

    suspend fun setAll(endpoint: Endpoint, on: Boolean) =
        expectTrue(post(endpoint, "/command", "action" to onOff(on), "value" to "all"))

    suspend fun setClock(
        endpoint: Endpoint,
        time: LocalDateTime,
        timezoneMinutes: Int = DeviceTime.timezoneOffsetMinutes(time),
    ) = expectTrue(
        post(
            endpoint, "/command",
            "action" to "set_datetime",
            "year" to time.year.toString(),
            "month" to time.monthValue.toString(),
            "day" to time.dayOfMonth.toString(),
            "hour" to time.hour.toString(),
            "minute" to time.minute.toString(),
            "second" to time.second.toString(),
            "tz" to timezoneMinutes.toString(),
        ),
    )

    suspend fun schedules(endpoint: Endpoint): List<Schedule> =
        decode<List<Schedule>>(post(endpoint, "/db", "action" to "selectAll")).sortedBy { it.id }

    suspend fun scheduleLimit(endpoint: Endpoint): Int =
        post(endpoint, "/db", "action" to "recordLimit").trim().toIntOrNull()
            ?: throw DeviceException(DeviceException.Reason.REFUSED, "Unexpected reply")

    /**
     * The device queues schedule changes and saves them a moment later, so a list fetched straight after may not
     * show them yet.
     */
    suspend fun addSchedule(endpoint: Endpoint, schedule: Schedule) =
        expectTrue(post(endpoint, "/db", "action" to "appendScenario", *fields(schedule)))

    suspend fun updateSchedule(endpoint: Endpoint, schedule: Schedule) = expectTrue(
        post(endpoint, "/db", "action" to "updateOneRecord", "id" to schedule.id.toString(), *fields(schedule)),
    )

    suspend fun deleteSchedule(endpoint: Endpoint, id: Int) =
        expectTrue(post(endpoint, "/db", "action" to "deleteOneRecord", "id" to id.toString()))

    /**
     * Whether a Smart Switch controller answers at [address], for finding them on the network. Quick to give up:
     * meant to be called for every address of a network.
     */
    suspend fun probe(address: String, timeoutMs: Int = 800): ProbeResult? = withContext(Dispatchers.IO) {
        try {
            val (code, body, chipId) = exchange(Endpoint(address), "/config", emptyList(), timeoutMs, timeoutMs, method = "GET")
            val configured = body.trim()
            if (code != 200 || (configured != "0" && configured != "1")) return@withContext null
            val (statusCode, statusBody) = exchange(
                Endpoint(address), "/command", listOf("action" to "get_status"), timeoutMs, timeoutMs * 2,
            )
            when {
                statusCode == 401 -> ProbeResult(address, configured == "1", needsPassword = true, chipId = chipId)
                statusCode == 200 && "\"relays\"" in statusBody -> {
                    val status = runCatching { decode<DeviceStatus>(statusBody) }.getOrNull()
                    ProbeResult(
                        address, configured == "1", needsPassword = false,
                        relayCount = status?.count, chipId = chipId ?: status?.chipId,
                    )
                }
                else -> null
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun onOff(on: Boolean) = if (on) "set_on" else "set_off"

    private fun fields(s: Schedule) = arrayOf(
        "rt" to s.rt.toString(), "tp" to s.tp.toString(), "rp" to s.rp.toString(), "rl" to s.rl,
    )

    private inline fun <reified T> decode(body: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: IllegalArgumentException) {
        throw DeviceException(DeviceException.Reason.REFUSED, "Unexpected reply", e)
    }

    private fun expectTrue(body: String) {
        if (body.trim() != "true") throw DeviceException(DeviceException.Reason.REFUSED, "Unexpected reply: $body")
    }

    /** Sends a form, retrying while the device is busy. Returns the reply text of a 200. */
    private suspend fun post(endpoint: Endpoint, path: String, vararg params: Pair<String, String>): String =
        withContext(Dispatchers.IO) {
            var attempt = 0
            var reply: String? = null
            while (reply == null) {
                val (code, body) = try {
                    exchange(endpoint, path, params.toList(), connectTimeoutMs, readTimeoutMs)
                } catch (e: IOException) {
                    throw DeviceException(DeviceException.Reason.UNREACHABLE, e.message ?: "Unreachable", e)
                }
                when (code) {
                    200 -> reply = body
                    503 -> if (attempt++ < busyRetries) delay(busyDelayMs * attempt) else
                        throw DeviceException(DeviceException.Reason.BUSY, body)
                    401 -> throw DeviceException(DeviceException.Reason.WRONG_PASSWORD, body)
                    404 -> throw DeviceException(DeviceException.Reason.NOT_FOUND, body)
                    409 -> throw DeviceException(DeviceException.Reason.TOO_MANY_SCHEDULES, body)
                    412 -> throw DeviceException(DeviceException.Reason.OTHER_DEVICE, body)
                    else -> throw DeviceException(DeviceException.Reason.REFUSED, "$code $body")
                }
            }
            reply
        }

    private fun exchange(
        endpoint: Endpoint,
        path: String,
        params: List<Pair<String, String>>,
        connectTimeout: Int,
        readTimeout: Int,
        method: String = "POST",
    ): Reply {
        val connection = connector.open(URL(baseUrl(endpoint.address) + path))
        try {
            connection.connectTimeout = connectTimeout
            connection.readTimeout = readTimeout
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            if (endpoint.key.isNotEmpty()) connection.setRequestProperty("X-Access-Key", endpoint.key)
            endpoint.chipId?.let { connection.setRequestProperty(CHIP_ID_HEADER, it.toString()) }
            if (method == "POST") {
                val form = params.joinToString("&") { (k, v) -> encode(k) + "=" + encode(v) }.toByteArray()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.setFixedLengthStreamingMode(form.size)
                connection.outputStream.use { it.write(form) }
            }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return Reply(code, body, connection.getHeaderField(CHIP_ID_HEADER)?.trim()?.toLongOrNull())
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    /** [chipId] as the device tells it in a header: `/config` has it even without the access password. */
    private data class Reply(val code: Int, val body: String, val chipId: Long?)

    companion object {
        private const val CHIP_ID_HEADER = "X-Chip-Id"

        /** Accepts `192.168.1.40`, `192.168.1.40:8080` or a full `http://` address. */
        fun baseUrl(address: String): String {
            val trimmed = address.trim().trimEnd('/')
            return if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) trimmed else "http://$trimmed"
        }

        /** The host part of an address, as typed by the user. */
        fun host(address: String): String = runCatching { URL(baseUrl(address)).host }.getOrDefault(address)
    }
}

data class ProbeResult(
    val address: String,
    val configured: Boolean,
    val needsPassword: Boolean,
    val relayCount: Int? = null,
    /** Null for firmware that does not tell it. */
    val chipId: Long? = null,
)
