package com.songvideo.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.*
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

object VideoRenderer {
    private const val FPS = 30

    // Audio types that can go into the MP4 untouched. AAC etc. go through Android's muxer,
    // MP3 ("audio/mpeg") goes through our own writer (Mp4Writer.kt), because Android's muxer refuses MP3.
    private val AUDIO_OK = setOf("audio/mp4a-latm", "audio/3gpp", "audio/amr-wb", "audio/mpeg")

    /** Drawing threads drop finished frames here (by frame number); the encoder loop picks them up in order. */
    private class Handoff {
        private val lock = ReentrantLock()
        private val cond = lock.newCondition()
        private val map = HashMap<Int, IntArray>()
        private var error: Throwable? = null

        fun put(i: Int, px: IntArray) {
            lock.lock()
            try {
                map[i] = px
                cond.signalAll()
            } finally {
                lock.unlock()
            }
        }

        fun fail(t: Throwable) {
            lock.lock()
            try {
                if (error == null) error = t
                cond.signalAll()
            } finally {
                lock.unlock()
            }
        }

        fun take(i: Int): IntArray {
            lock.lock()
            try {
                while (true) {
                    val px = map.remove(i)
                    if (px != null) return px
                    val e = error
                    if (e != null) throw e
                    cond.await(500, TimeUnit.MILLISECONDS)
                }
            } finally {
                lock.unlock()
            }
        }
    }

