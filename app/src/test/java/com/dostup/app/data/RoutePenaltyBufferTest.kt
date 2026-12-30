package com.dostup.app.data

import com.dostup.app.awg.Obfuscation
import com.dostup.app.masque.MasqueRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePenaltyBufferTest {
    private val now = 1_800_000_000_000L
    private fun candidate(endpoint: String, mask: Obfuscation = Obfuscation.QUIC) =
        Candidate(endpoint, mask.params(), rttMs = 40)

    @Test
    fun discardingBufferOnOfflineLeavesRouteBookUntouched() {
        val book = RouteBook()
        val good1 = candidate("162.159.192.1:2408")
        val good2 = candidate("188.114.97.1:4500")
        book.recordSuccess(good1, RouteCheck.PASSED, now)
        book.recordSuccess(good2, RouteCheck.PASSED, now)
        book.recordMasqueSuccess(MasqueRoute.HTTP3, RouteCheck.PASSED, now)

        val buffer = RoutePenaltyBuffer()
        // Simulate 3 searches interrupted by mid-search internet outages.
        repeat(RouteBook.MAX_FAILURES + 1) {
            buffer.recordFailure(good1)
            buffer.recordFailure(good2)
            buffer.recordMasqueFailure(MasqueRoute.HTTP3)
            buffer.recordMasqueUnreachable(now + it)
            buffer.clear()
        }

        assertEquals(2, book.knownGood(now).size)
        assertEquals(MasqueRoute.HTTP3, book.knownMasque(now))
        assertFalse(book.isMasqueFailing(now))
    }

    @Test
    fun commitAppliesOnlyFailedRoutesAndSkipsSucceededRoute() {
        val book = RouteBook()
        val broken = candidate("162.159.192.1:2408")
        val recovered = candidate("188.114.97.1:4500")
        book.recordSuccess(broken, RouteCheck.PASSED, now)
        book.recordSuccess(recovered, RouteCheck.PASSED, now)
        book.recordMasqueSuccess(MasqueRoute.HTTP3, RouteCheck.PASSED, now)

        val buffer = RoutePenaltyBuffer()
        // Even if recorded twice in the same search, broken only gets penalized once.
        buffer.recordFailure(broken)
        buffer.recordFailure(broken)
        buffer.recordFailure(recovered)
        buffer.recordMasqueFailure(MasqueRoute.HTTP3)
        buffer.recordMasqueUnreachable(now + 1000)

        assertTrue(buffer.commitTo(book, succeeded = recovered, succeededMasque = MasqueRoute.HTTP3))
        assertFalse(buffer.hasPending())

        // recovered had 0 failures, so it comes first; broken had 1 failure (still below MAX_FAILURES).
        val ordered = book.knownGood(now)
        assertEquals(listOf(recovered.endpoint, broken.endpoint), ordered.map { it.endpoint })
        assertNotNull(book.knownMasque(now))
        assertFalse(book.isMasqueFailing(now + 1000))
    }

    @Test
    fun commitWhenOnlineSearchFailsRecordsMasqueUnreachableAndDropsRepeatedlyBrokenRoute() {
        val book = RouteBook()
        val broken = candidate("162.159.192.1:2408")
        book.recordSuccess(broken, RouteCheck.PASSED, now)
        book.recordMasqueSuccess(MasqueRoute.HTTP3, RouteCheck.PASSED, now)

        repeat(RouteBook.MAX_FAILURES) { attempt ->
            val buffer = RoutePenaltyBuffer()
            buffer.recordFailure(broken)
            buffer.recordMasqueFailure(MasqueRoute.HTTP3)
            buffer.recordMasqueUnreachable(now + attempt * 10_000L)
            assertTrue(buffer.commitTo(book))
        }

        assertTrue(book.knownGood(now).isEmpty())
        assertNull(book.knownMasque(now))
        assertTrue(book.isMasqueFailing(now + 30_000L))
    }
}
