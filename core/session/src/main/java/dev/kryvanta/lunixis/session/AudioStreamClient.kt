// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * Low-latency local TCP PCM stream receiver (PulseAudio `module-simple-protocol-tcp` to Android [AudioTrack]).
 */
class AudioStreamClient(private val port: Int = 4714) {

    @Volatile
    private var running = false

    @Volatile
    private var muted = false

    @Volatile
    private var activeSocket: Socket? = null
    private var clientThread: Thread? = null

    @Volatile
    var onPcmChunk: ((ByteArray, Int) -> Unit)? = null

    @Volatile
    var localPlaybackSuppressed: Boolean = false

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    fun setMuted(mute: Boolean) {
        muted = mute
        _isMuted.value = mute
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        clientThread = thread(name = "lunixis-audio-$port", isDaemon = true) {
            runLoop()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        val sock = activeSocket
        activeSocket = null
        runCatching { sock?.close() }
        val t = clientThread
        clientThread = null
        t?.interrupt()
    }

    private fun runLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        var consecutiveErrors = 0
        while (running) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress("127.0.0.1", port), 1500)
                socket.tcpNoDelay = true
                socket.soTimeout = 2000
                synchronized(this) {
                    if (!running) {
                        runCatching { socket.close() }
                        return
                    }
                    activeSocket = socket
                }
                consecutiveErrors = 0

                val minBuf = AudioTrack.getMinBufferSize(
                    44100,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                val trackBufBytes = (minBuf * 2).coerceAtLeast(8192)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(44100)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(trackBufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()

                try {
                    track.play()
                    var trackPlaying = true
                    val buf = ByteArray(4096)
                    var carry = 0
                    val input = socket.getInputStream()
                    while (running) {
                        val n = try {
                            input.read(buf, carry, buf.size - carry)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        if (n <= 0) break
                        val total = carry + n
                        val aligned = total and (PCM_FRAME_BYTES - 1).inv()
                        if (aligned > 0) {
                            onPcmChunk?.invoke(buf, aligned)
                            if (muted || localPlaybackSuppressed) {
                                if (trackPlaying) {
                                    runCatching {
                                        track.pause()
                                        track.flush()
                                    }
                                    trackPlaying = false
                                }
                            } else {
                                if (!trackPlaying) {
                                    runCatching { track.play() }
                                    trackPlaying = true
                                }
                                track.write(buf, 0, aligned)
                            }
                        }
                        val rem = total - aligned
                        if (rem > 0) {
                            System.arraycopy(buf, aligned, buf, 0, rem)
                        }
                        carry = rem
                    }
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            } catch (e: Exception) {
                if (!running) break
                consecutiveErrors++
                if (consecutiveErrors == 1 || consecutiveErrors % 10 == 0) {
                    Log.w("AudioStreamClient", "Audio stream error ($consecutiveErrors), reconnecting: ${e.message}")
                }
                try {
                    Thread.sleep(if (consecutiveErrors <= 5) 500L else 1500L)
                } catch (_: InterruptedException) {
                    break
                }
            } finally {
                runCatching { socket.close() }
                synchronized(this) {
                    if (activeSocket === socket) {
                        activeSocket = null
                    }
                }
            }
        }
    }

    private companion object {
        const val PCM_FRAME_BYTES = 4
    }
}