    fun render(
        ctx: Context, audioUri: Uri, info: SongInfo, preset: PresetDef, style: Style,
        outFile: File, onProgress: (String, Int) -> Unit
    ) {
        val vw = preset.width
        val vh = preset.height
        val ex = MediaExtractor()
        var enc: MediaCodec? = null
        var muxer: OutMux? = null
        var started = false
        var pool: ExecutorService? = null
        val drawers = ArrayList<Thread>()
        try {
            ex.setDataSource(ctx, audioUri, null)
            var aIdx = -1
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) { aIdx = i; break }
            }
            require(aIdx >= 0) { "No audio track found in this file" }
            ex.selectTrack(aIdx)
            val aFmt = ex.getTrackFormat(aIdx)
            val aMime = aFmt.getString(MediaFormat.KEY_MIME) ?: ""
            if (aMime !in AUDIO_OK) {
                throw IllegalStateException(
                    "This song is ${aMime.removePrefix("audio/")}. To keep the audio untouched it must be MP3 or AAC (.m4a). " +
                        "FLAC, WAV and OGG can't be copied into an MP4 without changing them."
                )
            }
            val durationUs = if (aFmt.containsKey(MediaFormat.KEY_DURATION)) aFmt.getLong(MediaFormat.KEY_DURATION)
            else info.durationMs * 1000L
            require(durationUs > 0) { "Could not read the song length" }
            val stereo = aFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) && aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) >= 2
            val total = (durationUs * FPS / 1_000_000L).toInt().coerceAtLeast(1)
            val durMs = durationUs / 1000

            // 1. Measure the song (spectrum + VU), only if the preset uses it.
            //    Never touches the audio that goes into the video.
            var note = ""
            val analysis: Analysis
            if (preset.needsAnalysis) {
                onProgress("Analyzing audio", 0)
                analysis = try {
                    AudioAnalyzer.analyze(ctx, audioUri, FPS, total) { p -> onProgress("Analyzing audio", p * 15 / 100) }
                } catch (_: Throwable) {
                    note = " (spectrum stays flat: could not read the audio)"
                    Analysis.flat(total, FPS)
                }
            } else {
                analysis = Analysis.flat(total, FPS)
                onProgress("Preparing", 15)
            }

            // 2. First scene is built here so a broken preset fails immediately with a clear message.
            val scene = preset.create(info, style, analysis, durMs, vw, vh, stereo)
            val isStatic = scene.isStatic

            // 3. Muxer + audio track (original compressed samples, no decode / re-encode)
            if (outFile.exists()) outFile.delete()
            val m: OutMux = if (aMime == "audio/mpeg") Mp4Writer(outFile) else AndroidMux(outFile)
            muxer = m
            val aTrack = m.addTrack(aFmt)

            val maxIn = if (aFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) aFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val abuf = ByteBuffer.allocate(maxOf(maxIn, 1 shl 20))
            val ai = MediaCodec.BufferInfo()
            var audioDone = false

            // Copies original audio samples up to limitUs, so audio and video stay interleaved in the file.
            fun pumpAudio(limitUs: Long) {
                while (!audioDone) {
                    val t = ex.sampleTime
                    if (t < 0) { audioDone = true; break }
                    if (t > limitUs) break
                    abuf.clear()
                    val n = ex.readSampleData(abuf, 0)
                    if (n < 0) { audioDone = true; break }
                    val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    ai.set(0, n, t, flags)
                    m.writeSampleData(aTrack, abuf, ai)
                    ex.advance()
                }
            }

            // 4. Video encoder
            val fmt = MediaFormat.createVideoFormat("video/avc", vw, vh)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (isStatic) 2 else 1)
            fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 1) // 1 = "not real-time": the chip may work at full speed
            val e = MediaCodec.createEncoderByType("video/avc")
            enc = e
            if (isStatic) {
                // A still picture does not need a constant bitrate: ask for variable (smaller file) if the chip supports it.
                try {
                    val caps = e.codecInfo.getCapabilitiesForType("video/avc").encoderCapabilities
                    if (caps != null && caps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                        fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    }
                } catch (_: Throwable) {
                }
            }
            e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            e.start()

            // 5a. Static preset: the frame is drawn and converted ONCE, then simply copied into every video frame.
            val staticYuv: Array<ByteArray>? = if (isStatic) buildStatic(scene, vw, vh) else null

            // 5b. Moving preset: several drawing threads, each with its own Scene, draw different frames at the same time.
            //     Colour conversion is split over several cores. The encoder loop below takes frames in order.
            val cores = Runtime.getRuntime().availableProcessors()
            val nConv = cores.coerceIn(2, 4)
            val nDraw = if (isStatic) 0 else ((cores - 2) / 2).coerceIn(1, 3)
            val workers = Executors.newFixedThreadPool(nConv)
            pool = workers
            val rows = Array(nConv) { ByteArray(vw) }
            val poolSize = if (nDraw == 0) 0 else nDraw + 3
            val free = ArrayBlockingQueue<IntArray>(maxOf(1, poolSize))
            repeat(poolSize) { free.put(IntArray(vw * vh)) }
            val hand = Handoff()
            val nextIdx = AtomicInteger(0)

            for (d in 0 until nDraw) {
                val firstScene = if (d == 0) scene else null
                val th = Thread {
                    try {
                        val sc = firstScene ?: preset.create(info, style, analysis, durMs, vw, vh, stereo)
                        val bmp = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        while (true) {
                            // Take a buffer BEFORE claiming a frame number. This ordering makes a deadlock impossible.
                            val px = free.take()
                            val f = nextIdx.getAndIncrement()
                            if (f >= total) { free.offer(px); break }
                            sc.draw(canvas, (f * 1_000_000L / FPS) / 1000)
                            bmp.getPixels(px, 0, vw, 0, 0, vw, vh)
                            hand.put(f, px)
                        }
                    } catch (t: Throwable) {
                        hand.fail(t)
                    }
                }
                th.isDaemon = true
                drawers.add(th)
                th.start()
            }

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
                            if (staticYuv != null) {
                                copyCached(e.getInputImage(ii)!!, staticYuv, vw, vh)
                            } else {
                                val px = hand.take(fed)
                                convert(workers, nConv, rows, e.getInputImage(ii)!!, px, vw, vh)
                                free.offer(px)
                            }
                            e.queueInputBuffer(ii, 0, vw * vh * 3 / 2, tUs, 0)
                            fed++
                            if (fed % 15 == 0) onProgress("Rendering$note", 15 + fed * 84 / total)
                            if (started) pumpAudio(tUs)
                        }
                    }
                }
                while (true) {
                    val oi = e.dequeueOutputBuffer(bi, if (inputDone) 10_000L else 0L)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vTrack = m.addTrack(e.outputFormat)
                        m.start()
                        started = true
                        continue
                    }
                    if (oi < 0) continue
                    val buf = e.getOutputBuffer(oi)!!
                    if (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) bi.size = 0
                    if (bi.size > 0 && started) {
                        buf.position(bi.offset)
                        buf.limit(bi.offset + bi.size)
                        m.writeSampleData(vTrack, buf, bi)
                    }
                    e.releaseOutputBuffer(oi, false)
                    if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { outDone = true; break }
                }
            }

            pumpAudio(Long.MAX_VALUE)
            onProgress("Finishing", 100)
        } finally {
            for (t in drawers) { try { t.interrupt() } catch (_: Throwable) {} }
            try { pool?.shutdownNow() } catch (_: Throwable) {}
            try { enc?.stop() } catch (_: Throwable) {}
            try { enc?.release() } catch (_: Throwable) {}
            try { if (started) muxer?.stop() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** Draws a static scene once and returns its Y, U, V planes (no row padding). */
    private fun buildStatic(scene: Scene, w: Int, h: Int): Array<ByteArray> {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        scene.draw(Canvas(bmp), 0L)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        val ya = ByteArray(w * h)
        val ua = ByteArray((w / 2) * (h / 2))
        val va = ByteArray((w / 2) * (h / 2))
        band(
            ByteBuffer.wrap(ya), ByteBuffer.wrap(ua), ByteBuffer.wrap(va),
            w, 1, w / 2, 1, w / 2, 1, px, 0, h / 2, ByteArray(w), w
        )
        return arrayOf(ya, ua, va)
    }

    /** Copies the ready-made planes into one encoder input frame (a plain copy, no colour maths). */
    private fun copyCached(img: Image, yuv: Array<ByteArray>, w: Int, h: Int) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yb = yP.buffer; val ub = uP.buffer; val vb = vP.buffer
        val ya = yuv[0]; val ua = yuv[1]; val va = yuv[2]
        if (yP.pixelStride == 1) {
            if (yP.rowStride == w) {
                yb.position(0)
                yb.put(ya, 0, w * h)
            } else {
                for (j in 0 until h) {
                    yb.position(j * yP.rowStride)
                    yb.put(ya, j * w, w)
                }
            }
        } else {
            for (j in 0 until h) for (i in 0 until w) yb.put(j * yP.rowStride + i * yP.pixelStride, ya[j * w + i])
        }
        val cw = w / 2
        val ch = h / 2
        for (j in 0 until ch) {
            for (i in 0 until cw) {
                ub.put(j * uP.rowStride + i * uP.pixelStride, ua[j * cw + i])
                vb.put(j * vP.rowStride + i * vP.pixelStride, va[j * cw + i])
            }
        }
    }

    /** Splits the frame into horizontal bands and converts them on several cores at once. */
    private fun convert(pool: ExecutorService, n: Int, rows: Array<ByteArray>, img: Image, px: IntArray, w: Int, h: Int) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yRs = yP.rowStride; val yPs = yP.pixelStride
        val uRs = uP.rowStride; val uPs = uP.pixelStride
        val vRs = vP.rowStride; val vPs = vP.pixelStride
        val tasks = ArrayList<Callable<Unit>>(n)
        for (b in 0 until n) {
            val c0 = (h / 2) * b / n
            val c1 = (h / 2) * (b + 1) / n
            val yb = yP.buffer.duplicate()
            val ub = uP.buffer.duplicate()
            val vb = vP.buffer.duplicate()
            val yRow = rows[b]
            tasks.add(Callable<Unit> { band(yb, ub, vb, yRs, yPs, uRs, uPs, vRs, vPs, px, c0, c1, yRow, w) })
        }
        for (f in pool.invokeAll(tasks)) f.get()
    }

    /** ARGB -> YUV420 (BT.709, limited range, same as the colour tags on the video) for chroma rows c0 until c1. */
    private fun band(
        yb: ByteBuffer, ub: ByteBuffer, vb: ByteBuffer,
        yRs: Int, yPs: Int, uRs: Int, uPs: Int, vRs: Int, vPs: Int,
        px: IntArray, c0: Int, c1: Int, yRow: ByteArray, w: Int
    ) {
        for (j in c0 * 2 until c1 * 2) {
            val row = j * w
            if (yPs == 1) {
                for (i in 0 until w) {
                    val p = px[row + i]
                    val r = (p shr 16) and 255
                    val g = (p shr 8) and 255
                    val b = p and 255
                    yRow[i] = (((47 * r + 157 * g + 16 * b + 128) shr 8) + 16).toByte()
                }
                yb.position(j * yRs)
                yb.put(yRow, 0, w)
            } else {
                for (i in 0 until w) {
                    val p = px[row + i]
                    val r = (p shr 16) and 255
                    val g = (p shr 8) and 255
                    val b = p and 255
                    yb.put(j * yRs + i * yPs, (((47 * r + 157 * g + 16 * b + 128) shr 8) + 16).toByte())
                }
            }
        }
        for (j in c0 until c1) {
            for (i in 0 until w / 2) {
                var r = 0; var g = 0; var b = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = px[(2 * j + dy) * w + 2 * i + dx]
                    r += (p shr 16) and 255
                    g += (p shr 8) and 255
                    b += p and 255
                }
                r = r shr 2; g = g shr 2; b = b shr 2
                val u = ((-26 * r - 87 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 102 * g - 10 * b + 128) shr 8) + 128
                ub.put(j * uRs + i * uPs, u.toByte())
                vb.put(j * vRs + i * vPs, v.toByte())
            }
        }
    }
}
