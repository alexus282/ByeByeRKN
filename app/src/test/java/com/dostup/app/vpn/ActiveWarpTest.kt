package com.dostup.app.vpn

import com.dostup.app.awg.Obfuscation
import com.dostup.app.data.Candidate
import com.dostup.app.data.Settings
import com.dostup.app.masque.MasqueRoute
import com.dostup.app.masque.MasqueTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ActiveWarpTest {
    private val settings = Settings(psiphon = true)
    private val candidate = Candidate("162.159.192.1:2408", Obfuscation.STUN.params(), 21, 1200)
    private val awg = ActiveWarp(42, "", candidate = candidate)
    private val target = MasqueTarget(MasqueRoute.HTTP2, "192.0.2.1:443", "example.org")
    private val masque = ActiveWarp(42, "", masque = target)

    @Test fun passesTheExactWorkingConfigurationBeforeAnyScan() = runBlocking {
        for (live in listOf(awg, masque)) {
            assertTrue(live.canReuse(settings, 42))
            assertTrue(searchWithHandoff(live, {
                assertSame(live, it)
                if (it.masque != null) assertSame(target, it.masque)
                else assertSame(candidate, it.candidate)
                true
            }, { error("unexpected scan") }))
        }
    }

    @Test fun rejectedCandidateFallsBackOnceAndIsExcludedFromProbes() = runBlocking {
        val events = mutableListOf<String>()
        val success = searchWithHandoff(awg, {
            events += "attempt"
            false
        }, {
            events += "scan"
            assertTrue(candidate.sameRoute(it))
            true
        })
        assertTrue(success)
        assertEquals(listOf("attempt", "scan"), events)
    }

    @Test fun normalStartupScansWithoutAnExtraAttempt() = runBlocking {
        assertFalse(searchWithHandoff(null, { error("unexpected handoff") }, { assertNull(it); false }))
    }

    @Test fun cancellationDuringNativeAttemptNeverStartsAScan() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                searchWithHandoff(awg, { cancel(); false }, { error("scan after cancel") })
            }
        }
    }

    @Test fun wrongNetworkProviderOrSniCannotInheritLiveRoute() {
        for (live in listOf(awg, masque)) {
            assertFalse(live.canReuse(settings, 43))
            assertFalse(live.canReuse(settings, null))
            assertFalse(live.canReuse(settings.copy(psiphon = false), 42))
            assertFalse(live.canReuse(settings.copy(quicSni = "changed.example"), 42))
        }
        assertFalse(ActiveWarp(null, "", candidate = candidate).canReuse(settings, null))
    }

    @Test fun respectsPinnedWarpSettings() {
        val pinned = settings.copy(manualEndpoint = candidate.endpoint, obfuscation = Obfuscation.STUN)
        assertTrue(awg.canReuse(pinned, 42))
        assertFalse(awg.canReuse(pinned.copy(obfuscation = Obfuscation.DNS), 42))
        assertFalse(awg.canReuse(pinned.copy(manualEndpoint = "192.0.2.1:500"), 42))
        assertFalse(masque.canReuse(pinned, 42))
    }
}
