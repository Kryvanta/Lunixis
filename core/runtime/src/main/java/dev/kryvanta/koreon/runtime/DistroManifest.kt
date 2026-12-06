// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

enum class PackageManagerType {
    APT,
    APK,
}

/**
 * Metadata for an installable Linux distribution rootfs archive.
 */
data class DistroEntry(
    val id: String,
    val displayName: String,
    val version: String,
    val arch: String,
    val downloadUrl: String,
    val sha256: String,
    val packageManager: PackageManagerType = PackageManagerType.APT,
    val shellPath: String = "/bin/bash",
)

object DistroCatalog {
    val UBUNTU_24_04_ARM64 = DistroEntry(
        id = "ubuntu-24.04-arm64",
        displayName = "Ubuntu 24.04 LTS (Noble)",
        version = "24.04.5",
        arch = "arm64-v8a",
        downloadUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
        sha256 = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2",
        packageManager = PackageManagerType.APT,
        shellPath = "/bin/bash",
    )

    val UBUNTU_22_04_ARM64 = DistroEntry(
        id = "ubuntu-22.04-arm64",
        displayName = "Ubuntu 22.04 LTS (Jammy)",
        version = "22.04.5",
        arch = "arm64-v8a",
        downloadUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-arm64.tar.gz",
        sha256 = "075d4abd2817a5023ab0a82f5cb314c5ec0aa64a9c0b40fd3154ca3bfdae979f",
        packageManager = PackageManagerType.APT,
        shellPath = "/bin/bash",
    )

    val ALPINE_3_21_ARM64 = DistroEntry(
        id = "alpine-3.21-arm64",
        displayName = "Alpine Linux 3.21 (Minimal)",
        version = "3.21.10",
        arch = "arm64-v8a",
        downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.10-aarch64.tar.gz",
        sha256 = "fc957a820e80660eec7c1dde2b619385f153f1c04d0eb537449eb6b6c24ba107",
        packageManager = PackageManagerType.APK,
        shellPath = "/bin/sh",
    )

    val ALL: List<DistroEntry> = listOf(
        UBUNTU_24_04_ARM64,
        UBUNTU_22_04_ARM64,
        ALPINE_3_21_ARM64,
    )

    fun byId(id: String?): DistroEntry =
        ALL.firstOrNull { it.id == id } ?: UBUNTU_24_04_ARM64
}
