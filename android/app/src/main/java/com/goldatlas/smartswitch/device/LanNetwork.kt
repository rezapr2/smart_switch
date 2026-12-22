package com.goldatlas.smartswitch.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps track of the Wi-Fi network, and opens connections to local addresses through it.
 *
 * Controllers are only reachable on the local network. On a controller's own Wi-Fi, which has no internet, Android
 * would otherwise send requests over mobile data, where they fail.
 */
class LanNetwork(context: Context) : Connector {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    @Volatile
    private var wifi: Network? = null

    @Volatile
    private var wifiLink: LinkProperties? = null

    init {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                wifi = network
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                wifi = network
                wifiLink = linkProperties
            }

            override fun onLost(network: Network) {
                if (wifi == network) {
                    wifi = null
                    wifiLink = null
                }
            }
        })
    }

    val onWifi: Boolean get() = wifi != null

    override fun open(url: URL): HttpURLConnection {
        val network = wifi
        // Only IP addresses: deciding for a name would mean looking it up first.
        val viaWifi = network != null && isIpv4Literal(url.host)
        val connection = if (viaWifi) network.openConnection(url) else url.openConnection()
        return connection as HttpURLConnection
    }

    /** The phone's address on the Wi-Fi network. */
    private val ownAddress: String?
        get() = wifiLink?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress

    fun candidateAddresses(): List<String> = candidateAddresses(ownAddress)

    fun searchAddresses(lastAddresses: Collection<String>): List<String> = searchAddresses(ownAddress, lastAddresses)

    companion object {
        /** A controller's address on its own Wi-Fi network. */
        const val CONTROLLER_AP_ADDRESS = "192.168.2.1"

        private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        fun isIpv4Literal(host: String) = IPV4.matches(host)

        /**
         * Addresses to try when searching for controllers: the phone's own Wi-Fi network (at most its 254
         * neighbours of [own]), then a controller's own Wi-Fi address.
         */
        fun candidateAddresses(own: String?): List<String> {
            val found = mutableListOf<String>()
            if (own != null && isIpv4Literal(own)) {
                val prefix = own.substringBeforeLast('.') + "."
                val self = own.substringAfterLast('.').toInt()
                for (i in 1..254) if (i != self) found += prefix + i
            }
            if (CONTROLLER_AP_ADDRESS !in found) found += CONTROLLER_AP_ADDRESS
            return found
        }

        /**
         * Addresses to search for controllers that no longer answer at [lastAddresses]: the phone's own network, if
         * one of them was on it. A router that gives a controller another address keeps it on the same network; on
         * any other network the phone is away, and the controllers are not looked for there.
         */
        fun searchAddresses(own: String?, lastAddresses: Collection<String>): List<String> {
            if (own == null || !isIpv4Literal(own)) return emptyList()
            val prefix = own.substringBeforeLast('.') + "."
            if (lastAddresses.none { DeviceClient.host(it).startsWith(prefix) }) return emptyList()
            // On a controller's own Wi-Fi, only that controller can be found.
            return if (CONTROLLER_AP_ADDRESS.startsWith(prefix)) listOf(CONTROLLER_AP_ADDRESS)
            else candidateAddresses(own) - CONTROLLER_AP_ADDRESS
        }
    }
}

/**
 * Looks for controllers on the local network, reporting each one as it is found. Once [stop] is true, the addresses
 * not yet tried are skipped.
 */
suspend fun scanForControllers(
    client: DeviceClient,
    addresses: List<String>,
    parallel: Int = 48,
    stop: () -> Boolean = { false },
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    onFound: (ProbeResult) -> Unit,
) = coroutineScope {
    val permits = Semaphore(parallel)
    var done = 0
    addresses.map { address ->
        async {
            permits.withPermit {
                if (!stop()) client.probe(address)?.let(onFound)
                synchronized(permits) { onProgress(++done, addresses.size) }
            }
        }
    }.awaitAll()
}

/** Where the controllers with these chip IDs are now, for those found among [addresses]. */
suspend fun findControllers(
    client: DeviceClient,
    addresses: List<String>,
    chipIds: Set<Long>,
    parallel: Int = 48,
): Map<Long, String> {
    val found = ConcurrentHashMap<Long, String>()
    scanForControllers(client, addresses, parallel, stop = { found.keys.containsAll(chipIds) }) { probe ->
        probe.chipId?.takeIf { it in chipIds }?.let { found.putIfAbsent(it, probe.address) }
    }
    return found.toMap()
}
