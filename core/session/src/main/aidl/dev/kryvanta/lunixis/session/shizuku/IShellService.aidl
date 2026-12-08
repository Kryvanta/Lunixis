// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku;

import dev.kryvanta.lunixis.session.shizuku.ShellResult;

interface IShellService {
    void destroy() = 16777114;

    void exit() = 1;

    ShellResult exec(String command, long timeoutMs) = 2;
}
