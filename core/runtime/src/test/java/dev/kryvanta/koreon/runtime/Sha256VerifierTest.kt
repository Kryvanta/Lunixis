// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class Sha256VerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun verifyValidAndInvalidHashes() {
        val file = tempFolder.newFile("sample.bin")
        file.writeText("koreon-lunixis", Charsets.UTF_8)

        val actual = Sha256Verifier.computeHex(file)
        assertEquals(64, actual.length)
        assertTrue(Sha256Verifier.verify(file, actual))
        assertTrue(Sha256Verifier.verify(file, actual.uppercase()))
        assertFalse(Sha256Verifier.verify(file, "0".repeat(64)))
        assertFalse(Sha256Verifier.verify(file, "not-a-hash"))
    }

    @Test
    fun computeHexEmptyStreamMatchesStandardSha256() {
        val hex = Sha256Verifier.computeHex(ByteArrayInputStream(ByteArray(0)))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hex)
    }
}
