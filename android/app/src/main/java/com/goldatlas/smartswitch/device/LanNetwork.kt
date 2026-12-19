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

    /**
     * Addresses to try when searching for controllers: the phone's own Wi-Fi network (at most its 254 neighbours),
     * then a controller's own Wi-Fi address.
     */
    fun candidateAddresses(): List<String> {
        val link = wifiLink?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val found = mutableListOf<String>()
        if (link != null) {
            val own = link.address.address
            val prefix = "${own[0].toInt() and 255}.${own[1].toInt() and 255}.${own[2].toInt() and 255}."
            val self = own[3].toInt() and 255
            for (i in 1..254) if (i != self) found += prefix + i
        }
        if (CONTROLLER_AP_ADDRESS !in found) found += CONTROLLER_AP_ADDRESS
        return found
    }

    companion object {
        /** A controller's address on its own Wi-Fi network. */
        const val CONTROLLER_AP_ADDRESS = "192.168.2.1"

        private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        fun isIpv4Literal(host: String) = IPV4.matches(host)
    }
}

/** Looks for controllers on the local network, reporting each one as it is found. */
suspend fun scanForControllers(
    client: DeviceClient,
    addresses: List<String>,
    parallel: Int = 48,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    onFound: (ProbeResult) -> Unit,
) = coroutineScope {
    val permits = Semaphore(parallel)
    var done = 0
    addresses.map { address ->
        async {
            permits.withPermit {
                client.probe(address)?.let(onFound)
                synchronized(permits) { onProgress(++done, addresses.size) }
            }
        }
    }.awaitAll()
}
