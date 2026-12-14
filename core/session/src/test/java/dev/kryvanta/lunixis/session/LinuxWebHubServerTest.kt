package dev.kryvanta.lunixis.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class LinuxWebHubServerTest {
    private fun httpRaw(port: Int, raw: String): String {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 3_000
            s.getOutputStream().write(raw.toByteArray(StandardCharsets.UTF_8))
            s.getOutputStream().flush()
            return BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readText()
        }
    }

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

    @Test
    fun continuityEndpointsSupportInfoDropAndClipboard() {
        val tmpRoot = Files.createTempDirectory("lunixis-continuity-test").toFile()
        val clips = mutableListOf<String>()
        val server = LinuxWebHubServer(
            homeRootProvider = { tmpRoot },
            preferredPort = 0,
            appVersion = "1.0.0",
            deviceName = "TestPhone",
            onRemoteClipboard = { clips += it },
        )
        server.start()
        try {
            val pin = server.pairingPin
            val info = httpRaw(server.boundPort, "GET /api/continuity/info HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertTrue(info.startsWith("HTTP/1.1 200 "))
            assertTrue(info.contains("\"app\":\"lunixis\""))
            assertTrue(info.contains("\"version\":\"1.0.0\""))

            val dropUnauthorized = httpRaw(
                server.boundPort,
                "POST /api/continuity/drop HTTP/1.1\r\nHost: localhost\r\nX-File-Name: report.txt\r\nContent-Length: 4\r\n\r\ndata",
            )
            assertTrue(dropUnauthorized.startsWith("HTTP/1.1 401 "))

            val dropOk = httpRaw(
                server.boundPort,
                "POST /api/continuity/drop HTTP/1.1\r\nHost: localhost\r\nX-Kryvanta-Pin: $pin\r\nX-File-Name: ../my%20file.txt\r\nContent-Length: 7\r\n\r\npayload",
            )
            assertTrue(dropOk.startsWith("HTTP/1.1 200 "))
            val saved = File(tmpRoot, "Downloads/my file.txt")
            assertTrue(saved.isFile)
            assertEquals("payload", saved.readText())

            val clipJson = """{"text":"hello linux"}"""
            val clipOk = httpRaw(
                server.boundPort,
                "POST /api/continuity/clipboard HTTP/1.1\r\nHost: localhost\r\nX-Kryvanta-Pin: $pin\r\nContent-Length: ${clipJson.length}\r\n\r\n$clipJson",
            )
            assertTrue(clipOk.startsWith("HTTP/1.1 200 "))
            assertEquals(listOf("hello linux"), clips)
        } finally {
            server.stop()
            tmpRoot.deleteRecursively()
        }
    }
}
