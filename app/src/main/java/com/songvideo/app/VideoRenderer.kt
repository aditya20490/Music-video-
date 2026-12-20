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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

object VideoRenderer {
    // ---- Knobs (change here only) ------------------------------------------------------------
    // Still pictures (cover presets): one short piece of video is encoded, then copied over and over.
    private const val STILL_GOP_SECONDS = 2          // length of the piece that gets copied (also the keyframe distance)
    private const val STILL_BITS_PER_PIXEL = 3.0     // quality of a still video: bitrate = width x height x this (higher = crisper, bigger file)
    private const val MOVING_BITRATE = 10_000_000    // moving presets (Deck)

    // Audio types that can go into the MP4 untouched. AAC etc. go through Android's muxer,
    // MP3 ("audio/mpeg") goes through our own writer (Mp4Writer.kt), because Android's muxer refuses MP3.
    private val AUDIO_OK = setOf("audio/mp4a-latm", "audio/3gpp", "audio/amr-wb", "audio/mpeg")

    private const val AVC = "video/avc"
    private const val HEVC = "video/hevc"

    /** One way to make the video: which codec, which size, which fps. */
    private class Cand(val mime: String, val w: Int, val h: Int, val fps: Int)

    /** One encoded video sample, kept in memory so it can be written many times. */
    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /** One finished frame in video colours (Y, U, V planes without row padding), made by a drawing thread. */
    private class Yuv(w: Int, h: Int) {
        val planes = arrayOf(ByteArray(w * h), ByteArray((w / 2) * (h / 2)), ByteArray((w / 2) * (h / 2)))
    }

    /** Drawing threads drop finished frames here (by frame number); the encoder loop picks them up in order. */
    private class Handoff {
        private val lock = ReentrantLock()
        private val cond = lock.newCondition()
        private val map = HashMap<Int, Yuv>()
        private var error: Throwable? = null

