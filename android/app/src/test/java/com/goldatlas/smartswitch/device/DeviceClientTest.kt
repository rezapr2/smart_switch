package com.goldatlas.smartswitch.device

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** Against a fake device that answers like the firmware does. */
class DeviceClientTest {
    private lateinit var server: HttpServer
    private val requests = CopyOnWriteArrayList<Map<String, String>>()
    private val keys = CopyOnWriteArrayList<String?>()
    private var busyReplies = 0
    private var password = "secret"
    /** Null: firmware from before chip IDs. */
    private var chipId: Long? = 123456
    private val chipIds = CopyOnWriteArrayList<String?>()
    private val client = DeviceClient(busyDelayMs = 1)
    private val address get() = "127.0.0.1:${server.address.port}"

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val form = (ex.requestURI.rawQuery.orEmpty() + "&" + body).split("&").filter { "=" in it }.associate {
                val (k, v) = it.split("=", limit = 2)
                URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
            }
            requests += form + ("path" to ex.requestURI.path)
            keys += ex.requestHeaders.getFirst("X-Access-Key")
            val meant = ex.requestHeaders.getFirst("X-Chip-Id")
            chipIds += meant
            val chip = chipId?.let { ""","chip_id":$it""" }.orEmpty()
            val (code, reply) = when {
                ex.requestURI.path == "/config" -> {
                    chipId?.let { ex.responseHeaders.add("X-Chip-Id", it.toString()) }
                    200 to "1"
                }
                chipId != null && meant != null && meant != chipId.toString() -> 412 to "412: Another device"
                password.isNotEmpty() && ex.requestHeaders.getFirst("X-Access-Key") != password ->
                    401 to "401: Access password required"
                busyReplies > 0 -> { busyReplies--; 503 to "503: Busy, try again" }
                form["action"] == "get_status" ->
                    200 to """{"relays":"10100000","count":8,"auto_off":0,"time":1804230249,"time_valid":true,"wifi":true,"ip":"10.0.0.5"$chip,"heap":30000,"new_field":1}"""
                form["action"] == "selectAll" -> 200 to """[{"id":2,"rt":705,"tp":2,"rp":1,"rl":"1x0"},{"id":1,"rt":15,"tp":2,"rp":0,"rl":"x1"}]"""
                form["action"] == "recordLimit" -> 200 to "20"
                form["action"] == "appendScenario" && form["rt"] == "9999" -> 409 to "409: Too many schedules"
                else -> 200 to "true"
            }
            val bytes = reply.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private val endpoint get() = Endpoint(address, "secret")

    @Test
    fun readsStatus() = runBlocking {
        val s = client.status(endpoint)
        assertEquals(8, s.count)
        assertTrue(s.isOn(1))
        assertTrue(!s.isOn(2))
        assertTrue(s.isOn(3))
        assertTrue(s.timeValid)
        assertEquals("secret", keys.last())
    }

    @Test
    fun switchesRelays() = runBlocking {
        client.setRelay(endpoint, 3, true)
        client.setAll(endpoint, false)
        assertEquals(mapOf("action" to "set_on", "value" to "3", "path" to "/command"), requests[0])
        assertEquals(mapOf("action" to "set_off", "value" to "all", "path" to "/command"), requests[1])
    }

    @Test
    fun wrongPassword() = runBlocking {
        try {
            client.status(Endpoint(address, "nope"))
            fail()
        } catch (e: DeviceException) {
            assertEquals(DeviceException.Reason.WRONG_PASSWORD, e.reason)
        }
    }

    @Test
    fun retriesWhileBusy() = runBlocking {
        busyReplies = 2
        client.setRelay(endpoint, 1, true)
        assertEquals(3, requests.size)
        busyReplies = 10
        try {
            client.setRelay(endpoint, 1, true)
            fail()
        } catch (e: DeviceException) {
            assertEquals(DeviceException.Reason.BUSY, e.reason)
        }
    }

    @Test
    fun schedules() = runBlocking {
        val list = client.schedules(endpoint)
        assertEquals(listOf(1, 2), list.map { it.id })
        assertEquals(20, client.scheduleLimit(endpoint))
        client.addSchedule(endpoint, Schedule.daily(7, 5, mapOf(2 to false)))
        assertEquals(
            mapOf("action" to "appendScenario", "rt" to "705", "tp" to "2", "rp" to "1", "rl" to "x0", "path" to "/db"),
            requests.last(),
        )
        client.updateSchedule(endpoint, Schedule.onceAt(LocalDateTime.of(2027, 3, 5, 7, 4), mapOf(1 to true), id = 4))
        assertEquals("4", requests.last()["id"])
        assertEquals("1", requests.last()["tp"])
        client.deleteSchedule(endpoint, 4)
        assertEquals(mapOf("action" to "deleteOneRecord", "id" to "4", "path" to "/db"), requests.last())
        try {
            client.addSchedule(endpoint, Schedule(0, 9999, 1, 0, "1"))
            fail()
        } catch (e: DeviceException) {
            assertEquals(DeviceException.Reason.TOO_MANY_SCHEDULES, e.reason)
        }
    }

