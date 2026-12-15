package com.songvideo.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.*
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

object VideoRenderer {
    private const val FPS = 30

    fun render(
        ctx: Context, audioUri: Uri, info: SongInfo, preset: Int, ratio: Ratio,
        outFile: File, onProgress: (Int) -> Unit
    ) {
        val w = ratio.w
        val h = ratio.h

        val ex = MediaExtractor()
        ex.setDataSource(ctx, audioUri, null)
        var aIdx = -1
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) { aIdx = i; break }
        }
        require(aIdx >= 0) { "No audio track found in this file" }
        ex.selectTrack(aIdx)
        val aFmt = ex.getTrackFormat(aIdx)
        val durationUs = aFmt.getLong(MediaFormat.KEY_DURATION)

        val scene = Scene(info, preset, w, h, durationUs / 1000)

        if (outFile.exists()) outFile.delete()
        val muxer = MediaMuxer(outFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var enc: MediaCodec? = null
        var started = false
        try {
            // Audio track is added first so unsupported audio formats fail immediately.
            val aTrack = muxer.addTrack(aFmt)

            val fmt = MediaFormat.createVideoFormat("video/avc", w, h)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            val e = MediaCodec.createEncoderByType("video/avc")
            enc = e
            e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            e.start()

            val total = (durationUs * FPS / 1_000_000L).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val px = IntArray(w * h)
            val bi = MediaCodec.BufferInfo()
            var fed = 0
            var inputDone = false
            var outDone = false
            var vTrack = -1

            while (!outDone) {
                if (!inputDone) {
                    val ii = e.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        if (fed >= total) {
                            e.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val tUs = fed * 1_000_000L / FPS
                            scene.draw(canvas, tUs / 1000)
                            bmp.getPixels(px, 0, w, 0, 0, w, h)
                            fillImage(e.getInputImage(ii)!!, px, w, h)
                            e.queueInputBuffer(ii, 0, w * h * 3 / 2, tUs, 0)
                            fed++
                            if (fed % 15 == 0) onProgress(fed * 99 / total)
                        }
                    }
                }
                val oi = e.dequeueOutputBuffer(bi, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = muxer.addTrack(e.outputFormat)
                    muxer.start()
                    started = true
                } else if (oi >= 0) {
                    val buf = e.getOutputBuffer(oi)!!
                    if (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) bi.size = 0
                    if (bi.size > 0 && started) {
                        buf.position(bi.offset)
                        buf.limit(bi.offset + bi.size)
                        muxer.writeSampleData(vTrack, buf, bi)
                    }
                    e.releaseOutputBuffer(oi, false)
                    if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
            }

            // Original audio: compressed samples are copied as-is. No decode, no re-encode.
            val maxIn = if (aFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) aFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val abuf = ByteBuffer.allocate(maxOf(maxIn, 1 shl 20))
            val ai = MediaCodec.BufferInfo()
            ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            while (true) {
                abuf.clear()
                val n = ex.readSampleData(abuf, 0)
                if (n < 0) break
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                ai.set(0, n, ex.sampleTime, flags)
                muxer.writeSampleData(aTrack, abuf, ai)
                ex.advance()
            }
            onProgress(100)
        } finally {
            try { enc?.stop() } catch (_: Throwable) {}
            try { enc?.release() } catch (_: Throwable) {}
            try { if (started) muxer.stop() } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    private fun fillImage(img: android.media.Image, px: IntArray, w: Int, h: Int) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yb = yP.buffer; val ub = uP.buffer; val vb = vP.buffer
        val yRs = yP.rowStride; val yPs = yP.pixelStride
        val uRs = uP.rowStride; val uPs = uP.pixelStride
        val vRs = vP.rowStride; val vPs = vP.pixelStride

        for (j in 0 until h) {
            val row = j * w
            for (i in 0 until w) {
                val p = px[row + i]
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yb.put(j * yRs + i * yPs, y.toByte())
            }
        }
        for (j in 0 until h / 2) {
            for (i in 0 until w / 2) {
                var r = 0; var g = 0; var b = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = px[(2 * j + dy) * w + 2 * i + dx]
                    r += (p shr 16) and 255
                    g += (p shr 8) and 255
                    b += p and 255
                }
                r = r shr 2; g = g shr 2; b = b shr 2
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                ub.put(j * uRs + i * uPs, u.toByte())
                vb.put(j * vRs + i * vPs, v.toByte())
            }
        }
    }
}
