// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.session

import dev.kryvanta.koreon.session.shizuku.PrivilegeTier
import dev.kryvanta.koreon.session.shizuku.RootPrivilegeHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class RootPrivilegeHelperTest {
    @Test
    fun resolveTierPrefersRootThenShizukuThenNone() {
        assertEquals(PrivilegeTier.ROOT, RootPrivilegeHelper.resolveTier(rootAvailable = true, shizukuReady = true))
        assertEquals(PrivilegeTier.ROOT, RootPrivilegeHelper.resolveTier(rootAvailable = true, shizukuReady = false))
        assertEquals(PrivilegeTier.SHIZUKU, RootPrivilegeHelper.resolveTier(rootAvailable = false, shizukuReady = true))
        assertEquals(PrivilegeTier.NONE, RootPrivilegeHelper.resolveTier(rootAvailable = false, shizukuReady = false))
    }

    @Test
    fun shellSingleQuoteEscapesEmbeddedQuotes() {
        assertEquals("'hello '\\''world'\\'''", RootPrivilegeHelper.shellSingleQuote("hello 'world'"))
    }
}
