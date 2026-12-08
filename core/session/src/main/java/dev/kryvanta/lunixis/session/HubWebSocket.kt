package dev.kryvanta.lunixis.session

import android.util.Base64
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Minimal RFC 6455 WebSocket helper matching Kryvanta Stream 2.0 binary framing.
 */
internal object HubWebSocket {
    private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    const val OP_TEXT = 0x1
    const val OP_BINARY = 0x2
    const val OP_CLOSE = 0x8
    const val OP_PING = 0x9
    const val OP_PONG = 0xA
    const val FLAG_KEY = 2
    const val FLAG_AUDIO = 0x80

    class Frame(val opcode: Int, val payload: ByteArray) {
        fun text(): String = String(payload, StandardCharsets.UTF_8)
    }

    fun acceptKey(clientKey: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val digest = md.digest((clientKey.trim() + GUID).toByteArray(StandardCharsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun handshakeResponse(clientKey: String): String {
        return "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: ${acceptKey(clientKey)}\r\n\r\n"
    }

    fun frame(opcode: Int, payload: ByteArray?): ByteArray {
        val len = payload?.size ?: 0
        val out = allocFrame(opcode, len)
        val hdrLen = out.size - len
        if (payload != null && len > 0) {
            System.arraycopy(payload, 0, out, hdrLen, len)
        }
        return out
    }

    fun frameVideoPacket(isKey: Boolean, ptsUs: Long, config: ByteArray?, data: ByteArray?): ByteArray {
        val cfgLen = if (isKey && config != null) config.size else 0
        val dataLen = data?.size ?: 0
        val payloadLen = 9 + cfgLen + dataLen
        val out = allocFrame(OP_BINARY, payloadLen)
        var pos = out.size - payloadLen
        out[pos++] = (if (isKey) FLAG_KEY else 0).toByte()
        for (i in 0 until 8) {
            out[pos++] = ((ptsUs ushr (56 - 8 * i)) and 0xff).toByte()
        }
        if (config != null && cfgLen > 0) {
            System.arraycopy(config, 0, out, pos, cfgLen)
            pos += cfgLen
        }
        if (data != null && dataLen > 0) {
            System.arraycopy(data, 0, out, pos, dataLen)
        }
        return out
    }

    fun frameAudioPacket(sampleRate: Int, channels: Int, pcm: ByteArray, length: Int = pcm.size): ByteArray {
        val len = length.coerceIn(0, pcm.size)
        val payloadLen = 4 + len
        val out = allocFrame(OP_BINARY, payloadLen)
        var pos = out.size - payloadLen
        out[pos++] = FLAG_AUDIO.toByte()
        out[pos++] = ((sampleRate ushr 8) and 0xff).toByte()
        out[pos++] = (sampleRate and 0xff).toByte()
        out[pos++] = (channels and 0xff).toByte()
        if (len > 0) {
            System.arraycopy(pcm, 0, out, pos, len)
        }
        return out
    }

    private fun allocFrame(opcode: Int, len: Int): ByteArray {
        val headerSize = when {
            len < 126 -> 2
            len <= 0xFFFF -> 4
            else -> 10
        }
        val out = ByteArray(headerSize + len)
        out[0] = (0x80 or opcode).toByte()
        when (headerSize) {
            2 -> out[1] = len.toByte()
            4 -> {
                out[1] = 126.toByte()
                out[2] = ((len ushr 8) and 0xff).toByte()
                out[3] = (len and 0xff).toByte()
            }
            else -> {
                out[1] = 127.toByte()
                val l = len.toLong()
                for (i in 0 until 8) {
                    out[2 + i] = ((l ushr (56 - 8 * i)) and 0xff).toByte()
                }
            }
        }
        return out
    }

    @Throws(IOException::class)
    fun readFrame(input: InputStream, maxSize: Int): Frame {
        val b0 = readByteOrThrow(input)
        val b1 = readByteOrThrow(input)
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            len = ((readByteOrThrow(input).toLong() shl 8) or readByteOrThrow(input).toLong())
        } else if (len == 127L) {
            len = 0L
            for (i in 0 until 8) {
                len = (len shl 8) or readByteOrThrow(input).toLong()
            }
        }
        if (len < 0 || len > maxSize) {
            throw IOException("WebSocket frame too large: $len")
        }
        val mask = if (masked) ByteArray(4).also { readFully(input, it) } else null
        val payload = ByteArray(len.toInt())
        readFully(input, payload)
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
        }
        return Frame(opcode, payload)
    }

    @Throws(IOException::class)
    private fun readByteOrThrow(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw EOFException()
        return b
    }

    @Throws(IOException::class)
    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw EOFException()
            off += n
        }
    }
}
