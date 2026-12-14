// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import dev.kryvanta.lunixis.runtime.PackageManagerType
import java.io.File

enum class SoftwareCategory(val label: String) {
    ALL("All"),
    DEV("Dev"),
    GAMING("Gaming"),
    DESKTOP("Desktop"),
    CREATIVE("Creative"),
    SYSTEM("System"),
}

data class SoftwarePackage(
    val id: String,
    val name: String,
    val description: String,
    val category: SoftwareCategory = SoftwareCategory.DEV,
    val estimatedMb: Int = 80,
    val aptPackages: List<String> = emptyList(),
    val apkPackages: List<String> = emptyList(),
    val customScript: String? = null,
    val checkPaths: List<String> = emptyList(),
)

/**
 * Curated 1-tap App Store packages, developer runtimes, and GPU gaming stacks for Lunixis.
 */
object SoftwareCatalog {

    val ALL: List<SoftwarePackage> = listOf(
        SoftwarePackage(
            id = "vscode-ide",
            name = "VS Code / Code Server",
            description = "Full browser + desktop IDE with terminal and extensions",
            category = SoftwareCategory.DEV,
            estimatedMb = 180,
            customScript = "if command -v apt-get >/dev/null 2>&1; then " +
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends curl ca-certificates git && " +
                "curl -fsSL https://code-server.dev/install.sh | sh; " +
                "elif command -v apk >/dev/null 2>&1; then apk update && apk add --no-cache curl git nodejs npm && npm install -g code-server; fi",
            checkPaths = listOf("usr/bin/code-server", "usr/local/bin/code-server", "usr/bin/code"),
        ),
        SoftwarePackage(
            id = "gaming-stack",
            name = "Box64 + Wine + Turnip Gaming Stack",
            description = "x86-64 emulation, Wine, Vulkan/Turnip tools, and DXVK-ready runtime",
            category = SoftwareCategory.GAMING,
            estimatedMb = 340,
            customScript = "if command -v apt-get >/dev/null 2>&1; then " +
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "pkgs='vulkan-tools mesa-utils mesa-vulkan-drivers'; " +
                "for p in box64 wine wine64 dxvk; do " +
                "if apt-cache show \"\$p\" >/dev/null 2>&1; then pkgs=\"\$pkgs \$p\"; fi; done; " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends \$pkgs && " +
                "mkdir -p /root/.config/lunixis && printf 'export DXVK_HUD=fps\\nexport MESA_VK_WSI_PRESENT_MODE=mailbox\\n' > /root/.config/lunixis/gaming.env; " +
                "elif command -v apk >/dev/null 2>&1; then apk update && apk add --no-cache mesa-vulkan-freedreno vulkan-tools mesa-demos; fi",
            checkPaths = listOf("root/.config/lunixis/gaming.env", "usr/bin/box64", "usr/bin/wine64", "usr/bin/vulkaninfo"),
        ),
        SoftwarePackage(
            id = "dev-toolchain",
            name = "Dev Toolchain",
            description = "Git, Python 3, Node.js, GCC/Clang, Make, tmux, ripgrep, Neovim",
            category = SoftwareCategory.DEV,
            estimatedMb = 260,
            aptPackages = listOf("git", "curl", "wget", "build-essential", "python3", "python3-pip", "python3-venv", "nodejs", "npm", "tmux", "ripgrep", "neovim"),
            apkPackages = listOf("git", "curl", "wget", "build-base", "python3", "py3-pip", "nodejs", "npm", "tmux", "ripgrep", "neovim"),
            checkPaths = listOf("usr/bin/git", "usr/bin/nvim", "usr/bin/gcc"),
        ),
        SoftwarePackage(
            id = "browser",
            name = "GPU Web Browser",
            description = "Firefox ESR / Chromium / Falkon desktop browser with hardware rendering",
            category = SoftwareCategory.DESKTOP,
            estimatedMb = 220,
            customScript = "if command -v apt-get >/dev/null 2>&1; then " +
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "if apt-cache show firefox-esr >/dev/null 2>&1; then DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends firefox-esr; " +
                "elif apt-cache show chromium >/dev/null 2>&1; then DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends chromium; " +
                "elif apt-cache show falkon >/dev/null 2>&1; then DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends falkon; " +
                "else DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends epiphany-browser; fi; " +
                "elif command -v apk >/dev/null 2>&1; then apk update && apk add --no-cache firefox; fi",
            checkPaths = listOf("usr/bin/firefox-esr", "usr/bin/firefox", "usr/bin/falkon", "usr/bin/epiphany", "usr/bin/chromium"),
        ),
        SoftwarePackage(
            id = "libreoffice",
            name = "LibreOffice",
            description = "Writer & Calc desktop office suite",
            category = SoftwareCategory.DESKTOP,
            estimatedMb = 310,
            aptPackages = listOf("libreoffice-writer", "libreoffice-calc"),
            apkPackages = listOf("libreoffice"),
            checkPaths = listOf("usr/bin/libreoffice", "usr/bin/soffice"),
        ),
        SoftwarePackage(
            id = "gimp",
            name = "GIMP",
            description = "Raster image editor and photo retouching",
            category = SoftwareCategory.CREATIVE,
            estimatedMb = 140,
            aptPackages = listOf("gimp"),
            apkPackages = listOf("gimp"),
            checkPaths = listOf("usr/bin/gimp"),
        ),
        SoftwarePackage(
            id = "krita",
            name = "Krita Studio",
            description = "Digital painting and illustration suite",
            category = SoftwareCategory.CREATIVE,
            estimatedMb = 190,
            aptPackages = listOf("krita"),
            apkPackages = listOf("krita"),
            checkPaths = listOf("usr/bin/krita"),
        ),
        SoftwarePackage(
            id = "rust-go",
            name = "Rust + Go",
            description = "Cargo, rustc, and Go compiler toolchain",
            category = SoftwareCategory.DEV,
            estimatedMb = 320,
            aptPackages = listOf("rustc", "cargo", "golang-go"),
            apkPackages = listOf("rust", "cargo", "go"),
            checkPaths = listOf("usr/bin/cargo", "usr/bin/go"),
        ),
        SoftwarePackage(
            id = "jdk",
            name = "OpenJDK 17",
            description = "Java compiler and runtime",
            category = SoftwareCategory.DEV,
            estimatedMb = 180,
            aptPackages = listOf("openjdk-17-jdk-headless"),
            apkPackages = listOf("openjdk17"),
            checkPaths = listOf("usr/bin/javac", "usr/lib/jvm/java-17-openjdk-arm64/bin/javac"),
        ),
        SoftwarePackage(
            id = "sysmon",
            name = "System Monitors",
            description = "htop, ncdu disk analyzer, and fastfetch/neofetch",
            category = SoftwareCategory.SYSTEM,
            estimatedMb = 25,
            customScript = "if command -v apt-get >/dev/null 2>&1; then " +
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends htop ncdu && " +
                "(DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends fastfetch || DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends neofetch || true); " +
                "elif command -v apk >/dev/null 2>&1; then apk update && apk add --no-cache htop ncdu fastfetch; fi",
            checkPaths = listOf("usr/bin/htop", "usr/bin/ncdu"),
        ),
        SoftwarePackage(
            id = "media-ffmpeg",
            name = "FFmpeg + ImageMagick",
            description = "CLI video, audio, and image processing",
            category = SoftwareCategory.CREATIVE,
            estimatedMb = 95,
            aptPackages = listOf("ffmpeg", "imagemagick"),
            apkPackages = listOf("ffmpeg", "imagemagick"),
            checkPaths = listOf("usr/bin/ffmpeg", "usr/bin/convert"),
        ),
    )

