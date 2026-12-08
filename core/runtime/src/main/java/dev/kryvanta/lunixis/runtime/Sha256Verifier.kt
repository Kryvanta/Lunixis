// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.runtime

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Sha256Verifier {

    fun computeHex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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
