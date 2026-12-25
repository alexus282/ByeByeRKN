package com.dostup.app.vpn

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * libgojni and libwg-go have independent Go runtimes. Reusing an Android worker
 * thread for both JNI entry points can crash even after the first tunnel stopped.
 * Keep Psiphon's lifecycle on one dedicated thread across all sessions.
 */
internal class PsiphonControl {
    private var closed = false // accessed only on worker

    suspend fun start(action: () -> Unit): Boolean = withContext(worker) {
        if (closed) return@withContext false
        action()
        true
    }

    // Called by synchronous tunnel cleanup on IO. The TUN must stay open until stop returns.
    fun stop(action: () -> Unit) = runBlocking(worker) {
        if (!closed) {
            closed = true
            action()
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "PsiphonControl").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
}
