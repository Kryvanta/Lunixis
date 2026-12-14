package dev.kryvanta.lunixis.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LinuxWebHubServerTest {
    @Test
    fun pinBruteForceTriggersTemporaryLockout() {
        val server = LinuxWebHubServer(homeRootProvider = { File("/tmp") })
        server.setPairingPinForTest("123456")
        val ip = "192.168.1.50"
        val t0 = 1_000_000L
        repeat(4) { i ->
            assertTrue(server.checkPinRateLimit(ip, t0 + i * 100L))
            server.recordPinResult(ip, success = false, nowMs = t0 + i * 100L)
        }
        assertTrue(server.checkPinRateLimit(ip, t0 + 400L))
        server.recordPinResult(ip, success = false, nowMs = t0 + 400L)
        assertFalse(server.checkPinRateLimit(ip, t0 + 500L))
        assertTrue(server.checkPinRateLimit(ip, t0 + 61_000L))
    }

    @Test
    fun successfulPinClearsFailedAttempts() {
        val server = LinuxWebHubServer(homeRootProvider = { File("/tmp") })
        val ip = "192.168.1.51"
        val t0 = 2_000_000L
        repeat(4) { server.recordPinResult(ip, success = false, nowMs = t0) }
        server.recordPinResult(ip, success = true, nowMs = t0 + 100L)
        assertTrue(server.checkPinRateLimit(ip, t0 + 200L))
    }
}
