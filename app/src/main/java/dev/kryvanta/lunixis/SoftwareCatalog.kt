// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import dev.kryvanta.lunixis.runtime.PackageManagerType
import java.io.File

data class SoftwarePackage(
    val id: String,
    val name: String,
    val description: String,
    val aptPackages: List<String> = emptyList(),
    val apkPackages: List<String> = emptyList(),
    val customScript: String? = null,
    val checkPaths: List<String> = emptyList(),
)

/**
 * Curated 1-tap applications and developer runtimes for Lunixis Linux containers.
 */
object SoftwareCatalog {

    val ALL: List<SoftwarePackage> = listOf(
        SoftwarePackage(
            id = "dev-toolchain",
            name = "Dev Toolchain",
            description = "Git, Python 3, Node.js, GCC/Clang, Make, tmux, ripgrep, Neovim",
            aptPackages = listOf("git", "curl", "wget", "build-essential", "python3", "python3-pip", "python3-venv", "nodejs", "npm", "tmux", "ripgrep", "neovim"),
            apkPackages = listOf("git", "curl", "wget", "build-base", "python3", "py3-pip", "nodejs", "npm", "tmux", "ripgrep", "neovim"),
            checkPaths = listOf("usr/bin/git", "usr/bin/nvim", "usr/bin/gcc"),
        ),
        SoftwarePackage(
            id = "browser",
            name = "Web Browser",
            description = "Firefox ESR / Falkon / Chromium desktop browser",
            customScript = "if command -v apt-get >/dev/null 2>&1; then " +
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "if apt-cache show firefox-esr >/dev/null 2>&1; then DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends firefox-esr; " +
                "elif apt-cache show falkon >/dev/null 2>&1; then DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends falkon; " +
                "else DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends epiphany-browser; fi; " +
                "elif command -v apk >/dev/null 2>&1; then apk update && apk add --no-cache firefox; fi",
            checkPaths = listOf("usr/bin/firefox-esr", "usr/bin/firefox", "usr/bin/falkon", "usr/bin/epiphany", "usr/bin/chromium"),
        ),
        SoftwarePackage(
            id = "libreoffice",
            name = "LibreOffice",
            description = "Writer & Calc office suite",
            aptPackages = listOf("libreoffice-writer", "libreoffice-calc"),
            apkPackages = listOf("libreoffice"),
            checkPaths = listOf("usr/bin/libreoffice", "usr/bin/soffice"),
        ),
        SoftwarePackage(
            id = "gimp",
            name = "GIMP",
            description = "Image editor",
            aptPackages = listOf("gimp"),
            apkPackages = listOf("gimp"),
            checkPaths = listOf("usr/bin/gimp"),
        ),
        SoftwarePackage(
            id = "rust-go",
            name = "Rust + Go",
            description = "Cargo, rustc, and Go compiler",
            aptPackages = listOf("rustc", "cargo", "golang-go"),
            apkPackages = listOf("rust", "cargo", "go"),
            checkPaths = listOf("usr/bin/cargo", "usr/bin/go"),
        ),
        SoftwarePackage(
            id = "jdk",
            name = "OpenJDK 17",
            description = "Java compiler and runtime",
            aptPackages = listOf("openjdk-17-jdk-headless"),
            apkPackages = listOf("openjdk17"),
            checkPaths = listOf("usr/bin/javac", "usr/lib/jvm/java-17-openjdk-arm64/bin/javac"),
        ),
        SoftwarePackage(
            id = "sysmon",
            name = "System Monitors",
            description = "htop, ncdu disk analyzer, and fastfetch/neofetch",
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
            aptPackages = listOf("ffmpeg", "imagemagick"),
            apkPackages = listOf("ffmpeg", "imagemagick"),
            checkPaths = listOf("usr/bin/ffmpeg", "usr/bin/convert"),
        ),
        SoftwarePackage(
            id = "ollama",
            name = "Ollama ARM64",
            description = "Local LLM runner via official install.sh",
            customScript = "if ! command -v curl >/dev/null 2>&1; then (apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends curl ca-certificates) || (apk update && apk add --no-cache curl ca-certificates); fi && curl -fsSL https://ollama.com/install.sh | sh",
            checkPaths = listOf("usr/local/bin/ollama", "usr/bin/ollama"),
        ),
    )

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
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends $joined"
        }
    }
}
