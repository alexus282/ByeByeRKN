package com.dostup.app.data

/** One search owns one independent book. Keep existing WARP keys across upgrades. */
internal class RouteHistory(
    network: String,
    settings: Settings,
    read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private val psiphon = settings.psiphon
    private val key = when {
        psiphon -> "${PREFIX}psiphon:$network"
        settings.quickConnect -> "${PREFIX}quick:$network"
        else -> PREFIX + network
    }

    val book = read(key)?.let(RouteBook::fromJson) ?: when {
        !psiphon && settings.quickConnect -> read(PREFIX + network)?.let(RouteBook::fromJson)?.forQuickConnect()
        else -> null
    } ?: RouteBook()

    fun save() = write(key, book.toJson())

    // Psiphon can still fail after a working WARP proxy is found. Commit that
    // success only after the application has verified the complete route.
    fun warpSucceeded() {
        if (!psiphon) save()
    }

    companion object {
        const val PREFIX = "routes:"
    }
}
