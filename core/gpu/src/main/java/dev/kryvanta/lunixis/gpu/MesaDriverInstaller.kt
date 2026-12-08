// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.gpu

import android.content.Context
import android.system.Os
import android.util.Log
import dev.kryvanta.lunixis.runtime.TarGzExtractor
import dev.kryvanta.lunixis.runtime.deleteTreeNoFollow
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * Unpacks the bundled ARM64 Mesa Turnip (KGSL) + Zink driver bundle into
 * `<rootfs>/opt/lunixis-mesa` cleanly on first setup.
 */
object MesaDriverInstaller {

    const val ASSET_NAME = "mesa-turnip-zink.tar.xz"
    const val GUEST_MESA_PATH = "/opt/lunixis-mesa"
    const val MARKER_FILE = ".lunixis_mesa_26_2_8"

    fun isInstalled(rootfsDir: File): Boolean {
        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        return File(mesaDir, MARKER_FILE).isFile &&
            File(mesaDir, "lib/libvulkan_freedreno.so").isFile
    }

    fun ensureInstalled(context: Context, rootfsDir: File): Boolean {
        if (!rootfsDir.isDirectory) return false
        if (isInstalled(rootfsDir)) return true

        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        val tmpArchive = File(context.cacheDir, "mesa-turnip-zink-${System.nanoTime()}.tar.xz")
        return try {
            context.assets.open(ASSET_NAME).use { input ->
                FileOutputStream(tmpArchive).use { output -> input.copyTo(output) }
            }
            if (mesaDir.exists() || Files.isSymbolicLink(mesaDir.toPath())) {
                deleteTreeNoFollow(mesaDir)
            }
            TarGzExtractor().extract(
                archiveFile = tmpArchive,
                targetDir = mesaDir,
                stripLeadingComponents = 1,
            )

            val icdFile = File(mesaDir, "share/vulkan/icd.d/freedreno_icd.aarch64.json")
            if (icdFile.isFile) {
                val updated = icdFile.readText().replace("/opt/vexlin-mesa/", "$GUEST_MESA_PATH/")
                icdFile.writeText(updated)
            }

            // Keep compatibility with the compiled-in drirc.d prefix from the upstream bundle.
            val legacyLink = File(rootfsDir, "opt/vexlin-mesa")
            if (!Files.isSymbolicLink(legacyLink.toPath()) && !legacyLink.exists()) {
                runCatching { Os.symlink("lunixis-mesa", legacyLink.absolutePath) }
                    .onFailure {
                        runCatching {
                            Files.createSymbolicLink(
                                legacyLink.toPath(),
                                java.nio.file.Paths.get("lunixis-mesa"),
                            )
                        }
                    }
            }

            if (File(mesaDir, "lib/libvulkan_freedreno.so").isFile) {
                File(mesaDir, MARKER_FILE).writeText("mesa=26.2.8\nturnip=kgsl\n")
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            Log.e("MesaDriverInstaller", "Failed to install Mesa driver bundle", t)
            false
        } finally {
            tmpArchive.delete()
        }
    }
}
