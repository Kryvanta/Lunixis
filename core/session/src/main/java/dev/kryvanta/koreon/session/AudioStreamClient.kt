// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.session

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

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
        _isConnected.value = false
        val sock = activeSocket
        activeSocket = null
        runCatching { sock?.close() }
        val t = clientThread
        clientThread = null
        t?.interrupt()
    }

    private fun runLoop() {
        while (running) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress("127.0.0.1", port), 1500)
                socket.soTimeout = 2000
                synchronized(this) {
                    if (!running) {
                        runCatching { socket.close() }
                        return
                    }
                    activeSocket = socket
                }
                _isConnected.value = true

                val minBuf = AudioTrack.getMinBufferSize(
                    44100,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(8192)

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
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()

                try {
                    track.play()
                    val buf = ByteArray(4096)
                    val input = socket.getInputStream()
                    while (running) {
                        val n = try {
                            input.read(buf)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        if (n <= 0) break
                        if (!muted) {
                            track.write(buf, 0, n)
                        }
                    }
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            } catch (e: Exception) {
                if (!running) break
                Log.w("AudioStreamClient", "Audio stream error, reconnecting: ${e.message}")
                try {
                    Thread.sleep(1500)
                } catch (_: InterruptedException) {
                    break
                }
            } finally {
                _isConnected.value = false
                runCatching { socket.close() }
                synchronized(this) {
                    if (activeSocket === socket) {
                        activeSocket = null
                    }
                }
            }
        }
    }
}
