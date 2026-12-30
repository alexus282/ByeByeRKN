package com.dostup.app.vpn

import com.dostup.app.data.Settings
import org.amnezia.awg.backend.LanBypassRoutes
import org.amnezia.awg.config.InetNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.InetAddress

class LanBypassRoutesTest {
    @Test
    fun allowLanIsEnabledByDefault() {
        assertTrue(Settings().allowLan)
    }

    @Test
    fun publicIpv4RoutesPartitionAllNonLanAddressesWithoutGapsOrOverlaps() {
        val publicV4 = LanBypassRoutes.PUBLIC_V4
        val excludedV4 = LanBypassRoutes.EXCLUDED_V4.filter { it.mask != 32 } + InetNetwork.parse("240.0.0.0/4")

        val all = (publicV4 + excludedV4).map { toRange(it, 32) }.sortedBy { it.first }
        var cursor = BigInteger.ZERO
        for ((start, end) in all) {
            assertEquals("gap or overlap at $cursor", cursor, start)
            cursor = end.add(BigInteger.ONE)
        }
        assertEquals(BigInteger.ONE.shiftLeft(32), cursor)
    }

    @Test
    fun publicIpv6RoutesPartitionAllNonLanAddressesWithoutGapsOrOverlaps() {
        val all = (LanBypassRoutes.PUBLIC_V6 + LanBypassRoutes.EXCLUDED_V6)
            .map { toRange(it, 128) }
            .sortedBy { it.first }
        var cursor = BigInteger.ZERO
        for ((start, end) in all) {
            assertEquals("gap or overlap at $cursor", cursor, start)
            cursor = end.add(BigInteger.ONE)
        }
        assertEquals(BigInteger.ONE.shiftLeft(128), cursor)
    }

    @Test
    fun ipv4BoundaryAddressesMatchExpectedRouting() {
        val mustRouteThroughVpn = listOf(
            "1.1.1.1", "8.8.8.8", "9.255.255.255", "11.0.0.0",
            "162.159.192.1", "169.253.255.255", "169.255.0.0",
            "172.15.255.255", "172.32.0.0",
            "192.167.255.255", "192.169.0.0", "223.255.255.255",
        )
        val mustBypassVpn = listOf(
            "10.0.0.0", "10.0.0.1", "10.255.255.255",
            "169.254.0.0", "169.254.1.1", "169.254.255.255",
            "172.16.0.0", "172.20.10.1", "172.31.255.255",
            "192.168.0.0", "192.168.1.1", "192.168.255.255",
            "224.0.0.251", // mDNS (Chromecast / Google TV / printers)
            "239.255.255.250", // SSDP / DLNA
            "255.255.255.255", // Limited broadcast
        )
        for (ip in mustRouteThroughVpn) {
            assertTrue("$ip should be in PUBLIC_V4", contains(LanBypassRoutes.PUBLIC_V4, ip, 32))
            assertFalse("$ip should not be in EXCLUDED_V4", contains(LanBypassRoutes.EXCLUDED_V4, ip, 32))
        }
        for (ip in mustBypassVpn) {
            assertFalse("$ip should not be in PUBLIC_V4", contains(LanBypassRoutes.PUBLIC_V4, ip, 32))
            assertTrue("$ip should be in EXCLUDED_V4", contains(LanBypassRoutes.EXCLUDED_V4, ip, 32))
        }
    }

    @Test
    fun ipv6BoundaryAddressesMatchExpectedRouting() {
        val mustRouteThroughVpn = listOf(
            "2606:4700:4700::1111", "2001:4860:4860::8888", "fbff:ffff::1", "fe00::1", "fec0::1",
        )
        val mustBypassVpn = listOf(
            "fc00::1", "fd12:3456::1", "fe80::1", "febf::1", "ff02::fb",
        )
        for (ip in mustRouteThroughVpn) {
            assertTrue("$ip should be in PUBLIC_V6", contains(LanBypassRoutes.PUBLIC_V6, ip, 128))
            assertFalse("$ip should not be in EXCLUDED_V6", contains(LanBypassRoutes.EXCLUDED_V6, ip, 128))
        }
        for (ip in mustBypassVpn) {
            assertFalse("$ip should not be in PUBLIC_V6", contains(LanBypassRoutes.PUBLIC_V6, ip, 128))
            assertTrue("$ip should be in EXCLUDED_V6", contains(LanBypassRoutes.EXCLUDED_V6, ip, 128))
        }
    }

    private fun toRange(network: InetNetwork, bits: Int): Pair<BigInteger, BigInteger> {
        val ip = BigInteger(1, network.address.address)
        val hostBits = bits - network.mask
        val mask = BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE)
        val start = ip.andNot(mask)
        val end = start.or(mask)
        return start to end
    }

    private fun contains(networks: List<InetNetwork>, ip: String, bits: Int): Boolean {
        val value = BigInteger(1, InetAddress.getByName(ip).address)
        return networks.any { net ->
            val (start, end) = toRange(net, bits)
            value >= start && value <= end
        }
    }
}
