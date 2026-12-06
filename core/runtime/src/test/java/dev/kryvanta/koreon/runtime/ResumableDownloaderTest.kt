// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

class ResumableDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun truncatedDownloadPreservesPartAndNextAttemptResumesToPassSha256() {
        val payload = ByteArray(16 * 1024) { (it % 251).toByte() }
        val expectedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }
        val splitOffset = 4096

        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            try {
                // Request 1: send Content-Length = full size, close early after splitOffset bytes.
                server.accept().use { client ->
                    drainRequestHeaders(client.getInputStream())
                    val out = client.getOutputStream()
                    out.write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    out.write(payload, 0, splitOffset)
                    out.flush()
                }
                // Request 2: serve HTTP 206 Partial Content for remaining bytes.
                server.accept().use { client ->
                    val headers = drainRequestHeaders(client.getInputStream())
                    val out = client.getOutputStream()
                    if (headers.any { it.equals("Range: bytes=$splitOffset-", ignoreCase = true) }) {
                        val rem = payload.size - splitOffset
                        out.write(
                            ("HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Length: $rem\r\n" +
                                "Content-Range: bytes $splitOffset-${payload.lastIndex}/${payload.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        out.write(payload, splitOffset, rem)
                    } else {
                        out.write(
                            ("HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        out.write(payload)
                    }
                    out.flush()
                }
            } catch (_: Throwable) {
            }
        }

        try {
            val dest = File(tempFolder.root, "rootfs.tar.gz")
            val part = File(tempFolder.root, "rootfs.tar.gz.part")
            val url = "http://127.0.0.1:${server.localPort}/rootfs.tar.gz"
            val downloader = ResumableDownloader(connectTimeoutMs = 5_000, readTimeoutMs = 5_000)

            var interrupted = false
            try {
                downloader.downloadAndVerify(url, dest, expectedSha256)
            } catch (e: IOException) {
                interrupted = e !is ChecksumMismatchException
            }

            assertTrue("Expected non-checksum IOException on truncated download", interrupted)
            assertFalse(dest.exists())
            assertTrue("Partial file must remain for HTTP Range resume", part.exists())
            assertEquals(splitOffset.toLong(), part.length())

            downloader.downloadAndVerify(url, dest, expectedSha256)
            assertFalse(part.exists())
            assertTrue(dest.exists())
            assertArrayEquals(payload, dest.readBytes())
        } finally {
            server.close()
            serverThread.join(2_000)
        }
    }

    private fun drainRequestHeaders(input: java.io.InputStream): List<String> {
        val reader = BufferedReader(InputStreamReader(input, Charsets.US_ASCII))
        val lines = ArrayList<String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            lines.add(line)
        }
        return lines
    }
}
