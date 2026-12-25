package com.dostup.app.vpn

import com.dostup.app.data.Candidate
import com.dostup.app.data.Settings
import com.dostup.app.masque.MasqueTarget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A live route can be handed to the next command once, before teardown loses it. */
internal class ActiveWarp(
    private val networkHandle: Long?,
    private val quicSni: String,
    val candidate: Candidate? = null,
    val masque: MasqueTarget? = null,
) {
    init { require((candidate == null) != (masque == null)) }

    val endpoint get() = candidate?.endpoint ?: requireNotNull(masque).endpoint

    fun canReuse(settings: Settings, currentHandle: Long?): Boolean {
        if (!settings.psiphon || networkHandle == null || networkHandle != currentHandle) return false
        if (settings.quicSni != quicSni) return false
        return candidate?.matches(settings) ?: (settings.manualEndpoint == null && settings.obfuscation == null)
    }
}

internal fun Candidate.matches(settings: Settings) =
    (settings.obfuscation == null || params.obfuscation == settings.obfuscation) &&
        (settings.manualEndpoint == null || endpoint == settings.manualEndpoint)

/** A handoff skips only the probe. The regular tunnel and traffic checks still run. */
internal suspend fun searchWithHandoff(
    preferred: ActiveWarp?,
    attempt: suspend (ActiveWarp) -> Boolean,
    scan: suspend (alreadyTried: Candidate?) -> Boolean,
): Boolean {
    currentCoroutineContext().ensureActive()
    if (preferred != null) {
        val ok = attempt(preferred)
        currentCoroutineContext().ensureActive()
        if (ok) return true
    }
    // MASQUE tracks attempted transports separately in RouteSearch.
    return scan(preferred?.candidate)
}
