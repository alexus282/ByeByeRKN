package com.dostup.app.vpn

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A short disconnect must invalidate even an HTTPS check that is still in flight. */
internal class PsiphonLink(private val requested: String) {
    private val _interruptions = MutableStateFlow(0L)
    val interruptions = _interruptions.asStateFlow()
    @Volatile var region = ""
        private set
    @Volatile private var connected = false
    @Volatile var exited = false
        private set
    val ready get() = connected && !exited && (requested == "AUTO" || requested == region)

    fun connected() { connected = true }
    fun serverRegion(value: String) { region = value }

    // WARP can reconnect without a new server-region callback from Psiphon.
    fun upstreamLost() { _interruptions.update { it + 1 } }

    fun lost(exiting: Boolean = false) {
        if (exiting) exited = true
        connected = false
        region = ""
        _interruptions.update { it + 1 }
    }

    fun verifiedRegion(generation: Long, trace: ExitInfo, upstreamReady: Boolean): String? {
        if (!ready || !upstreamReady || trace.warp || trace.country.isBlank()) return null
        return region.ifBlank { trace.country }.takeIf { generation == interruptions.value }
    }
}

internal enum class ChainResult { WARP_UNAVAILABLE, PSIPHON_FAILED, CONNECTED }

/** A missing or lost WARP route cannot turn into a stand-alone Psiphon session. */
internal suspend fun connectPsiphonRoute(
    acquireWarp: suspend () -> WarpUpstream?,
    start: suspend (WarpUpstream) -> Boolean,
): ChainResult {
    val warp = acquireWarp()
    currentCoroutineContext().ensureActive()
    if (warp == null) return ChainResult.WARP_UNAVAILABLE
    return if (start(warp)) ChainResult.CONNECTED else ChainResult.PSIPHON_FAILED
}
