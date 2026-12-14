// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session

import dev.kryvanta.lunixis.session.shizuku.RootPrivilegeHelper
import dev.kryvanta.suite.ContinuityProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Embedded HTTP + WebSocket Laptop Mode Hub with 6-digit PIN auth, live 60fps H.264 desktop stream,
 * subdirectory browser, live system telemetry, and stateful quick terminal.
 */
class LinuxWebHubServer(
    private val homeRootProvider: () -> File,
    private val preferredPort: Int = DEFAULT_PORT,
    private val commandExecutor: ((String) -> Pair<Int, String>)? = null,
    private val systemInfoProvider: (() -> Map<String, String>)? = null,
    private val assetReader: ((String) -> ByteArray?)? = null,
    private val desktopBridge: DesktopStreamBridge? = null,
    private val appVersion: String = "1.0.0",
    private val deviceName: String = "Android",
    private val onRemoteClipboard: ((String) -> Unit)? = null,
) {
    /** Decouples HTTP/WebSocket hub from X11 display implementation. */
    interface DesktopStreamBridge {
        fun isDesktopRunning(): Boolean
        fun startDesktopStream(width: Int, height: Int): Pair<Int, Int>?
        fun stopDesktopStream()
        fun requestKeyFrame()
        fun sendMouse(x: Float, y: Float, button: Int, down: Boolean)
        fun sendWheel(deltaX: Float, deltaY: Float)
        fun sendKey(scanCode: Int, keyCode: Int, down: Boolean)
        fun sendText(text: String)
    }

    private val running = AtomicBoolean(false)
    private val secureRandom = SecureRandom()
    private val wsClients = CopyOnWriteArrayList<WsClient>()
    private val streamLifecycleLock = Any()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    @Volatile
    private var cachedVideoConfig: ByteArray? = null
    @Volatile
    private var streamWidth: Int = 1280
    @Volatile
    private var streamHeight: Int = 720

    private val failedPinAttempts = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()

    @Volatile
    var boundPort: Int = -1
        private set

    @Volatile
    var pairingPin: String = ""
        private set

    internal fun setPairingPinForTest(pin: String) {
        pairingPin = pin
    }

    internal fun checkPinRateLimit(clientKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val rec = failedPinAttempts[clientKey] ?: return true
        val (count, untilMs) = rec
        if (count >= MAX_PIN_ATTEMPTS && nowMs < untilMs) return false
        if (nowMs >= untilMs) failedPinAttempts.remove(clientKey)
        return true
    }

    internal fun recordPinResult(clientKey: String, success: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (success) {
            failedPinAttempts.remove(clientKey)
            return
        }
        val prev = failedPinAttempts[clientKey]
        val nextCount = if (prev != null && nowMs < prev.second) prev.first + 1 else 1
        val lockUntil = if (nextCount >= MAX_PIN_ATTEMPTS) nowMs + PIN_LOCKOUT_MS else nowMs + PIN_WINDOW_MS
        failedPinAttempts[clientKey] = nextCount to lockUntil
    }

    fun isRunning(): Boolean = running.get() && boundPort > 0

    fun lanUrl(): String = if (boundPort > 0) "http://${findLanIpv4()}:$boundPort/" else ""

    fun authenticatedLanUrl(): String =
        if (boundPort > 0 && pairingPin.isNotEmpty()) "${lanUrl()}?pin=$pairingPin" else ""

    @Synchronized
    fun start() {
        if (running.get()) return
        val ss = try {
            ServerSocket(preferredPort)
        } catch (e: IOException) {
            LOG.log(Level.INFO, "Preferred Web Hub port busy, falling back to ephemeral port", e)
            ServerSocket(0)
        }
        serverSocket = ss
        boundPort = ss.localPort
        pairingPin = String.format(Locale.US, "%06d", secureRandom.nextInt(1_000_000))
        failedPinAttempts.clear()
        running.set(true)
        pool = Executors.newFixedThreadPool(MAX_WORKERS) { r ->
            Thread(r, "LunixisWebHubWorker").apply { isDaemon = true }
        }
        acceptThread = Thread({ acceptLoop() }, "LunixisWebHubAccept").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        boundPort = -1
        pairingPin = ""
        cachedVideoConfig = null
        for (client in wsClients) {
            client.closeQuietly()
        }
        wsClients.clear()
        runCatching { desktopBridge?.stopDesktopStream() }
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
    }

    fun broadcastDesktopPacket(data: ByteArray, ptsUs: Long, isKey: Boolean, isConfig: Boolean) {
        if (isConfig) {
            cachedVideoConfig = data.copyOf()
            return
        }
        if (wsClients.isEmpty()) return
        val frame = HubWebSocket.frameVideoPacket(
            isKey = isKey,
            ptsUs = ptsUs,
            config = if (isKey) cachedVideoConfig else null,
            data = data,
        )
        for (client in wsClients) {
            client.offerBinary(frame, isKey)
        }
    }

    fun broadcastDesktopAudio(pcm: ByteArray, length: Int, sampleRate: Int = 44100, channels: Int = 2) {
        if (wsClients.isEmpty() || length <= 0) return
        val frame = HubWebSocket.frameAudioPacket(sampleRate, channels, pcm, length)
        for (client in wsClients) {
            client.offerAudio(frame)
        }
    }

    private fun acceptLoop() {
        while (running.get()) {
            val ss = serverSocket ?: break
            if (ss.isClosed) break
            try {
                val client = ss.accept()
                client.tcpNoDelay = true
                client.soTimeout = 25_000
                val p = pool
                if (p != null && !p.isShutdown) {
                    p.execute { handleClient(client) }
                } else {
                    client.close()
                }
            } catch (e: IOException) {
                if (!running.get()) break
                LOG.log(Level.WARNING, "Web Hub accept error", e)
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { s ->
                val input = BufferedInputStream(s.getInputStream(), IO_BUF_SIZE)
                val out = s.getOutputStream()
                val reqLine = readLineCrlf(input) ?: return
                val parts = reqLine.split(" ")
                if (parts.size < 2) {
                    writeText(out, 400, "Bad Request", "Bad Request")
                    return
                }
                val method = parts[0].uppercase(Locale.US)
                val fullTarget = parts[1]
                val rawPath = fullTarget.substringBefore('?')
                val rawQuery = if ('?' in fullTarget) fullTarget.substringAfter('?') else ""
                val queryMap = parseQuery(rawQuery)

                val headers = HashMap<String, String>()
                var headerCount = 0
                while (true) {
                    val hdr = readLineCrlf(input) ?: break
                    if (hdr.isEmpty()) break
                    if (++headerCount > MAX_HEADERS) {
                        writeText(out, 431, "Request Header Fields Too Large", "Too many headers")
                        return
                    }
                    val colon = hdr.indexOf(':')
                    if (colon > 0) {
                        headers[hdr.substring(0, colon).trim().lowercase(Locale.US)] =
                            hdr.substring(colon + 1).trim()
                    }
                }
                val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val clientIp = s.inetAddress?.hostAddress ?: "unknown"
                if (method == "GET" && rawPath == ContinuityProtocol.ENDPOINT_INFO) {
                    val json = ContinuityProtocol.buildInfoJson(
                        app = "lunixis",
                        version = appVersion,
                        device = deviceName,
                        port = boundPort,
                        https = false,
                        capabilities = listOf("linux", "desktop", "drop", "clipboard", "webcodecs"),
                    )
                    writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    return
                }
                val suppliedPin = queryMap["pin"] != null || headers["x-lunixis-pin"] != null || headers["x-kryvanta-pin"] != null
                if (!checkPinRateLimit(clientIp)) {
                    writeText(out, 429, "Too Many Requests", "Too many failed PIN attempts. Try again later.")
                    return
                }
                val authorized = isAuthorized(queryMap, headers)
                if (suppliedPin) {
                    recordPinResult(clientIp, authorized)
                }

                if (method == "GET" && (rawPath == "/" || rawPath == "/desktop") && !authorized) {
                    val loginHtml = buildPinLoginHtml()
                    writeBytes(out, 200, "OK", "text/html; charset=utf-8", loginHtml.toByteArray(StandardCharsets.UTF_8))
                    return
                }

                if (method == "GET" && rawPath == "/") {
                    val rootDir = homeRootProvider().apply { mkdirs() }
                    val relDir = queryMap["dir"] ?: ""
                    val targetDir = resolveSafeFile(rootDir, relDir) ?: rootDir
                    val dirToShow = if (targetDir.isDirectory) targetDir else rootDir
                    val cleanRel = computeRelativeDir(rootDir, dirToShow)
                    val ports = PortScanner.scanListeningPorts()
                    val sysInfo = runCatching { systemInfoProvider?.invoke() }.getOrNull().orEmpty()
                    val html = buildDashboardHtml(dirToShow, cleanRel, ports, sysInfo)
                    val setCookie = "lunixis_pin=$pairingPin; HttpOnly; SameSite=Strict; Path=/"
                    writeBytes(out, 200, "OK", "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8), setCookie)
                    return
                }

                if (!authorized) {
                    writeText(out, 401, "Unauthorized", "PIN required")
                    return
                }

                val rootDir = homeRootProvider().apply { mkdirs() }
                when {
                    method == "GET" && rawPath == "/desktop" -> {
                        val bytes = assetReader?.invoke("web/desktop.html")
                        if (bytes == null) {
                            writeText(out, 404, "Not Found", "desktop.html asset unavailable")
                        } else {
                            val setCookie = "lunixis_pin=$pairingPin; HttpOnly; SameSite=Strict; Path=/"
                            writeBytes(out, 200, "OK", "text/html; charset=utf-8", bytes, setCookie)
                        }
                    }
                    method == "GET" && rawPath == "/mse.js" -> {
                        val bytes = assetReader?.invoke("web/mse.js")
                        if (bytes == null) {
                            writeText(out, 404, "Not Found", "mse.js asset unavailable")
                        } else {
                            writeBytes(out, 200, "OK", "application/javascript; charset=utf-8", bytes)
                        }
                    }
                    method == "GET" && rawPath == "/ws" -> {
                        val upgrade = headers["upgrade"]
                        val wsKey = headers["sec-websocket-key"]
                        if (upgrade.equals("websocket", ignoreCase = true) && !wsKey.isNullOrBlank()) {
                            handleWebSocket(s, input, out, wsKey)
                        } else {
                            writeText(out, 400, "Bad Request", "WebSocket upgrade required")
                        }
                    }
                    method == "GET" && rawPath == "/api/system" -> {
                        val info = runCatching { systemInfoProvider?.invoke() }.getOrNull().orEmpty()
                        val json = buildString {
                            append('{')
                            info.entries.forEachIndexed { idx, (k, v) ->
                                if (idx > 0) append(',')
                                append('"').append(escapeJson(k)).append("\":\"").append(escapeJson(v)).append('"')
                            }
                            append('}')
                        }
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "GET" && rawPath == "/api/ports" -> {
                        val ports = PortScanner.scanListeningPorts()
                        val json = buildString {
                            append('[')
                            ports.forEachIndexed { idx, p ->
                                if (idx > 0) append(',')
                                append("{\"port\":").append(p.port)
                                    .append(",\"proto\":\"").append(escapeJson(p.protocol))
                                    .append("\",\"label\":\"").append(escapeJson(p.serviceLabel))
                                    .append("\",\"http\":").append(p.isHttpLike).append('}')
                            }
                            append(']')
                        }
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "GET" && rawPath == "/api/files" -> {
                        val relDir = queryMap["dir"] ?: ""
                        val dir = resolveSafeFile(rootDir, relDir)
                        if (dir == null || !dir.isDirectory) {
                            writeText(out, 403, "Forbidden", "Forbidden")
                            return
                        }
                        val children = listSortedEntries(dir)
                        val json = buildString {
                            append('[')
                            children.forEachIndexed { idx, f ->
                                if (idx > 0) append(',')
                                append("{\"name\":\"").append(escapeJson(f.name))
                                    .append("\",\"dir\":").append(f.isDirectory)
                                    .append(",\"size\":").append(if (f.isDirectory) 0L else f.length()).append('}')
                            }
                            append(']')
                        }
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && rawPath == "/api/mkdir" -> {
                        discardFixed(input, contentLength)
                        val targetPath = queryMap["path"] ?: ""
                        val target = resolveSafeFile(rootDir, targetPath)
                        if (target == null || target.canonicalFile == rootDir.canonicalFile) {
                            writeText(out, 403, "Forbidden", "Invalid path")
                            return
                        }
                        if (target.exists() && !target.isDirectory) {
                            writeText(out, 409, "Conflict", "File already exists")
                            return
                        }
                        if (target.isDirectory || target.mkdirs()) {
                            writeText(out, 201, "Created", "Created")
                        } else {
                            writeText(out, 500, "Internal Server Error", "Cannot create directory")
                        }
                    }
                    method == "POST" && rawPath == "/api/exec" -> {
                        val cappedLen = minOf(contentLength, MAX_EXEC_BODY_BYTES).toInt()
                        val bodyBytes = readFixedBytes(input, cappedLen)
                        if (contentLength > cappedLen) {
                            discardFixed(input, contentLength - cappedLen)
                        }
                        val rawCmd = String(bodyBytes, StandardCharsets.UTF_8).trim()
                        val requestedCwd = (queryMap["cwd"] ?: "/root").replace("\u0000", "").trim()
                        val effectiveCwd = if (requestedCwd.isEmpty()) "/root" else requestedCwd
                        val exec = commandExecutor
                        val (code, rawOut) = if (exec == null) {
                            -1 to "Shell runner not configured on this instance"
                        } else if (rawCmd.isEmpty()) {
                            0 to ""
                        } else {
                            val quotedCwd = RootPrivilegeHelper.shellSingleQuote(effectiveCwd)
                            val wrapped = "cd $quotedCwd 2>/dev/null || true; $rawCmd"
                            runCatching { exec(wrapped) }.getOrElse { err -> -1 to (err.message ?: err.toString()) }
                        }
                        var nextCwd = effectiveCwd
                        val cleanedLines = mutableListOf<String>()
                        for (line in rawOut.lineSequence()) {
                            if (line.startsWith(CWD_MARKER)) {
                                val parsed = line.removePrefix(CWD_MARKER).trim()
                                if (parsed.isNotEmpty()) nextCwd = parsed
                            } else {
                                cleanedLines.add(line)
                            }
                        }
                        val cleanedOut = cleanedLines.joinToString("\n")
                        val cappedOut = if (cleanedOut.length > MAX_EXEC_OUTPUT_CHARS) {
                            cleanedOut.take(MAX_EXEC_OUTPUT_CHARS) + "\n...(truncated)"
                        } else {
                            cleanedOut
                        }
                        val json = "{\"exitCode\":$code,\"cwd\":\"${escapeJson(nextCwd)}\",\"output\":\"${escapeJson(cappedOut)}\"}"
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && rawPath == ContinuityProtocol.ENDPOINT_DROP -> {
                        val rawName = headers["x-file-name"]?.let { encoded ->
                            runCatching { URLDecoder.decode(encoded, StandardCharsets.UTF_8.name()) }.getOrDefault(encoded)
                        } ?: queryMap["name"] ?: "drop.bin"
                        val safeName = ContinuityProtocol.sanitizeFileName(rawName)
                        val downloadsDir = File(rootDir, "Downloads").apply { mkdirs() }
                        val target = resolveSafeFile(rootDir, "Downloads/$safeName")
                        if (target == null) {
                            writeText(out, 403, "Forbidden", "Forbidden")
                            return
                        }
                        if (contentLength > MAX_UPLOAD_BYTES) {
                            writeText(out, 413, "Payload Too Large", "Upload exceeds 256 MB limit")
                            return
                        }
                        saveFileStream(input, target, contentLength)
                        val json = """{"ok":true,"name":"${ContinuityProtocol.escapeJson(safeName)}"}"""
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && rawPath == ContinuityProtocol.ENDPOINT_CLIPBOARD -> {
                        val cappedLen = minOf(contentLength, 64L * 1024L).toInt()
                        val bodyBytes = readFixedBytes(input, cappedLen)
                        if (contentLength > cappedLen) {
                            discardFixed(input, contentLength - cappedLen)
                        }
                        val raw = String(bodyBytes, StandardCharsets.UTF_8)
                        val text = extractJsonStringField(raw, "text")
                        if (text.isEmpty()) {
                            writeBytes(out, 400, "Bad Request", "application/json; charset=utf-8", """{"ok":false,"error":"empty"}""".toByteArray(StandardCharsets.UTF_8))
                            return
                        }
                        onRemoteClipboard?.invoke(text)
                        writeBytes(out, 200, "OK", "application/json; charset=utf-8", """{"ok":true}""".toByteArray(StandardCharsets.UTF_8))
                    }
                    rawPath == "/files" || rawPath.startsWith("/files/") -> {
                        val relPath = rawPath.removePrefix("/files")
                        val target = resolveSafeFile(rootDir, relPath)
                        if (target == null) {
                            writeText(out, 403, "Forbidden", "Forbidden")
                            return
                        }
                        when (method) {
                            "GET" -> serveFile(out, target)
                            "PUT" -> saveFile(input, out, target, contentLength)
                            "DELETE" -> deleteFile(out, rootDir, target)
                            else -> writeText(out, 405, "Method Not Allowed", "Unsupported method")
                        }
                    }
                    else -> writeText(out, 404, "Not Found", "Not Found")
                }
            }
        } catch (e: IOException) {
            if (running.get()) {
                LOG.log(Level.FINE, "Web Hub client session closed", e)
            }
        }
    }

    private fun isAuthorized(queryMap: Map<String, String>, headers: Map<String, String>): Boolean {
        val expected = pairingPin
        if (expected.isEmpty()) return false
        if (constantTimeEquals(expected, queryMap["pin"])) return true
        if (constantTimeEquals(expected, headers["x-kryvanta-pin"])) return true
        if (constantTimeEquals(expected, headers["x-lunixis-pin"])) return true
        val cookie = headers["cookie"] ?: return false
        for (part in cookie.split(';')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq).trim() == "lunixis_pin") {
                if (constantTimeEquals(expected, part.substring(eq + 1).trim())) {
                    return true
                }
            }
        }
        return false
    }

    private fun computeRelativeDir(rootDir: File, targetDir: File): String {
        val rootPath = rootDir.canonicalFile.path
        val targetPath = targetDir.canonicalFile.path
        if (!targetPath.startsWith(rootPath)) return ""
        return targetPath.removePrefix(rootPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
    }

    private fun listSortedEntries(dir: File): List<File> =
        dir.listFiles()
            ?.filter { !it.name.startsWith(".") }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            .orEmpty()

    private fun serveFile(out: OutputStream, target: File) {
        if (!target.exists() || target.isDirectory) {
            writeText(out, 404, "Not Found", "File not found")
            return
        }
        val safeFilename = target.name.replace("\"", "_").replace("\r", "").replace("\n", "")
        val hdr = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Content-Disposition: attachment; filename=\"$safeFilename\"\r\n" +
            "Content-Length: ${target.length()}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
        val buf = ByteArray(IO_BUF_SIZE)
        FileInputStream(target).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }

    private fun saveFile(input: InputStream, out: OutputStream, target: File, contentLength: Long) {
        if (contentLength > MAX_UPLOAD_BYTES) {
            writeText(out, 413, "Payload Too Large", "Upload exceeds 256 MB limit")
            return
        }
        if (target.isDirectory) {
            writeText(out, 405, "Method Not Allowed", "Target is directory")
            return
        }
        val existed = target.exists()
        saveFileStream(input, target, contentLength)
        if (existed) {
            writeText(out, 204, "No Content", "")
        } else {
            writeText(out, 201, "Created", "Created")
        }
    }

    private fun saveFileStream(input: InputStream, target: File, contentLength: Long) {
        val parent = target.parentFile
        parent?.mkdirs()
        val tmpFile = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        val buf = ByteArray(IO_BUF_SIZE)
        var rem = contentLength
        try {
            FileOutputStream(tmpFile, false).use { fos ->
                BufferedOutputStream(fos, IO_BUF_SIZE).use { bos ->
                    while (rem > 0) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                        if (n < 0) throw EOFException("Unexpected EOF")
                        bos.write(buf, 0, n)
                        rem -= n
                    }
                    bos.flush()
                }
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Cannot replace ${target.name}")
            }
            if (!tmpFile.renameTo(target)) {
                throw IOException("Cannot finalize ${target.name}")
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    private fun extractJsonStringField(raw: String, key: String): String {
        val fromOrgJson = runCatching { JSONObject(raw).optString(key, "") }.getOrNull()
        if (!fromOrgJson.isNullOrEmpty()) return fromOrgJson
        val match = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(raw) ?: return ""
        return match.groupValues[1]
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun deleteFile(out: OutputStream, rootDir: File, target: File) {
        val rootCanonical = rootDir.canonicalFile
        if (target.canonicalFile == rootCanonical) {
            writeText(out, 403, "Forbidden", "Cannot delete root")
            return
        }
        val targetPath = target.toPath()
        if (!Files.exists(targetPath) && !Files.isSymbolicLink(targetPath)) {
            writeText(out, 404, "Not Found", "Not Found")
            return
        }
        val deleted = runCatching {
            Files.walkFileTree(
                targetPath,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.deleteIfExists(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        if (exc != null) throw exc
                        Files.deleteIfExists(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
            true
        }.getOrDefault(false)
        if (deleted) {
            writeText(out, 204, "No Content", "")
        } else {
            writeText(out, 500, "Internal Server Error", "Delete failed")
        }
    }

    private fun buildPinLoginHtml(): String = buildString {
        append("<!doctype html><html><head><meta charset='utf-8'><title>Lunixis Laptop Hub</title>")
        append("<style>body{margin:0;background:#090A0D;color:#FFFFFF;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh}")
        append(".box{background:#12141A;border:1px solid #2A303E;border-radius:16px;padding:24px;width:310px;text-align:center}")
        append("p{color:#9EA6B8;font-size:13px}")
        append("input{width:100%;box-sizing:border-box;background:#1B1E27;color:#FFFFFF;border:1px solid #2A303E;border-radius:10px;padding:10px;font-size:18px;letter-spacing:4px;text-align:center;margin:12px 0}")
        append("button{width:100%;background:#0A84FF;color:#FFFFFF;border:none;border-radius:10px;padding:10px;font-size:14px;font-weight:600;cursor:pointer}</style></head>")
        append("<body><form class='box' method='GET' action='/'>")
        append("<h3>Lunixis Pairing PIN</h3><p>Enter the 6-digit PIN shown in Lunixis Apps &amp; Hub.</p>")
        append("<input name='pin' maxlength='6' inputmode='numeric' placeholder='000000' autofocus required>")
        append("<button type='submit'>Connect</button></form></body></html>")
    }

    private fun buildDashboardHtml(
        currentDir: File,
        relDir: String,
        ports: List<ListeningPort>,
        sysInfo: Map<String, String>,
    ): String = buildString {
        append("<!doctype html><html><head><meta charset='utf-8'><title>Lunixis Laptop Hub</title>")
        append("<style>body{background:#090A0D;color:#FFFFFF;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,system-ui,sans-serif;padding:24px;max-width:920px;margin:auto}")
        append("h2,h3{color:#FFFFFF}a{color:#409CFF;text-decoration:none}table{width:100%;border-collapse:collapse;margin:12px 0}")
        append("td,th{padding:8px;border-bottom:1px solid #1E222D;text-align:left}button{background:#0A84FF;color:#FFFFFF;border:none;padding:7px 13px;border-radius:8px;font-weight:600;cursor:pointer}")
        append("button.sec{background:#1B1E27;border:1px solid #2A303E}button.del{background:#7f1d1d;color:#FFFFFF;border:1px solid #FF453A}input[type=text]{background:#1B1E27;color:#FFFFFF;border:1px solid #2A303E;border-radius:8px;padding:7px 10px}")
        append("pre{background:#0C0E13;border:1px solid #2A303E;border-radius:10px;padding:12px;overflow:auto;max-height:260px;font-size:12px;color:#9EA6B8;font-family:ui-monospace,SFMono-Regular,Menlo,monospace}")
        append(".card{background:#12141A;border:1px solid #2A303E;border-radius:16px;padding:16px;margin-bottom:16px}.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}")
        append(".meta{font-size:12px;color:#9EA6B8;margin-bottom:12px}</style></head><body>")
        append("<h2>Lunixis Laptop Mode Hub</h2>")
        if (sysInfo.isNotEmpty()) {
            append("<div class='meta' id='sysMeta'>")
            append(sysInfo.entries.joinToString(" | ") { "${escapeHtml(it.key)}: ${escapeHtml(it.value)}" })
            append("</div>")
        }

        val desktopReady = desktopBridge?.isDesktopRunning() == true
        append("<div class='card'><h3>Live Linux Desktop (Kryvanta Stream 2.0)</h3>")
        append("<div class='row'><a href='/desktop'><button>Open Live Desktop (60fps H.264)</button></a>")
        append("<span class='meta' style='margin:0'>")
        append(if (desktopReady) "X11 desktop is active and ready to stream." else "Start Desktop inside Lunixis first, then click Open Live Desktop.")
        append("</span></div></div>")

        append("<div class='card'><h3>Quick Terminal (<span id='cwdLabel'>/root</span>)</h3>")
        append("<div class='row'><input id='cmd' type='text' style='flex:1' placeholder='uname -a && free -h' onkeydown='termKey(event)'>")
        append("<button onclick='runCmd()'>Run in Linux</button></div>")
        append("<pre id='termOut'>Ready.</pre></div>")

        append("<div class='card'><h3>Listening Services</h3>")
        if (ports.isEmpty()) {
            append("<p>No active Linux ports detected yet.</p>")
        } else {
            append("<table><tr><th>Port</th><th>Service</th><th>Action</th></tr>")
            val lanHost = findLanIpv4()
            for (p in ports) {
                append("<tr><td>").append(p.port).append('/').append(p.protocol).append("</td><td>")
                    .append(escapeHtml(p.serviceLabel)).append("</td><td>")
                if (p.isHttpLike) {
                    append("<a href='http://").append(lanHost).append(':').append(p.port).append("/' target='_blank'>Open HTTP</a>")
                } else {
                    append("<code>127.0.0.1:").append(p.port).append("</code>")
                }
                append("</td></tr>")
            }
            append("</table>")
        }

        val displayRel = if (relDir.isEmpty()) "/root" else "/root/$relDir"
        append("</div><div class='card'><h3>Files: ").append(escapeHtml(displayRel)).append("</h3>")
        append("<div class='row'><input id='f' type='file'><button onclick='up()'>Upload here</button>")
        append("<input id='nd' type='text' placeholder='New folder name'><button class='sec' onclick='mk()'>New Folder</button>")
        append("<span id='st'></span></div>")

        val encRelJs = escapeJson(relDir)
        append("<script>const CUR='").append(encRelJs).append("';let CWD='/root';const hist=[];let hIdx=0;")
        append("function joinRel(name){return CUR?(CUR+'/'+name):name;}")
        append("async function up(){const i=document.getElementById('f');if(!i.files.length)return;const f=i.files[0];document.getElementById('st').textContent='Uploading...';const p=joinRel(f.name).split('/').map(encodeURIComponent).join('/');const r=await fetch('/files/'+p,{method:'PUT',body:f});if(r.ok)location.reload();else document.getElementById('st').textContent='Error '+r.status;}")
        append("async function mk(){const v=document.getElementById('nd').value.trim();if(!v)return;const p=joinRel(v);const r=await fetch('/api/mkdir?path='+encodeURIComponent(p),{method:'POST'});if(r.ok)location.reload();else alert('Error '+r.status);}")
        append("async function runCmd(){const el=document.getElementById('cmd');const c=el.value.trim();if(!c)return;hist.push(c);hIdx=hist.length;el.value='';const o=document.getElementById('termOut');o.textContent='Running...';const r=await fetch('/api/exec?cwd='+encodeURIComponent(CWD),{method:'POST',body:c});const j=await r.json();if(j.cwd){CWD=j.cwd;document.getElementById('cwdLabel').textContent=CWD;}o.textContent='[exit '+j.exitCode+']\\n'+(j.output||'(no output)');}")
        append("function termKey(e){const el=e.target;if(e.key==='Enter'){runCmd();}else if(e.key==='ArrowUp'&&hIdx>0){e.preventDefault();hIdx--;el.value=hist[hIdx];}else if(e.key==='ArrowDown'){e.preventDefault();if(hIdx<hist.length-1){hIdx++;el.value=hist[hIdx];}else{hIdx=hist.length;el.value='';}}}")
        append("document.addEventListener('click',async e=>{const btn=e.target.closest('button.del[data-rel]');if(!btn)return;const rel=btn.dataset.rel;if(!confirm('Delete /root/'+rel+'?'))return;const p=rel.split('/').map(encodeURIComponent).join('/');const r=await fetch('/files/'+p,{method:'DELETE'});if(r.ok)location.reload();else alert('Error '+r.status);});")
        append("</script>")

        append("<table><tr><th>Name</th><th>Size</th><th>Action</th></tr>")
        if (relDir.isNotEmpty()) {
            val parentRel = if ('/' in relDir) relDir.substringBeforeLast('/') else ""
            val encParent = URLEncoder.encode(parentRel, StandardCharsets.UTF_8.name())
            append("<tr><td><a href='/?dir=").append(encParent).append("'>../</a></td><td>DIR</td><td></td></tr>")
        }
        for (c in listSortedEntries(currentDir)) {
            val childRel = if (relDir.isEmpty()) c.name else "$relDir/${c.name}"
            if (c.isDirectory) {
                val encDir = URLEncoder.encode(childRel, StandardCharsets.UTF_8.name())
                append("<tr><td><a href='/?dir=").append(encDir).append("'>").append(escapeHtml(c.name)).append("/</a></td><td>DIR</td>")
            } else {
                val encPath = childRel.split('/').joinToString("/") { seg ->
                    URLEncoder.encode(seg, StandardCharsets.UTF_8.name()).replace("+", "%20")
                }
                append("<tr><td><a href='/files/").append(encPath).append("'>").append(escapeHtml(c.name))
                    .append("</a></td><td>").append(c.length()).append(" B</td>")
            }
            append("<td><button class='del' data-rel='").append(escapeHtml(childRel)).append("'>Delete</button></td></tr>")
        }
        append("</table></div></body></html>")
    }

    private fun handleWebSocket(
        socket: Socket,
        input: BufferedInputStream,
        out: OutputStream,
        clientKey: String,
    ) {
        out.write(HubWebSocket.handshakeResponse(clientKey).toByteArray(StandardCharsets.US_ASCII))
        out.flush()
        socket.soTimeout = 0
        socket.tcpNoDelay = true
        runCatching { socket.sendBufferSize = IO_BUF_SIZE }

        val client = WsClient(socket, out)
        wsClients.add(client)
        try {
            val dims = ensureStreamStarted(1280, 720)
            val desktopRunning = desktopBridge?.isDesktopRunning() == true
            val w = dims?.first ?: streamWidth
            val h = dims?.second ?: streamHeight
            client.sendText(
                "{\"type\":\"hello\",\"width\":$w,\"height\":$h,\"desktop\":$desktopRunning}",
            )
            desktopBridge?.requestKeyFrame()

            while (running.get() && !socket.isClosed) {
                val frame = HubWebSocket.readFrame(input, MAX_WS_FRAME_BYTES)
                when (frame.opcode) {
                    HubWebSocket.OP_CLOSE -> break
                    HubWebSocket.OP_PING -> client.sendControl(HubWebSocket.OP_PONG, frame.payload)
                    HubWebSocket.OP_TEXT -> handleWsTextCommand(frame.text(), client)
                }
            }
        } catch (_: EOFException) {
            // Normal WebSocket close.
        } catch (e: IOException) {
            if (running.get()) {
                LOG.log(Level.FINE, "WebSocket desktop client closed", e)
            }
        } finally {
            wsClients.remove(client)
            client.closeQuietly()
            stopStreamIfIdle()
        }
    }

    private fun ensureStreamStarted(reqWidth: Int, reqHeight: Int): Pair<Int, Int>? {
        val bridge = desktopBridge ?: return null
        if (!bridge.isDesktopRunning()) return null
        synchronized(streamLifecycleLock) {
            val started = bridge.startDesktopStream(reqWidth, reqHeight)
            if (started != null) {
                streamWidth = started.first
                streamHeight = started.second
                return started
            }
            return null
        }
    }

    private fun stopStreamIfIdle() {
        val bridge = desktopBridge ?: return
        synchronized(streamLifecycleLock) {
            if (wsClients.isEmpty()) {
                cachedVideoConfig = null
                runCatching { bridge.stopDesktopStream() }
            }
        }
    }

    private fun handleWsTextCommand(rawJson: String, client: WsClient) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val type = obj.optString("t").ifEmpty { obj.optString("type") }
        val bridge = desktopBridge
        when (type) {
            "ping" -> {
                val ts = obj.optLong("ts", 0L)
                client.sendText("{\"type\":\"pong\",\"ts\":$ts}")
            }
            "keyframe" -> bridge?.requestKeyFrame()
            "start" -> {
                val dims = ensureStreamStarted(
                    obj.optInt("w", 1280).coerceIn(320, 1920),
                    obj.optInt("h", 720).coerceIn(240, 1080),
                )
                val desktopRunning = bridge?.isDesktopRunning() == true
                val w = dims?.first ?: streamWidth
                val h = dims?.second ?: streamHeight
                client.sendText("{\"type\":\"hello\",\"width\":$w,\"height\":$h,\"desktop\":$desktopRunning}")
                bridge?.requestKeyFrame()
            }
            "mouse" -> {
                bridge ?: return
                val x = obj.optDouble("x", 0.0).toFloat()
                val y = obj.optDouble("y", 0.0).toFloat()
                val btn = obj.optInt("btn", 0)
                val down = obj.optBoolean("down", false)
                bridge.sendMouse(x, y, btn, down)
            }
            "wheel" -> {
                bridge ?: return
                val dx = obj.optDouble("dx", 0.0).toFloat()
                val dy = obj.optDouble("dy", 0.0).toFloat()
                bridge.sendWheel(dx, dy)
            }
            "key" -> {
                bridge ?: return
                val sc = obj.optInt("sc", 0)
                val kc = obj.optInt("kc", 0)
                val down = obj.optBoolean("down", false)
                if (kc != 0 || sc != 0) {
                    bridge.sendKey(sc, kc, down)
                }
            }
            "text" -> {
                bridge ?: return
                val text = obj.optString("text")
                if (text.isNotEmpty()) {
                    bridge.sendText(text)
                }
            }
        }
    }

    private inner class WsClient(
        private val socket: Socket,
        private val out: OutputStream,
    ) {
        private val sendQueue = ArrayBlockingQueue<ByteArray>(WS_QUEUE_CAP)
        private val writeLock = Any()
        @Volatile
        private var closed = false
        @Volatile
        private var awaitingKeyframe = false
        private val writerThread = Thread({ writeLoop() }, "LunixisWsWriter").apply {
            isDaemon = true
            start()
        }

        fun offerBinary(frame: ByteArray, isKey: Boolean) {
            if (closed) return
            if (awaitingKeyframe) {
                if (!isKey) return
                awaitingKeyframe = false
            }
            if (!sendQueue.offer(frame)) {
                sendQueue.clear()
                if (isKey) {
                    sendQueue.offer(frame)
                } else {
                    awaitingKeyframe = true
                    runCatching { desktopBridge?.requestKeyFrame() }
                }
            }
        }

        fun offerAudio(frame: ByteArray) {
            if (closed) return
            sendQueue.offer(frame)
        }

        fun sendText(json: String) {
            sendImmediate(HubWebSocket.frame(HubWebSocket.OP_TEXT, json.toByteArray(StandardCharsets.UTF_8)))
        }

        fun sendControl(opcode: Int, payload: ByteArray) {
            sendImmediate(HubWebSocket.frame(opcode, payload))
        }

        private fun sendImmediate(frame: ByteArray) {
            if (closed) return
            try {
                synchronized(writeLock) {
                    out.write(frame)
                    out.flush()
                }
            } catch (_: IOException) {
                closeQuietly()
            }
        }

        private fun writeLoop() {
            try {
                while (!closed && running.get()) {
                    val frame = sendQueue.take()
                    synchronized(writeLock) {
                        out.write(frame)
                        out.flush()
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: IOException) {
                closeQuietly()
            }
        }

        fun closeQuietly() {
            if (closed) return
            closed = true
            writerThread.interrupt()
            runCatching { socket.close() }
        }
    }

    companion object {
        const val DEFAULT_PORT = 8768
        const val CWD_MARKER = "__LUNIXIS_CWD__:"
        private const val IO_BUF_SIZE = 256 * 1024
        private const val MAX_WS_FRAME_BYTES = 256 * 1024
        private const val MAX_WORKERS = 16
        private const val MAX_HEADERS = 64
        private const val MAX_UPLOAD_BYTES = 256L * 1024L * 1024L
        private const val MAX_PIN_ATTEMPTS = 5
        private const val PIN_WINDOW_MS = 60_000L
        private const val PIN_LOCKOUT_MS = 60_000L
        private const val WS_QUEUE_CAP = 48
        private const val MAX_EXEC_BODY_BYTES = 4096L
        private const val MAX_EXEC_OUTPUT_CHARS = 65536
        private val LOG = Logger.getLogger(LinuxWebHubServer::class.java.name)

        private fun constantTimeEquals(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            return MessageDigest.isEqual(
                a.toByteArray(StandardCharsets.UTF_8),
                b.toByteArray(StandardCharsets.UTF_8),
            )
        }

        fun resolveSafeFile(rootDir: File, rawRelPath: String): File? {
            return try {
                val decoded = URLDecoder.decode(rawRelPath.replace("+", "%2B"), StandardCharsets.UTF_8.name())
                if ('\u0000' in decoded) return null
                val clean = decoded.trimStart('/')
                if (clean.isEmpty()) return rootDir.canonicalFile
                for (seg in clean.split('/')) {
                    if (seg == ".." || seg == ".") return null
                }
                val rootCan = rootDir.canonicalFile
                val candCan = File(rootCan, clean).canonicalFile
                val prefix = rootCan.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
                if (candCan.path == rootCan.path || candCan.path.startsWith(prefix)) candCan else null
            } catch (e: Exception) {
                LOG.log(Level.FINE, "Rejected invalid path resolution", e)
                null
            }
        }

        fun findLanIpv4(): String {
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
                for (nif in Collections.list(ifaces)) {
                    if (!nif.isUp || nif.isLoopback) continue
                    for (addr in Collections.list(nif.inetAddresses)) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            return addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
            }
            return "127.0.0.1"
        }

        private fun parseQuery(query: String): Map<String, String> {
            val out = HashMap<String, String>()
            if (query.isEmpty()) return out
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    runCatching {
                        val k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8.name())
                        val v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name())
                        out[k] = v
                    }
                }
            }
            return out
        }

        private fun escapeHtml(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

        private fun escapeJson(s: String): String = buildString(s.length) {
            for (ch in s) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\'' -> append("\\u0027")
                    '<' -> append("\\u003c")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) {
                        append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }

        private fun writeText(out: OutputStream, code: Int, reason: String, body: String) {
            writeBytes(out, code, reason, "text/plain; charset=utf-8", body.toByteArray(StandardCharsets.UTF_8))
        }

        private fun writeBytes(
            out: OutputStream,
            code: Int,
            reason: String,
            type: String,
            bytes: ByteArray,
            setCookie: String? = null,
        ) {
            val cookieHdr = if (!setCookie.isNullOrEmpty()) "Set-Cookie: $setCookie\r\n" else ""
            val hdr = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\n$cookieHdr" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
            if (bytes.isNotEmpty()) out.write(bytes)
            out.flush()
        }

        private fun readLineCrlf(input: InputStream): String? {
            val bos = ByteArrayOutputStream()
            var prev = -1
            while (bos.size() < 16 * 1024) {
                val b = input.read()
                if (b < 0) return if (bos.size() == 0) null else bos.toString(StandardCharsets.UTF_8.name())
                if (b == '\n'.code) {
                    val arr = bos.toByteArray()
                    val len = if (prev == '\r'.code && arr.isNotEmpty()) arr.size - 1 else arr.size
                    return String(arr, 0, len, StandardCharsets.UTF_8)
                }
                bos.write(b)
                prev = b
            }
            return bos.toString(StandardCharsets.UTF_8.name())
        }

        private fun readFixedBytes(input: InputStream, len: Int): ByteArray {
            if (len <= 0) return ByteArray(0)
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) break
                off += n
            }
            return if (off == len) buf else buf.copyOf(off)
        }

        private fun discardFixed(input: InputStream, contentLength: Long) {
            var rem = contentLength
            val buf = ByteArray(4096)
            while (rem > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                if (n < 0) break
                rem -= n
            }
        }
    }
}
