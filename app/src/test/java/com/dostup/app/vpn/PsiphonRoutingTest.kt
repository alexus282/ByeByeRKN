package com.dostup.app.vpn

import com.dostup.app.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PsiphonRoutingTest {
    private val proxy = WarpUpstream(10080, "a".repeat(36))
    private val trace = ExitInfo("FRA", "DE", "192.0.2.1", false)

    @Test fun onlyStartAfterWarpIsAvailable() = runBlocking {
        val events = mutableListOf<String>()
        val result = connectPsiphonRoute(
            acquireWarp = { events += "warp"; proxy },
            start = {
                assertSame(proxy, it)
                events += "psiphon"
                true
            },
        )
        assertEquals(ChainResult.CONNECTED, result)
        assertEquals(listOf("warp", "psiphon"), events)
    }

    @Test fun unavailableWarpNeverStartsPsiphon() = runBlocking {
        val result = connectPsiphonRoute({ null }, { error("unexpected direct launch") })
        assertEquals(ChainResult.WARP_UNAVAILABLE, result)
    }

    @Test fun workingWarpAloneIsNotSuccessAndDoesNotTriggerDirect() = runBlocking {
        var starts = 0
        val result = connectPsiphonRoute({ proxy }) { starts++; false }
        assertEquals(1, starts)
        assertEquals(ChainResult.PSIPHON_FAILED, result)
    }

    @Test fun cancelledSearchDoesNotLaunchPsiphon() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                connectPsiphonRoute({ throw CancellationException() }, { error("unexpected start") })
            }
        }
    }

    @Test fun allRegionsUseOnlyTheWarpProxy() {
        assertEquals("DE", Settings().psiphonRegion)
        for (region in listOf("DE", "FI", "AUTO")) {
            val config = JSONObject(psiphonConfig(42, region, proxy))
            assertEquals(region.takeUnless { it == "AUTO" }.orEmpty(), config.optString("EgressRegion"))
            assertEquals(42, config.getInt("PacketTunnelTunFileDescriptor"))
            assertEquals("http://warp:${proxy.token}@127.0.0.1:10080", config.getString("UpstreamProxyURL"))
            assertFalse(config.has("InitialLimitTunnelProtocols"))
            assertTrue(config.getBoolean("DisableLocalSocksProxy"))
            assertTrue(config.getBoolean("DisableLocalHTTPProxy"))
        }
    }

    @Test fun reconnectRequiresFreshRegionAndEndToEndProof() {
        val link = PsiphonLink("DE")
        link.connected()
        assertFalse(link.ready)
        link.serverRegion("DE")
        val first = link.interruptions.value
        assertEquals("DE", link.verifiedRegion(first, trace, true))
        link.lost()
        assertFalse(link.ready)
        assertNull(link.verifiedRegion(first, trace, true))
        link.connected()
        assertFalse(link.ready)
        link.serverRegion("FI")
        assertFalse(link.ready)
        link.serverRegion("DE")
        val second = link.interruptions.value
        assertNull(link.verifiedRegion(first, trace, true))
        assertNull(link.verifiedRegion(second, trace, false))
        assertNull(link.verifiedRegion(second, trace.copy(warp = true), true))
        assertEquals("DE", link.verifiedRegion(second, trace, true))
    }

    @Test fun upstreamLossInvalidatesPendingCheckEvenIfPsiphonDidNotNotice() {
        val link = PsiphonLink("DE")
        link.serverRegion("DE")
        link.connected()
        val before = link.interruptions.value
        link.upstreamLost()
        val after = link.interruptions.value
        assertNull(link.verifiedRegion(after, trace, false))
        assertNull(link.verifiedRegion(before, trace, true))
        assertEquals("DE", link.verifiedRegion(after, trace, true))
    }

    @Test fun autoRegionIsRefreshedAndExitIsTerminal() {
        val link = PsiphonLink("AUTO")
        link.serverRegion("FI")
        link.connected()
        assertEquals("FI", link.verifiedRegion(0, trace, true))
        link.lost()
        link.connected()
        assertEquals("DE", link.verifiedRegion(1, trace, true))
        link.lost(exiting = true)
        link.connected()
        assertFalse(link.ready)
        assertNull(link.verifiedRegion(2, trace, true))
    }
}