        fun put(i: Int, px: Yuv) {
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

        fun take(i: Int): Yuv {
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

    /**
     * [sideOverride] > 0 makes a square preset use that size (for example the cover's original 3000) instead of its own.
     * Returns what was really made, for example "3000x3000 at 30 fps" (the phone's chip may force a smaller size or 30 fps).
     */
    fun render(
        ctx: Context, audioUri: Uri, info: SongInfo, preset: PresetDef, style: Style,
        outFile: File, sideOverride: Int = 0, onProgress: (String, Int) -> Unit
    ): String {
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
            val durMs = durationUs / 1000
            fun framesAt(f: Int): Int = (durationUs * f / 1_000_000L).toInt().coerceAtLeast(1)

            // 1. Measure the song (spectrum + VU), only if the preset uses it.
            //    Never touches the audio that goes into the video.
            var note = ""
            var measured: Analysis? = null
            if (preset.needsAnalysis) {
                onProgress("Analyzing audio", 0)
                val tot = framesAt(preset.fps)
                measured = try {
                    AudioAnalyzer.analyze(ctx, audioUri, preset.fps, tot) { p -> onProgress("Analyzing audio", p * 15 / 100) }
                } catch (_: Throwable) {
                    note = " (spectrum stays flat: could not read the audio)"
                    Analysis.flat(tot, preset.fps)
                }
            } else {
                onProgress("Preparing", 15)
            }

            // 2. Pick the biggest size this phone's video chip can really do. The preset asks for its best
            //    (for example 4K at 60 fps); if the chip says no, we step down (same fps at half size, 30 fps, ...).
            //    The scene is built here too, so a broken preset fails immediately with a clear message.
            val baseW0 = if (sideOverride > 0 && preset.width == preset.height) sideOverride else preset.width
            val baseH0 = if (sideOverride > 0 && preset.width == preset.height) sideOverride else preset.height
            // What this phone's video chips can really do (sizes, steps, frames per second).
            val chip = chipVideoCaps(AVC)
            // H.265 is only tried when the person asked for a custom size (the "Original cover" option) and H.264 cannot do it.
            val chipH = if (sideOverride > 0) chipVideoCaps(HEVC) else null
            fun fit(v: Int, step: Int): Int = if (step > 1) v - v % step else v
            val baseW = fit(baseW0, chip?.widthAlignment ?: 2)
            val baseH = fit(baseH0, chip?.heightAlignment ?: 2)
            val sizes = ArrayList<IntArray>()
            sizes.add(intArrayOf(baseW, baseH))
            if (!preset.needsAnalysis) {
                // the biggest square this chip's H.264 can do (for example 2176), then 2160, then half
                val chipSq = minOf(chip?.supportedWidths?.upper ?: 0, chip?.supportedHeights?.upper ?: 0)
                if (baseW == baseH && chipSq > 2160 && chipSq < baseW) {
                    sizes.add(intArrayOf(fit(chipSq, chip?.widthAlignment ?: 2), fit(chipSq, chip?.heightAlignment ?: 2)))
                }
                if (baseW == baseH && baseW > 2160) sizes.add(intArrayOf(2160, 2160))
                val ls = sizes[sizes.size - 1]
                if (maxOf(ls[0], ls[1]) > 1920) {
                    sizes.add(intArrayOf(fit((ls[0] / 2) and 1.inv(), chip?.widthAlignment ?: 2), fit((ls[1] / 2) and 1.inv(), chip?.heightAlignment ?: 2)))
                }
            }
            // For a still picture a lower fps looks exactly the same, so we keep the BIGGEST size and lower the fps first.
            val fpsLadder = if (preset.needsAnalysis) listOf(preset.fps)
            else listOf(preset.fps, 30, 25, 24, 20, 15).filter { it <= preset.fps }.distinct()
            val hbW = fit(baseW0, chipH?.widthAlignment ?: 2)
            val hbH = fit(baseH0, chipH?.heightAlignment ?: 2)
            val cands = ArrayList<Cand>()
            for ((si, sz) in sizes.withIndex()) {
                for (f in fpsLadder) cands.add(Cand(AVC, sz[0], sz[1], f))
                if (si == 0 && chipH != null) for (f in fpsLadder) cands.add(Cand(HEVC, hbW, hbH, f))
            }

            var vw = 0
            var vh = 0
            var fps = preset.fps
            var usedMime = AVC
            var scene: Scene? = null
            var analysis: Analysis? = null
            var failure: Throwable? = null
            val why = HashMap<String, String>()   // last reason the chip gave for each codec + size, for the final message
            for ((ci, c) in cands.withIndex()) {
                val key = "${c.mime} ${c.w}x${c.h}"
                if (ci < cands.size - 1) {
                    val r = probe(if (c.mime == HEVC) chipH else chip, c.w, c.h, c.fps)
                    if (r != null) { why[key] = r; continue }
                }
                try {
                    val an = measured ?: Analysis.flat(framesAt(c.fps), c.fps)
                    val s = preset.create(info, style, an, durMs, c.w, c.h, stereo)
                    val e0 = openEncoder(c.mime, c.w, c.h, c.fps, s.isStatic)
                    scene = s; enc = e0; analysis = an
                    vw = c.w; vh = c.h; fps = c.fps; usedMime = c.mime
                    break
                } catch (t: Throwable) {
                    failure = t
                    why[key] = t.message ?: t.javaClass.simpleName
                }
            }
            val e = enc ?: throw (failure ?: IllegalStateException("The video encoder could not start"))
            val sceneOk = scene!!
            val an = analysis!!
            val isStatic = sceneOk.isStatic
            val total = framesAt(fps)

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
                    if (t == -1L) { audioDone = true; break }   // -1 = no more samples
                    if (t < 0) {
                        // Some m4a files start with a silent "priming" block that the file's edit list says to skip.
                        // Android gives it a NEGATIVE time. Skip that block; do NOT treat it as the end of the song.
                        ex.advance()
                        continue
                    }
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

            val cores = Runtime.getRuntime().availableProcessors()
            val nConv = cores.coerceIn(2, 4)
            val workers = Executors.newFixedThreadPool(nConv)
            pool = workers
            val bi = MediaCodec.BufferInfo()
            var speedNote = ""

            if (isStatic) {
                // ---------------------------------------------------------------------------------
                // STILL PICTURE. The frame is drawn and converted once. The encoder makes just ONE short
                // piece of video (STILL_GOP_SECONDS long, starting with a full keyframe). That piece is
                // then written into the file again and again until the song ends. Every piece starts
                // with its own keyframe, so the result is a normal video, and the encoder only works
                // for 2 seconds of picture instead of the whole song.
                // ---------------------------------------------------------------------------------
                onProgress("Preparing picture$note", 15)
                val yuv = buildStatic(sceneOk, vw, vh)
                val gopFrames = fps * STILL_GOP_SECONDS
                val gop = ArrayList<Sample>()
                var vFormat: MediaFormat? = null
                var fed = 0
                var inputDone = false
                var outDone = false
                while (!outDone) {
                    if (!inputDone) {
                        val ii = e.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            if (fed >= gopFrames) {
                                e.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                copyCached(workers, nConv, e.getInputImage(ii)!!, yuv, vw, vh)
                                e.queueInputBuffer(ii, 0, vw * vh * 3 / 2, fed * 1_000_000L / fps, 0)
                                fed++
                                if (fed % 10 == 0) onProgress("Rendering$note", 15 + fed * 25 / gopFrames)
                            }
                        }
                    }
                    while (true) {
                        val oi = e.dequeueOutputBuffer(bi, if (inputDone) 10_000L else 0L)
                        if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            vFormat = e.outputFormat
                            continue
                        }
                        if (oi < 0) continue
                        if (bi.size > 0 && (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val buf = e.getOutputBuffer(oi)!!
                            buf.position(bi.offset)
                            buf.limit(bi.offset + bi.size)
                            val arr = ByteArray(bi.size)
                            buf.get(arr)
                            gop.add(Sample(arr, bi.presentationTimeUs, bi.flags))
                        }
                        e.releaseOutputBuffer(oi, false)
                        if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { outDone = true; break }
                    }
                }
                val vf = vFormat ?: throw IllegalStateException("The video encoder gave no output format")
                if (gop.isEmpty()) throw IllegalStateException("The video encoder gave no picture")

                val vTrack = m.addTrack(vf)
                m.start()
                started = true

                val gopUs = STILL_GOP_SECONDS * 1_000_000L
                var ordered = true
                for (k in 1 until gop.size) if (gop[k].ptsUs <= gop[k - 1].ptsUs) ordered = false
                var biggest = 0
                for (s in gop) if (s.data.size > biggest) biggest = s.data.size
                val vbuf = ByteBuffer.allocate(biggest)
                val reps = ((durationUs + gopUs - 1) / gopUs).toInt().coerceAtLeast(1)
                for (g in 0 until reps) {
                    val base = g * gopUs
                    for ((k, s) in gop.withIndex()) {
                        val pts = base + s.ptsUs
                        if (ordered && pts >= durationUs) break
                        vbuf.clear()
                        vbuf.put(s.data)
                        vbuf.flip()
                        val flags = if (k == 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME
                        bi.set(0, s.data.size, pts, flags)
                        m.writeSampleData(vTrack, vbuf, bi)
                        pumpAudio(pts)
                    }
                    if (g % 4 == 0) onProgress("Rendering$note", 40 + g * 59 / reps)
                }
            } else {
                // ---------------------------------------------------------------------------------
                // MOVING PRESET. Several drawing threads, each with its own Scene, draw different frames at
                // the same time, and also convert them to video colours. The encoder loop below
                // takes the frames strictly in order.
                // ---------------------------------------------------------------------------------
                // Each drawing thread now does the whole job for its frames: draw, read the pixels, convert to video
                // colours. The encoder loop only copies the finished planes into the chip's buffer.
                val nDraw = when {
                    cores >= 8 -> 4
                    cores >= 6 -> 3
                    cores >= 4 -> 2
                    else -> 1
                }
                val poolSize = nDraw + 3
                val free = ArrayBlockingQueue<Yuv>(maxOf(1, poolSize))
                repeat(poolSize) { free.put(Yuv(vw, vh)) }
                val hand = Handoff()
                val nextIdx = AtomicInteger(0)
                val drawNs = AtomicLong(0)
                val convNs = AtomicLong(0)
                var waitNs = 0L
                val loopStart = System.nanoTime()

                for (d in 0 until nDraw) {
                    val firstScene = if (d == 0) sceneOk else null
                    val th = Thread {
                        try {
                            // The first drawer already has its scene. If a later one cannot be built (for example not enough
                            // memory), it simply does not join: the others carry on.
                            val sc: Scene = firstScene ?: try {
                                preset.create(info, style, an, durMs, vw, vh, stereo)
                            } catch (t: Throwable) {
                                return@Thread
                            }
                            val bmp = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bmp)
                            val px = IntArray(vw * vh)
                            while (true) {
                                // Take a buffer BEFORE claiming a frame number. This ordering makes a deadlock impossible.
                                val yuv = free.take()
                                val f = nextIdx.getAndIncrement()
                                if (f >= total) { free.offer(yuv); break }
                                val t0 = System.nanoTime()
                                sc.draw(canvas, (f * 1_000_000L / fps) / 1000)
                                val t1 = System.nanoTime()
                                bmp.getPixels(px, 0, vw, 0, 0, vw, vh)
                                toYuv(px, vw, vh, yuv.planes)
                                val t2 = System.nanoTime()
                                drawNs.addAndGet(t1 - t0)
                                convNs.addAndGet(t2 - t1)
                                hand.put(f, yuv)
                            }
                        } catch (t: Throwable) {
                            hand.fail(t)
                        }
                    }
                    th.isDaemon = true
                    drawers.add(th)
                    th.start()
                }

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
                                val tUs = fed * 1_000_000L / fps
                                val w0 = System.nanoTime()
                                val yuv = hand.take(fed)
                                waitNs += System.nanoTime() - w0
                                copyCached(workers, nConv, e.getInputImage(ii)!!, yuv.planes, vw, vh)
                                free.offer(yuv)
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

                // Where the time went, so the next round of tuning can aim at the real bottleneck.
                val wallMs = (System.nanoTime() - loopStart) / 1_000_000L
                val fr = total.coerceAtLeast(1)
                val x = if (wallMs > 0) durMs.toDouble() / wallMs else 0.0
                speedNote = String.format(
                    java.util.Locale.ROOT,
                    "\nSpeed: %.1fx (video made in %d s). Per frame: draw %d ms, colour %d ms, %d drawing threads, encoder side waited %d%%",
                    x, wallMs / 1000, drawNs.get() / fr / 1_000_000L, convNs.get() / fr / 1_000_000L, nDraw,
                    if (wallMs > 0) (waitNs / 1_000_000L * 100 / wallMs).toInt() else 0
                )
            }

            pumpAudio(Long.MAX_VALUE)
            onProgress("Finishing", 100)
            val got = "${vw}x$vh at $fps fps" + (if (usedMime == HEVC) " (H.265)" else "")
            val gotRequested = (vw == baseW && vh == baseH) || (usedMime == HEVC && vw == hbW && vh == hbH)
            if (gotRequested) return got + speedNote
            val reasons = ArrayList<String>()
            why["$AVC ${baseW}x$baseH"]?.let { reasons.add("H.264: $it") }
            if (chipH != null) why["$HEVC ${hbW}x$hbH"]?.let { reasons.add("H.265: $it") }
            return "$got\n${baseW}x$baseH was not possible. " + (if (reasons.isEmpty()) "The video chip refused it." else reasons.joinToString(". ")) + speedNote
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

    /** The H.264 chip's abilities (sizes, steps, frames per second), or null if the phone will not tell. */
    private fun chipVideoCaps(mime: String): MediaCodecInfo.VideoCapabilities? {
        var c: MediaCodec? = null
        return try {
            c = MediaCodec.createEncoderByType(mime)
            c.codecInfo.getCapabilitiesForType(mime).videoCapabilities
        } catch (_: Throwable) {
            null
        } finally {
            try { c?.release() } catch (_: Throwable) {}
        }
    }

    /** null = the chip says yes. Otherwise a short plain reason why this size / fps cannot be made. */
    private fun probe(vc: MediaCodecInfo.VideoCapabilities?, w: Int, h: Int, fps: Int): String? {
        if (vc == null) return null
        return try {
            if (!vc.isSizeSupported(w, h)) {
                "the chip's biggest picture is ${vc.supportedWidths.upper} wide x ${vc.supportedHeights.upper} high (sizes in steps of ${vc.widthAlignment} x ${vc.heightAlignment})"
            } else if (!vc.areSizeAndRateSupported(w, h, fps.toDouble())) {
                val mx = try { vc.getSupportedFrameRatesFor(w, h).upper.toInt() } catch (_: Throwable) { 0 }
                "the chip can do at most $mx frames per second at that size"
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Starts the H.264 encoder for this size. For still pictures it asks for the best quality the chip offers
     * (High profile, variable bitrate, no B-frames) and quietly falls back to plainer settings if the chip refuses.
     */
    private fun openEncoder(mime: String, w: Int, h: Int, fps: Int, still: Boolean): MediaCodec {
        val e = MediaCodec.createEncoderByType(mime)
        var ok = false
        try {
            val caps = e.codecInfo.getCapabilitiesForType(mime)
            val vc = caps.videoCapabilities
            var bitrate = if (still) (w.toDouble() * h * STILL_BITS_PER_PIXEL).toLong() else MOVING_BITRATE.toLong()
            if (vc != null) bitrate = bitrate.coerceIn(vc.bitrateRange.lower.toLong(), vc.bitrateRange.upper.toLong())
            val vbrOk = try {
                caps.encoderCapabilities?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) == true
            } catch (_: Throwable) {
                false
            }
            var highLevel = -1
            for (pl in caps.profileLevels) {
                if (pl.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh && pl.level > highLevel) highLevel = pl.level
            }

            // attempts: (use High profile, use variable bitrate)
            // third value: ask the chip to run as fast as it can (KEY_OPERATING_RATE). Moving videos only; if a chip
            // refuses it, the next attempt is the same without it.
            val attempts = if (!still) listOf(Triple(false, false, true), Triple(false, false, false))
            else if (mime == AVC) listOf(Triple(true, true, false), Triple(false, true, false), Triple(false, false, false))
            else listOf(Triple(false, true, false), Triple(false, false, false))
            var last: Throwable? = null
            for ((useHigh, useVbr, fastRate) in attempts) {
                if (useHigh && highLevel < 0) continue
                if (useVbr && !vbrOk) continue
                try {
                    val fmt = MediaFormat.createVideoFormat(mime, w, h)
                    fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate.toInt())
                    fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (still) STILL_GOP_SECONDS else 1)
                    fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    fmt.setInteger(MediaFormat.KEY_PRIORITY, 1) // 1 = "not real-time": the chip may work at full speed
                    if (fastRate) fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
                    if (still) {
                        fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) // frames stay in order, so the piece can be copied safely
                        if (useVbr) fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                        if (useHigh) {
                            fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                            fmt.setInteger(MediaFormat.KEY_LEVEL, highLevel)
                        }
                    }
                    e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    e.start()
                    ok = true
                    return e
                } catch (t: Throwable) {
                    last = t
                    try { e.reset() } catch (_: Throwable) {}
                }
            }
            throw (last ?: IllegalStateException("The video encoder refused every setting"))
        } finally {
            if (!ok) { try { e.release() } catch (_: Throwable) {} }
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

    /** Copies the ready-made planes into one encoder input frame (a plain copy, no colour maths), chroma split over several cores. */
    private fun copyCached(pool: ExecutorService, n: Int, img: Image, yuv: Array<ByteArray>, w: Int, h: Int) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yb = yP.buffer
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
        val uRs = uP.rowStride; val uPs = uP.pixelStride
        val vRs = vP.rowStride; val vPs = vP.pixelStride
        val tasks = ArrayList<Callable<Unit>>(n)
        for (b in 0 until n) {
            val j0 = ch * b / n
            val j1 = ch * (b + 1) / n
            val ub = uP.buffer.duplicate()
            val vb = vP.buffer.duplicate()
            tasks.add(Callable<Unit> {
                for (j in j0 until j1) {
                    if (uPs == 1 && vPs == 1) {
                        ub.position(j * uRs)
                        ub.put(ua, j * cw, cw)
                        vb.position(j * vRs)
                        vb.put(va, j * cw, cw)
                    } else {
                        for (i in 0 until cw) {
                            ub.put(j * uRs + i * uPs, ua[j * cw + i])
                            vb.put(j * vRs + i * vPs, va[j * cw + i])
                        }
                    }
                }
            })
        }
        for (f in pool.invokeAll(tasks)) f.get()
    }

    /**
     * ARGB -> YUV420 for a whole frame into plain byte arrays (BT.709, limited range). Same numbers as [band], but written
     * for plain arrays: each 2x2 block of pixels is read once and gives 4 Y values, one U and one V.
     * Runs inside each drawing thread, so no cores sit waiting for each other.
     */
    private fun toYuv(px: IntArray, w: Int, h: Int, planes: Array<ByteArray>) {
        val ya = planes[0]; val ua = planes[1]; val va = planes[2]
        val cw = w / 2
        for (j in 0 until h / 2) {
            val r0 = 2 * j * w
            val r1 = r0 + w
            var o = j * cw
            var i = 0
            while (i < w) {
                val p00 = px[r0 + i]; val p01 = px[r0 + i + 1]
                val p10 = px[r1 + i]; val p11 = px[r1 + i + 1]
                val r00 = (p00 shr 16) and 255; val g00 = (p00 shr 8) and 255; val b00 = p00 and 255
                val r01 = (p01 shr 16) and 255; val g01 = (p01 shr 8) and 255; val b01 = p01 and 255
                val r10 = (p10 shr 16) and 255; val g10 = (p10 shr 8) and 255; val b10 = p10 and 255
                val r11 = (p11 shr 16) and 255; val g11 = (p11 shr 8) and 255; val b11 = p11 and 255
                ya[r0 + i] = (((47 * r00 + 157 * g00 + 16 * b00 + 128) shr 8) + 16).toByte()
                ya[r0 + i + 1] = (((47 * r01 + 157 * g01 + 16 * b01 + 128) shr 8) + 16).toByte()
                ya[r1 + i] = (((47 * r10 + 157 * g10 + 16 * b10 + 128) shr 8) + 16).toByte()
                ya[r1 + i + 1] = (((47 * r11 + 157 * g11 + 16 * b11 + 128) shr 8) + 16).toByte()
                val r = (r00 + r01 + r10 + r11) shr 2
                val g = (g00 + g01 + g10 + g11) shr 2
                val b = (b00 + b01 + b10 + b11) shr 2
                ua[o] = (((-26 * r - 87 * g + 112 * b + 128) shr 8) + 128).toByte()
                va[o] = (((112 * r - 102 * g - 10 * b + 128) shr 8) + 128).toByte()
                o++
                i += 2
            }
        }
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
