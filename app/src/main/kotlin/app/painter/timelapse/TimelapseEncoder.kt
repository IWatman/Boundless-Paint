package app.painter.timelapse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.core.graphics.scale
import app.painter.video.VideoEncoders
import java.io.File
import kotlin.math.max

/**
 * Encodes recorded JPEG frames into an H.264 MP4 with MediaCodec (spec/GAPS.md "Timelapse", M3).
 *
 * The caller picks [maxSide] (1280/1920/3840) and [durationSec] (0 = every frame once). Frames are repeated or
 * sampled evenly to fill the requested duration at 30 fps. Conversion is RGB -> YUV 4:2:0; the encoder's
 * flexible input image is used when the device offers one, with a planar fallback.
 */
object TimelapseEncoder {

    const val FPS = 30

    class Result(val width: Int, val height: Int, val frames: Int)

    fun encode(frames: List<File>, out: File, maxSide: Int, durationSec: Int): Result {
        require(frames.isNotEmpty()) { "no timelapse frames" }
        require(maxSide >= 2 && durationSec in 0..Int.MAX_VALUE / FPS) { "invalid timelapse export size or duration" }
        // Older recordings may contain 720px frames followed by larger frames. Use the largest source
        // for the output size so the older frames do not lower the resolution of the entire video.
        val bounds = frames.map { file ->
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            require(options.outWidth > 0 && options.outHeight > 0) { "cannot decode timelapse frame: ${file.name}" }
            options.outWidth to options.outHeight
        }.maxByOrNull { (w, h) -> w.toLong() * h } ?: error("no timelapse frames")
        val scale = maxSide.toFloat() / max(bounds.first, bounds.second)
        val width = ((bounds.first * minOf(scale, 1f)).toInt() / 2 * 2).coerceAtLeast(2)
        val height = ((bounds.second * minOf(scale, 1f)).toInt() / 2 * 2).coerceAtLeast(2)
        val targetFrames = if (durationSec > 0) durationSec * FPS else frames.size
        val sequence = buildSequence(frames.size, targetFrames)
        val bitRate = when {
            maxSide >= 3840 -> 20_000_000
            maxSide >= 1920 -> 8_000_000
            else -> 4_000_000
        }
        val (codec, outputWidth, outputHeight) = openEncoder(width, height, maxSide, bitRate)
        var muxer: MediaMuxer? = null
        var success = false
        try {
            val writer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val result = writeFrames(frames, sequence, codec, writer, outputWidth, outputHeight)
            success = true
            return result
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            muxer?.let { runCatching { it.release() } }
            if (!success && muxer != null) out.delete()
        }
    }

    private data class Encoding(val codec: MediaCodec, val width: Int, val height: Int)

