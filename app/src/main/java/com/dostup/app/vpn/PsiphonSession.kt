package com.dostup.app.vpn

import android.content.Context
import android.util.Log
import ca.psiphon.PsiphonTunnel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

/** Each native run gets its own callbacks. Never stop or restart from a gomobile callback. */
internal class PsiphonSession(
    private val app: Context,
    private val fd: Int,
    private val requested: String,
    private val upstream: WarpUpstream,
) : PsiphonTunnel.HostService {
    private val control = PsiphonControl()
    private var core: PsiphonTunnel? = null
    private val received = AtomicLong()
    private val sent = AtomicLong()
    val traffic get() = Traffic(received.get(), sent.get())
    val link = PsiphonLink(requested)
    val ready get() = link.ready

    suspend fun start(upstreamReady: () -> Boolean): Boolean {
        if (!upstreamReady()) return false
        val started = control.start {
            val tunnel = PsiphonTunnel.newPsiphonTunnel(this)
            core = tunnel
            tunnel.setVpnMode(true)
            tunnel.startTunneling("")
        }
        if (!started) return false
        val success = withTimeoutOrNull(60_000) {
            while (!ready && !link.exited && upstreamReady()) delay(150)
            ready && upstreamReady()
        } == true
        if (!success) Log.w(TAG, "startup incomplete, exited=${link.exited}")
        return success
    }

    fun stop() = control.stop {
        try {
            core?.stop()
        } finally {
            core = null
        }
    }

    override fun getContext(): Context = app
    override fun getPsiphonConfig(): String = psiphonConfig(fd, requested, upstream)

    // Only the WARP transport is exempt from the VPN. Psiphon connects to
    // its local proxy and must never bind sockets to the physical network.
    override fun bindToDevice(fileDescriptor: Long) = Unit
    override fun onConnecting() = link.lost()
    override fun onConnected() {
        link.connected()
        Log.i(TAG, "tunnel established through WARP")
    }
    override fun onConnectedServerRegion(region: String) {
        link.serverRegion(region)
        Log.i(TAG, "server region=$region")
    }
    override fun onAvailableEgressRegions(regions: List<String>) {
        Log.i(TAG, "regions=${regions.size}, requested available=${requested in regions}")
    }
    override fun onBytesTransferred(sent: Long, received: Long) {
        this.sent.addAndGet(sent)
        this.received.addAndGet(received)
    }
    override fun onUpstreamProxyError(message: String) {
        Log.w(TAG, "WARP upstream connection failed")
    }
    override fun onExiting() = link.lost(exiting = true)

    private companion object {
        const val TAG = "Dostup/Psiphon"
    }
}

internal class WarpUpstream(val port: Int, val token: String) {
    init { require(port in 1..65535 && token.length >= 32) }
}

internal fun psiphonConfig(fd: Int, region: String, upstream: WarpUpstream): String {
    require(fd > 0)
    require(region == "AUTO" || region.matches(Regex("[A-Z]{2}")))
    val url = Base64.getEncoder().encodeToString(SERVER_LIST_URL.toByteArray())
    return JSONObject().apply {
        put("PropagationChannelId", "FFFFFFFFFFFFFFFF")
        put("SponsorId", "FFFFFFFFFFFFFFFF")
        put("ClientVersion", "1")
        put("RemoteServerListURLs", JSONArray().put(JSONObject().put("URL", url)))
        put("RemoteServerListSignaturePublicKey", SERVER_LIST_PUBLIC_KEY)
        put("TunnelPoolSize", 1)
        put("PacketTunnelTunFileDescriptor", fd)
        put("DisableLocalHTTPProxy", true)
        put("DisableLocalSocksProxy", true)
        put("EmitBytesTransferred", true)
        put("InproxyTunnelProtocolPreferProbability", 0.0)
        put("InproxyTunnelProtocolSelectionProbability", 0.0)
        if (region != "AUTO") put("EgressRegion", region)
        put("UpstreamProxyURL", "http://warp:${upstream.token}@127.0.0.1:${upstream.port}")
        put("DisableTactics", true)
    }.toString()
}

// Public bootstrap parameters used by Aether. The Psiphon core verifies the signed catalog.
private const val SERVER_LIST_URL = "https://s3.amazonaws.com//psiphon/web/mjr4-p23r-puwl/server_list_compressed"
private const val SERVER_LIST_PUBLIC_KEY =
    "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq/xvL9SBH" +
    "5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47Pdymtwzp9ikpB1C5" +
    "OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXIGbRbmmk6opMBh3roE42Kcot" +
    "LFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CHMuZYSQJZo/KrvzgQXpkaCTdbObxHqb6" +
    "/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7G" +
    "stZALQXwEDN/qhQI9kWkHijT8ns+i1vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1O" +
    "geF5fsPpXu4kctOfuZlGjVZXQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8" +
    "u/YtlwjjreZrGRmG8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz" +
    "31PgWQFTEPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xal" +
    "KxF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM="
