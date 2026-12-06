// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.session.shizuku;

import dev.kryvanta.koreon.session.shizuku.ShellResult;

interface IShellService {
    void destroy() = 16777114;

    void exit() = 1;

    ShellResult exec(String command, long timeoutMs) = 2;
}
