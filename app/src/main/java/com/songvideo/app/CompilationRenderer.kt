package com.songvideo.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.*
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

// ------------------------------------------------------------------------------------------------
// Compilation maker: the renderer. It is the compilation twin of VideoRenderer.kt and does NOT touch it.
//
// How it stays fast (same idea as the still cover presets):
//  - The picture only changes when the next song starts. So for every song ONE picture is drawn and
//    converted to video colours once, the encoder makes ONE short piece of video from it (GOP_SECONDS long,
//    starting with a full keyframe), and that piece is written into the file again and again until the song
//    ends. Then the next song's picture gets its own piece. At most 15 pieces are ever encoded.
//  - When the songs can be joined as they are (all MP3, or all AAC with the same settings), their ORIGINAL compressed
//    audio is copied into the MP4 one song after the other, bit for bit (AAC through Android's muxer, MP3 through
//    our own Mp4Writer). Nothing is decoded or re-encoded.
//  - Otherwise (mixed types / sample rates / channels, or FLAC / WAV / OGG) CompAudioConverter makes ONE AAC track
//    from all songs first (owner's decision: any song must work), and that track is copied into the video.
// ------------------------------------------------------------------------------------------------

/** One song as the renderer needs it. */
class CompInput(val uri: Uri, val title: String)

/** What the app must know about a song's audio to join it with other songs without changing it. */
class CompAudio(
    val mime: String,
    val sampleRate: Int,
    val channels: Int,
    val csd: ByteArray?,
    val durationUs: Long,
    val format: MediaFormat
)

object CompilationRenderer {
    // ---- Knobs (change here only) ------------------------------------------------------------
    private const val GOP_SECONDS = 4               // length of the piece that gets copied (also the keyframe distance)
    private const val BITS_PER_PIXEL = 3.0          // same quality setting as the still cover presets: bitrate = width x height x this

    private const val AVC = "video/avc"

    // Only these two can be joined into one audio track without changing a single byte (when their settings match).
    private val AUDIO_OK = setOf("audio/mp4a-latm", "audio/mpeg")

    /** One way to make the video: which size, which fps. */
    private class Cand(val w: Int, val h: Int, val fps: Int)

    /** One encoded video sample, kept in memory so it can be written many times. */
    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    private fun kind(mime: String) = when (mime) {
        "audio/mpeg" -> "MP3"
        "audio/mp4a-latm" -> "AAC (.m4a)"
        else -> mime.removePrefix("audio/").uppercase(Locale.ROOT)
    }

    private fun bytesOf(b: ByteBuffer?): ByteArray? {
        if (b == null) return null
        val d = b.duplicate()
        d.rewind()
        val a = ByteArray(d.remaining())
        d.get(a)
        return a
    }

    private fun csdOf(f: MediaFormat, key: String): ByteArray? =
        if (f.containsKey(key)) bytesOf(f.getByteBuffer(key)) else null

    private fun sameBytes(a: ByteArray?, b: ByteArray?): Boolean =
        (a == null && b == null) || (a != null && b != null && a.contentEquals(b))

    private fun fmtDur(us: Long): String {
        val t = (us / 1_000_000L).toInt()
        val hh = t / 3600
        val mm = (t / 60) % 60
        val ss = t % 60
        return if (hh > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hh, mm, ss)
        else String.format(Locale.ROOT, "%d:%02d", mm, ss)
    }

