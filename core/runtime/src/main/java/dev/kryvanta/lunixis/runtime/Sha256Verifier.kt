// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.runtime

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Sha256Verifier {

    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun computeHex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        val hash = digest.digest()
        val chars = CharArray(hash.size * 2)
        for (i in hash.indices) {
            val v = hash[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }

    fun computeHex(file: File): String = file.inputStream().use { computeHex(it) }

    fun verify(file: File, expectedSha256Hex: String): Boolean {
        if (!file.isFile) return false
        val expected = expectedSha256Hex.trim().lowercase()
        if (expected.length != 64 || !expected.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false
        }
        val actual = computeHex(file)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.US_ASCII),
            expected.toByteArray(Charsets.US_ASCII),
        )
    }
}
