// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session

import java.io.File

data class ListeningPort(
    val port: Int,
    val protocol: String,
    val serviceLabel: String,
    val isHttpLike: Boolean,
)

/**
 * Inspects /proc/net/tcp{,6} to surface active listening localhost/Linux services in Lunixis UI.
 */
object PortScanner {

    private val INTERESTING_LOW_PORTS = setOf(22, 80, 443)
    private val HTTP_PORTS = setOf(80, 443, 3000, 4173, 5000, 5173, 8000, 8080, 8443, 8888, 9000)
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun scanListeningPorts(): List<ListeningPort> {
        val byPort = LinkedHashMap<Int, ListeningPort>()
        val sources = listOf(
            "/proc/net/tcp" to "tcp",
            "/proc/net/tcp6" to "tcp6",
        )
        for ((path, proto) in sources) {
            val content = runCatching { File(path).readText() }.getOrNull() ?: continue
            for (item in parseProcNetTcp(content, proto)) {
                byPort.putIfAbsent(item.port, item)
            }
        }
        return byPort.values.sortedBy { it.port }
    }

    internal fun parseProcNetTcp(content: String, protocol: String): List<ListeningPort> {
        val seen = LinkedHashSet<Int>()
        val results = ArrayList<ListeningPort>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("sl")) continue
            val cols = line.split(WHITESPACE_REGEX)
            if (cols.size < 4) continue
            val localAddr = cols[1]
            val state = cols[3]
            if (!state.equals("0A", ignoreCase = true)) continue
            val colon = localAddr.indexOf(':')
            if (colon <= 0 || colon >= localAddr.length - 1) continue
            val portHex = localAddr.substring(colon + 1)
            val port = portHex.toIntOrNull(16) ?: continue
            if (port <= 0 || (port < 1024 && port !in INTERESTING_LOW_PORTS)) continue
            if (!seen.add(port)) continue
            results.add(
                ListeningPort(
                    port = port,
                    protocol = protocol,
                    serviceLabel = serviceLabelForPort(port),
                    isHttpLike = port in HTTP_PORTS,
                ),
            )
        }
        return results
    }

    fun serviceLabelForPort(port: Int): String = when (port) {
        22, 2222 -> "SSH Server"
        80, 443 -> "Web Server"
        3000, 4173, 5173 -> "Frontend Dev"
        4713, 4714 -> "PulseAudio TCP"
        5900, 5901 -> "VNC Display"
        8000, 8888 -> "Python / Jupyter HTTP"
        8080 -> "code-server / HTTP"
        9000 -> "Local Service"
        else -> "TCP Listener"
    }
}
