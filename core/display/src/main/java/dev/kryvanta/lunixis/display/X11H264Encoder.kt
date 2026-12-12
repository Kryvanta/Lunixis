package dev.kryvanta.lunixis.display

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Hardware H.264 (AVC Baseline) Surface encoder for zero-copy X11 streaming to Laptop Mode 2.0.
 */
class X11H264Encoder(
    reqWidth: Int,
    reqHeight: Int,
    private val listener: (data: ByteArray, ptsUs: Long, isKey: Boolean, isConfig: Boolean) -> Unit,
) {
    val encWidth: Int
    val encHeight: Int

    private val running = AtomicBoolean(false)
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var outputThread: Thread? = null

    val inputSurface: Surface?
        get() = surface

    init {
        val dims = computeEncoderDimensions(reqWidth.coerceAtLeast(16), reqHeight.coerceAtLeast(16))
        encWidth = dims[0]
        encHeight = dims[1]
        prepareAndStart()
    }

    private fun prepareAndStart() {
        val mc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            try {
                mc.configure(createFormat(withProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                Log.w(TAG, "Full H.264 profile config rejected, falling back to minimal config", e)
                mc.reset()
                mc.configure(createFormat(withProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            surface = mc.createInputSurface()
            mc.start()
            codec = mc
            running.set(true)
            outputThread = Thread({ drainOutputLoop() }, "LunixisX11H264Out").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            running.set(false)
            runCatching { mc.release() }
            runCatching { surface?.release() }
            surface = null
            if (t is IOException) throw t
            throw IOException("Failed to initialize X11 H.264 encoder: ${t.message}", t)
        }
    }

    private fun createFormat(withProfile: Boolean): MediaFormat {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encWidth, encHeight)
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        fmt.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 66_000L)
        if (withProfile) {
            fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            fmt.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, FRAME_RATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }
        return fmt
    }

    fun requestKeyFrame() {
        val mc = codec ?: return
        if (!running.get()) return
        runCatching {
            val bundle = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            mc.setParameters(bundle)
        }
    }

    fun stop() {
        running.set(false)
        val t = outputThread
        outputThread = null
        if (t != null) {
            t.interrupt()
            runCatching { t.join(800L) }
        }
        val mc = codec
        codec = null
        if (mc != null) {
            runCatching { mc.stop() }
            runCatching { mc.release() }
        }
        val s = surface
        surface = null
        if (s != null) {
            runCatching { s.release() }
        }
    }

    private fun drainOutputLoop() {
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            val mc = codec ?: break
            try {
                val t0 = System.nanoTime()
                val index = mc.dequeueOutputBuffer(info, 100_000L)
                if (index < 0) {
                    if (System.nanoTime() - t0 < 2_000_000L && running.get()) {
                        Thread.sleep(4L)
                    }
                    continue
                }
                val buf = mc.getOutputBuffer(index)
                if (buf != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(data)
                    val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    listener(data, info.presentationTimeUs, isKey, isConfig)
                }
                mc.releaseOutputBuffer(index, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } catch (_: IllegalStateException) {
                break
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "X11 H.264 drain error", e)
                }
                break
            }
        }
    }

    companion object {
        private const val TAG = "LunixisX11H264"
        private const val BIT_RATE = 8_000_000
        private const val FRAME_RATE = 60
        private const val MAX_LONG_EDGE = 1920
        private const val MAX_SHORT_EDGE = 1080

        fun computeEncoderDimensions(width: Int, height: Int): IntArray {
            val longEdge = maxOf(width, height)
            val shortEdge = minOf(width, height)
            val scale = minOf(
                if (longEdge > MAX_LONG_EDGE) MAX_LONG_EDGE.toFloat() / longEdge else 1f,
                if (shortEdge > MAX_SHORT_EDGE) MAX_SHORT_EDGE.toFloat() / shortEdge else 1f,
            )
            // Width aligned to 8 matches X11 libxcvt granularity; height aligned to 2 for YUV 4:2:0.
            val w = maxOf(16, (width * scale).roundToInt() and 7.inv())
            val h = maxOf(16, (height * scale).roundToInt() and 1.inv())
            return intArrayOf(w, h)
        }
    }
}
