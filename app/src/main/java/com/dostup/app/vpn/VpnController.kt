package com.dostup.app.vpn

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import com.dostup.app.R
import com.dostup.app.awg.Obfuscation
import com.dostup.app.awg.QuicMask
import com.dostup.app.awg.SplitRule
import com.dostup.app.awg.WarpConfig
import com.dostup.app.data.Candidate
import com.dostup.app.data.RouteCheck
import com.dostup.app.data.Settings
import com.dostup.app.data.SplitMode
import com.dostup.app.data.Store
import com.dostup.app.masque.MasqueRoute
import com.dostup.app.masque.MasqueTarget
import com.dostup.app.masque.MasqueTunnel
import com.dostup.app.probe.EndpointScanner
import com.dostup.app.probe.HandshakeProbe
import com.dostup.app.probe.TelegramProbe
import com.dostup.app.probe.WarpEndpoints
import com.dostup.app.split.AppCatalog
import com.dostup.app.telegram.TelegramProxies
import com.dostup.app.warp.MasqueAccount
import com.dostup.app.warp.WarpAccount
import com.dostup.app.warp.WarpApi
import com.dostup.app.warp.WarpApiException
import com.dostup.app.warp.WarpPlusResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.amnezia.awg.backend.BackendException
import org.amnezia.awg.backend.GoBackend
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.config.Config
import org.amnezia.awg.crypto.Key
import org.json.JSONArray
import java.io.BufferedReader
import java.io.StringReader
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit

sealed interface VpnStatus {
    data object Disconnected : VpnStatus
    data object Disconnecting : VpnStatus
    data class Working(val stage: String) : VpnStatus
    data class Connected(
        val endpoint: String,
        val obfuscation: Obfuscation?,
        val since: Long,
        /** False when the handshake worked but the traffic check through WARP did not. */
        val verified: Boolean,
        val check: RouteCheck? = null,
        /** Set when the connection is MASQUE rather than AmneziaWG. */
        val masque: MasqueRoute? = null,
        val reserve: Boolean = false,
        val psiphonRegion: String? = null,
    ) : VpnStatus
    data class Failed(val message: String) : VpnStatus
}

