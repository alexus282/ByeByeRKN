package com.dostup.app.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.delay
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Tracks the network in use. The first one seen at start-up is not a change, but one that appears
 * after a complete loss is: the tunnel needs a new handshake, and a pending retry should run now.
 */
internal class PrimaryNetwork<T : Any> {
    @Volatile
    var current: T? = null
        private set
    private var seenBefore = false

    /** Moves to [next] and returns whether that is a change to react to. */
    fun moveTo(next: T?): Boolean {
        current = next
        if (next == null) return false
        val changed = seenBefore
        seenBefore = true
        return changed
    }
}

/**
 * Reports when the physical network under the VPN changes (Wi-Fi to mobile and back, another
 * Wi-Fi). The app's own default network is the VPN itself, so this watches non-VPN networks
 * and treats the best one (Wi-Fi, then Ethernet, then cellular) as the one in use.
 */
/** What kind of network the phone uses under the VPN. */
enum class NetworkKind { WIFI, ETHERNET, CELLULAR, OTHER, NONE }

class NetworkWatcher(
    private val context: Context,
    private val onChange: (kind: NetworkKind) -> Unit,
    private val onValidated: () -> Unit = {},
    private val onLostAll: () -> Unit = {},
    private val onUnvalidated: () -> Unit = {},
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val networks = HashMap<Network, NetworkCapabilities>()
    private val primary = PrimaryNetwork<Network>()
    @Volatile private var callbackRegistered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val (becameValidated, lostValidated) = synchronized(networks) {
                val hadEntry = networks.containsKey(network)
                val wasValidated = networks[network]?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                val isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                networks[network] = capabilities
                val isPrimary = network == primary.current
                (isPrimary && !wasValidated && isValidated) to (isPrimary && hadEntry && wasValidated && !isValidated)
            }
            val changed = recompute()
            if (!changed) {
                if (becameValidated) {
                    Log.i(TAG, "underlying network validated")
                    onValidated()
                } else if (lostValidated) {
                    Log.i(TAG, "underlying network lost validation")
                    onUnvalidated()
                }
            }
        }

        override fun onLost(network: Network) {
            synchronized(networks) { networks.remove(network) }
            recompute()
        }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            connectivity.registerNetworkCallback(request, callback)
            callbackRegistered = true
        }.onFailure { Log.w(TAG, "cannot watch networks", it) }
    }

    /** True only when Android confirms no non-VPN internet-capable physical network exists at all. */
    fun hasNoPhysicalNetwork(): Boolean {
        if (!callbackRegistered || primary.current != null) return false
        return runCatching {
            @Suppress("DEPRECATION")
            connectivity.allNetworks.none { net ->
                val caps = connectivity.getNetworkCapabilities(net)
                caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            }
        }.getOrDefault(false)
    }

    /** The physical network in use, for lookups that must not go into the tunnel. */
    val current: Network? get() = primary.current

    val isCellular: Boolean
        get() = synchronized(networks) { networks[primary.current]?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true }

    /**
     * DNS servers reported for the underlying physical network that are safe to use for an
     * internet reachability check: all non-local carrier DNS servers on cellular (no home router
     * exists there), and only public DNS servers on Wi-Fi/Ethernet so an offline LAN router with
     * cached records cannot report a false positive.
     */
    fun dnsServers(port: Int = DnsConnectivityProbe.DNS_PORT): List<InetSocketAddress> {
        val (network, capabilities) = synchronized(networks) { primary.current to networks[primary.current] }
        if (network == null || capabilities == null) return emptyList()
        val cellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val link = runCatching { connectivity.getLinkProperties(network) }.getOrNull() ?: return emptyList()
        return link.dnsServers
            .filter { isProbeableDns(it, allowPrivate = cellular) }
            .map { InetSocketAddress(it, port) }
    }

    internal companion object {
        const val TAG = "Dostup/Net"
        const val AWAIT_KEY_TRIES = 30
        const val AWAIT_KEY_STEP_MS = 50L

        internal fun isProbeableDns(address: InetAddress, allowPrivate: Boolean): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) {
                return false
            }
            if (allowPrivate) return true
            if (address.isSiteLocalAddress) return false
            // Exclude IPv6 Unique Local Addresses (fc00::/7).
            if (address is Inet6Address && (address.address[0].toInt() and 0xFE) == 0xFC) return false
            return true
        }
    }

    /** Like [currentKey], but gives the callback a moment to report networks right after start-up. */
    suspend fun awaitKey(): String {
        repeat(AWAIT_KEY_TRIES) {
            if (primary.current != null) return currentKey()
            delay(AWAIT_KEY_STEP_MS)
        }
        return currentKey()
    }

    /**
     * Identifies the current network, so routes can be remembered per network: the operator on
     * mobile, the gateway and DNS on Wi-Fi (the SSID would need the location permission).
     */
    fun currentKey(): String {
        val (network, capabilities) = synchronized(networks) { primary.current to networks[primary.current] }
        if (network == null || capabilities == null) return "unknown"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val telephony = context.getSystemService(TelephonyManager::class.java)
                "cell:" + (telephony?.networkOperator?.takeIf { it.isNotEmpty() } ?: "unknown")
            }
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val link = connectivity.getLinkProperties(network)
                val gateway = link?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null }?.gateway?.hostAddress
                "wifi:$gateway/${link?.dnsServers?.firstOrNull()?.hostAddress}"
            }
            else -> "other"
        }
    }

    private fun recompute(): Boolean {
        val (next, kind) = synchronized(networks) {
            networks.entries.minByOrNull { rank(it.value) }?.let { it.key to kind(it.value) } ?: (null to NetworkKind.NONE)
        }
        val previous = primary.current
        if (next == previous) return false
        val changed = primary.moveTo(next)
        Log.i(TAG, "underlying network: $kind")
        if (changed) {
            onChange(kind)
        } else if (previous != null && next == null) {
            onLostAll()
        }
        return changed
    }

    private fun rank(c: NetworkCapabilities) = when {
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
        else -> 3
    }

    private fun kind(c: NetworkCapabilities) = when {
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.ETHERNET
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.CELLULAR
        else -> NetworkKind.OTHER
    }
}
