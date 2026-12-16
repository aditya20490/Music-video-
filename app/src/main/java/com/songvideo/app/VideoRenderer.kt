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
import java.util.concurrent.atomic.AtomicReference

object VideoRenderer {
    private const val W = 1920
    private const val H = 1080
    private const val FPS = 30
    private const val POOL = 3

    // The only audio types Android's MP4 muxer can take untouched.
    private val AUDIO_OK = setOf("audio/mp4a-latm", "audio/3gpp", "audio/amr-wb")

    /** One drawn frame handed from the drawing thread to the encoder thread. px == null means "no more frames". */
    private class Frame(val px: IntArray?)

    private val END = Frame(null)

    fun render(
        ctx: Context, audioUri: Uri, info: SongInfo, preset: PresetDef, style: Style,
        outFile: File, onProgress: (String, Int) -> Unit
    ) {
        val ex = MediaExtractor()
        var enc: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var started = false
        var producerThread: Thread? = null
        var pool: ExecutorService? = null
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
                    "This song is ${aMime.removePrefix("audio/")}. To keep the audio untouched it must be AAC (.m4a). " +
                        "MP3, FLAC, WAV and OGG can't be copied into an MP4 without changing them."
                )
            }
            val durationUs = if (aFmt.containsKey(MediaFormat.KEY_DURATION)) aFmt.getLong(MediaFormat.KEY_DURATION)
            else info.durationMs * 1000L
            require(durationUs > 0) { "Could not read the song length" }
            val stereo = aFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) && aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) >= 2
            val total = (durationUs * FPS / 1_000_000L).toInt().coerceAtLeast(1)

            // 1. Measure the song (spectrum + VU). Never touches the audio that goes into the video.
            var note = ""
            onProgress("Analyzing audio", 0)
            val analysis = try {
                AudioAnalyzer.analyze(ctx, audioUri, FPS, total) { p -> onProgress("Analyzing audio", p * 15 / 100) }
            } catch (_: Throwable) {
                note = " (spectrum stays flat: could not read the audio)"
                Analysis.flat(total, FPS)
            }

            // 2. Scene
            val scene = preset.create(info, style, analysis, durationUs / 1000, W, H, stereo)

            // 3. Muxer + audio track (original compressed samples, no decode / re-encode)
            if (outFile.exists()) outFile.delete()
            val m = MediaMuxer(outFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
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
            val fmt = MediaFormat.createVideoFormat("video/avc", W, H)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val e = MediaCodec.createEncoderByType("video/avc")
            enc = e
            e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            e.start()

            // 5. Speed: frames are drawn on their own thread (always a few frames ahead),
            //    and the colour conversion is split over several CPU cores.
            val nThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val workers = Executors.newFixedThreadPool(nThreads)
            pool = workers
            val rows = Array(nThreads) { ByteArray(W) }
            val free = ArrayBlockingQueue<IntArray>(POOL)
            repeat(POOL) { free.put(IntArray(W * H)) }
            val ready = ArrayBlockingQueue<Frame>(POOL + 1)
            val failure = AtomicReference<Throwable?>(null)
            val producer = Thread {
                try {
                    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    for (f in 0 until total) {
                        val px = free.take()
                        scene.draw(canvas, (f * 1_000_000L / FPS) / 1000)
                        bmp.getPixels(px, 0, W, 0, 0, W, H)
                        ready.put(Frame(px))
                    }
                } catch (t: Throwable) {
                    failure.set(t)
                } finally {
                    ready.offer(END)
                }
            }
            producer.isDaemon = true
            producerThread = producer
            producer.start()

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
                            val px = nextFrame(ready, failure, producer)
                            val tUs = fed * 1_000_000L / FPS
                            convert(workers, nThreads, rows, e.getInputImage(ii)!!, px)
                            e.queueInputBuffer(ii, 0, W * H * 3 / 2, tUs, 0)
                            free.put(px)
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
            try { producerThread?.interrupt() } catch (_: Throwable) {}
            try { pool?.shutdownNow() } catch (_: Throwable) {}
            try { enc?.stop() } catch (_: Throwable) {}
            try { enc?.release() } catch (_: Throwable) {}
            try { if (started) muxer?.stop() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** Waits for the next drawn frame. Rethrows the drawing thread's error if it failed. */
    private fun nextFrame(
        ready: ArrayBlockingQueue<Frame>,
        failure: AtomicReference<Throwable?>,
        producer: Thread
    ): IntArray {
        while (true) {
            val f = ready.poll(250, TimeUnit.MILLISECONDS)
            if (f != null) {
                val px = f.px
                if (px != null) return px
                throw failure.get() ?: IllegalStateException("Frame drawing stopped early")
            }
            val err = failure.get()
            if (err != null) throw err
            if (!producer.isAlive && ready.isEmpty()) throw IllegalStateException("Frame drawing stopped early")
        }
    }

    /** Splits the frame into horizontal bands and converts them on several cores at once. */
    private fun convert(pool: ExecutorService, n: Int, rows: Array<ByteArray>, img: Image, px: IntArray) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yRs = yP.rowStride; val yPs = yP.pixelStride
        val uRs = uP.rowStride; val uPs = uP.pixelStride
        val vRs = vP.rowStride; val vPs = vP.pixelStride
        val tasks = ArrayList<Callable<Unit>>(n)
        for (b in 0 until n) {
            val c0 = (H / 2) * b / n
            val c1 = (H / 2) * (b + 1) / n
            val yb = yP.buffer.duplicate()
            val ub = uP.buffer.duplicate()
            val vb = vP.buffer.duplicate()
            val yRow = rows[b]
            tasks.add(Callable<Unit> { band(yb, ub, vb, yRs, yPs, uRs, uPs, vRs, vPs, px, c0, c1, yRow) })
        }
        for (f in pool.invokeAll(tasks)) f.get()
    }

    /** ARGB -> YUV420 (BT.709, limited range, same as the colour tags on the video) for chroma rows c0 until c1. */
    private fun band(
        yb: ByteBuffer, ub: ByteBuffer, vb: ByteBuffer,
        yRs: Int, yPs: Int, uRs: Int, uPs: Int, vRs: Int, vPs: Int,
        px: IntArray, c0: Int, c1: Int, yRow: ByteArray
    ) {
        val w = W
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
