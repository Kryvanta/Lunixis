// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.runtime

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
)

class ChecksumMismatchException(message: String) : IOException(message)

/**
 * Resumable HTTP file downloader that enforces SHA-256 verification before exposing the file.
 */
class ResumableDownloader(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 30_000,
) {
    fun downloadAndVerify(
        url: String,
        destinationFile: File,
        expectedSha256: String,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (DownloadProgress) -> Unit = {},
    ) {
        destinationFile.parentFile?.mkdirs()
        if (destinationFile.exists() && Sha256Verifier.verify(destinationFile, expectedSha256)) {
            val len = destinationFile.length()
            onProgress(DownloadProgress(len, len))
            return
        }

        val partFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            if (existingBytes > 0L) {
                setRequestProperty("Range", "bytes=$existingBytes-")
            }
        }

        try {
            val code = conn.responseCode
            val append: Boolean
            val totalBytes: Long?

            when (code) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    append = true
                    val contentLen = conn.contentLengthLong
                    totalBytes = if (contentLen > 0L) existingBytes + contentLen else null
                }
                HttpURLConnection.HTTP_OK -> {
                    append = false
                    existingBytes = 0L
                    val contentLen = conn.contentLengthLong
                    totalBytes = if (contentLen > 0L) contentLen else null
                }
                416 -> {
                    // Range Not Satisfiable: local .part may already be complete or stale.
                    if (Sha256Verifier.verify(partFile, expectedSha256)) {
                        if (!partFile.renameTo(destinationFile)) {
                            partFile.copyTo(destinationFile, overwrite = true)
                            partFile.delete()
                        }
                        val len = destinationFile.length()
                        onProgress(DownloadProgress(len, len))
                        return
                    }
                    partFile.delete()
                    throw IOException("HTTP 416 while resuming $url; deleted partial file")
                }
                else -> throw IOException("HTTP $code downloading $url")
            }

            var downloaded = existingBytes
            onProgress(DownloadProgress(downloaded, totalBytes))

            conn.inputStream.use { input ->
                FileOutputStream(partFile, append).use { fos ->
                    BufferedOutputStream(fos, DOWNLOAD_BUFFER_BYTES).use { output ->
                        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                        var lastProgressNs = System.nanoTime()
                        while (true) {
                            if (cancelled.get()) {
                                throw IOException("Download cancelled")
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val nowNs = System.nanoTime()
                            if (nowNs - lastProgressNs >= PROGRESS_INTERVAL_NS) {
                                lastProgressNs = nowNs
                                onProgress(DownloadProgress(downloaded, totalBytes))
                            }
                        }
                        output.flush()
                        fos.fd.sync()
                        onProgress(DownloadProgress(downloaded, totalBytes))
                    }
                }
            }

            if (totalBytes != null && downloaded < totalBytes) {
                throw IOException("Download interrupted: received $downloaded of $totalBytes bytes")
            }

            if (!Sha256Verifier.verify(partFile, expectedSha256)) {
                partFile.delete()
                throw ChecksumMismatchException("SHA-256 verification failed for $url")
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!partFile.renameTo(destinationFile)) {
                partFile.copyTo(destinationFile, overwrite = true)
                partFile.delete()
            }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val DOWNLOAD_BUFFER_BYTES = 256 * 1024
        const val PROGRESS_INTERVAL_NS = 80_000_000L
    }
}
