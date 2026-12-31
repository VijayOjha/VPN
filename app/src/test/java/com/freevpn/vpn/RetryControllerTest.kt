package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the bounded retry loop bookkeeping.
 *
 * The controller must refuse an attempt past [RetryPolicy.MAX_ATTEMPTS], never
 * retry a server already tried in the same command, and never attempt anything
 * after the user asked to disconnect. Reset must leave no trace of the previous
 * command.
 */
class RetryControllerTest {

    @Test
    fun `a fresh controller may attempt an untried server`() {
        val controller = RetryController()
        assertEquals(0, controller.attempts)
        assertTrue(controller.canAttempt("203.0.113.10"))
        assertTrue(controller.triedServerIds().isEmpty())
    }

    @Test
    fun `a server already tried is never retried`() {
        val controller = RetryController()
        controller.markAttempt("203.0.113.10")

        assertFalse(controller.canAttempt("203.0.113.10"))
        assertTrue(controller.canAttempt("198.51.100.7"))
    }

    @Test
    fun `attempts stop at the policy maximum even for fresh servers`() {
        val controller = RetryController()
        repeat(RetryPolicy.MAX_ATTEMPTS) { index -> controller.markAttempt("server-$index") }

        assertEquals(RetryPolicy.MAX_ATTEMPTS, controller.attempts)
        assertFalse(controller.canAttempt("server-after-limit"))
    }

    @Test
    fun `the attempt limit is exactly the published maximum`() {
        assertEquals(3, RetryPolicy.MAX_ATTEMPTS)
        assertEquals(1_500L, RetryPolicy.RETRY_DELAY_MILLIS)
        assertEquals(30_000L, RetryPolicy.CONNECT_TIMEOUT_MILLIS)
    }

    @Test
    fun `a null server id can never be attempted`() {
        val controller = RetryController()
        assertFalse(controller.canAttempt(null))
    }

    @Test
    fun `a user disconnect cancels every further attempt`() {
        val controller = RetryController()
        controller.markAttempt("203.0.113.10")
        controller.requestUserDisconnect()

        assertTrue(controller.isUserDisconnectRequested())
        assertFalse(controller.canAttempt("198.51.100.7"))
        assertFalse(controller.canAttempt("203.0.113.10"))
    }

    @Test
    fun `reset clears attempts, tried servers and the cancel flag`() {
        val controller = RetryController()
        controller.markAttempt("203.0.113.10")
        controller.requestUserDisconnect()
        controller.reset()

        assertEquals(0, controller.attempts)
        assertTrue(controller.triedServerIds().isEmpty())
        assertFalse(controller.isUserDisconnectRequested())
        assertTrue(controller.canAttempt("203.0.113.10"))
    }

    @Test
    fun `a tried-server snapshot does not change when later attempts are recorded`() {
        val controller = RetryController()
        controller.markAttempt("203.0.113.10")

        val snapshot = controller.triedServerIds()
        controller.markAttempt("198.51.100.7")

        assertEquals(setOf("203.0.113.10"), snapshot)
        assertEquals(setOf("203.0.113.10", "198.51.100.7"), controller.triedServerIds())
    }

    @Test
    fun `a null server id is recorded as an attempt without adding a server`() {
        val controller = RetryController()
        controller.markAttempt(null)

        assertEquals(1, controller.attempts)
        assertTrue(controller.triedServerIds().isEmpty())
        assertFalse(controller.canAttempt(null))
    }
}