    /**
     * Reads a song's audio settings and its exact length (without decoding anything).
     * Any audio type is accepted here (songs that cannot be copied are converted later).
     * Throws a plain-language message only when the file has no readable sound.
     */
    fun probeAudio(ctx: Context, uri: Uri): CompAudio {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            var idx = -1
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) { idx = i; break }
            }
            require(idx >= 0) { "No audio track found in this file" }
            val f = ex.getTrackFormat(idx)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
            val sr = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val csd = csdOf(f, "csd-0")
            ex.selectTrack(idx)
            // Exact length = time of the last audio block + the length of one block. Negative times
            // (the silent priming block of some m4a files) are skipped, exactly like the song renderer does.
            var first = 0L
            var last = 0L
            var count = 0
            while (true) {
                val t = ex.sampleTime
                if (t == -1L) break
                if (t >= 0) {
                    if (count == 0) first = t
                    last = t
                    count++
                }
                if (!ex.advance()) break
            }
            require(count > 0) { "Could not read the song length" }
            val frame = if (count > 1) (last - first) / (count - 1) else 0L
            return CompAudio(mime, sr, ch, csd, last + frame, f)
        } finally {
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** true = every song is MP3 or AAC with identical settings, so the original audio can be copied untouched. */
    fun canCopy(audios: List<CompAudio>): Boolean {
        if (audios.isEmpty()) return false
        for (a in audios) if (a.mime !in AUDIO_OK) return false
        for (i in 1 until audios.size) if (mismatch(audios[0], audios[i]) != null) return false
        return true
    }

    /** The audio track format of a file (used for the converted temp file). */
    private fun audioFormatOf(ctx: Context, uri: Uri): MediaFormat {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) return f
            }
            throw IllegalStateException("The converted audio file has no audio track")
        } finally {
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** null = [other] can follow [ref] in the same audio track. Otherwise a short plain reason why not. */
    fun mismatch(ref: CompAudio, other: CompAudio): String? {
        if (ref.mime != other.mime) return "it is ${kind(other.mime)}, the first song is ${kind(ref.mime)}"
        if (ref.sampleRate != other.sampleRate) return "its sample rate is ${other.sampleRate} Hz, the first song's is ${ref.sampleRate} Hz"
        if (ref.channels != other.channels) return "it has ${other.channels} audio channel(s), the first song has ${ref.channels}"
        if (!sameBytes(ref.csd, other.csd)) return "its AAC settings differ from the first song's"
        return null
    }

    /**
     * Makes the compilation video. [full4k] = true asks for the preset's own size (4K), false for half of it (Full HD).
     * Returns what was really made, for example "3840x2160 at 30 fps, 12 songs, 58:41".
     */
    fun render(
        ctx: Context, songs: List<CompInput>, photo: Bitmap?, preset: CompPresetDef, style: CompStyle,
        full4k: Boolean, outFile: File, onProgress: (String, Int) -> Unit
    ): String {
        require(songs.isNotEmpty()) { "Add at least one song" }
        require(songs.size <= COMP_MAX_SONGS) { "At most $COMP_MAX_SONGS songs" }
        var muxer: OutMux? = null
        var started = false
        var pool: ExecutorService? = null
        var cur: MediaExtractor? = null
        var tmpAudio: File? = null
        try {
            // 1. Read every song's audio settings and exact length. Nothing is decoded here.
            val n = songs.size
            val audios = ArrayList<CompAudio>()
            for ((i, s) in songs.withIndex()) {
                onProgress("Reading songs", i * 4 / n)
                val a = try {
                    probeAudio(ctx, s.uri)
                } catch (t: Throwable) {
                    throw IllegalStateException("Song ${i + 1} (${s.title}): ${t.message ?: t.javaClass.simpleName}")
                }
                audios.add(a)
            }

            // 1b. The audio: copy the original samples when the songs match, otherwise convert everything once.
            val copyAudio = canCopy(audios)
            val startsUs = LongArray(n + 1)
            val srcUris: List<Uri>
            val srcOffs: LongArray
            val aFormat: MediaFormat
            val aMime: String
            var convRate = 0
            if (copyAudio) {
                for (i in 0 until n) startsUs[i + 1] = startsUs[i] + audios[i].durationUs
                srcUris = songs.map { it.uri }
                srcOffs = LongArray(n) { startsUs[it] }
                aFormat = audios[0].format
                aMime = audios[0].mime
            } else {
                convRate = CompAudioConverter.targetRate(audios.map { it.sampleRate })
                val tmp = File(ctx.cacheDir, "comp_audio.m4a")
                tmpAudio = tmp
                val st = CompAudioConverter.convert(
                    ctx, songs.map { it.uri }, songs.map { it.title }, audios.map { it.durationUs }, convRate, tmp
                ) { si, fr -> onProgress("Converting audio ${si + 1}/$n", 5 + ((si + fr) * 40f / n).toInt()) }
                for (i in 0..n) startsUs[i] = st[i]
                val tUri = Uri.fromFile(tmp)
                srcUris = listOf(tUri)
                srcOffs = longArrayOf(0L)
                aFormat = audioFormatOf(ctx, tUri)
                aMime = "audio/mp4a-latm"
            }
            val totalUs = startsUs[n]
            val vBase = if (copyAudio) 15 else 48      // progress: where the video part starts ...
            val vSpan = if (copyAudio) 84 else 51      // ... and how many percent it covers

            // 2. Pick the biggest size this phone's video chip can really do (same idea as the cover presets):
            //    the preset's size first, the same size at lower fps, then half the size.
            val chip = chipVideoCaps(AVC)
            fun fit(v: Int, step: Int): Int = if (step > 1) v - v % step else v
            val wAl = chip?.widthAlignment ?: 2
            val hAl = chip?.heightAlignment ?: 2
            val askW = if (full4k) preset.width else preset.width / 2
            val askH = if (full4k) preset.height else preset.height / 2
            val baseW = fit(askW, wAl)
            val baseH = fit(askH, hAl)
            val sizes = ArrayList<IntArray>()
            sizes.add(intArrayOf(baseW, baseH))
            if (maxOf(baseW, baseH) > 1920) {
                sizes.add(intArrayOf(fit((baseW / 2) and 1.inv(), wAl), fit((baseH / 2) and 1.inv(), hAl)))
            }
            val fpsLadder = listOf(preset.fps, 30, 25, 24, 20, 15).filter { it <= preset.fps }.distinct()
            val cands = ArrayList<Cand>()
            for (sz in sizes) for (f in fpsLadder) cands.add(Cand(sz[0], sz[1], f))

            var pick: Cand? = null
            var failure: Throwable? = null
            val why = HashMap<String, String>()
            for ((ci, cd) in cands.withIndex()) {
                val key = "${cd.w}x${cd.h}"
                if (ci < cands.size - 1) {
                    val r = probe(chip, cd.w, cd.h, cd.fps)
                    if (r != null) { why[key] = r; continue }
                }
                try {
                    val test = openEncoder(cd.w, cd.h, cd.fps)   // only a test: every piece gets its own fresh encoder
                    try { test.stop() } catch (_: Throwable) {}
                    try { test.release() } catch (_: Throwable) {}
                    pick = cd
                    break
                } catch (t: Throwable) {
                    failure = t
                    why[key] = t.message ?: t.javaClass.simpleName
                }
            }
            val cd = pick ?: throw (failure ?: IllegalStateException("The video encoder could not start"))
            val vw = cd.w
            val vh = cd.h
            val fps = cd.fps

            // 3. The picture (built once: photo, fade, title, list).
            onProgress("Preparing picture", vBase - 3)
            val compSongs = songs.mapIndexed { i, s ->
                CompSong(s.title, startsUs[i] / 1000L, (startsUs[i + 1] - startsUs[i]) / 1000L)
            }
            val scene = preset.create(photo, style, compSongs, vw, vh)

            // 4. Muxer + the audio track (compressed samples, one song after the other).
            if (outFile.exists()) outFile.delete()
            val m: OutMux = if (aMime == "audio/mpeg") Mp4Writer(outFile) else AndroidMux(outFile)
            muxer = m
            val aTrack = m.addTrack(aFormat)

            var maxIn = 0
            val fmts: List<MediaFormat> = if (copyAudio) audios.map { it.format } else listOf(aFormat)
            for (f in fmts) {
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxIn = max(maxIn, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            val abuf = ByteBuffer.allocate(max(maxIn, 1 shl 20))
            val ai = MediaCodec.BufferInfo()
            var aSong = -1
            var audioDone = false
            var offUs = 0L

            // opens the next audio source (or marks the audio as finished)
            fun openNext() {
                try { cur?.release() } catch (_: Throwable) {}
                cur = null
                aSong++
                if (aSong >= srcUris.size) { audioDone = true; return }
                val ex = MediaExtractor()
                cur = ex
                ex.setDataSource(ctx, srcUris[aSong], null)
                var idx = -1
                for (i in 0 until ex.trackCount) {
                    val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/")) { idx = i; break }
                }
                require(idx >= 0) { "No audio track found in the audio source ${aSong + 1}" }
                ex.selectTrack(idx)
                offUs = srcOffs[aSong]
            }
            openNext()

            // Copies audio samples up to limitUs, so audio and video stay interleaved in the file.
            fun pumpAudio(limitUs: Long) {
                while (!audioDone) {
                    val ex = cur
                    if (ex == null) { audioDone = true; break }
                    val t = ex.sampleTime
                    if (t == -1L) { openNext(); continue }     // this source is finished: go on with the next one
                    if (t < 0) { ex.advance(); continue }      // silent priming block of some m4a files: skip, not the end
                    val ts = offUs + t
                    if (ts > limitUs) break
                    abuf.clear()
                    val sz = ex.readSampleData(abuf, 0)
                    if (sz < 0) { openNext(); continue }
                    val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    ai.set(0, sz, ts, flags)
                    m.writeSampleData(aTrack, abuf, ai)
                    ex.advance()
                }
            }

            // 5. One piece of video per song, copied until the next song starts.
            val cores = Runtime.getRuntime().availableProcessors()
            val nConv = cores.coerceIn(2, 4)
            val workers = Executors.newFixedThreadPool(nConv)
            pool = workers
            val bi = MediaCodec.BufferInfo()
            val gopFrames = fps * GOP_SECONDS
            val gopUs = GOP_SECONDS * 1_000_000L
            val bmp = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val px = IntArray(vw * vh)
            val yuv = arrayOf(ByteArray(vw * vh), ByteArray((vw / 2) * (vh / 2)), ByteArray((vw / 2) * (vh / 2)))
            var vTrack = -1
            var refCsd0: ByteArray? = null
            var refCsd1: ByteArray? = null
            var cursorUs = 0L   // the next picture never starts before this (only matters if a chip ever reordered frames)

            for (i in 0 until n) {
                onProgress("Rendering", vBase + i * vSpan / n)
                scene.draw(canvas, i)
                bmp.getPixels(px, 0, vw, 0, 0, vw, vh)
                band(
                    ByteBuffer.wrap(yuv[0]), ByteBuffer.wrap(yuv[1]), ByteBuffer.wrap(yuv[2]),
                    vw, 1, vw / 2, 1, vw / 2, 1, px, 0, vh / 2, ByteArray(vw), vw
                )

                val gop = ArrayList<Sample>()
                val e = openEncoder(vw, vh, fps)
                var vFormat: MediaFormat? = null
                try {
                    vFormat = encodePiece(e, workers, nConv, yuv, vw, vh, fps, gopFrames, bi, gop)
                } finally {
                    try { e.stop() } catch (_: Throwable) {}
                    try { e.release() } catch (_: Throwable) {}
                }
                val vf = vFormat ?: throw IllegalStateException("The video encoder gave no output format")
                if (gop.isEmpty()) throw IllegalStateException("The video encoder gave no picture")

                if (vTrack < 0) {
                    vTrack = m.addTrack(vf)
                    m.start()
                    started = true
                    refCsd0 = csdOf(vf, "csd-0")
                    refCsd1 = csdOf(vf, "csd-1")
                } else if (!sameBytes(refCsd0, csdOf(vf, "csd-0")) || !sameBytes(refCsd1, csdOf(vf, "csd-1"))) {
                    throw IllegalStateException("This phone's video chip gave different settings for two pieces of the video. Try the Full HD size.")
                }

                val segStart = max(startsUs[i], cursorUs)
                val segEnd = startsUs[i + 1]
                var ordered = true
                for (k in 1 until gop.size) if (gop[k].ptsUs <= gop[k - 1].ptsUs) ordered = false
                var biggest = 0
                for (s in gop) if (s.data.size > biggest) biggest = s.data.size
                val vbuf = ByteBuffer.allocate(biggest)
                var g = 0
                var lastPts = -1L
                while (segStart + g * gopUs < segEnd) {
                    val base = segStart + g * gopUs
                    for ((k, s) in gop.withIndex()) {
                        val pts = base + s.ptsUs
                        if (ordered && pts >= segEnd) break
                        vbuf.clear()
                        vbuf.put(s.data)
                        vbuf.flip()
                        val flags = if (k == 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME
                        bi.set(0, s.data.size, pts, flags)
                        m.writeSampleData(vTrack, vbuf, bi)
                        lastPts = pts
                        pumpAudio(pts)
                    }
                    g++
                }
                if (lastPts >= 0) cursorUs = lastPts + 1_000_000L / fps
            }

            pumpAudio(Long.MAX_VALUE)
            onProgress("Finishing", 100)
            val audioNote = if (copyAudio) "" else "\nAudio: the songs differ in type or settings, so they were converted once into one AAC track (256 kbps, stereo, $convRate Hz)."
            val got = "${vw}x$vh at $fps fps, $n songs, ${fmtDur(totalUs)}$audioNote"
            if (vw == baseW && vh == baseH) return got
            val reason = why["${baseW}x$baseH"]
            return "$got\n${baseW}x$baseH was not possible. " + (if (reason == null) "The video chip refused it." else reason.replaceFirstChar { it.uppercase() })
        } finally {
            try { pool?.shutdownNow() } catch (_: Throwable) {}
            try { if (started) muxer?.stop() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            try { cur?.release() } catch (_: Throwable) {}
            try { tmpAudio?.delete() } catch (_: Throwable) {}
        }
    }

    /** Feeds the same picture to the encoder for one GOP and collects the encoded samples. Returns the output format. */
    private fun encodePiece(
        e: MediaCodec, workers: ExecutorService, nConv: Int, yuv: Array<ByteArray>,
        vw: Int, vh: Int, fps: Int, gopFrames: Int, bi: MediaCodec.BufferInfo, gop: ArrayList<Sample>
    ): MediaFormat? {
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
        return vFormat
    }

    /**
     * Starts the H.264 encoder for this size, asking for the best quality the chip offers
     * (High profile, variable bitrate, no B-frames) and quietly falling back to plainer settings if the chip refuses.
     * Same settings as the still cover presets use in VideoRenderer.
     */
    private fun openEncoder(w: Int, h: Int, fps: Int): MediaCodec {
        val mime = AVC
        val e = MediaCodec.createEncoderByType(mime)
        var ok = false
        try {
            val caps = e.codecInfo.getCapabilitiesForType(mime)
            val vc = caps.videoCapabilities
            var bitrate = (w.toDouble() * h * BITS_PER_PIXEL).toLong()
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
            val attempts = listOf(Pair(true, true), Pair(false, true), Pair(false, false))
            var last: Throwable? = null
            for ((useHigh, useVbr) in attempts) {
                if (useHigh && highLevel < 0) continue
                if (useVbr && !vbrOk) continue
                try {
                    val fmt = MediaFormat.createVideoFormat(mime, w, h)
                    fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate.toInt())
                    fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, GOP_SECONDS)
                    fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    fmt.setInteger(MediaFormat.KEY_PRIORITY, 1) // 1 = "not real-time": the chip may work at full speed
                    fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) // frames stay in order, so the piece can be copied safely
                    if (useVbr) fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    if (useHigh) {
                        fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                        fmt.setInteger(MediaFormat.KEY_LEVEL, highLevel)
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

    // ---- copied unchanged from VideoRenderer.kt (kept private there, so they are repeated here) ----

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
