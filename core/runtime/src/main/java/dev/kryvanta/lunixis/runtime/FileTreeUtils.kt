// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.runtime

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes [dir] recursively without following symbolic links, preventing accidental deletion
 * outside target boundaries when cleaning extracted rootfs or driver directories.
 * Refuses to delete if any active filesystem mountpoint exists under [dir].
 */
fun deleteTreeNoFollow(dir: File): Boolean {
    val path = dir.toPath()
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
        return true
    }
    if (findActiveMountsUnder(dir).isNotEmpty()) {
        return false
    }
    return runCatching {
        Files.walkFileTree(
            path,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.deleteIfExists(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult {
                    Files.deleteIfExists(d)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    Files.deleteIfExists(file)
                    return FileVisitResult.CONTINUE
                }
            },
        )
        true
    }.getOrDefault(false)
}

/**
 * Returns true when [candidate]'s canonical path is strictly inside [baseDir]
 * (or equal to [baseDir] when [allowEqual] is true).
 */
fun isWithinDirectory(baseDir: File, candidate: File, allowEqual: Boolean = false): Boolean {
    val baseCan = runCatching { baseDir.canonicalFile }.getOrNull() ?: return false
    val candCan = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
    if (allowEqual && candCan.path == baseCan.path) return true
    val prefix = baseCan.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
    return candCan.path.startsWith(prefix)
}

/**
 * Parses mount points from Linux `/proc/self/mountinfo` content (field index 4).
 */
fun parseMountPointsFromMountInfo(content: String): Set<String> {
    val out = LinkedHashSet<String>()
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val parts = line.split(' ')
        if (parts.size >= 5 && parts[4].startsWith("/")) {
            out.add(unescapeProcMountPath(parts[4]))
        }
    }
    return out
}

/**
 * Parses mount points from Linux `/proc/mounts` content (field index 1).
 */
fun parseMountPointsFromProcMounts(content: String): Set<String> {
    val out = LinkedHashSet<String>()
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val parts = line.split(' ')
        if (parts.size >= 2 && parts[1].startsWith("/")) {
            out.add(unescapeProcMountPath(parts[1]))
        }
    }
    return out
}

/**
 * Returns all mount points from [mountPoints] that are equal to or located inside [targetDir].
 * Checks both normalized absolute and canonical paths (plus Android `/data/data` <-> `/data/user/0` aliases).
 */
fun findActiveMountsUnder(targetDir: File, mountPoints: Collection<String>): List<String> {
    if (mountPoints.isEmpty()) return emptyList()
    val rawPrefixes = LinkedHashSet<String>()
    val absNorm = targetDir.toPath().toAbsolutePath().normalize().toString().trimEnd('/')
    if (absNorm.isNotEmpty()) rawPrefixes.add(absNorm)
    runCatching { targetDir.canonicalFile.path.trimEnd('/') }.getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?.let { rawPrefixes.add(it) }

    val prefixes = LinkedHashSet<String>(rawPrefixes)
    for (p in rawPrefixes) {
        if (p.startsWith("/data/user/0/")) {
            prefixes.add("/data/data/" + p.removePrefix("/data/user/0/"))
        } else if (p.startsWith("/data/data/")) {
            prefixes.add("/data/user/0/" + p.removePrefix("/data/data/"))
        }
    }
    if (prefixes.isEmpty()) return emptyList()

    val active = LinkedHashSet<String>()
    for (mp in mountPoints) {
        val cleanMp = mp.trimEnd('/').ifEmpty { "/" }
        for (prefix in prefixes) {
            if (cleanMp == prefix || cleanMp.startsWith("$prefix/")) {
                active.add(mp)
                break
            }
        }
    }
    return active.sorted()
}

/**
 * Reads `/proc/self/mountinfo` (falling back to `/proc/mounts`) and returns any active
 * mount points located at or inside [targetDir].
 */
fun findActiveMountsUnder(targetDir: File): List<String> {
    val mountPoints = readHostMountPoints()
    return findActiveMountsUnder(targetDir, mountPoints)
}

/**
 * Throws [IOException] if any active filesystem mountpoint remains under [targetDir].
 */
@Throws(IOException::class)
fun assertNoActiveMountsUnder(targetDir: File, mountPoints: Collection<String>? = null) {
    val active = if (mountPoints != null) {
        findActiveMountsUnder(targetDir, mountPoints)
    } else {
        findActiveMountsUnder(targetDir)
    }
    if (active.isNotEmpty()) {
        throw IOException(
            "Refusing to modify ${targetDir.name}: active mountpoint(s) still mounted (${active.joinToString(", ")})",
        )
    }
}

private fun readHostMountPoints(): Set<String> {
    val mountInfo = File("/proc/self/mountinfo")
    if (mountInfo.isFile && mountInfo.canRead()) {
        val parsed = runCatching { parseMountPointsFromMountInfo(mountInfo.readText()) }.getOrNull()
        if (!parsed.isNullOrEmpty()) return parsed
    }
    val procMounts = File("/proc/mounts")
    if (procMounts.isFile && procMounts.canRead()) {
        val parsed = runCatching { parseMountPointsFromProcMounts(procMounts.readText()) }.getOrNull()
        if (!parsed.isNullOrEmpty()) return parsed
    }
    return emptySet()
}

private fun unescapeProcMountPath(raw: String): String {
    if ('\\' !in raw) return raw
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        if (raw[i] == '\\' && i + 3 < raw.length) {
            val d1 = raw[i + 1]
            val d2 = raw[i + 2]
            val d3 = raw[i + 3]
            if (d1 in '0'..'7' && d2 in '0'..'7' && d3 in '0'..'7') {
                val code = ((d1 - '0') shl 6) or ((d2 - '0') shl 3) or (d3 - '0')
                sb.append(code.toChar())
                i += 4
                continue
            }
        }
        sb.append(raw[i])
        i++
    }
    return sb.toString()
}
