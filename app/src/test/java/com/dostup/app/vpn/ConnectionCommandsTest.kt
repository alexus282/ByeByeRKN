package com.dostup.app.vpn

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ConnectionCommandsTest {
    private val warp = VpnStatus.Connected("warp", null, 0, true)
    private val psiphon = warp.copy(endpoint = "Psiphon", psiphonRegion = "FI")

    @Test fun changingActiveProviderRestartsInBothDirections() {
        assertEquals(ProviderChange.RECONNECT, providerChange(false, true, warp, true))
        assertEquals(ProviderChange.RECONNECT, providerChange(true, false, psiphon, true))
        for (status in listOf(VpnStatus.Working("search"), VpnStatus.Failed("retry"))) {
            assertEquals(ProviderChange.RECONNECT, providerChange(true, false, status, true))
        }
    }

    @Test fun idleChoiceNeverStartsVpn() {
        assertEquals(ProviderChange.SELECT, providerChange(false, true, VpnStatus.Disconnected, false))
        assertEquals(ProviderChange.SELECT, providerChange(true, false, VpnStatus.Failed("stopped"), false))
    }

    @Test fun ignoreCurrentChoiceAndTapsDuringStop() {
        assertEquals(ProviderChange.IGNORE, providerChange(true, true, psiphon, true))
        assertEquals(ProviderChange.IGNORE, providerChange(false, false, warp, true))
        assertEquals(ProviderChange.IGNORE, providerChange(true, false, VpnStatus.Disconnecting, false))
    }

    @Test fun rapidTapsOnlyRunLastChoiceAfterPreviousTunnelStops() = runBlocking {
        val commands = ConnectionCommands(this)
        val entered = CompletableDeferred<Unit>()
        val allowStop = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        withTimeout(3_000) {
            commands.replace {
                events += "warp"
                entered.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        allowStop.await()
                        events += "closed"
                    }
                }
            }
            entered.await()
            commands.replace { events += "psiphon" }
            yield()
            commands.replace { events += "warp again"; finished.complete(Unit) }
            yield()
            allowStop.complete(Unit)
            finished.await()
            assertEquals(listOf("warp", "closed", "warp again"), events)
        }
    }

    @Test fun explicitDisconnectCanReplaceQueuedSwitch() = runBlocking {
        val commands = ConnectionCommands(this)
        val events = mutableListOf<String>()
        commands.replace { events += "psiphon" }
        commands.replace { events += "stop" }
        yield()
        assertEquals(listOf("stop"), events)
    }
}
