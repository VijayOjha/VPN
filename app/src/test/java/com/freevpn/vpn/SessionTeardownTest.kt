package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Release contract of [SessionTeardown], without Android APIs.
 *
 * The native session must be destroyed before its tun descriptor is closed, each
 * session must be released exactly once even though the core reuses handles, a
 * session that never bound a handle must not reach the native registry at all,
 * and the tun must be closed even when the destroy throws.
 */
class SessionTeardownTest {

    private val calls = mutableListOf<String>()

    /** Teardown whose native destroy records the handle; [failingHandle] throws. */
    private fun teardown(failingHandle: Long? = null) = SessionTeardown { handle ->
        calls += "destroy:$handle"
        if (failingHandle != null && handle == failingHandle) {
            throw IllegalStateException("destroy of $handle failed")
        }
    }

    private fun session(handle: Long) = object : ReleasableSession {
        override val nativeHandle: Long = handle
        override fun closeTun() {
            calls += "close"
        }
    }

    @Test
    fun `the native session is destroyed before the tun is closed`() {
        val teardown = teardown()
        val session = session(42L)

        assertTrue(teardown.release(session))
        assertEquals(listOf("destroy:42", "close"), calls)
        assertTrue(teardown.isReleased(session))
    }

    @Test
    fun `a session is released exactly once however often it is passed in`() {
        val teardown = teardown()
        val session = session(42L)

        assertTrue(teardown.release(session))
        assertFalse(teardown.release(session))
        assertFalse(teardown.release(session))
        assertEquals(listOf("destroy:42", "close"), calls)
    }

    @Test
    fun `distinct sessions sharing a reused handle are each released`() {
        val teardown = teardown()
        val first = session(7L)
        val second = session(7L)

        assertTrue(teardown.release(first))
        assertTrue(teardown.release(second))
        assertEquals(listOf("destroy:7", "close", "destroy:7", "close"), calls)
        assertTrue(teardown.isReleased(first))
        assertTrue(teardown.isReleased(second))
    }

    @Test
    fun `an unbound session never reaches the native registry`() {
        val teardown = teardown()

        assertTrue(teardown.release(session(0L)))
        assertTrue(teardown.release(session(-5L)))
        assertEquals(listOf("close", "close"), calls)
    }

    @Test
    fun `the tun is still closed when the destroy throws, and the failure is rethrown`() {
        val teardown = teardown(failingHandle = 42L)
        val session = session(42L)

        assertThrows(IllegalStateException::class.java) { teardown.release(session) }
        assertEquals(listOf("destroy:42", "close"), calls)
    }

    @Test
    fun `a release that failed is not attempted again`() {
        val teardown = teardown(failingHandle = 42L)
        val session = session(42L)

        assertThrows(IllegalStateException::class.java) { teardown.release(session) }
        // Recorded up front, so the native registry is never asked twice about a
        // handle a later session may already have reused.
        assertTrue(teardown.isReleased(session))
        assertFalse(teardown.release(session))
        assertEquals(listOf("destroy:42", "close"), calls)
    }

    @Test
    fun `concurrent releases of one session destroy and close exactly once`() {
        val teardown = teardown()
        val session = session(42L)
        val released = Collections.synchronizedList(mutableListOf<Boolean>())
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(8)

        repeat(8) {
            workers.execute {
                start.await()
                released += teardown.release(session)
            }
        }
        start.countDown()
        workers.shutdown()
        assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS))

        assertEquals(8, released.size)
        assertEquals(1, released.count { it })
        assertEquals(listOf("destroy:42", "close"), calls)
    }

    @Test
    fun `nothing is released before the first release is attempted`() {
        assertFalse(teardown().isReleased(session(42L)))
        assertTrue(calls.isEmpty())
    }
}