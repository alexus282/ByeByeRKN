package com.dostup.app.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class PsiphonControlTest {
    @Test(timeout = 10_000)
    fun startAndStopStayOffSharedVpnThreadsAcrossSessions() = runBlocking {
        val callers = ConcurrentHashMap.newKeySet<Thread>()
        val native = ConcurrentHashMap.newKeySet<Thread>()
        List(100) {
            async(Dispatchers.IO) {
                val control = PsiphonControl()
                callers.add(Thread.currentThread())
                assertTrue(control.start { native.add(Thread.currentThread()) })
                callers.add(Thread.currentThread())
                control.stop { native.add(Thread.currentThread()) }
            }
        }.awaitAll()
        assertEquals(1, native.size)
        assertFalse(native.single() in callers)
    }

    @Test(timeout = 5_000)
    fun cleanupIsSynchronousAndRunsOnceEvenAfterFailedStartup() = runBlocking {
        val control = PsiphonControl()
        val failure = IllegalStateException("startup failed")
        val events = mutableListOf<String>()
        val caught = runCatching { control.start { events += "created"; throw failure } }.exceptionOrNull()
        assertTrue(caught is IllegalStateException)
        assertEquals(failure.message, caught?.message)
        withContext(Dispatchers.IO) {
            control.stop { events += "stopped" }
            events += "released TUN"
            control.stop { fail("duplicate stop") }
        }
        assertEquals(listOf("created", "stopped", "released TUN"), events)
    }

    @Test(timeout = 5_000)
    fun lateStartCannotReuseAReleasedTunnel() = runBlocking {
        val control = PsiphonControl()
        withContext(Dispatchers.IO) { control.stop {} }
        assertFalse(control.start { fail("started after stop") })
    }
}
