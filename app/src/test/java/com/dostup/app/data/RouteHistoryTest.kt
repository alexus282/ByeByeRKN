package com.dostup.app.data

import com.dostup.app.awg.Obfuscation
import com.dostup.app.masque.MasqueRoute
import com.dostup.app.masque.MasqueTarget
import org.junit.Assert.*
import org.junit.Test

class RouteHistoryTest {
    private val saved = mutableMapOf<String, String>()
    private val normal = Settings()
    private val quick = normal.copy(quickConnect = true)
    private val psiphon = quick.copy(psiphon = true)
    private val now = 1_800_000_000_000L
    private val warp = Candidate("162.159.192.1:2408", Obfuscation.STUN.params(), 23)
    private val other = Candidate("162.159.193.2:500", Obfuscation.DNS.params(), 22, 1200)

    private fun open(settings: Settings, network: String = "wifi:test") =
        RouteHistory(network, settings, saved::get) { key, json -> saved[key] = json }

    @Test fun oldKeysAndQuickSeedRemainCompatible() {
        val history = open(normal)
        history.book.recordSuccess(warp, RouteCheck.RUSSIAN_EXIT, now)
        history.warpSucceeded()
        assertTrue("routes:wifi:test" in saved)
        assertTrue(open(normal).book.knownGood(now).isEmpty())
        val fast = open(quick)
        assertTrue(fast.book.knownGood(now).single().sameRoute(warp))
        fast.book.recordSuccess(other, RouteCheck.QUICK, now + 1)
        fast.warpSucceeded()
        assertTrue("routes:quick:wifi:test" in saved)
        assertTrue(open(psiphon).book.knownGood(now + 2).isEmpty())
    }

    @Test fun onlyConfirmedPsiphonSuccessPersistsOnTheSameNetwork() {
        val fast = open(quick)
        fast.book.recordSuccess(warp, RouteCheck.QUICK, now)
        fast.warpSucceeded()
        val before = saved.toMap()
        val chain = open(psiphon)
        chain.book.recordSuccess(other, RouteCheck.QUICK, now)
        chain.warpSucceeded()
        assertEquals(before, saved)
        chain.save()
        val restored = open(psiphon.copy(quickConnect = false)).book.knownGood(now).single()
        assertEquals(other.toJson(), restored.toJson())
        assertTrue(open(psiphon, "cell:test").book.known(now).isEmpty())
        assertTrue(open(psiphon).book.known(now + RouteBook.ROUTE_TTL_MS).isEmpty())
        assertTrue(open(quick).book.knownGood(now).single().sameRoute(warp))
        assertTrue(saved.keys.all { it.startsWith(RouteHistory.PREFIX) })
    }

    @Test fun failuresAndMasqueTargetsDoNotLeakBetweenProviders() {
        val target = MasqueTarget(MasqueRoute.HTTP2, "192.0.2.1:443", "example.org")
        for (settings in listOf(psiphon, quick)) {
            val history = open(settings)
            history.book.recordSuccess(warp, RouteCheck.QUICK, now)
            if (settings.psiphon) history.book.recordMasqueSuccess(target.route, RouteCheck.QUICK, now + 1, target)
            history.save()
        }
        val chain = open(psiphon)
        assertEquals(target, chain.book.savedTarget(now + 2))
        assertTrue(chain.book.preferMasque(now + 2))
        assertNull(open(quick).book.savedTarget(now + 2))
        repeat(RouteBook.MAX_FAILURES) { chain.book.recordFailure(warp) }
        chain.book.recordMasqueUnreachable(now + 2)
        chain.save()
        assertTrue(open(psiphon).book.known(now + 3).isEmpty())
        assertFalse(open(quick).book.isMasqueFailing(now + 3))
        assertTrue(open(quick).book.knownGood(now + 3).single().sameRoute(warp))
    }
}
