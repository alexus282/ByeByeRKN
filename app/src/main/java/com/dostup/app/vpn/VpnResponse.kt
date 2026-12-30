package com.dostup.app.vpn

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.coroutines.resume

/**
 * HTTPS response time over the active VPN tunnel. Never used to rank routes.
 *
 * A [Session] reuses one TLS connection within the same VPN session (and closes it as soon as
 * the session ends) so periodic updates take a single RTT instead of three fresh handshakes, and
 * falls back across [urls] (e.g. 1.1.1.1 -> 1.0.0.1) if one endpoint hiccups.
 */
internal object VpnResponse {
    private val base = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(2, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    class Session(
        factory: SocketFactory,
        private val urls: List<String>,
        private val requireWarp: Boolean = true,
    ) {
        private val pool = ConnectionPool(1, 30, TimeUnit.SECONDS)
        private val client = base.newBuilder().socketFactory(factory).connectionPool(pool).build()
        private var activeIndex = 0
        private var warmed = false

        /**
         * Measures response time quickly:
         * - On the first call (cold TLS), reports the first valid sample via [onInitial] right away
         *   so the UI doesn't stay stuck on "—", then takes one fast warm-connection RTT sample.
         * - On subsequent calls, reuses the warm TLS connection for a single fast RTT sample.
         * - If the active URL fails, automatically tries the next fallback URL.
         */
        suspend fun probe(onInitial: suspend (Long) -> Unit = {}): Long? {
            if (urls.isEmpty()) return null
            for (offset in urls.indices) {
                val index = (activeIndex + offset) % urls.size
                val url = urls[index]
                val first = sample(client.newCall(request(url)), requireWarp)
                if (first == null) {
                    warmed = false
                    pool.evictAll()
                    continue
                }
                activeIndex = index
                if (warmed) return first
                // First request included TCP+TLS setup: show it immediately, then measure one warm RTT.
                onInitial(first)
                val second = sample(client.newCall(request(url)), requireWarp)
                warmed = second != null
                return second ?: first
            }
            return null
        }

        fun close() {
            warmed = false
            pool.evictAll()
        }
    }

    suspend fun measure(factory: SocketFactory, url: String): Long? {
        // Reuse TLS within these three requests only, never across VPN sessions.
        val pool = ConnectionPool(1, 5, TimeUnit.SECONDS)
        val client = base.newBuilder().socketFactory(factory).connectionPool(pool).build()
        val request = request(url)
        return try {
            median(List(3) { sample(client.newCall(request), requireWarp = true) })
        } finally {
            pool.evictAll()
        }
    }

    private fun request(url: String) =
        Request.Builder().url(url).header("Cache-Control", "no-cache").build()

    private suspend fun sample(call: Call, requireWarp: Boolean): Long? = suspendCancellableCoroutine { result ->
        result.invokeOnCancellation { call.cancel() }
        val start = System.nanoTime()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                val verified = runCatching {
                    response.use { resp ->
                        if (requireWarp) {
                            resp.isSuccessful && ExitInfo.parse(resp.body?.string().orEmpty())?.warp == true
                        } else {
                            resp.code == 204 || resp.isSuccessful
                        }
                    }
                }.getOrDefault(false)
                result.resume(ms.takeIf { verified })
            }
        })
    }

    fun median(samples: List<Long?>): Long? {
        val valid = samples.filterNotNull().sorted()
        return when (valid.size) {
            3 -> valid[1]
            2 -> (valid[0] + valid[1]) / 2
            else -> null
        }
    }
}
