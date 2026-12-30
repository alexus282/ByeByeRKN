package com.dostup.app.data

import com.dostup.app.masque.MasqueRoute

/**
 * Buffers negative [RouteBook] updates during a route search so a mid-search internet outage can
 * discard every penalty instead of downgrading or blacklisting healthy routes.
 */
internal class RoutePenaltyBuffer {
    private val failedRoutes = mutableListOf<Candidate>()
    private val failedMasque = mutableListOf<MasqueRoute>()
    private var masqueUnreachableAt: Long? = null

    fun recordFailure(candidate: Candidate) {
        if (failedRoutes.none { it.sameRoute(candidate) }) failedRoutes += candidate
    }

    fun recordMasqueFailure(route: MasqueRoute) {
        if (route !in failedMasque) failedMasque += route
    }

    fun recordMasqueUnreachable(now: Long) {
        masqueUnreachableAt = now
    }

    fun clear() {
        failedRoutes.clear()
        failedMasque.clear()
        masqueUnreachableAt = null
    }

    fun hasPending(): Boolean =
        failedRoutes.isNotEmpty() || failedMasque.isNotEmpty() || masqueUnreachableAt != null

    /**
     * Applies all buffered penalties to [book], skipping any route that ended up succeeding.
     * Returns true if [book] was modified.
     */
    fun commitTo(book: RouteBook, succeeded: Candidate? = null, succeededMasque: MasqueRoute? = null): Boolean {
        if (!hasPending()) return false
        var changed = false
        for (route in failedRoutes) {
            if (!route.sameRoute(succeeded)) {
                book.recordFailure(route)
                changed = true
            }
        }
        for (route in failedMasque) {
            if (route != succeededMasque) {
                book.recordMasqueFailure(route)
                changed = true
            }
        }
        if (succeededMasque == null) {
            masqueUnreachableAt?.let {
                book.recordMasqueUnreachable(it)
                changed = true
            }
        }
        clear()
        return changed
    }
}
