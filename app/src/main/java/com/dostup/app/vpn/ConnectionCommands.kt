package com.dostup.app.vpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class ProviderChange { IGNORE, SELECT, RECONNECT }

internal fun providerChange(
    currentPsiphon: Boolean, requestedPsiphon: Boolean, status: VpnStatus, wanted: Boolean,
): ProviderChange = when {
    currentPsiphon == requestedPsiphon || status == VpnStatus.Disconnecting -> ProviderChange.IGNORE
    status == VpnStatus.Disconnected || !wanted -> ProviderChange.SELECT
    else -> ProviderChange.RECONNECT
}

/**
 * A cancelled native call may still be unwinding. One mutex covers the entire job,
 * including its cleanup, even when another tap cancels a queued replacement.
 */
internal class ConnectionCommands(private val scope: CoroutineScope) {
    private val tunnel = Mutex()
    @Volatile private var job: Job? = null
    val active get() = job?.isActive == true

    @Synchronized
    fun replace(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            tunnel.withLock {
                ensureActive()
                block()
            }
        }
    }

    fun cancel() { job?.cancel() }
}
