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
 */
fun deleteTreeNoFollow(dir: File): Boolean {
    val path = dir.toPath()
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
        return true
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