    fun filter(query: String, category: SoftwareCategory): List<SoftwarePackage> {
        val needle = query.trim().lowercase()
        return ALL.filter { pkg ->
            (category == SoftwareCategory.ALL || pkg.category == category) &&
                (needle.isEmpty() ||
                    pkg.name.lowercase().contains(needle) ||
                    pkg.description.lowercase().contains(needle) ||
                    pkg.id.lowercase().contains(needle))
        }
    }

    fun isInstalled(rootfsDir: File, pkg: SoftwarePackage): Boolean {
        if (pkg.checkPaths.isEmpty() || !rootfsDir.isDirectory) return false
        return pkg.checkPaths.any { rel -> File(rootfsDir, rel.trimStart('/')).exists() }
    }

    fun buildInstallScript(pkg: SoftwarePackage, pm: PackageManagerType): String {
        if (!pkg.customScript.isNullOrBlank()) {
            return pkg.customScript
        }
        return if (pm == PackageManagerType.APK) {
            val joined = pkg.apkPackages.joinToString(" ")
            "apk update && apk add --no-cache $joined"
        } else {
            val joined = pkg.aptPackages.joinToString(" ")
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "{ pkgs=''; for p in $joined; do " +
                "if apt-cache show \"\$p\" >/dev/null 2>&1; then pkgs=\"\$pkgs \$p\"; " +
                "else echo \"Lunixis: skipping unavailable package \$p\"; fi; done; " +
                "[ -n \"\$pkgs\" ] && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends \$pkgs; }"
        }
    }
}