class VpnController(private val context: Context, private val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val backend by lazy { GoBackend(context) }
    private val backendLock = Any()
    private val api = WarpApi()
    // No connection reuse: after a tunnel swap an old connection may point at another data centre.
    private val traceClient = OkHttpClient.Builder()
        .connectTimeout(TRACE_CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .callTimeout(TRACE_TIMEOUT_S, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .build()

    private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    val status: StateFlow<VpnStatus> = _status.asStateFlow()
    private val _traffic = MutableStateFlow(Traffic())
    val traffic: StateFlow<Traffic> = _traffic.asStateFlow()
    /** Where traffic currently leaves Cloudflare, from the last successful check. */
    private val _exit = MutableStateFlow<ExitInfo?>(null)
    val exit: StateFlow<ExitInfo?> = _exit.asStateFlow()

    private val commands = ConnectionCommands(scope)
    private var monitorJob: Job? = null
    private var networkCheckJob: Job? = null
    private var retryJob: Job? = null
    private var retryDelayS = FIRST_RETRY_S
    private var tunnelUp = false
    /** The tunnel that is up passed the traffic check; false for one that only exists. */
    @Volatile private var tunnelCarries = false
    private var establishFailures = 0
    @Volatile private var activeWarp: ActiveWarp? = null
    private val current get() = activeWarp?.candidate
    private val currentMasque get() = activeWarp?.masque?.route
    private val masque by lazy {
        MasqueTunnel(
            context,
            onDisconnected = { psiphon?.link?.upstreamLost() },
            onTelegramConfirmed = { store.preferredTelegramProxy = it },
        )
    }
    /** A foreign engine (MASQUE, AWG with MTProxy or Psiphon) owns the Android interface. */
    @Volatile private var masqueUp = false
    private var buildingUpstream = false
    @Volatile private var psiphon: PsiphonSession? = null
    /** The route the MASQUE core runs, connected or not. */
    private var runningMasque: MasqueTarget? = null
    private var lastAutoSearchAt = 0L
    private val networks = NetworkWatcher(context, ::onNetworkChanged)

    private val tunnel = object : Tunnel {
        // Shown as the session name in Android's VPN dialog; must match Tunnel.NAME_PATTERN.
        override fun getName() = "ByeByeRKN"

        override fun onStateChange(newState: Tunnel.State) {
            if (newState == Tunnel.State.DOWN) {
                tunnelUp = false
                tunnelCarries = false
                // The VpnService went away under the MASQUE core: nothing is left for it to carry.
                if (masqueUp) {
                    if (psiphon != null || buildingUpstream) {
                        store.wantConnected = false
                        commands.cancel()
                        monitorJob?.cancel()
                        _status.value = VpnStatus.Disconnected
                    }
                    scope.launch { stopMasque() }
                }
                // Revoked by the system or replaced by another VPN app: don't fight over it.
                if (_status.value is VpnStatus.Connected) {
                    monitorJob?.cancel()
                    activeWarp = null
                    store.wantConnected = false
                    _status.value = VpnStatus.Disconnected
                }
            }
        }
    }

    init {
        scope.launch { status.collect { Log.i(TAG, "status: $it") } }
        networks.start()
    }

    val awgVersion: String get() = runCatching { backend.version }.getOrDefault("?")

    val telegramProxyAvailable: Boolean get() = masque.available
    private var telegramAdapter = false
    private var telegramPrimed = false

    fun setTelegramProxyEnabled(enabled: Boolean) {
        store.telegramProxyEnabled = enabled
        if (store.wantConnected && !store.settings.value.psiphon && store.customConfig == null) reconnect()
    }

    fun connect() = synchronized(commands) {
        if (commands.active || _status.value == VpnStatus.Disconnecting) return@synchronized
        store.wantConnected = true
        retryJob?.cancel()
        _status.value = VpnStatus.Working(text(R.string.status_connecting))
        commands.replace { connectInternal() }
    }

    fun disconnect() = synchronized(commands) {
        if (_status.value == VpnStatus.Disconnecting) return@synchronized
        _status.value = VpnStatus.Disconnecting
        store.wantConnected = false
        retryJob?.cancel()
        networkCheckJob?.cancel()
        monitorJob?.cancel()
        retryDelayS = FIRST_RETRY_S
        commands.replace {
            bringDown()
            _status.value = VpnStatus.Disconnected
        }
    }

    /** A selection while offline is just a preference. Keep an active VPN in the foreground. */
    fun selectProvider(usePsiphon: Boolean) = synchronized(commands) {
        val status = _status.value
        val change = providerChange(store.settings.value.psiphon, usePsiphon, status, store.wantConnected)
        if (change == ProviderChange.IGNORE) return@synchronized
        val handoff = activeWarp?.takeIf {
            usePsiphon && tunnelCarries && status is VpnStatus.Connected && status.verified &&
                status.psiphonRegion == null && status.endpoint == it.endpoint
        }
        store.updateSettings { it.copy(psiphon = usePsiphon) }
        if (change == ProviderChange.RECONNECT) {
            networkCheckJob?.cancel()
            retryDelayS = FIRST_RETRY_S
            restart(text(R.string.status_reconnecting), switchProvider = true, handoff = handoff)
        } else if (_status.value is VpnStatus.Failed) {
            _status.value = VpnStatus.Disconnected
        }
    }

    /** Re-applies settings (split tunnel, DNS, ...) by connecting again. */
    fun reconnect() = synchronized(commands) {
        if (store.wantConnected) restart(text(R.string.status_reconnecting))
    }

    private fun restart(stage: String, switchProvider: Boolean = false, handoff: ActiveWarp? = null) {
        retryJob?.cancel()
        monitorJob?.cancel()
        _status.value = VpnStatus.Working(stage)
        commands.replace {
            if (switchProvider) bringDown(keepService = true)
            currentCoroutineContext().ensureActive()
            if (!store.wantConnected) return@replace
            _status.value = VpnStatus.Working(stage)
            connectInternal(handoff = handoff)
        }
    }

    /** Forgets everything learned about routes, so the next connection searches from scratch. */
    fun forgetServer() {
        store.lastGood = null
        store.clearRouteBooks()
    }

    fun resetAccount() {
        store.account = null
        store.masqueAccount = null
        store.clearMasqueRegistrationAttempts()
        forgetServer()
    }

    /** Debug builds only: pretend the current route died, to exercise the failover path. */
    fun debugFailover() = failover(text(R.string.reason_failover_test))

    /** Debug builds only: connects over one MASQUE route directly, skipping AmneziaWG. */
    fun debugMasque(route: MasqueRoute, endpoint: String? = null) {
        store.wantConnected = true
        commands.replace {
            monitorJob?.cancel()
            try {
                val settings = store.settings.value
                val account = ensureMasqueAccount() ?: run {
                    _status.value = VpnStatus.Failed(text(R.string.err_register))
                    return@replace
                }
                _status.value = VpnStatus.Working(text(R.string.st_connecting_masque, route.title))
                val target = masqueTarget(account, route, settings, endpoint = endpoint)
                val outcome = tryMasque(account, target, settings, splitRule(settings))
                Log.i(TAG, "debug masque $route ${endpoint ?: account.endpointV4}: $outcome exit=${_exit.value?.colo} ($lastStages)")
                if (outcome == Outcome.OK) {
                    publishWarp(ActiveWarp(null, settings.quicSni, masque = target), checkRoute(settings.quickConnect))
                } else {
                    bringDown()
                    _status.value = VpnStatus.Failed("MASQUE ($route): $outcome, ${masque.lastError ?: "no error"}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "debug masque failed", e)
                bringDown()
                _status.value = VpnStatus.Failed("MASQUE: ${e.message}")
            }
        }
    }

    /** The config the app would use right now, for sharing with other AmneziaWG clients. */
    suspend fun exportConfig(): String {
        store.customConfig?.let { return it }
        val account = ensureAccount()
        val settings = store.settings.value
        val candidate = store.lastGood?.takeIf { it.matches(settings) } ?: Candidate(
            settings.manualEndpoint ?: "162.159.192.1:2408",
            (settings.obfuscation ?: Obfuscation.QUIC).params(settings.quicSni),
            null,
        )
        return WarpConfig.render(
            account, candidate.endpoint, candidate.params, settings.dns.servers, splitRule(settings), candidate.mtu,
        )
    }

    private fun ensureAccount(): WarpAccount = store.account ?: run {
        _status.value = VpnStatus.Working(text(R.string.st_registering))
        api.register(onRetry = { _status.value = VpnStatus.Working(text(R.string.st_registering_retry)) })
            .also(::adoptAccount)
    }

    private fun adoptAccount(account: WarpAccount) {
        store.account = account
        store.lastRegisterAt = System.currentTimeMillis()
        bindWarpPlus { api.applyLicense(account, it) }
    }

    /** A fresh device starts as free WARP: the stored WARP+ key, if any, goes on it too. */
    private fun bindWarpPlus(apply: (String) -> WarpPlusResult) {
        val key = store.warpPlusKey ?: return
        runCatching { apply(key) }
            .onSuccess { Log.i(TAG, "WARP+ key bound: ${it.accountType}") }
            .onFailure { Log.w(TAG, "WARP+ key not bound: ${it.message}") }
    }

    /**
     * Binds a WARP+ key to the app's WARP devices and remembers it for later registrations.
     * Returns what to tell the user; a key Cloudflare rejects changes nothing.
     */
    suspend fun setWarpPlusKey(key: String): String = withContext(Dispatchers.IO) {
        val license = key.trim()
        if (!WarpApi.isLicense(license)) return@withContext text(R.string.warp_plus_bad_format)
        try {
            val account = store.account ?: try {
                api.register().also { store.account = it; store.lastRegisterAt = System.currentTimeMillis() }
            } catch (e: WarpApiException) {
                return@withContext text(R.string.err_register)
            }
            val result = api.applyLicense(account, license)
            store.masqueAccount?.let { masqueAccount -> runCatching { api.applyLicense(masqueAccount, license) } }
            store.warpPlusKey = license
            // Faster routes apply to new sessions.
            if (_status.value is VpnStatus.Connected) reconnect()
            text(if (result.warpPlus) R.string.warp_plus_on else R.string.warp_plus_accepted)
        } catch (e: WarpApiException) {
            when {
                e.apiMessage?.contains("Invalid license", ignoreCase = true) == true -> text(R.string.warp_plus_invalid)
                e.httpCode == null -> text(R.string.warp_plus_unreachable)
                else -> text(R.string.warp_plus_failed, e.apiMessage ?: e.message.orEmpty())
            }
        }
    }

    /** Forgets the key; the devices stay WARP+ until the app registers anew. */
    fun forgetWarpPlusKey() {
        store.warpPlusKey = null
    }

    /**
     * Connects from scratch, or, with [failed] set, replaces a dead route while the tunnel stays
     * up: probes bypass it via [GoBackend.protectSocket] and the new config swaps in place.
     */
    private suspend fun connectInternal(
        failed: Candidate? = null, mayReregister: Boolean = true, failedMasque: MasqueRoute? = null,
        handoff: ActiveWarp? = null,
    ) {
        currentCoroutineContext().ensureActive()
        monitorJob?.cancel()
        try {
            val settings = store.settings.value
            val split = splitRule(settings)
            telegramAdapter = false
            if (psiphon != null || (settings.psiphon && tunnelUp)) bringDown(keepService = true)
            currentCoroutineContext().ensureActive()
            if (settings.psiphon) {
                connectPsiphon(settings, split, handoff)
                return
            }
            store.customConfig?.let {
                connectCustom(it, split)
                return
            }

            telegramAdapter = TelegramProxies.shouldUse(store.telegramProxyEnabled, telegramProxyAvailable)
            val search = RouteSearch(ensureAccount(), settings, split, failed, failedMasque, networks.awaitKey())
            if (search.run()) return

            // Handshakes that fail everywhere can mean Cloudflare no longer accepts this key.
            if (!search.sawHandshake && mayReregister && reregister()) {
                connectInternal(failed, mayReregister = false, failedMasque = failedMasque)
                return
            }

            bringDown(keepService = store.wantConnected)
            if (search.registrationFailed) {
                failAndRetry(text(R.string.err_register))
            } else if (networks.isCellular && looksLikeWhitelist()) {
                retryDelayS = MAX_RETRY_S
                failAndRetry(text(R.string.err_whitelist))
            } else {
                failAndRetry(text(R.string.err_no_server))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: WarpApiException) {
            currentCoroutineContext().ensureActive()
            bringDown(keepService = store.wantConnected)
            failAndRetry(text(R.string.err_register))
        } catch (e: BackendException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "backend error", e)
            bringDown()
            _status.value = VpnStatus.Failed(describe(e))
        } catch (e: IllegalStateException) {
            currentCoroutineContext().ensureActive()
            // Android refuses to start the service for background apps; only the user can restart from here.
            Log.w(TAG, "cannot start VPN service from background", e)
            bringDown()
            _status.value = VpnStatus.Failed(text(R.string.err_background))
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "connect failed", e)
            bringDown(keepService = store.wantConnected)
            failAndRetry(e.message ?: e.toString())
        }
    }

    private suspend fun connectPsiphon(settings: Settings, split: SplitRule, handoff: ActiveWarp?) {
        _status.value = VpnStatus.Working(text(R.string.psi_chain))
        if (!masque.available) {
            store.wantConnected = false
            bringDown()
            _status.value = VpnStatus.Failed(text(R.string.psi_unsupported))
            return
        }
        var selected: RouteSearch? = null
        val result = connectPsiphonRoute(
            acquireWarp = {
                buildingUpstream = true
                try {
                    withTimeoutOrNull(35_000) {
                        val search = RouteSearch(ensureAccount(), settings.copy(quickConnect = true), split, null, null, networks.awaitKey())
                        if (search.run(handoff) && tunnelCarries && masque.connected) {
                            selected = search
                            warpUpstream()
                        } else null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: WarpApiException) {
                    Log.i(TAG, "WARP registration unavailable for Psiphon")
                    null
                } finally {
                    buildingUpstream = false
                }
            },
            start = { startPsiphon(settings.psiphonRegion, it) },
        )
        currentCoroutineContext().ensureActive()
        if (result == ChainResult.CONNECTED) {
            selected?.saveConfirmedRoute()
        } else {
            val warpFailed = result == ChainResult.WARP_UNAVAILABLE || !masque.connected
            bringDown(keepService = store.wantConnected)
            failAndRetry(text(if (warpFailed) R.string.psi_warp_unavailable else R.string.psi_failed))
        }
    }

    private fun warpUpstream() = WarpUpstream(masque.upstreamPort, masque.upstreamToken)

    private fun checkUpstream(upstream: WarpUpstream): Boolean = runCatching {
        val client = traceClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", upstream.port)))
            .proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null else response.request.newBuilder()
                    .header("Proxy-Authorization", Credentials.basic("warp", upstream.token)).build()
            }.build()
        client.newCall(Request.Builder().url(TRACE_URL).build()).execute().use {
            it.isSuccessful && ExitInfo.parse(it.body?.string().orEmpty())?.warp == true
        }
    }.getOrDefault(false)

    private suspend fun startPsiphon(region: String, upstream: WarpUpstream): Boolean {
        if (!masque.connected) return false
        _status.value = VpnStatus.Working(text(R.string.psi_chain))
        _exit.value = null
        val session = PsiphonSession(context, masque.tunFd, region, upstream)
        psiphon = session
        try {
            if (!session.start { masque.connected }) return false
        } catch (e: ca.psiphon.PsiphonTunnel.Exception) {
            Log.w(TAG, "Psiphon startup failed: ${e.cause?.javaClass?.simpleName}")
            return false
        }
        repeat(3) {
            if (verifyPsiphon(session)) return true
            if (it < 2) delay(700)
        }
        Log.w(TAG, "Psiphon VPN traffic check failed")
        return false
    }

    /** Initial startup and native reconnection require the same end-to-end proof. */
    private suspend fun verifyPsiphon(session: PsiphonSession): Boolean {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        if (!session.ready || !masque.connected || psiphon !== session) return false
        val generation = session.link.interruptions.value
        val info = awaitVpnNetwork()?.let(::traceVia) ?: return false
        return synchronized(commands) {
            ctx.ensureActive()
            if (!store.wantConnected || psiphon !== session) return@synchronized false
            val region = session.link.verifiedRegion(generation, info, masque.connected) ?: return@synchronized false
            Log.i(TAG, "Psiphon verified through WARP, server=$region, trace=${info.country}")
            _exit.value = info
            tunnelCarries = true
            retryDelayS = FIRST_RETRY_S
            _status.value = VpnStatus.Connected("Psiphon", null, System.currentTimeMillis(), true, psiphonRegion = region)
            startMonitor(checkQuality = false, verifiedGeneration = generation)
            true
        }
    }

    /** Wait for the core's own recovery first. A stale monitor cannot replace a newer provider. */
    private suspend fun watchPsiphon(session: PsiphonSession, generation: Long) {
        session.link.interruptions.first { it != generation }
        val recovering = VpnStatus.Working(text(R.string.status_reconnecting))
        val ctx = currentCoroutineContext()
        synchronized(commands) {
            ctx.ensureActive()
            if (psiphon !== session || _status.value !is VpnStatus.Connected) return
            _status.value = recovering
            _exit.value = null
            tunnelCarries = false
        }
        val deadline = SystemClock.elapsedRealtime() + PSI_RECOVERY_MS
        while (ctx.isActive && _status.value === recovering && psiphon === session) {
            if (verifyPsiphon(session)) return
            if (session.link.exited || SystemClock.elapsedRealtime() >= deadline) {
                failover(text(if (masque.connected) R.string.psi_failed else R.string.psi_warp_unavailable), recovering)
                delay(MONITOR_EVERY_S * 1000L)
            } else {
                delay(1_000)
            }
        }
    }

    private enum class Quality { GOOD, DEGRADED, FAILED }

    /**
     * One climb up the ladder: routes that were good on this network, then every disguise in turn
     * over the address families that haven't answered yet, then MASQUE, then whatever worked at all.
     * Both modes require WARP traffic. Standard mode also checks the region and Telegram.
     */
    private inner class RouteSearch(
        private val account: WarpAccount,
        private val settings: Settings,
        private val split: SplitRule,
        private val failed: Candidate?,
        private val failedMasque: MasqueRoute?,
        private val networkKey: String,
    ) {
        var sawHandshake = false
            private set
        var registrationFailed = false
            private set
        private val networkHandle = networks.current?.networkHandle
        private val quick = settings.quickConnect
        private val history = store.routeHistory(networkKey, settings)
        private val book = history.book
        private fun saveBook() = history.save()

        fun saveConfirmedRoute() {
            if (networkHandle != null && networks.current?.networkHandle == networkHandle) saveBook()
        }
        /** Works with caveats, checked during this search. */
        private var degraded: Candidate? = null
        private var degradedCheck = RouteCheck.RUSSIAN_EXIT
        /** Worked with caveats some time ago: enough to stop trying known bad families for now. */
        private val fallback = book.knownFallback(now())?.takeIf { it.matches(settings) && !it.sameRoute(failed) }
        /** Answered a probe but left out because their family is known to be bad. */
        private val skipped = mutableListOf<Candidate>()
        private var handshakeOnly: Candidate? = null
        private var masqueHandshakeOnly: MasqueTarget? = null
        private var onTunnel: Candidate? = null
        private var mtuRetriesLeft = MTU_RETRY_CANDIDATES
        /** A MASQUE route that carried traffic but exited badly, checked during this search. */
        private var masqueDegraded: Pair<MasqueTarget, RouteCheck>? = null
        private val triedMasque = mutableSetOf<MasqueRoute>()

        private fun now() = System.currentTimeMillis()

        suspend fun run(handoff: ActiveWarp? = null): Boolean = searchWithHandoff(
            preferred = handoff?.takeIf { it.canReuse(settings, networkHandle) },
            attempt = { live ->
                Log.i(TAG, "Trying active WARP route for Psiphon before scanning")
                val quality = if (live.candidate != null) {
                    attempt(live.candidate)
                } else {
                    val target = requireNotNull(live.masque)
                    attemptMasque(target.route, target)
                }
                quality == Quality.GOOD
            },
            scan = ::scan,
        )

        private suspend fun scan(alreadyTried: Candidate?): Boolean {
            Log.i(TAG, "searching on network $networkKey, quick=$quick, avoiding ${failed?.endpoint}")
            val savedMasque = book.knownMasque(now())?.takeIf { it != failedMasque && it !in triedMasque && masqueAllowed() }
            if (savedMasque != null && book.preferMasque(now()) && attemptMasque(savedMasque) == Quality.GOOD) {
                return true
            }
            val protect = probeProtection()
            val probe = HandshakeProbe(Key.fromBase64(account.privateKey).bytes, Key.fromBase64(account.peerPublicKey).bytes, protect)
            val scanner = EndpointScanner(probe, ::resolveOutsideTunnel)

            // A probe tells in a moment which remembered routes still answer, without touching the tunnel.
            val remembered = book.knownGood(now()).filter {
                it.matches(settings) && !it.sameRoute(failed) && !it.sameRoute(alreadyTried)
            }
            if (remembered.isNotEmpty()) {
                _status.value = VpnStatus.Working(text(R.string.st_checking_known))
                var tried: Candidate? = null
                val answered = scanner.scanUntil(remembered.map { it.endpoint to it.params }) { hits ->
                    val first = remembered.first()
                    val hit = hits.firstOrNull { it.matches(first) }
                    if (tried != null || hit == null) return@scanUntil false
                    tried = first
                    attempt(hit.candidate(first.mtu)) == Quality.GOOD
                } ?: return true
                for (route in remembered) {
                    if (route == tried) continue
                    val hit = answered.firstOrNull { it.matches(route) }
                    if (hit == null) {
                        failedRoute(route)
                    } else if (attempt(hit.candidate(route.mtu)) == Quality.GOOD) {
                        return true
                    }
                }
            }

            // MASQUE was what worked on this network: worth more than a fresh scan.
            if (savedMasque != null && savedMasque !in triedMasque && attemptMasque(savedMasque) == Quality.GOOD) {
                return true
            }

            val endpoints = settings.manualEndpoint?.let(::listOf) ?: WarpEndpoints.sample(SCAN_ENDPOINTS)
            val masks = settings.obfuscation?.let(::listOf) ?: Obfuscation.entries
            val reached = HashSet<String>()

            for ((index, mask) in masks.withIndex()) {
                val remaining = endpoints.filter {
                    WarpEndpoints.familyOf(it) !in reached &&
                        !(it == alreadyTried?.endpoint && mask == alreadyTried.params.obfuscation)
                }
                if (remaining.isEmpty()) continue
                // With a working route in hand, the heavy disguises aren't worth the battery.
                if (degraded != null && index >= MASKS_WITH_FALLBACK) break
                val params = mask.params(settings.quicSni)
                var early: Candidate? = null
                val hits = scanner.scanUntil(remaining.map { it to params }, onProgress = { done, total, found ->
                    if (early == null) {
                        _status.value = VpnStatus.Working(text(R.string.st_scanning, text(mask.titleRes), done, total, found))
                    }
                }) { replies ->
                    if (early != null) return@scanUntil false
                    val hit = replies.firstOrNull {
                        !it.matches(failed) && WarpEndpoints.familyOf(it.endpoint) != WarpEndpoints.V6_FAMILY &&
                            !book.isBadFamily(it.endpoint, now())
                    } ?: return@scanUntil false
                    val candidate = hit.candidate()
                    early = candidate
                    attempt(candidate) == Quality.GOOD
                } ?: return true
                val candidates = hits.filterNot { it.matches(failed) }.map { it.candidate() }
                reached += candidates.map { WarpEndpoints.familyOf(it.endpoint) }
                for (candidate in book.attemptOrder(candidates, now())) {
                    if (candidate.sameRoute(early)) continue
                    // A family known to exit badly is only worth a try while there is nothing at all.
                    if ((degraded ?: fallback) != null && book.isBadFamily(candidate.endpoint, now())) {
                        skipped += candidate
                        continue
                    }
                    if (attempt(candidate) == Quality.GOOD) return true
                }
            }

            // Probes may be filtered while the tunnel itself works: try a few blindly.
            if (reached.isEmpty() && (degraded ?: fallback) == null) {
                val mask = settings.obfuscation ?: Obfuscation.QUIC
                for (endpoint in endpoints.take(BLIND_ATTEMPTS)) {
                    if (endpoint == alreadyTried?.endpoint && mask == alreadyTried.params.obfuscation) continue
                    if (attempt(Candidate(endpoint, mask.params(settings.quicSni), null)) == Quality.GOOD) return true
                }
            }

            // AmneziaWG found nothing good: MASQUE looks like HTTPS to Cloudflare and may exit elsewhere.
            if (masqueAllowed()) {
                var connected = false
                for (route in MasqueRoute.entries) {
                    if (route == failedMasque || route in triedMasque) continue
                    val quality = attemptMasque(route)
                    if (registrationFailed) break
                    if (quality == Quality.GOOD) return true
                    if (quality == Quality.DEGRADED) {
                        connected = true
                        break
                    }
                }
                if (!connected && masqueDegraded == null && !registrationFailed) {
                    book.recordMasqueUnreachable(now())
                    saveBook()
                }
            }

            if (!quick && settle()) return true
            // Both modes have exhausted the normal search, including verified regional fallbacks.
            return !buildingUpstream && lastResort()
        }

        private fun EndpointScanner.Hit.matches(route: Candidate?) =
            route != null && endpoint == route.endpoint && params.obfuscation == route.params.obfuscation

        private fun EndpointScanner.Hit.candidate(mtu: Int = Candidate.DEFAULT_MTU) =
            Candidate(endpoint, params, rttMs, mtu)

        /** Not when the user pinned AmneziaWG settings, nor where every MASQUE route failed lately. */
        private fun masqueAllowed(): Boolean =
            !registrationFailed && masque.available && settings.manualEndpoint == null &&
                settings.obfuscation == null && !book.isMasqueFailing(now())

        private suspend fun attemptMasque(route: MasqueRoute, preferred: MasqueTarget? = null): Quality {
            triedMasque += route
            val account = ensureMasqueAccount(networkKey) ?: run {
                registrationFailed = true
                return Quality.FAILED
            }
            _status.value = VpnStatus.Working(text(R.string.st_connecting_masque, route.title))
            onTunnel = null
            val target = masqueTarget(account, route, settings, preferred ?: book.savedTarget(now()))
            val outcome = tryMasque(account, target, settings, split)
            val label = "masque $route"
            when (outcome) {
                Outcome.NO_HANDSHAKE, Outcome.HANDSHAKE_ONLY -> {
                    if (outcome == Outcome.HANDSHAKE_ONLY && masqueHandshakeOnly == null) {
                        masqueHandshakeOnly = target
                    }
                    Log.i(TAG, "$label: ${if (outcome == Outcome.NO_HANDSHAKE) "no connection" else "connected but no traffic"} ($lastStages)")
                    book.recordMasqueFailure(route)
                    saveBook()
                    return Quality.FAILED
                }
                Outcome.OK -> {
                    val checkStarted = now()
                    val check = checkRoute(quick)
                    Log.i(TAG, "$label: exit=${_exit.value?.colo} check=$check ($lastStages, check ${now() - checkStarted} ms)")
                    book.recordMasqueSuccess(route, check, now(), target)
                    history.warpSucceeded()
                    if (check.accepted) {
                        onConnectedMasque(target, check)
                        return Quality.GOOD
                    }
                    if (masqueDegraded == null) masqueDegraded = target to check
                    return Quality.DEGRADED
                }
            }
        }

        /** Nothing fully good: use the best thing found rather than leave the user without a VPN. */
        private suspend fun settle(): Boolean {
            for (route in listOfNotNull(degraded, fallback) + skipped) {
                if (onTunnel === route && tunnelCarries) {
                    onConnected(route, verified = true, check = degradedCheck)
                    return true
                }
                if (tryConfig(render(route, route.mtu), verify = true) == Outcome.OK) {
                    // Routing changes, so a route remembered as bad may have become good.
                    val check = checkRoute()
                    book.recordSuccess(route, check, now())
                    saveBook()
                    onConnected(route, verified = true, check = check)
                    return true
                }
            }
            masqueDegraded?.let { (target, previousCheck) ->
                val account = store.masqueAccount ?: return@let
                if (masqueUp && runningMasque == target && tunnelCarries) {
                    onConnectedMasque(target, previousCheck)
                    return true
                }
                if (tryMasque(account, target, settings, split) == Outcome.OK) {
                    val check = checkRoute()
                    book.recordMasqueSuccess(target.route, check, now(), target)
                    saveBook()
                    onConnectedMasque(target, check)
                    return true
                }
            }
            return false
        }

        private suspend fun lastResort(): Boolean {
            if (handshakeOnly == null && masqueHandshakeOnly == null) return false
            _status.value = VpnStatus.Working(text(R.string.st_reserve_check))
            handshakeOnly?.let { route ->
                if (tryConfig(render(route, route.mtu), verify = false) == Outcome.OK) {
                    val result = checkReserve()
                    if (result != ReserveProbe.Result.Failed) {
                        onConnected(route, verified = result is ReserveProbe.Result.Warp, check = null, reserve = true)
                        return true
                    }
                }
            }
            val target = masqueHandshakeOnly ?: return false
            val device = store.masqueAccount ?: return false
            if (tryMasque(device, target, settings, split, verify = false) != Outcome.OK) return false
            val result = checkReserve()
            if (result == ReserveProbe.Result.Failed) return false
            book.clearMasqueUnreachable()
            saveBook()
            onConnectedMasque(target, null, verified = result is ReserveProbe.Result.Warp, reserve = true)
            return true
        }

        private fun render(candidate: Candidate, mtu: Int) =
            WarpConfig.render(account, candidate.endpoint, candidate.params, settings.dns.servers, split, mtu)

        private suspend fun attempt(candidate: Candidate): Quality {
            val steps = if (mtuRetriesLeft > 0) (listOf(candidate.mtu) + WarpConfig.MTU_STEPS).distinct() else listOf(candidate.mtu)
            for ((index, mtu) in steps.withIndex()) {
                val note = if (index > 0) " · MTU $mtu" else ""
                _status.value = VpnStatus.Working(text(R.string.st_connecting_route, candidate.endpoint, text(candidate.params.obfuscation.titleRes)) + note)
                val route = candidate.withMtu(mtu)
                val outcome = tryConfig(render(candidate, mtu), verify = true)
                onTunnel = route
                val label = "route ${candidate.endpoint} ${candidate.params.obfuscation} mtu=$mtu"
                when (outcome) {
                    // A smaller MTU cannot help a handshake that never happened.
                    Outcome.NO_HANDSHAKE -> {
                        Log.i(TAG, "$label: no handshake ($lastStages)")
                        return failedRoute(candidate)
                    }
                    Outcome.HANDSHAKE_ONLY -> {
                        Log.i(TAG, "$label: handshake but no traffic ($lastStages)")
                        sawHandshake = true
                        if (handshakeOnly == null) handshakeOnly = route
                    }
                    Outcome.OK -> {
                        sawHandshake = true
                        val checkStarted = now()
                        val check = checkRoute(quick)
                        Log.i(TAG, "$label: exit=${_exit.value?.colo} check=$check ($lastStages, check ${now() - checkStarted} ms)")
                        book.recordSuccess(route, check, now())
                        history.warpSucceeded()
                        if (check.accepted) {
                            onConnected(route, verified = true, check = check)
                            return Quality.GOOD
                        }
                        if (degraded == null || (degradedCheck == RouteCheck.RUSSIAN_EXIT && check.temporary)) {
                            degraded = route
                            degradedCheck = check
                        }
                        return Quality.DEGRADED
                    }
                }
            }
            if (steps.size > 1) mtuRetriesLeft--
            return failedRoute(candidate)
        }

        private suspend fun onConnected(candidate: Candidate, verified: Boolean, check: RouteCheck?, reserve: Boolean = false) =
            publishWarp(ActiveWarp(networkHandle, settings.quicSni, candidate = candidate), check, verified, reserve)

        private suspend fun onConnectedMasque(target: MasqueTarget, check: RouteCheck?, verified: Boolean = true, reserve: Boolean = false) =
            publishWarp(ActiveWarp(networkHandle, settings.quicSni, masque = target), check, verified, reserve)

        private fun failedRoute(candidate: Candidate): Quality {
            book.recordFailure(candidate)
            saveBook()
            return Quality.FAILED
        }
    }

    /**
     * The last trace is fresh here, since a traffic check has just passed on this route.
     *
     * Telegram gets a second try: a session that has just come up can lose the first answers from
     * outside Cloudflare while Cloudflare's own trace already replies. Measured 4 s after a
     * reconnect, where one failed check sent the search through eight other routes and back to
     * this one, which was fine by then.
     */
    private suspend fun checkRoute(quick: Boolean = false): RouteCheck {
        if (quick) return RouteCheck.QUICK
        var exit = _exit.value
        if (exit == null || !exit.hasRegion) {
            // The tunnel already passed WARP. One missing region must not invalidate it.
            exit = currentExit()?.takeIf { it.warp && it.hasRegion } ?: return RouteCheck.UNKNOWN_REGION
            _exit.value = exit
        }
        if (exit.inRussia) return RouteCheck.RUSSIAN_EXIT
        if (telegramAdapter && !telegramPrimed && masqueUp && _status.value !is VpnStatus.Connected) {
            // A cold cache refresh runs on the chosen tunnel. Don't stall route probes meanwhile.
            masque.telegramUpdater()(JSONArray())
        }
        val network = awaitVpnNetwork() ?: return RouteCheck.NETWORK_PENDING
        if (TelegramProbe.answers(network.socketFactory)) return RouteCheck.PASSED
        delay(TELEGRAM_RECHECK_MS)
        val again = awaitVpnNetwork() ?: return RouteCheck.NETWORK_PENDING
        return if (TelegramProbe.answers(again.socketFactory)) RouteCheck.PASSED else RouteCheck.TELEGRAM_UNREACHABLE
    }

    private fun reregister(): Boolean {
        val now = System.currentTimeMillis()
        if (now - store.lastRegisterAt < REREGISTER_EVERY_MS) return false
        store.lastRegisterAt = now
        _status.value = VpnStatus.Working(text(R.string.st_reregistering))
        closeDeadTunnel()
        adoptAccount(api.register())
        forgetServer()
        return true
    }

    /** Only allowed sites open on mobile: Yandex answers, while nothing foreign does. */
    private fun looksLikeWhitelist(): Boolean {
        fun reachable(ip: String) = runCatching {
            Socket().use { it.connect(InetSocketAddress(ip, 443), WHITELIST_CHECK_TIMEOUT_MS) }
        }.isSuccess
        return reachable("77.88.55.88") && !reachable("1.1.1.1") && !reachable("8.8.8.8")
    }

    /** Shows the error and, if the user still wants the VPN, tries again with growing pauses. */
    private suspend fun failAndRetry(message: String) {
        currentCoroutineContext().ensureActive()
        if (!store.wantConnected) {
            _status.value = VpnStatus.Failed(message)
            return
        }
        val delayS = retryDelayS
        retryDelayS = (retryDelayS * 2).coerceAtMost(MAX_RETRY_S)
        _status.value = VpnStatus.Failed(text(R.string.err_retry_in, message, formatSeconds(delayS)))
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayS * 1000L)
            synchronized(commands) {
                if (isActive && store.wantConnected && _status.value is VpnStatus.Failed) connect()
            }
        }
    }

    /** Automatic searches swap tunnels and scan, so they are spaced out and skipped on a hot phone. */
    private fun failover(reason: String, recovery: VpnStatus.Working? = null) = synchronized(commands) {
        if (commands.active || !store.wantConnected) return@synchronized
        if (recovery == null && _status.value !is VpnStatus.Connected) return@synchronized
        if (recovery != null && _status.value !== recovery) return@synchronized
        val now = System.currentTimeMillis()
        if (now - lastAutoSearchAt < MIN_AUTO_SEARCH_GAP_MS || tooHot()) {
            Log.i(TAG, "failover postponed: $reason")
            return@synchronized
        }
        lastAutoSearchAt = now
        val failed = current
        val failedMasque = currentMasque
        Log.i(TAG, "failover: $reason (was ${failedMasque?.let { "MASQUE $it" } ?: "${failed?.endpoint} ${failed?.params?.obfuscation}"})")
        _status.value = VpnStatus.Working(text(R.string.st_connection_lost, reason))
        commands.replace { connectInternal(failed, failedMasque = failedMasque) }
    }

    private fun tooHot(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val power = context.getSystemService(PowerManager::class.java) ?: return false
        return power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    }

    /**
     * Reconnects on the new network. Keeping the old session would send plain WireGuard data with
     * no disguise until the next rekey; a fresh handshake starts with the mask, and the routes
     * tried first are those that worked on this network before.
     */
    private fun onNetworkChanged(kind: NetworkKind) {
        networkCheckJob?.cancel()
        networkCheckJob = scope.launch {
            delay(NETWORK_SETTLE_MS)
            synchronized(commands) {
                if (!isActive || !store.wantConnected) return@launch
                when (_status.value) {
                    is VpnStatus.Connected, is VpnStatus.Working ->
                        restart(text(R.string.st_network_changed, networkName(kind)))
                    is VpnStatus.Failed -> {
                        retryDelayS = FIRST_RETRY_S
                        connect()
                    }
                    VpnStatus.Disconnected, VpnStatus.Disconnecting -> Unit
                }
            }
        }
    }

    private suspend fun connectCustom(text: String, split: SplitRule) {
        _status.value = VpnStatus.Working(text(R.string.st_connecting_custom))
        if (tryConfig(WarpConfig.applySplit(text, split), verify = false) == Outcome.OK) {
            _status.value = VpnStatus.Connected(WarpConfig.endpointOf(text) ?: text(R.string.custom_endpoint), null, System.currentTimeMillis(), false)
            startMonitor(checkQuality = false)
        } else {
            bringDown(keepService = store.wantConnected)
            failAndRetry(text(R.string.err_custom_no_handshake))
        }
    }

    /**
     * How probe sockets get out of the tunnel; closes the tunnel if they can't. Every probe is
     * protected, whatever the state at the start: a search brings tunnels up as it goes, and a
     * probe sent into one that carries nothing says "no server answers" about a healthy network.
     * Without a VpnService there is nothing to get around and protecting does nothing.
     */
    private suspend fun probeProtection(): (DatagramSocket) -> Unit {
        if (tunnelUp && !runCatching { DatagramSocket().use { GoBackend.protectSocket(it) } }.getOrDefault(false)) {
            bringDown(keepService = true)
        }
        return { GoBackend.protectSocket(it) }
    }

    /**
     * Endpoint names (a manual endpoint can be one) are looked up on the physical network: the
     * system resolver may sit behind a tunnel that carries nothing, and waits half a minute there.
     */
    private fun resolveOutsideTunnel(endpoint: String): InetSocketAddress {
        val host = WarpEndpoints.hostOf(endpoint)
        if (WarpEndpoints.isLiteral(host)) return WarpEndpoints.resolve(endpoint)
        val address = runCatching { networks.current?.getByName(host) }.getOrNull() ?: return WarpEndpoints.resolve(endpoint)
        return InetSocketAddress(address, WarpEndpoints.portOf(endpoint))
    }

    /**
     * A tunnel that carries nothing still swallows the app's own requests, so it goes before any
     * call to the API. A working one stays: through it the API is out of the provider's reach.
     */
    private fun closeDeadTunnel() {
        if (!tunnelUp || tunnelCarries) return
        stopMasque()
        synchronized(backendLock) {
            runCatching { backend.closeTunnelKeepService(tunnel) }
            tunnelUp = false
        }
    }

    private enum class Outcome { OK, HANDSHAKE_ONLY, NO_HANDSHAKE }

    /** How long each stage of the last [tryConfig] took, for the log: slow connections need a reason. */
    private var lastStages = ""

    private suspend fun tryConfig(text: String, verify: Boolean): Outcome {
        val config = Config.parse(BufferedReader(StringReader(text)))
        stopMasque()
        tunnelCarries = false
        val external = telegramAdapter || buildingUpstream
        val started = System.currentTimeMillis()
        val established = establish {
            if (!external) {
                synchronized(backendLock) {
                    backend.setState(tunnel, Tunnel.State.UP, config)
                    tunnelUp = true
                }
            } else {
                val userspace = config.toAwgUserspaceString()
                startExternal(config) { tun ->
                    val addresses = if (buildingUpstream) {
                        config.getInterface().addresses.map { requireNotNull(it.address.hostAddress) }
                    } else emptyList()
                    masque.startAwg(tun, userspace, config.getInterface().mtu.orElse(1280), addresses)
                }
            }
        }
        val up = System.currentTimeMillis()
        if (!established) {
            lastStages = "the VPN interface did not come up in ${up - started} ms"
            return Outcome.NO_HANDSHAKE
        }
        val handshake = if (!external) waitForHandshake() else masque.awaitConnected(HANDSHAKE_TIMEOUT_MS)
        val shaken = System.currentTimeMillis()
        lastStages = "up ${up - started} ms, handshake " + if (handshake) "${shaken - up} ms" else "none in ${shaken - up} ms"
        if (!handshake) return Outcome.NO_HANDSHAKE
        if (telegramAdapter) primeTelegram()
        if (!verify) return Outcome.OK
        val flows = trafficGoesThroughWarp()
        lastStages += ", trace ${System.currentTimeMillis() - shaken} ms"
        tunnelCarries = flows
        return if (flows) Outcome.OK else Outcome.HANDSHAKE_ONLY
    }

    /**
     * Brings a VPN interface up with [block]. Rapid swaps can hit "Cannot set address" while
     * Android still tears down the old interface, for seconds at times, so this waits longer on
     * every try. False means it never came up and the search should move on to another route; a
     * second failure in a row is not about the route and stops the search.
     */
    private suspend fun establish(block: () -> Unit): Boolean {
        var last: Exception? = null
        for (attempt in 1..ESTABLISH_TRIES) {
            try {
                block()
                establishFailures = 0
                return true
            } catch (e: BackendException) {
                throw e
            } catch (e: Exception) {
                if (e.refusesBackgroundStart()) throw e
                last = e
                Log.w(TAG, "establish failed (${e.message}), try $attempt of $ESTABLISH_TRIES")
                if (attempt < ESTABLISH_TRIES) delay(ESTABLISH_RETRY_MS * attempt)
            }
        }
        if (++establishFailures >= MAX_ESTABLISH_FAILURES) throw last ?: IllegalStateException("VPN interface did not come up")
        return false
    }

    /** Android won't start a service for an app in the background; only the user can go on from there. */
    private fun Exception.refusesBackgroundStart(): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this is ForegroundServiceStartNotAllowedException) ||
            (this is IllegalStateException && message?.contains("Not allowed to start service") == true)

    private fun masqueTarget(
        account: MasqueAccount, route: MasqueRoute, settings: Settings,
        saved: MasqueTarget? = null, endpoint: String? = null,
    ) = MasqueTarget.select(
        route, endpoint ?: "${account.endpointV4}:443", settings.quicSni, saved, QuicMask.defaultSni, QuicMask::randomSni,
    )

    /**
     * Hands the VPN interface to the MASQUE core and waits until it reaches Cloudflare. The core's
     * sockets leave through the physical network (see [MasqueTunnel]), so probes keep working.
     */
    private suspend fun tryMasque(
        account: MasqueAccount,
        target: MasqueTarget,
        settings: Settings,
        split: SplitRule,
        verify: Boolean = true,
    ): Outcome {
        val config = Config.parse(
            BufferedReader(StringReader(WarpConfig.renderInterface(account.addressV4, account.addressV6, settings.dns.servers, split, MASQUE_MTU))),
        )
        stopMasque()
        tunnelCarries = false
        val started = System.currentTimeMillis()
        val established = establish {
            startExternal(config) { tun ->
                runningMasque = target
                masque.start(tun, account, target.route, target.sni, MASQUE_MTU, target.endpoint, telegramAdapter, buildingUpstream)
            }
        }
        val up = System.currentTimeMillis()
        if (!established) {
            lastStages = "the VPN interface did not come up in ${up - started} ms"
            return Outcome.NO_HANDSHAKE
        }
        val connected = masque.awaitConnected(MASQUE_CONNECT_TIMEOUT_MS)
        val joined = System.currentTimeMillis()
        lastStages = "up ${up - started} ms, connect " +
            if (connected) "${joined - up} ms" else "none in ${joined - up} ms (${masque.lastError ?: "no answer"})"
        if (!connected) return Outcome.NO_HANDSHAKE
        if (telegramAdapter) primeTelegram()
        if (!verify) return Outcome.OK
        val flows = trafficGoesThroughWarp()
        lastStages += ", trace ${System.currentTimeMillis() - joined} ms"
        tunnelCarries = flows
        return if (flows) Outcome.OK else Outcome.HANDSHAKE_ONLY
    }

    private fun startExternal(config: Config, start: (android.os.ParcelFileDescriptor) -> Unit) {
        val tun = synchronized(backendLock) {
            backend.establishForeignTunnel(tunnel, config).also {
                tunnelUp = true
                masqueUp = true
            }
        }
        try {
            start(tun)
        } catch (e: Exception) {
            tun.close()
            stopMasque()
            throw e
        }
    }

    @Synchronized
    private fun stopMasque() {
        telegramPrimed = false
        psiphon?.let { session -> runCatching { session.stop() }.onFailure { Log.w(TAG, "Psiphon stop failed") } }
        psiphon = null
        if (!masqueUp) return
        masque.stop()
        synchronized(backendLock) {
            backend.releaseForeignTunnel()
            tunnelUp = false
        }
        masqueUp = false
        runningMasque = null
        activeWarp = null
    }

    /** Registers the MASQUE device once; a failure waits a few hours, as the API is likely blocked. */
    private fun ensureMasqueAccount(networkKey: String = networks.currentKey()): MasqueAccount? {
        store.masqueAccount?.let { return it }
        val now = System.currentTimeMillis()
        if (now - store.masqueRegisterTriedAt(networkKey) < MASQUE_REGISTER_EVERY_MS) return null
        store.noteMasqueRegistration(networkKey, now)
        _status.value = VpnStatus.Working(text(R.string.st_registering_masque))
        closeDeadTunnel()
        return runCatching { api.registerMasque() }
            .onSuccess { account ->
                Log.i(TAG, "registered a MASQUE device")
                store.masqueAccount = account
                bindWarpPlus { api.applyLicense(account, it) }
            }
            .onFailure { Log.w(TAG, "MASQUE registration failed: ${it.message}") }
            .getOrNull()
    }

    private suspend fun waitForHandshake(): Boolean {
        val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val handshake = synchronized(backendLock) { backend.getLastHandshake(tunnel) }
            if (handshake > 0) return true
            if (handshake == -3L) return false
            delay(250)
        }
        return false
    }

    /**
     * Our own process is always routed through the tunnel, so Cloudflare's trace shows warp=on.
     * The TLS handshake to cloudflare.com also needs full-size packets, which makes this an MTU check.
     */
    private suspend fun trafficGoesThroughWarp(): Boolean {
        if (buildingUpstream) return masque.upstreamPort > 0 && checkUpstream(warpUpstream())
        psiphon?.let { return it.ready && awaitVpnNetwork()?.let(::traceVia)?.warp == false }
        val info = currentExit() ?: return false
        if (!info.warp) return false
        if (info != _exit.value) Log.i(TAG, "exit: ${info.colo} ${info.country}")
        _exit.value = info
        return true
    }

    /**
     * Asks Cloudflare where our traffic leaves, over sockets bound to the VPN network. Unbound
     * sockets can slip out through the physical network while Android switches tunnels, which
     * reads as warp=off with our real address; that case gets one more try.
     *
     * The request goes to an address, not a name: a lookup through a tunnel that carries nothing
     * cannot be interrupted and held this check for 19 s instead of the timeout.
     */
    private suspend fun currentExit(): ExitInfo? {
        var info: ExitInfo? = null
        for (attempt in 1..TRACE_TRIES) {
            val network = awaitVpnNetwork() ?: return null
            val started = System.currentTimeMillis()
            info = traceVia(network)
            if (info?.warp == true) return info
            // A slow failure is a real one; a fast one is the old VPN network going away.
            if (info == null && System.currentTimeMillis() - started > FAST_FAILURE_MS) return null
            if (attempt < TRACE_TRIES) delay(TRACE_RETRY_MS)
        }
        return info
    }

    private fun traceVia(network: Network): ExitInfo? = runCatching {
        val client = traceClient.newBuilder().proxy(Proxy.NO_PROXY).socketFactory(network.socketFactory).build()
        val request = Request.Builder().url(TRACE_URL).build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) ExitInfo.parse(response.body?.string().orEmpty()) else null
        }
    }.getOrNull()

    private suspend fun checkReserve(): ReserveProbe.Result {
        _exit.value = null
        val network = awaitVpnNetwork() ?: return ReserveProbe.Result.Failed
        val client = traceClient.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            })
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        val result = ReserveProbe.check(client)
        tunnelCarries = result != ReserveProbe.Result.Failed
        _exit.value = (result as? ReserveProbe.Result.Warp)?.exit
        Log.i(TAG, "final connectivity check: traffic=$tunnelCarries WARP=${_exit.value?.warp == true}")
        return result
    }

    private suspend fun awaitVpnNetwork(): Network? {
        val deadline = System.currentTimeMillis() + VPN_NETWORK_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            @Suppress("DEPRECATION") // allNetworks is the simplest way to list current networks
            val vpn = connectivity.allNetworks.firstOrNull {
                connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            if (vpn != null) return vpn
            delay(100)
        }
        return null
    }

    /** Debug builds only: measures Telegram and download speed through the running tunnel. */
    fun debugDiagnose() {
        scope.launch {
            val tag = "Dostup/Diag"
            val network = awaitVpnNetwork()
            if (network == null) {
                Log.i(tag, "no VPN network")
                Log.i(tag, "done")
                return@launch
            }
            val route = current?.let { "${it.endpoint} ${it.params.obfuscation} mtu=${it.mtu}" }
            Log.i(tag, "route: $route on ${networks.currentKey()}, exit: ${traceVia(network)?.let { "${it.colo} ${it.country} ${it.ip}" }}")
            for (dc in TelegramProbe.dcs) {
                for (address in listOf(dc.v4, dc.v6)) {
                    val r = TelegramProbe.check(address, network.socketFactory)
                    Log.i(tag, "telegram DC${dc.id} $address: connect=${r.connectMs} reply=${r.replyMs} ${r.error.orEmpty()}")
                }
            }
            for ((name, url) in DIAG_DOWNLOADS) Log.i(tag, "speed $name: ${measureDownload(network, url)}")
            Log.i(tag, "done")
        }
    }

    private fun measureDownload(network: Network, url: String): String = runCatching {
        val client = OkHttpClient.Builder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            })
            .callTimeout(DIAG_DOWNLOAD_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
        val start = System.nanoTime()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val source = response.body?.byteStream() ?: return@use "no body"
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            var firstByteMs = -1L
            try {
                while (total < DIAG_DOWNLOAD_BYTES) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    if (firstByteMs < 0) firstByteMs = (System.nanoTime() - start) / 1_000_000
                    total += n
                }
            } catch (e: Exception) {
                Log.i("Dostup/Diag", "download stopped: $e")
            }
            val ms = (System.nanoTime() - start) / 1_000_000
            "HTTP ${response.code}, ${total / 1024} KB in $ms ms (first byte $firstByteMs ms), ${if (ms > 0) total * 8 / ms else 0} kbit/s"
        }
    }.getOrElse { "failed: $it" }

    /**
     * Debug builds only: connects through one endpoint of every WARP address family in turn and
     * logs where traffic leaves Cloudflare, to learn whether the exit depends on the endpoint.
     */
    fun debugSurvey() {
        if (commands.active) return
        commands.replace {
            monitorJob?.cancel()
            val account = store.account ?: return@replace
            val settings = store.settings.value
            val split = splitRule(settings)
            val params = current?.params ?: Obfuscation.QUIC.params()
            val port = current?.endpoint?.substringAfterLast(':') ?: "500"
            val endpoints = listOf(
                "162.159.192.", "162.159.195.", "188.114.96.", "188.114.98.", "8.6.112.",
                "8.34.70.", "8.35.211.", "8.39.125.", "8.47.69.",
            ).map { "$it${(1..10).random()}:$port" } + "[2606:4700:d0::a29f:c001]:$port"
            val dc = TelegramProbe.dcs[1]
            for (endpoint in endpoints) {
                _status.value = VpnStatus.Working(text(R.string.st_survey, endpoint))
                val text = WarpConfig.render(account, endpoint, params, settings.dns.servers, split)
                val outcome = runCatching { tryConfig(text, verify = false) }.getOrNull()
                val exit = if (outcome == Outcome.OK) currentExit() else null
                val network = if (exit != null) awaitVpnNetwork() else null
                val v4 = network?.let { TelegramProbe.check(dc.v4, it.socketFactory, SURVEY_TELEGRAM_TIMEOUT_MS).replyMs }
                val v6 = network?.let { TelegramProbe.check(dc.v6, it.socketFactory, SURVEY_TELEGRAM_TIMEOUT_MS).replyMs }
                val verdict = exit?.let { "${it.colo} ${it.country} warp=${it.warp} telegram v4=$v4 v6=$v6" } ?: "no handshake"
                Log.i(TAG, "survey $endpoint -> $verdict")
                delay(SURVEY_PAUSE_MS) // gentle on the phone: it overheated when this ran flat out
            }
            Log.i(TAG, "survey finished")
            connectInternal()
        }
    }

    private suspend fun publishWarp(
        route: ActiveWarp, check: RouteCheck?, verified: Boolean = true, reserve: Boolean = false,
    ) {
        currentCoroutineContext().ensureActive()
        if (buildingUpstream) return
        route.candidate?.let { store.lastGood = it }
        activeWarp = route
        retryDelayS = FIRST_RETRY_S
        _status.value = VpnStatus.Connected(
            route.endpoint, route.candidate?.params?.obfuscation, System.currentTimeMillis(), verified,
            check, route.masque?.route, reserve,
        )
        startMonitor(checkQuality = check == RouteCheck.PASSED)
    }

    /** Collected only by the visible home screen. Do not feed HTTPS timings into connection state. */
    internal fun responseTimes(session: VpnStatus.Connected) = flow<Long?> {
        if (!session.verified) return@flow
        emit(null)
        while (_status.value === session) {
            val ms = try {
                awaitVpnNetwork()?.let { VpnResponse.measure(it.socketFactory, if (session.reserve) ReserveProbe.TRACE else TRACE_URL, session.psiphonRegion == null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "VPN response measurement unavailable", e)
                null
            }
            if (_status.value !== session) return@flow
            emit(ms)
            delay(10_000)
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Publishes traffic counters every second and watches the session: dead sessions by counters,
     * degraded ones by an occasional real check while traffic flows. An idle phone does nothing.
     */
    private fun startMonitor(checkQuality: Boolean, verifiedGeneration: Long? = null) {
        monitorJob?.cancel()
        val session = psiphon
        val stallDetector = StallDetector()
        if (!tunnelCarries) _exit.value = null
        val update = if (telegramAdapter && masqueUp && !telegramPrimed) masque.telegramUpdater() else null
        _traffic.value = Traffic()
        monitorJob = scope.launch {
            if (session != null && verifiedGeneration != null) {
                launch { watchPsiphon(session, verifiedGeneration) }
            }
            val meter = TrafficMeter()
            readTraffic()?.let { meter.sample(it, SystemClock.elapsedRealtime()) }
            if (update != null) launch {
                while (isActive && store.telegramProxyEnabled) {
                    val list = telegramList()
                    if (!isActive || !store.telegramProxyEnabled) break
                    if (list != null) {
                        update(prioritizeTelegram(list))
                        break
                    }
                    delay(60_000)
                }
            }
            var tick = 0
            var quietUntil = System.currentTimeMillis() + MONITOR_GRACE_MS
            var nextQualityCheckAt = System.currentTimeMillis() + QUALITY_CHECK_EVERY_MS
            var rxAtLastCheck = 0L
            var previousCheck: RouteCheck? = null
            while (isActive) {
                delay(1000)
                val traffic = readTraffic() ?: continue
                if (!isActive) break
                _traffic.value = meter.sample(traffic, SystemClock.elapsedRealtime())
                if (++tick % MONITOR_EVERY_S != 0) continue

                val now = System.currentTimeMillis()
                if (_status.value !is VpnStatus.Connected) continue
                // MASQUE has no WireGuard handshakes to age; its stalls show up in the counters.
                val handshake = if (masqueUp) 0L else synchronized(backendLock) { runCatching { backend.getLastHandshake(tunnel) }.getOrDefault(0L) }
                val suspicion = stallDetector.update(now, traffic.rx, traffic.tx, handshake.coerceAtLeast(0))
                if (suspicion != null && now >= quietUntil) {
                    // Counters only raise a suspicion; a real request through the tunnel decides.
                    Log.i(TAG, "session suspicious: $suspicion")
                    val flowing = trafficGoesThroughWarp()
                    if (!isActive) break
                    if (flowing) {
                        stallDetector.reset()
                        quietUntil = System.currentTimeMillis() + MONITOR_GRACE_MS
                    } else {
                        failover(describe(suspicion))
                        quietUntil = System.currentTimeMillis() + MONITOR_GRACE_MS
                    }
                    continue
                }

                if (checkQuality && now >= nextQualityCheckAt) {
                    nextQualityCheckAt = now + QUALITY_CHECK_EVERY_MS
                    val flowing = traffic.rx - rxAtLastCheck >= QUALITY_CHECK_MIN_RX
                    rxAtLastCheck = traffic.rx
                    if (flowing) {
                        val check = if (trafficGoesThroughWarp()) checkRoute() else null
                        if (!isActive) break
                        // A single inconclusive service check should not tear down a working VPN.
                        if (check == null || check == RouteCheck.RUSSIAN_EXIT ||
                            (check.temporary && check == previousCheck)
                        ) failover(text(R.string.reason_route_worse))
                        previousCheck = check
                    }
                }
            }
        }
    }

    // Let cached candidates start as soon as the tunnel is up, independently of the exit trace.
    private fun primeTelegram() {
        if (!store.telegramProxyEnabled) return
        val cached = cachedTelegramList()?.takeIf {
            TelegramProxies.fresh(store.telegramProxiesAt, System.currentTimeMillis())
        }
        telegramPrimed = cached != null
        if (cached != null) {
            Log.i(TAG, "MTProxy cache: ${cached.length()} candidates")
            masque.telegramUpdater()(prioritizeTelegram(cached))
        }
    }

    private fun prioritizeTelegram(list: JSONArray): JSONArray {
        val preferred = store.preferredTelegramProxy ?: return list
        val index = (0 until list.length()).firstOrNull {
            list.optJSONObject(it)?.optString("endpoint") == preferred
        } ?: return list
        if (index > 0) {
            val first = list.get(0)
            list.put(0, list.get(index))
            list.put(index, first)
        }
        Log.i(TAG, "MTProxy prioritizing previous responder")
        return list
    }

    private fun cachedTelegramList() = store.telegramProxies?.let { runCatching { JSONArray(it) }.getOrNull() }
        ?.takeIf { it.length() > 0 }

    private suspend fun telegramList(): JSONArray? {
        val cached = cachedTelegramList()
        if (cached != null && TelegramProxies.fresh(store.telegramProxiesAt, System.currentTimeMillis())) {
            Log.i(TAG, "MTProxy cache: ${cached.length()} candidates")
            return cached
        }
        val fresh = TelegramProxies.fetch()
        if (fresh == null) {
            Log.w(TAG, "MTProxy download failed, cached candidates: ${cached?.length() ?: 0}")
            return cached
        }
        store.cacheTelegramProxies(fresh)
        return JSONArray(fresh).also { Log.i(TAG, "MTProxy downloaded: ${it.length()} candidates") }
    }

    private fun readTraffic(): Traffic? = psiphon?.traffic ?:
        if (masqueUp) {
            Traffic(masque.rx, masque.tx)
        } else {
            synchronized(backendLock) { runCatching { backend.getStatistics(tunnel) }.getOrNull() }
                ?.let { Traffic(it.totalRx(), it.totalTx()) }
        }

    /**
     * Closes the tunnel. With [keepService] the VpnService stays alive for an automatic retry;
     * otherwise it stops, as it should when the user disconnects.
     */
    private suspend fun bringDown(keepService: Boolean = false) {
        monitorJob?.cancel()
        activeWarp = null
        _exit.value = null
        val masqueWasUp = masqueUp
        stopMasque()
        val awgWasUp = synchronized(backendLock) {
            val up = tunnelUp
            runCatching {
                if (keepService) {
                    backend.closeTunnelKeepService(tunnel)
                } else {
                    backend.setState(tunnel, Tunnel.State.DOWN, null)
                    // A failed search may have left the service running with no tunnel.
                    GoBackend.stopIdleService()
                }
            }
            tunnelUp = false
            tunnelCarries = false
            up
        }
        // Give a stopped VpnService time to be destroyed before anything brings it up again.
        if ((awgWasUp || masqueWasUp) && !keepService) delay(SERVICE_SETTLE_MS)
        _traffic.value = Traffic()
    }

    private fun splitRule(settings: Settings): SplitRule = when (settings.splitMode) {
        SplitMode.ALL -> SplitRule()
        SplitMode.EXCLUDE -> SplitRule(excluded = AppCatalog.installedOnly(context, settings.excludedApps - context.packageName))
        SplitMode.INCLUDE -> SplitRule(included = AppCatalog.installedOnly(context, settings.includedApps + context.packageName))
    }

    private fun describe(e: BackendException): String = when (e.reason) {
        BackendException.Reason.VPN_NOT_AUTHORIZED -> text(R.string.err_vpn_not_authorized)
        BackendException.Reason.UNABLE_TO_START_VPN -> text(R.string.err_vpn_service)
        BackendException.Reason.TUN_CREATION_ERROR -> text(R.string.err_tun)
        BackendException.Reason.DNS_RESOLUTION_FAILURE -> text(R.string.err_dns_resolution, e.format.firstOrNull()?.toString().orEmpty())
        BackendException.Reason.GO_ACTIVATION_ERROR_CODE -> text(R.string.err_tunnel_start, e.format.firstOrNull()?.toString() ?: "?")
        else -> text(R.string.err_vpn_generic, e.reason.toString())
    }

    private fun describe(suspicion: StallDetector.Suspicion): String = when (suspicion) {
        is StallDetector.Suspicion.StaleHandshake -> text(R.string.reason_stale_handshake, suspicion.ageSec)
        StallDetector.Suspicion.NoReplies -> text(R.string.reason_no_replies)
    }

    private fun networkName(kind: NetworkKind): String = when (kind) {
        NetworkKind.WIFI -> text(R.string.net_wifi)
        NetworkKind.ETHERNET -> text(R.string.net_ethernet)
        NetworkKind.CELLULAR -> text(R.string.net_cellular)
        NetworkKind.OTHER -> text(R.string.net_other)
        NetworkKind.NONE -> text(R.string.net_none)
    }

    /** Status texts follow the app's language. */
    private fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun formatSeconds(seconds: Int) =
        if (seconds < 60) text(R.string.duration_seconds, seconds) else text(R.string.duration_minutes, seconds / 60)

    private companion object {
        const val TAG = "Dostup/Vpn"
        const val SCAN_ENDPOINTS = 32
        const val BLIND_ATTEMPTS = 3
        const val MASKS_WITH_FALLBACK = 3
        /** How many candidates may spend time on MTU fallback before we move on. */
        const val MTU_RETRY_CANDIDATES = 1
        const val HANDSHAKE_TIMEOUT_MS = 6_000L
        const val TELEGRAM_RECHECK_MS = 1_500L
        /** MASQUE's own packets carry the tunnel, and WARP clients use 1280 over it. */
        const val MASQUE_MTU = 1280
        /** QUIC and TLS on a slow mobile link, plus the core's own retry. */
        const val MASQUE_CONNECT_TIMEOUT_MS = 8_000L
        const val MASQUE_REGISTER_EVERY_MS = 6 * 3_600_000L
        /** Cloudflare's resolver answers the same trace as any of its sites, and has a certificate for its address. */
        const val TRACE_URL = "https://1.1.1.1/cdn-cgi/trace"
        const val TRACE_CONNECT_TIMEOUT_S = 3L
        const val TRACE_TIMEOUT_S = 4L
        const val TRACE_TRIES = 2
        const val TRACE_RETRY_MS = 1_000L
        const val FAST_FAILURE_MS = 2_000L
        const val VPN_NETWORK_WAIT_MS = 3_000L
        const val ESTABLISH_TRIES = 5
        /** Multiplied by the try's number: 0.4, 0.8, 1.2 and 1.6 s. */
        const val ESTABLISH_RETRY_MS = 400L
        const val MAX_ESTABLISH_FAILURES = 2
        const val SERVICE_SETTLE_MS = 800L
        const val NETWORK_SETTLE_MS = 2_000L
        const val MONITOR_EVERY_S = 5
        const val PSI_RECOVERY_MS = 10_000L
        /** No verdicts right after connecting or after a passed check, to avoid flapping. */
        const val MONITOR_GRACE_MS = 30_000L
        const val QUALITY_CHECK_EVERY_MS = 3 * 60_000L
        const val QUALITY_CHECK_MIN_RX = 64 * 1024L
        const val MIN_AUTO_SEARCH_GAP_MS = 60_000L
        const val REREGISTER_EVERY_MS = 6 * 3_600_000L
        const val WHITELIST_CHECK_TIMEOUT_MS = 2_500
        /** Short: right after a disconnect WARP can refuse a device for some seconds and then work. */
        const val FIRST_RETRY_S = 5
        const val MAX_RETRY_S = 300
        const val SURVEY_PAUSE_MS = 3_000L
        const val SURVEY_TELEGRAM_TIMEOUT_MS = 3_000
        const val DIAG_DOWNLOAD_BYTES = 1_000_000L
        const val DIAG_DOWNLOAD_TIMEOUT_S = 20L
        val DIAG_DOWNLOADS = listOf(
            "cloudflare" to "https://speed.cloudflare.com/__down?bytes=1000000",
            "google" to "https://dl.google.com/android/repository/platform-tools-latest-windows.zip",
            "telegram" to "https://telegram.org/dl/android/apk",
        )
    }
}