    @Test
    fun setsClock() = runBlocking {
        client.setClock(endpoint, LocalDateTime.of(2027, 3, 5, 7, 4, 9), timezoneMinutes = 210)
        val r = requests.last()
        assertEquals(
            listOf("2027", "3", "5", "7", "4", "9", "210"),
            listOf("year", "month", "day", "hour", "minute", "second", "tz").map { r[it] },
        )
        client.setClock(endpoint, LocalDateTime.of(2027, 3, 5, 7, 4, 9), timezoneMinutes = -300)
        assertEquals("-300", requests.last()["tz"])
    }

    @Test
    fun probes() = runBlocking {
        val found = client.probe(address)
        assertNotNull(found)
        assertTrue(found!!.configured)
        assertTrue(found.needsPassword)
        assertEquals(123456L, found.chipId)
        password = ""
        assertEquals(8, client.probe(address)?.relayCount)
        chipId = null
        assertNull(client.probe(address)?.chipId)
        server.stop(0)
        assertNull(client.probe(address, timeoutMs = 200))
    }

    @Test
    fun onlyTheControllerMeantActs() = runBlocking {
        assertEquals(123456L, client.status(endpoint).chipId)
        assertNull(chipIds.last())
        assertEquals(8, client.status(endpoint.copy(chipId = 123456)).count)
        assertEquals("123456", chipIds.last())
        for (call in listOf<suspend () -> Unit>(
            { client.status(endpoint.copy(chipId = 654321)) },
            { client.setRelay(endpoint.copy(chipId = 654321), 1, true) },
            { client.status(Endpoint(address, "another password", 654321)) },
        )) {
            try {
                call()
                fail()
            } catch (e: DeviceException) {
                assertEquals(DeviceException.Reason.OTHER_DEVICE, e.reason)
            }
        }
        chipId = null  // older firmware ignores the chip ID it is sent, but does not report one either
        try {
            client.status(endpoint.copy(chipId = 123456))
            fail()
        } catch (e: DeviceException) {
            assertEquals(DeviceException.Reason.OTHER_DEVICE, e.reason)
        }
        assertNull(client.status(endpoint).chipId)
    }

    @Test
    fun findsControllersByChipId() = runBlocking {
        val closed = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).run { val a = "127.0.0.1:${this.address.port}"; stop(0); a }
        assertEquals(mapOf(123456L to address), findControllers(client, listOf(closed, address), setOf(123456L, 7L)))
        assertEquals(emptyMap<Long, String>(), findControllers(client, listOf(closed, address), setOf(7L)))
    }

    @Test
    fun searchesOnlyTheNetworkControllersWereOn() {
        val home = LanNetwork.searchAddresses("192.168.100.7", listOf("10.0.0.3", "192.168.100.123"))
        assertEquals((1..254).filter { it != 7 }.map { "192.168.100.$it" }, home)
        assertEquals(emptyList<String>(), LanNetwork.searchAddresses("192.168.10.7", listOf("192.168.1.40")))
        assertEquals(emptyList<String>(), LanNetwork.searchAddresses(null, listOf("192.168.1.40")))
        assertEquals(listOf("192.168.2.1"), LanNetwork.searchAddresses("192.168.2.100", listOf("192.168.2.1")))
        assertEquals(253, LanNetwork.searchAddresses("10.0.2.16", listOf("10.0.2.2:8080")).size)
    }

    @Test
    fun unreachable() = runBlocking {
        server.stop(0)
        try {
            DeviceClient(connectTimeoutMs = 300).status(endpoint)
            fail()
        } catch (e: DeviceException) {
            assertEquals(DeviceException.Reason.UNREACHABLE, e.reason)
        }
    }

    @Test
    fun addresses() {
        assertEquals("http://192.168.1.4", DeviceClient.baseUrl(" 192.168.1.4/ "))
        assertEquals("http://10.0.2.2:8080", DeviceClient.baseUrl("http://10.0.2.2:8080"))
        assertEquals("10.0.2.2", DeviceClient.host("10.0.2.2:8080"))
    }
}
