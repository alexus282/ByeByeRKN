package com.dostup.app.vpn

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class DnsConnectivityProbeTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun buildsValidStandardDnsQuery() {
        val query = DnsConnectivityProbe.buildQuery(0x1234, "example.com")
        assertEquals(0x12, query[0].toInt() and 0xFF)
        assertEquals(0x34, query[1].toInt() and 0xFF)
        assertEquals(0x01, query[2].toInt() and 0xFF) // RD=1
        assertEquals(0x00, query[3].toInt() and 0xFF)
        assertEquals(1, ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF)) // QDCOUNT=1
        // QNAME: \x07example\x03com\x00 + QTYPE=A (1) + QCLASS=IN (1)
        assertEquals(29, query.size)
        assertEquals(7, query[12].toInt())
        assertEquals(3, query[20].toInt())
        assertEquals(0, query[24].toInt())
        assertEquals(1, query[26].toInt()) // QTYPE A
        assertEquals(1, query[28].toInt()) // QCLASS IN
    }

    @Test
    fun validatesDnsResponsesStrictly() {
        val valid = dnsReply(txId = 0xABCD, isResponse = true, rcode = 0, anCount = 1)
        assertTrue(DnsConnectivityProbe.isValidResponse(valid, valid.size, 0xABCD))

        assertFalse(DnsConnectivityProbe.isValidResponse(ByteArray(11), 11, 0xABCD))
        assertFalse(DnsConnectivityProbe.isValidResponse(valid, valid.size, 0x1111))

        val queryFlag = dnsReply(txId = 0xABCD, isResponse = false, rcode = 0, anCount = 1)
        assertFalse(DnsConnectivityProbe.isValidResponse(queryFlag, queryFlag.size, 0xABCD))

        val servFail = dnsReply(txId = 0xABCD, isResponse = true, rcode = 2, anCount = 1)
        assertFalse(DnsConnectivityProbe.isValidResponse(servFail, servFail.size, 0xABCD))

        val refused = dnsReply(txId = 0xABCD, isResponse = true, rcode = 5, anCount = 1)
        assertFalse(DnsConnectivityProbe.isValidResponse(refused, refused.size, 0xABCD))

        val noAnswers = dnsReply(txId = 0xABCD, isResponse = true, rcode = 0, anCount = 0)
        assertFalse(DnsConnectivityProbe.isValidResponse(noAnswers, noAnswers.size, 0xABCD))
    }

    @Test
    fun returnsOnlineQuicklyWhenOneDnsServerAnswers() = runBlocking {
        DatagramSocket(0, loopback).use { responder ->
            DatagramSocket(0, loopback).use { silent ->
                val serverThread = thread(isDaemon = true) {
                    val buf = ByteArray(512)
                    val req = DatagramPacket(buf, buf.size)
                    runCatching {
                        responder.receive(req)
                        val txId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                        val reply = dnsReply(txId = txId, isResponse = true, rcode = 0, anCount = 1)
                        responder.send(DatagramPacket(reply, reply.size, req.address, req.port))
                    }
                }
                val probe = DnsConnectivityProbe(
                    dnsServers = listOf(
                        InetSocketAddress(loopback, silent.localPort),
                        InetSocketAddress(loopback, responder.localPort),
                    ),
                    tcpFallbackServers = emptyList(),
                    udpTimeoutMs = 3_000,
                    udpAttempts = 1,
                )
                val started = System.nanoTime()
                val report = probe.check()
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                serverThread.join(1_000)

                assertEquals(DnsConnectivityProbe.Result.ONLINE, report.result)
                assertNotNull(report.via)
                assertTrue("expected quick early return, took $elapsedMs ms", elapsedMs < 1_500)
            }
        }
    }

    @Test
    fun usesExtraDnsServersSuchAsCarrierDns() = runBlocking {
        DatagramSocket(0, loopback).use { carrierDns ->
            DatagramSocket(0, loopback).use { silentPublic ->
                val serverThread = thread(isDaemon = true) {
                    val buf = ByteArray(512)
                    val req = DatagramPacket(buf, buf.size)
                    runCatching {
                        carrierDns.receive(req)
                        val txId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                        val reply = dnsReply(txId = txId, isResponse = true, rcode = 0, anCount = 1)
                        carrierDns.send(DatagramPacket(reply, reply.size, req.address, req.port))
                    }
                }
                val probe = DnsConnectivityProbe(
                    dnsServers = listOf(InetSocketAddress(loopback, silentPublic.localPort)),
                    tcpFallbackServers = emptyList(),
                    udpTimeoutMs = 1_500,
                    udpAttempts = 1,
                )
                val report = probe.check(extraDnsServers = listOf(InetSocketAddress(loopback, carrierDns.localPort)))
                serverThread.join(1_000)

                assertEquals(DnsConnectivityProbe.Result.ONLINE, report.result)
            }
        }
    }

    @Test
    fun rejectsServFailFromDisconnectedRouterAndReturnsOffline() = runBlocking {
        DatagramSocket(0, loopback).use { router ->
            router.soTimeout = 1_500
            val serverThread = thread(isDaemon = true) {
                val buf = ByteArray(512)
                repeat(2) {
                    val req = DatagramPacket(buf, buf.size)
                    runCatching {
                        router.receive(req)
                        val txId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                        val reply = dnsReply(txId = txId, isResponse = true, rcode = 2, anCount = 0)
                        router.send(DatagramPacket(reply, reply.size, req.address, req.port))
                    }
                }
            }
            val probe = DnsConnectivityProbe(
                dnsServers = listOf(InetSocketAddress(loopback, router.localPort)),
                tcpFallbackServers = emptyList(),
                udpTimeoutMs = 400,
                udpAttempts = 2,
            )
            val report = probe.check()
            serverThread.join(1_000)

            assertEquals(DnsConnectivityProbe.Result.OFFLINE, report.result)
        }
    }

    @Test
    fun returnsOfflineWhenAllServersAreSilent() = runBlocking {
        DatagramSocket(0, loopback).use { silent ->
            val probe = DnsConnectivityProbe(
                dnsServers = listOf(InetSocketAddress(loopback, silent.localPort)),
                tcpFallbackServers = emptyList(),
                udpTimeoutMs = 300,
                udpAttempts = 1,
            )
            assertEquals(DnsConnectivityProbe.Result.OFFLINE, probe.check().result)
        }
    }

    @Test
    fun fallsBackToTcpWithBoundSocketBeforeProtectWhenUdpDnsIsBlocked() = runBlocking {
        DatagramSocket(0, loopback).use { silentUdp ->
            ServerSocket(0, 1, loopback).use { tcpServer ->
                val acceptThread = thread(isDaemon = true) {
                    runCatching { tcpServer.accept().close() }
                }
                val boundBeforeProtect = AtomicBoolean(false)
                val probe = DnsConnectivityProbe(
                    dnsServers = listOf(InetSocketAddress(loopback, silentUdp.localPort)),
                    tcpFallbackServers = listOf(InetSocketAddress(loopback, tcpServer.localPort)),
                    udpTimeoutMs = 250,
                    udpAttempts = 1,
                    tcpTimeoutMs = 1_000,
                )
                val report = probe.check(
                    protectTcp = { socket ->
                        boundBeforeProtect.set(socket.isBound)
                        true
                    },
                )
                acceptThread.join(1_000)

                assertTrue("TCP socket must be bound before VpnService.protect()", boundBeforeProtect.get())
                assertEquals(DnsConnectivityProbe.Result.ONLINE, report.result)
            }
        }
    }

    @Test
    fun returnsUnknownWithoutSendingWhenSocketProtectionFails() = runBlocking {
        DatagramSocket(0, loopback).use { receiver ->
            receiver.soTimeout = 300
            val received = AtomicInteger(0)
            val receiverThread = thread(isDaemon = true) {
                val packet = DatagramPacket(ByteArray(512), 512)
                runCatching {
                    receiver.receive(packet)
                    received.incrementAndGet()
                }
            }
            val probe = DnsConnectivityProbe(
                dnsServers = listOf(InetSocketAddress(loopback, receiver.localPort)),
                tcpFallbackServers = listOf(InetSocketAddress(loopback, 1)),
                udpTimeoutMs = 300,
                udpAttempts = 1,
                tcpTimeoutMs = 300,
            )
            val report = probe.check(protectUdp = { false }, protectTcp = { false })
            receiverThread.join(1_000)

            assertEquals(DnsConnectivityProbe.Result.UNKNOWN, report.result)
            assertEquals(0, received.get())
        }
    }

    @Test
    fun networkDnsFilterExcludesLocalRouterOnWifiButAllowsCarrierDnsOnCellular() {
        val lanRouter = InetAddress.getByName("192.168.1.1")
        val carrierPrivate = InetAddress.getByName("10.200.1.1")
        val publicDns = InetAddress.getByName("8.8.8.8")
        val ulaIpv6 = InetAddress.getByName("fd00::1")
        val linkLocal = InetAddress.getByName("fe80::1")
        val localLoopback = InetAddress.getByName("127.0.0.1")

        // Wi-Fi: allow only public DNS, reject LAN routers and ULA/link-local.
        assertTrue(NetworkWatcher.isProbeableDns(publicDns, allowPrivate = false))
        assertFalse(NetworkWatcher.isProbeableDns(lanRouter, allowPrivate = false))
        assertFalse(NetworkWatcher.isProbeableDns(carrierPrivate, allowPrivate = false))
        assertFalse(NetworkWatcher.isProbeableDns(ulaIpv6, allowPrivate = false))
        assertFalse(NetworkWatcher.isProbeableDns(linkLocal, allowPrivate = false))
        assertFalse(NetworkWatcher.isProbeableDns(localLoopback, allowPrivate = false))

        // Cellular: allow carrier private DNS as well, still reject loopback/link-local.
        assertTrue(NetworkWatcher.isProbeableDns(publicDns, allowPrivate = true))
        assertTrue(NetworkWatcher.isProbeableDns(carrierPrivate, allowPrivate = true))
        assertFalse(NetworkWatcher.isProbeableDns(linkLocal, allowPrivate = true))
        assertFalse(NetworkWatcher.isProbeableDns(localLoopback, allowPrivate = true))
    }

    private fun dnsReply(txId: Int, isResponse: Boolean, rcode: Int, anCount: Int): ByteArray {
        val flags = (if (isResponse) 0x8000 else 0) or 0x0180 or (rcode and 0x0F)
        return ByteBuffer.allocate(12)
            .putShort((txId and 0xFFFF).toShort())
            .putShort(flags.toShort())
            .putShort(1) // QDCOUNT
            .putShort(anCount.toShort()) // ANCOUNT
            .putShort(0) // NSCOUNT
            .putShort(0) // ARCOUNT
            .array()
    }
}
