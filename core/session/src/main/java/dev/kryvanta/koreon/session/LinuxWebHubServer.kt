// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.session

import dev.kryvanta.koreon.session.shizuku.RootPrivilegeHelper
import java.io.BufferedInputStream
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
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Embedded HTTP Laptop Mode Hub with 6-digit PIN auth, subdirectory browser, live system telemetry, and stateful quick terminal.
 */
class LinuxWebHubServer(
    private val homeRootProvider: () -> File,
    private val preferredPort: Int = DEFAULT_PORT,
    private val commandExecutor: ((String) -> Pair<Int, String>)? = null,
    private val systemInfoProvider: (() -> Map<String, String>)? = null,
) {
    private val running = AtomicBoolean(false)
    private val secureRandom = SecureRandom()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    @Volatile
    var boundPort: Int = -1
        private set

    @Volatile
    var pairingPin: String = ""
        private set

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
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
    }

    private fun acceptLoop() {
        while (running.get()) {
            val ss = serverSocket ?: break
            if (ss.isClosed) break
            try {
                val client = ss.accept()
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
                while (true) {
                    val hdr = readLineCrlf(input) ?: break
                    if (hdr.isEmpty()) break
                    val colon = hdr.indexOf(':')
                    if (colon > 0) {
                        headers[hdr.substring(0, colon).trim().lowercase(Locale.US)] =
                            hdr.substring(colon + 1).trim()
                    }
                }
                val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

                val authorized = isAuthorized(queryMap, headers)

                if (method == "GET" && rawPath == "/") {
                    if (!authorized) {
                        val loginHtml = buildPinLoginHtml()
                        writeBytes(out, 200, "OK", "text/html; charset=utf-8", loginHtml.toByteArray(StandardCharsets.UTF_8))
                        return
                    }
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
        if (target.isDirectory) {
            writeText(out, 405, "Method Not Allowed", "Target is directory")
            return
        }
        val parent = target.parentFile
        parent?.mkdirs()
        val existed = target.exists()
        val tmpFile = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        val buf = ByteArray(IO_BUF_SIZE)
        var rem = contentLength
        try {
            FileOutputStream(tmpFile, false).use { fos ->
                while (rem > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                    if (n < 0) throw EOFException("Unexpected EOF")
                    fos.write(buf, 0, n)
                    rem -= n
                }
                fos.flush()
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
        if (existed) {
            writeText(out, 204, "No Content", "")
        } else {
            writeText(out, 201, "Created", "Created")
        }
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
        append("<style>body{margin:0;background:#0b0c10;color:#e5e7eb;font-family:system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh}")
        append(".box{background:#12141c;border:1px solid #222531;border-radius:12px;padding:24px;width:300px;text-align:center}")
        append("input{width:100%;box-sizing:border-box;background:#181b26;color:#fff;border:1px solid #2d3242;border-radius:8px;padding:10px;font-size:18px;letter-spacing:4px;text-align:center;margin:12px 0}")
        append("button{width:100%;background:#e95420;color:#fff;border:none;border-radius:8px;padding:10px;font-size:14px;cursor:pointer}</style></head>")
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
        append("<style>body{background:#0b0c10;color:#e5e7eb;font-family:system-ui,sans-serif;padding:24px;max-width:920px;margin:auto}")
        append("h2,h3{color:#fff}a{color:#60a5fa;text-decoration:none}table{width:100%;border-collapse:collapse;margin:12px 0}")
        append("td,th{padding:8px;border-bottom:1px solid #222531;text-align:left}button{background:#e95420;color:#fff;border:none;padding:6px 12px;border-radius:6px;cursor:pointer}")
        append("button.sec{background:#242938}button.del{background:#991b1b}input[type=text]{background:#181b26;color:#fff;border:1px solid #2d3242;border-radius:6px;padding:6px 10px}")
        append("pre{background:#08090d;border:1px solid #222531;border-radius:8px;padding:12px;overflow:auto;max-height:260px;font-size:12px;color:#cbd5e1}")
        append(".card{background:#12141c;border:1px solid #222531;border-radius:10px;padding:16px;margin-bottom:16px}.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}")
        append(".meta{font-size:12px;color:#9ca3af;margin-bottom:12px}</style></head><body>")
        append("<h2>Lunixis Laptop Mode Hub</h2>")
        if (sysInfo.isNotEmpty()) {
            append("<div class='meta' id='sysMeta'>")
            append(sysInfo.entries.joinToString(" | ") { "${escapeHtml(it.key)}: ${escapeHtml(it.value)}" })
            append("</div>")
        }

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

    companion object {
        const val DEFAULT_PORT = 8765
        const val CWD_MARKER = "__LUNIXIS_CWD__:"
        private const val IO_BUF_SIZE = 32 * 1024
        private const val MAX_WORKERS = 12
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