    private fun openEncoder(width: Int, height: Int, maxSide: Int, bitRate: Int): Encoding {
        val candidates = VideoEncoders.bufferEncoders()
        var failure: Exception? = null
        // Try the exact source size on every eligible encoder before adapting it to a codec's alignment or minimum.
        for (align in listOf(false, true)) {
            for (candidate in candidates) {
                val w = if (align) candidate.alignedWidth(width) else width
                val h = if (align) candidate.alignedHeight(height) else height
                if (align && w == width && h == height) continue
                if (max(w, h) > maxSide || !candidate.supports(w, h, FPS)) continue
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, candidate.colorFormat)
                    setInteger(MediaFormat.KEY_BIT_RATE, candidate.clampBitRate(bitRate))
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                var codec: MediaCodec? = null
                try {
                    codec = MediaCodec.createByCodecName(candidate.name)
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.start()
                    return Encoding(codec, w, h)
                } catch (error: Exception) {
                    failure = error
                    codec?.let { runCatching { it.release() } }
                }
            }
        }
        throw IllegalStateException("No H.264 encoder could open the ${width}×${height} timelapse", failure)
    }

    private fun writeFrames(
        frames: List<File>,
        sequence: IntArray,
        codec: MediaCodec,
        muxer: MediaMuxer,
        width: Int,
        height: Int,
    ): Result {
        var track = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()
        try {
            val yuv = YuvFrame(width, height)
            var frameIndex = 0
            var inputDone = false
            var outputDone = false
            var lastProgress = System.nanoTime()
            while (!outputDone) {
                val inIndex = if (!inputDone) codec.dequeueInputBuffer(10_000) else -1
                if (inIndex >= 0) {
                    lastProgress = System.nanoTime()
                    if (frameIndex < sequence.size) {
                        val file = frames[sequence[frameIndex]]
                        val src = BitmapFactory.decodeFile(file.path) ?: error("cannot decode timelapse frame: ${file.name}")
                        val scaled = if (src.width == width && src.height == height) src
                        else src.scale(width, height, filter = true).also { if (it !== src) src.recycle() }
                        try {
                            yuv.fill(codec, inIndex, scaled)
                        } finally {
                            scaled.recycle()
                        }
                        codec.queueInputBuffer(inIndex, 0, yuv.byteCount(width, height), frameIndex * 1_000_000L / FPS, 0)
                        frameIndex++
                    } else {
                        codec.queueInputBuffer(inIndex, 0, 0, frameIndex * 1_000_000L / FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    }
                }
                while (true) {
                    val outIndex = codec.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
                    if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        lastProgress = System.nanoTime()
                        if (!muxerStarted) {
                            track = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        continue
                    }
                    if (outIndex < 0) continue
                    lastProgress = System.nanoTime()
                    val buf = codec.getOutputBuffer(outIndex)
                    if (buf != null && info.size > 0 && muxerStarted &&
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                        break
                    }
                }
                check(System.nanoTime() - lastProgress < 30_000_000_000L) { "timelapse encoder stalled" }
            }
            check(muxerStarted) { "encoder produced no video track" }
            muxer.stop()
            muxerStarted = false
            return Result(width, height, sequence.size)
        } finally {
            if (muxerStarted) runCatching { muxer.stop() }
        }
    }

    /** Indices into [count] frames that fill [target] output frames (evenly sampled, or looped). */
    internal fun buildSequence(count: Int, target: Int): IntArray {
        if (count <= 0 || target <= 0) return IntArray(0)
        if (count >= target) return IntArray(target) { (it.toLong() * count / target).toInt().coerceIn(0, count - 1) }
        return IntArray(target) { it % count }
    }

    /** Reusable YUV 4:2:0 buffer writer for the encoder's input image. */
    private class YuvFrame(val width: Int, val height: Int) {
        fun byteCount(w: Int, h: Int): Int = w * h * 3 / 2

        fun fill(codec: MediaCodec, index: Int, bmp: Bitmap) {
            val image = codec.getInputImage(index)
            if (image != null) {
                val y = image.planes[0]
                val u = image.planes[1]
                val v = image.planes[2]
                val row = IntArray(width)
                for (py in 0 until height) {
                    bmp.getPixels(row, 0, width, 0, py, width, 1)
                    for (px in 0 until width) {
                        val c = row[px]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val yy = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                        y.buffer.put(py * y.rowStride + px * y.pixelStride, yy.toByte())
                        if (px % 2 == 0 && py % 2 == 0) {
                            val uu = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                            val vv = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                            val ci = (py / 2) * u.rowStride + (px / 2) * u.pixelStride
                            val cj = (py / 2) * v.rowStride + (px / 2) * v.pixelStride
                            u.buffer.put(ci, uu.toByte())
                            v.buffer.put(cj, vv.toByte())
                        }
                    }
                }
                return
            }
            // Fallback: the input buffer is the I420 plane in order.
            val buffer = codec.getInputBuffer(index) ?: error("timelapse encoder returned no input buffer")
            val row = IntArray(width)
            var yPos = 0
            val uStart = width * height
            val vStart = uStart + width * height / 4
            var uvPos = 0
            buffer.clear()
            for (py in 0 until height) {
                bmp.getPixels(row, 0, width, 0, py, width, 1)
                for (px in 0 until width) {
                    val c = row[px]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    buffer.put(yPos++, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                    if (px % 2 == 0 && py % 2 == 0) {
                        buffer.put(uStart + uvPos, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                        buffer.put(vStart + uvPos, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                        uvPos++
                    }
                }
            }
        }
    }
}
