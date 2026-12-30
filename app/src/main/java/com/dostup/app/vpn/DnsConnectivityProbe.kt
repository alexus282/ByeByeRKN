package com.dostup.app.vpn

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * Checks whether the device has working underlying internet connectivity outside the VPN tunnel
 * by sending parallel UDP DNS queries to well-known public resolvers (plus carrier/public network
 * DNS when available), with a TCP:443 fallback for networks that block UDP:53.
 *
 * Used before failover and server searches so a brief signal drop or ISP outage doesn't cause
 * pointless full server scans or penalize working routes in the RouteBook.
 */
class DnsConnectivityProbe(
    private val dnsServers: List<InetSocketAddress> = DEFAULT_DNS_SERVERS,
    private val tcpFallbackServers: List<InetSocketAddress> = DEFAULT_TCP_FALLBACK_SERVERS,
    private val udpTimeoutMs: Int = DEFAULT_UDP_TIMEOUT_MS,
    private val udpAttempts: Int = DEFAULT_UDP_ATTEMPTS,
    private val tcpTimeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS,
) {
    private val random = SecureRandom()

    enum class Result {
        /** At least one DNS server answered outside the tunnel. */
        ONLINE,
        /** No DNS server answered within the timeout. */
        OFFLINE,
        /** Could not protect sockets to bypass the active VPN tunnel, so state is unknown. */
        UNKNOWN,
    }

    data class Report(
        val result: Result,
        val via: String? = null,
        val elapsedMs: Long = 0L,
    )

    private sealed interface ProbeOutcome {
        data class Answered(val via: String) : ProbeOutcome
        data object Failed : ProbeOutcome
        data object Unprotected : ProbeOutcome
    }

    private class SocketRegistry {
        private val lock = Any()
        private val sockets = mutableListOf<Closeable>()
        private var closed = false

        fun register(socket: Closeable): Boolean {
            val added = synchronized(lock) {
                if (closed) false else {
                    sockets.add(socket)
                    true
                }
            }
            if (!added) runCatching { socket.close() }
            return added
        }

        fun unregister(socket: Closeable) {
            synchronized(lock) { sockets.remove(socket) }
        }

        fun closeAll() {
            val toClose = synchronized(lock) {
                closed = true
                sockets.toList().also { sockets.clear() }
            }
            toClose.forEach { runCatching { it.close() } }
        }
    }

    suspend fun check(
        protectUdp: (DatagramSocket) -> Boolean = { true },
        protectTcp: (Socket) -> Boolean = { true },
        extraDnsServers: List<InetSocketAddress> = emptyList(),
        underlyingNetwork: Network? = null,
    ): Report {
        val started = System.nanoTime()
        var anyProtected = false

        val udpTargets = (extraDnsServers + dnsServers).distinct()
        if (udpTargets.isNotEmpty()) {
            when (val r = runParallel(udpTargets) { server, registry -> probeUdp(server, protectUdp, underlyingNetwork, registry) }) {
                is ParallelResult.Online -> return Report(Result.ONLINE, r.via, elapsedMs(started))
                ParallelResult.Offline -> anyProtected = true
                ParallelResult.Unknown -> Unit
            }
        }

        if (tcpFallbackServers.isNotEmpty()) {
            when (val r = runParallel(tcpFallbackServers) { server, registry -> probeTcp(server, protectTcp, underlyingNetwork, registry) }) {
                is ParallelResult.Online -> return Report(Result.ONLINE, r.via, elapsedMs(started))
                ParallelResult.Offline -> anyProtected = true
                ParallelResult.Unknown -> Unit
            }
        }

        val result = if (anyProtected) Result.OFFLINE else Result.UNKNOWN
        return Report(result, null, elapsedMs(started))
    }

    private sealed interface ParallelResult {
        data class Online(val via: String) : ParallelResult
        data object Offline : ParallelResult
        data object Unknown : ParallelResult
    }

    private suspend fun runParallel(
        servers: List<InetSocketAddress>,
        probe: (InetSocketAddress, SocketRegistry) -> ProbeOutcome,
    ): ParallelResult = coroutineScope {
        val results = Channel<ProbeOutcome>(Channel.UNLIMITED)
        val registry = SocketRegistry()
        val jobs = servers.map { server ->
            launch(Dispatchers.IO) {
                val outcome = runCatching { probe(server, registry) }.getOrDefault(ProbeOutcome.Failed)
                results.trySend(outcome)
            }
        }
        var anyProtected = false
        try {
            repeat(servers.size) {
                when (val outcome = results.receive()) {
                    is ProbeOutcome.Answered -> return@coroutineScope ParallelResult.Online(outcome.via)
                    ProbeOutcome.Failed -> anyProtected = true
                    ProbeOutcome.Unprotected -> Unit
                }
            }
            if (anyProtected) ParallelResult.Offline else ParallelResult.Unknown
        } finally {
            registry.closeAll()
            jobs.forEach { it.cancel() }
            results.cancel()
        }
    }

    private fun probeUdp(
        server: InetSocketAddress,
        protect: (DatagramSocket) -> Boolean,
        underlyingNetwork: Network?,
        registry: SocketRegistry,
    ): ProbeOutcome {
        if (server.isUnresolved) return ProbeOutcome.Failed
        val socket = DatagramSocket()
        if (!registry.register(socket)) return ProbeOutcome.Failed
        return try {
            if (!protect(socket)) return ProbeOutcome.Unprotected
            // Explicit bind to the underlying physical interface helps on dual-network OEM ROMs.
            runCatching { underlyingNetwork?.bindSocket(socket) }
            val txId = random.nextInt(0x10000)
            val query = buildQuery(txId)
            val attempts = udpAttempts.coerceAtLeast(1)
            val attemptTimeoutMs = (udpTimeoutMs / attempts).coerceAtLeast(100)
            val buffer = ByteArray(512)

            repeat(attempts) {
                // Leave the socket unconnected so transparent ISP DNS proxies aren't silently dropped.
                socket.send(DatagramPacket(query, query.size, server))
                val deadline = System.nanoTime() + attemptTimeoutMs * 1_000_000L
                while (true) {
                    val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
                    if (remainingMs <= 0) break
                    socket.soTimeout = remainingMs
                    val reply = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(reply)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    if (isValidResponse(buffer, reply.length, txId)) {
                        return ProbeOutcome.Answered("udp:${server.address.hostAddress}:${server.port}")
                    }
                }
            }
            ProbeOutcome.Failed
        } catch (_: IOException) {
            ProbeOutcome.Failed
        } finally {
            registry.unregister(socket)
            runCatching { socket.close() }
        }
    }

    private fun probeTcp(
        server: InetSocketAddress,
        protect: (Socket) -> Boolean,
        underlyingNetwork: Network?,
        registry: SocketRegistry,
    ): ProbeOutcome {
        if (server.isUnresolved) return ProbeOutcome.Failed
        val socket = Socket()
        if (!registry.register(socket)) return ProbeOutcome.Failed
        return try {
            // Android's java.net.Socket has no kernel fd until bound; bind first so VpnService.protect works.
            socket.bind(InetSocketAddress(0))
            if (!protect(socket)) return ProbeOutcome.Unprotected
            runCatching { underlyingNetwork?.bindSocket(socket) }
            socket.connect(server, tcpTimeoutMs)
            ProbeOutcome.Answered("tcp:${server.address.hostAddress}:${server.port}")
        } catch (_: IOException) {
            ProbeOutcome.Failed
        } finally {
            registry.unregister(socket)
            runCatching { socket.close() }
        }
    }

    private fun elapsedMs(startedNs: Long) = (System.nanoTime() - startedNs) / 1_000_000L

    companion object {
        const val DNS_PORT = 53
        const val DOH_PORT = 443
        const val QUERY_DOMAIN = "example.com"
        const val DEFAULT_UDP_TIMEOUT_MS = 1_500
        const val DEFAULT_UDP_ATTEMPTS = 2
        const val DEFAULT_TCP_TIMEOUT_MS = 1_500

        /** Well-known public DNS servers (IPv4 + IPv6); IPv6 fails fast on IPv4-only networks. */
        val DEFAULT_DNS_SERVERS: List<InetSocketAddress> by lazy {
            listOf(
                "1.1.1.1",
                "8.8.8.8",
                "9.9.9.9",
                "4.2.2.4",
                "208.67.222.222",
                "94.140.14.14",
                "2606:4700:4700::1111",
                "2001:4860:4860::8888",
            ).map { InetSocketAddress(InetAddress.getByName(it), DNS_PORT) }
        }

        /** Well-known DoH endpoints on TCP:443, used only if all UDP:53 probes fail. */
        val DEFAULT_TCP_FALLBACK_SERVERS: List<InetSocketAddress> by lazy {
            listOf(
                "1.1.1.1",
                "1.0.0.1",
                "8.8.8.8",
                "8.8.4.4",
                "9.9.9.9",
                "208.67.222.222",
            ).map { InetSocketAddress(InetAddress.getByName(it), DOH_PORT) }
        }

        /** Builds a standard recursive DNS A query for [domain] with the given 16-bit [txId]. */
        fun buildQuery(txId: Int, domain: String = QUERY_DOMAIN): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(
                ByteBuffer.allocate(12)
                    .putShort((txId and 0xFFFF).toShort())
                    .putShort(0x0100) // Standard query, RD=1
                    .putShort(1) // QDCOUNT
                    .putShort(0) // ANCOUNT
                    .putShort(0) // NSCOUNT
                    .putShort(0) // ARCOUNT
                    .array(),
            )
            for (label in domain.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            out.write(byteArrayOf(0, 1, 0, 1)) // QTYPE=A, QCLASS=IN
            return out.toByteArray()
        }

        /**
         * Validates that [packet] is a DNS response matching [expectedTxId] with NOERROR and at
         * least one answer, rejecting SERVFAIL/REFUSED replies from disconnected local routers.
         */
        fun isValidResponse(packet: ByteArray, length: Int, expectedTxId: Int): Boolean {
            if (length < 12) return false
            val txId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
            if (txId != (expectedTxId and 0xFFFF)) return false
            val isResponse = (packet[2].toInt() and 0x80) != 0
            val rcode = packet[3].toInt() and 0x0F
            val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
            return isResponse && rcode == 0 && anCount >= 1
        }
    }
}
