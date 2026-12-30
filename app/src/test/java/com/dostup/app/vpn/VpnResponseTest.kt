package com.dostup.app.vpn

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import javax.net.SocketFactory

class VpnResponseTest {
    @Test
    fun missingRegionIsSeparateFromTrafficVerification() {
        assertEquals(null, ExitInfo.parse("bad gateway"))
        val verified = ExitInfo.parse("warp=plus\nloc=RU")!!
        assertTrue(verified.warp)
        assertFalse(verified.hasRegion)
        assertFalse(ExitInfo.parse("colo=\nwarp=on")!!.hasRegion)
        assertTrue(ExitInfo.parse("colo=MAD\nwarp=on")!!.hasRegion)
    }

    @Test
    fun medianRejectsSingleSamplesAndIgnoresOutliers() {
        assertEquals(31L, VpnResponse.median(listOf(394L, 28L, 31L)))
        assertEquals(30L, VpnResponse.median(listOf(null, 32L, 28L)))
        assertEquals(null, VpnResponse.median(listOf(null, null, 50L)))
    }

    @Test
    fun onlyVerifiedWarpRepliesCount() = runBlocking {
        ServerSocket().use { server ->
            server.bind(InetSocketAddress("127.0.0.1", 0))
            server.soTimeout = 5_000
            val replies = async(Dispatchers.IO) {
                repeat(6) { index ->
                    server.accept().use { socket ->
                        socket.soTimeout = 3_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { /* drain headers */ }
                        val body = if (index < 3) "warp=on" else "warp=off"
                        val response = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
            }
            val url = "http://127.0.0.1:${server.localPort}/trace"
            assertTrue(VpnResponse.measure(SocketFactory.getDefault(), url) != null)
            assertEquals(null, VpnResponse.measure(SocketFactory.getDefault(), url))
            replies.await()
        }
    }

    @Test
    fun sessionFallsBackToSecondUrlAndReportsInitialSampleImmediately() = runBlocking {
        ServerSocket().use { server ->
            server.bind(InetSocketAddress("127.0.0.1", 0))
            server.soTimeout = 5_000
            val replies = async(Dispatchers.IO) {
                repeat(3) {
                    server.accept().use { socket ->
                        socket.soTimeout = 3_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { /* drain headers */ }
                        val body = "warp=on"
                        val response = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
            }
            val closedPort = ServerSocket(0).use { it.localPort }
            val session = VpnResponse.Session(
                SocketFactory.getDefault(),
                listOf("http://127.0.0.1:$closedPort/trace", "http://127.0.0.1:${server.localPort}/trace"),
            )
            try {
                var initial: Long? = null
                val first = session.probe(onInitial = { initial = it })
                val second = session.probe()
                assertTrue(initial != null)
                assertTrue(first != null)
                assertTrue(second != null)
            } finally {
                session.close()
            }
            replies.await()
        }
    }
}
