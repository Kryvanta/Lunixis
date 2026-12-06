// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.session

import dev.kryvanta.koreon.session.shizuku.PhantomProcessHelper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhantomProcessHelperTest {

    @Test
    fun protectedWhenMonitorDisabled() {
        val status = PhantomProcessHelper.parseStatus("32", "false\n")
        assertTrue(status.isProtected)
    }

    @Test
    fun protectedWhenMaxProcessesRaised() {
        val status = PhantomProcessHelper.parseStatus("2147483647", "true")
        assertTrue(status.isProtected)
    }

    @Test
    fun unprotectedWhenSystemDefaultsActive() {
        val defaultStatus = PhantomProcessHelper.parseStatus("32", "true")
        assertFalse(defaultStatus.isProtected)

        val unsetStatus = PhantomProcessHelper.parseStatus("null", "null")
        assertFalse(unsetStatus.isProtected)
    }
}
