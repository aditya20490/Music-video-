package com.songvideo.app

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** What VideoRenderer needs from a muxer. Same names as Android's MediaMuxer, so the renderer code barely changes. */
interface OutMux {
    fun addTrack(format: MediaFormat): Int
    fun start()
    fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo)
    fun stop()
    fun release()
}

/** Android's own muxer. Used for AAC songs. */
class AndroidMux(file: File) : OutMux {
    private val m = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    override fun addTrack(format: MediaFormat) = m.addTrack(format)
    override fun start() = m.start()
    override fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) =
        m.writeSampleData(track, buf, info)
    override fun stop() = m.stop()
    override fun release() = m.release()
}

/**
 * A small MP4 writer for the one thing Android's MediaMuxer refuses: MP3 audio.
 * The MP3 frames are copied in exactly as they are (not decoded, not re-encoded).
 * Layout: ftyp, then mdat (all samples, in the order they arrive), then moov (the index) at the end.
 * Tracks: one H.264 or H.265 video track (from the encoder) and one MP3 audio track.
 */
class Mp4Writer(private val file: File) : OutMux {

    private class IntList {
        var a = IntArray(1024)
        var n = 0
        fun add(v: Int) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
    }

    private class LongList {
        var a = LongArray(1024)
        var n = 0
        fun add(v: Long) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
    }

    private class Track(val video: Boolean, val format: MediaFormat) {
        val sizes = IntList()
        val offsets = LongList()
        val ptsUs = LongList()   // video only
        val durs = IntList()     // audio only: samples per frame
        val syncs = IntList()    // video only: 1-based sample numbers of key frames
    }

    private val tracks = ArrayList<Track>()
    private var out: BufferedOutputStream? = null
    private var pos = 0L
    private var mdatPos = 0L
    private var started = false
    private var stopped = false
    private var scratch = ByteArray(1 shl 16)
    private var conv = ByteArray(1 shl 16)

    override fun addTrack(format: MediaFormat): Int {
        check(!started) { "Tracks must be added before start()" }
        val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
        val video = mime == "video/avc" || mime == "video/hevc"
        require(video || mime == "audio/mpeg") { "Mp4Writer cannot store $mime" }
        tracks.add(Track(video, format))
        return tracks.size - 1
    }

    override fun start() {
        if (file.exists()) file.delete()
        val o = BufferedOutputStream(FileOutputStream(file), 1 shl 20)
        out = o
        val ftyp = Box("ftyp").apply {
            str("isom"); u32(512)
            str("isom"); str("iso2"); str("avc1"); str("mp41")
        }.build()
        o.write(ftyp)
        pos = ftyp.size.toLong()
        mdatPos = pos
        // mdat header: size is filled in at the end
        o.write(byteArrayOf(0, 0, 0, 0, 'm'.code.toByte(), 'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte()))
        pos += 8
        started = true
    }

    override fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        check(started) { "start() was not called" }
        if (info.size <= 0) return
        val t = tracks[track]
        if (scratch.size < info.size) scratch = ByteArray(info.size + info.size / 2)
        val d = buf.duplicate()
        d.limit(info.offset + info.size)
        d.position(info.offset)
        d.get(scratch, 0, info.size)
        val o = out!!
        if (t.video) {
            val n = toLengthPrefixed(scratch, info.size)
            t.sizes.add(n)
            t.offsets.add(pos)
            t.ptsUs.add(info.presentationTimeUs)
            if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) t.syncs.add(t.sizes.n)
            o.write(conv, 0, n)
            pos += n
        } else {
            t.sizes.add(info.size)
            t.offsets.add(pos)
            t.durs.add(mp3SamplesPerFrame(scratch, info.size, t.format))
            o.write(scratch, 0, info.size)
            pos += info.size
        }
        if (pos > 0xFFFF0000L) throw IllegalStateException("The video got too big for this writer (4 GB)")
    }

    override fun stop() {
        if (stopped) return
        stopped = true
        val o = out ?: return
        o.write(moov())
        o.flush()
        o.close()
        out = null
        RandomAccessFile(file, "rw").use { f ->
            f.seek(mdatPos)
            val size = pos - mdatPos
            f.write(
                byteArrayOf(
                    (size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()
                )
            )
        }
    }

    override fun release() {
        try {
            out?.close()
        } catch (_: Throwable) {
        }
        out = null
    }

    // ------------------------------------------------------------------ sample conversion

    /** Video from the encoder has start codes (00 00 01) between NAL units. MP4 wants a 4-byte length instead. */
    private fun toLengthPrefixed(d: ByteArray, n: Int): Int {
        val cap = n + n / 3 + 16
        if (conv.size < cap) conv = ByteArray(cap)
        var w = 0
        var i = 0
        var cur = -1
        while (i + 2 < n) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) {
                if (cur >= 0) {
                    var e = i
                    if (e > cur && d[e - 1].toInt() == 0) e--
                    w = putNal(d, cur, e, w)
                }
                cur = i + 3
                i += 3
            } else {
                i++
            }
        }
        if (cur < 0) throw IllegalStateException("Unexpected video data from the encoder")
        if (cur < n) w = putNal(d, cur, n, w)
        return w
    }

    private fun putNal(d: ByteArray, s: Int, e: Int, w0: Int): Int {
        var w = w0
        val len = e - s
        if (len <= 0) return w
        conv[w++] = (len shr 24).toByte()
        conv[w++] = (len shr 16).toByte()
        conv[w++] = (len shr 8).toByte()
        conv[w++] = len.toByte()
        System.arraycopy(d, s, conv, w, len)
        return w + len
    }

    /** Splits start-code data (the encoder's SPS / PPS) into separate NAL units. */
    private fun splitNals(d: ByteArray): List<ByteArray> {
        val res = ArrayList<ByteArray>()
        val n = d.size
        var i = 0
        var cur = -1
        while (i + 2 < n) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) {
                if (cur >= 0) {
                    var e = i
                    if (e > cur && d[e - 1].toInt() == 0) e--
                    if (e > cur) res.add(d.copyOfRange(cur, e))
                }
                cur = i + 3
                i += 3
            } else {
                i++
            }
        }
        if (cur in 0 until n) res.add(d.copyOfRange(cur, n))
        return res
    }

    /** Removes the "00 00 03" protection bytes from the start of a NAL unit, so header fields can be read bit-exact. */
    private fun unescape(d: ByteArray, from: Int, max: Int): ByteArray {
        val o = ByteArray(max)
        var n = 0
        var zeros = 0
        var i = from
        while (i < d.size && n < max) {
            val b = d[i].toInt() and 255
            if (zeros >= 2 && b == 3) { zeros = 0; i++; continue }
            o[n++] = b.toByte()
            zeros = if (b == 0) zeros + 1 else 0
            i++
        }
        return o
    }

    /** The "hvcC" box (H.265 decoder setup). Profile, level and flags are copied from the SPS; 4:2:0, 8 bit is assumed (that is what we ask the encoder for). */
    private fun hvcC(vps: ByteArray, sps: ByteArray, pps: ByteArray): Box {
        val r = unescape(sps, 2, 16)               // skip the 2-byte NAL header
        val nested = r[0].toInt() and 1             // sps_temporal_id_nesting_flag
        return Box("hvcC").apply {
            u8(1)                                     // version
            u8(r[1].toInt() and 255)                  // profile space, tier, profile
            bytes(r.copyOfRange(2, 6))                // profile compatibility flags
            bytes(r.copyOfRange(6, 12))               // constraint flags
            u8(r[12].toInt() and 255)                 // level
            u16(0xF000)                               // min spatial segmentation: unknown
            u8(0xFC)                                  // parallelism: unknown
            u8(0xFD)                                  // 4:2:0
            u8(0xF8)                                  // luma 8 bit
            u8(0xF8)                                  // chroma 8 bit
            u16(0)                                    // average frame rate: unknown
            u8((1 shl 3) or (nested shl 2) or 3)      // 1 temporal layer, 4-byte NAL lengths
            u8(3)                                     // three parameter-set arrays
            u8(0x80 or 32); u16(1); u16(vps.size); bytes(vps)
            u8(0x80 or 33); u16(1); u16(sps.size); bytes(sps)
            u8(0x80 or 34); u16(1); u16(pps.size); bytes(pps)
        }
    }

    /** One MP3 frame = 1152 samples (MPEG-1) or 576 (MPEG-2). Read from the frame header itself. */
    private fun mp3SamplesPerFrame(d: ByteArray, n: Int, f: MediaFormat): Int {
        if (n >= 4 && (d[0].toInt() and 0xFF) == 0xFF && (d[1].toInt() and 0xE0) == 0xE0) {
            val version = (d[1].toInt() shr 3) and 3   // 3 = MPEG-1, 2 = MPEG-2, 0 = MPEG-2.5
            val layer = (d[1].toInt() shr 1) and 3     // 1 = Layer III
            if (layer == 1) return if (version == 3) 1152 else 576
        }
        val sr = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
        return if (sr >= 32000) 1152 else 576
    }

    // ------------------------------------------------------------------ the index (moov)

    private class Box(val type: String) {
        private val o = ByteArrayOutputStream()
        fun u8(v: Int) = o.write(v and 255)
        fun u16(v: Int) {
            o.write((v shr 8) and 255)
            o.write(v and 255)
        }
        fun u32(v: Long) {
            u16(((v shr 16) and 0xFFFF).toInt())
            u16((v and 0xFFFF).toInt())
        }
        fun str(s: String) = o.write(s.toByteArray(Charsets.ISO_8859_1))
        fun bytes(b: ByteArray) = o.write(b, 0, b.size)
        fun zeros(n: Int) {
            for (k in 0 until n) o.write(0)
        }
        fun add(c: Box) = bytes(c.build())
        fun matrix() {
            u32(0x00010000); u32(0); u32(0)
            u32(0); u32(0x00010000); u32(0)
            u32(0); u32(0); u32(0x40000000)
        }
        fun build(): ByteArray {
            val body = o.toByteArray()
            val r = ByteArray(8 + body.size)
            val size = r.size
            r[0] = (size shr 24).toByte(); r[1] = (size shr 16).toByte(); r[2] = (size shr 8).toByte(); r[3] = size.toByte()
            for (k in 0 until 4) r[4 + k] = type[k].code.toByte()
            System.arraycopy(body, 0, r, 8, body.size)
            return r
        }
    }

    private fun moov(): ByteArray {
        val now = System.currentTimeMillis() / 1000 + 2082844800L
        val movieTs = 1000L
        var movieDur = 0L
        val traks = ArrayList<Box>()
        for ((idx, t) in tracks.withIndex()) {
            val tr = if (t.video) videoTrak(t, idx + 1, now, movieTs) else audioTrak(t, idx + 1, now, movieTs)
            traks.add(tr.first)
            if (tr.second > movieDur) movieDur = tr.second
        }
        val mvhd = Box("mvhd").apply {
            u32(0); u32(now); u32(now); u32(movieTs); u32(movieDur)
            u32(0x00010000); u16(0x0100); u16(0); u32(0); u32(0)
            matrix()
            zeros(24)
            u32((tracks.size + 1).toLong())
        }
        val moov = Box("moov")
        moov.add(mvhd)
        for (t in traks) moov.add(t)
        return moov.build()
    }

    /** Returns the trak box and its length in movie time (ms). */
    private fun videoTrak(t: Track, id: Int, now: Long, movieTs: Long): Pair<Box, Long> {
        val w = t.format.getInteger(MediaFormat.KEY_WIDTH)
        val h = t.format.getInteger(MediaFormat.KEY_HEIGHT)
        val ts = 90000L

        // time stamps in 1/90000 s, strictly increasing
        val n = t.sizes.n
        val ticks = LongArray(n)
        var prev = -1L
        for (i in 0 until n) {
            var v = (t.ptsUs.a[i] * ts + 500_000L) / 1_000_000L
            if (v <= prev) v = prev + 1
            ticks[i] = v
            prev = v
        }
        val durs = LongArray(n)
        for (i in 0 until n - 1) durs[i] = ticks[i + 1] - ticks[i]
        if (n >= 2) durs[n - 1] = durs[n - 2] else if (n == 1) durs[0] = ts / 30
        var total = 0L
        for (i in 0 until n) total += durs[i]
        val movieDur = total * movieTs / ts

        val hevc = t.format.getString(MediaFormat.KEY_MIME) == "video/hevc"

        // Parameter sets from the encoder's output format (H.264: SPS + PPS, H.265: VPS + SPS + PPS)
        var vps: ByteArray? = null
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        for (key in arrayOf("csd-0", "csd-1", "csd-2")) {
            val bb = t.format.getByteBuffer(key) ?: continue
            val raw = ByteArray(bb.remaining())
            bb.duplicate().get(raw)
            for (nal in splitNals(raw)) {
                if (nal.isEmpty()) continue
                if (hevc) {
                    val type = (nal[0].toInt() shr 1) and 63
                    if (type == 32 && vps == null) vps = nal
                    if (type == 33 && sps == null) sps = nal
                    if (type == 34 && pps == null) pps = nal
                } else {
                    val type = nal[0].toInt() and 31
                    if (type == 7 && sps == null) sps = nal
                    if (type == 8 && pps == null) pps = nal
                }
            }
        }
        val spsB = sps ?: throw IllegalStateException("The video encoder gave no SPS")
        val ppsB = pps ?: throw IllegalStateException("The video encoder gave no PPS")

        val config: Box = if (hevc) {
            hvcC(vps ?: throw IllegalStateException("The video encoder gave no VPS"), spsB, ppsB)
        } else {
            Box("avcC").apply {
                u8(1); u8(spsB[1].toInt() and 255); u8(spsB[2].toInt() and 255); u8(spsB[3].toInt() and 255)
                u8(0xFF)      // 4-byte NAL lengths
                u8(0xE1)      // one SPS
                u16(spsB.size); bytes(spsB)
                u8(1)         // one PPS
                u16(ppsB.size); bytes(ppsB)
                val profile = spsB[1].toInt() and 255
                if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 ||
                    profile == 83 || profile == 86 || profile == 118 || profile == 128 || profile == 138 ||
                    profile == 139 || profile == 134
                ) {
                    u8(0xFD); u8(0xF8); u8(0xF8); u8(0) // 4:2:0, 8 bit, no extra SPS
                }
            }
        }
        val colr = Box("colr").apply {
            str("nclx"); u16(1); u16(1); u16(1); u8(0) // BT.709, limited range
        }
        val avc1 = Box(if (hevc) "hvc1" else "avc1").apply {
            zeros(6); u16(1)
            u16(0); u16(0); zeros(12)
            u16(w); u16(h)
            u32(0x00480000); u32(0x00480000)
            u32(0); u16(1)
            zeros(32)
            u16(0x0018); u16(0xFFFF)
            add(config); add(colr)
        }

        val stts = Box("stts").apply {
            // runs of equal durations
            val runs = ArrayList<LongArray>()
            for (i in 0 until n) {
                if (runs.isNotEmpty() && runs[runs.size - 1][1] == durs[i]) runs[runs.size - 1][0]++
                else runs.add(longArrayOf(1, durs[i]))
            }
            u32(0); u32(runs.size.toLong())
            for (r in runs) { u32(r[0]); u32(r[1]) }
        }
        val stss = Box("stss").apply {
            u32(0); u32(t.syncs.n.toLong())
            for (i in 0 until t.syncs.n) u32(t.syncs.a[i].toLong())
        }

        val stbl = Box("stbl")
        stbl.add(Box("stsd").apply { u32(0); u32(1); add(avc1) })
        stbl.add(stts)
        stbl.add(stss)
        stbl.add(stscOnePerChunk())
        stbl.add(stsz(t))
        stbl.add(stco(t))

        val minf = Box("minf")
        minf.add(Box("vmhd").apply { u32(1); u16(0); zeros(6) })
        minf.add(dinf())
        minf.add(stbl)

        val mdia = Box("mdia")
        mdia.add(mdhd(now, ts, total))
        mdia.add(hdlr("vide", "VideoHandler"))
        mdia.add(minf)

        val trak = Box("trak")
        trak.add(tkhd(id, now, movieDur, 0, w, h))
        trak.add(mdia)
        return Pair(trak, movieDur)
    }

    private fun audioTrak(t: Track, id: Int, now: Long, movieTs: Long): Pair<Box, Long> {
        val sr = if (t.format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) t.format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
        val ch = if (t.format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) t.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        val br = if (t.format.containsKey(MediaFormat.KEY_BIT_RATE)) t.format.getInteger(MediaFormat.KEY_BIT_RATE) else 0
        val n = t.sizes.n
        var total = 0L
        for (i in 0 until n) total += t.durs.a[i]
        val movieDur = total * movieTs / sr

        // esds: object type 0x6B = MPEG-1 audio (MP3), 0x69 = MPEG-2 audio (MP3 at 24 / 22.05 / 16 kHz)
        val oti = if (sr >= 32000) 0x6B else 0x69
        val esds = Box("esds").apply {
            u32(0)
            u8(0x03); u8(21)          // ES descriptor
            u16(id); u8(0)
            u8(0x04); u8(13)          // decoder config descriptor
            u8(oti); u8(0x15)         // audio stream
            u8(0); u16(0)             // buffer size
            u32(br.toLong()); u32(br.toLong())
            u8(0x06); u8(1); u8(0x02) // SL config
        }
        val mp4a = Box("mp4a").apply {
            zeros(6); u16(1)
            u16(0); u16(0); u32(0)
            u16(ch); u16(16); u16(0); u16(0)
            u32(sr.toLong() shl 16)
            add(esds)
        }
        val stts = Box("stts").apply {
            val runs = ArrayList<LongArray>()
            for (i in 0 until n) {
                val d = t.durs.a[i].toLong()
                if (runs.isNotEmpty() && runs[runs.size - 1][1] == d) runs[runs.size - 1][0]++
                else runs.add(longArrayOf(1, d))
            }
            u32(0); u32(runs.size.toLong())
            for (r in runs) { u32(r[0]); u32(r[1]) }
        }

        val stbl = Box("stbl")
        stbl.add(Box("stsd").apply { u32(0); u32(1); add(mp4a) })
        stbl.add(stts)
        stbl.add(stscOnePerChunk())
        stbl.add(stsz(t))
        stbl.add(stco(t))

        val minf = Box("minf")
        minf.add(Box("smhd").apply { u32(0); u16(0); u16(0) })
        minf.add(dinf())
        minf.add(stbl)

        val mdia = Box("mdia")
        mdia.add(mdhd(now, sr.toLong(), total))
        mdia.add(hdlr("soun", "SoundHandler"))
        mdia.add(minf)

        val trak = Box("trak")
        trak.add(tkhd(id, now, movieDur, 0x0100, 0, 0))
        trak.add(mdia)
        return Pair(trak, movieDur)
    }

    private fun tkhd(id: Int, now: Long, dur: Long, volume: Int, w: Int, h: Int) = Box("tkhd").apply {
        u32(3); u32(now); u32(now); u32(id.toLong()); u32(0); u32(dur)
        u32(0); u32(0)
        u16(0); u16(0); u16(volume); u16(0)
        matrix()
        u32(w.toLong() shl 16); u32(h.toLong() shl 16)
    }

    private fun mdhd(now: Long, ts: Long, dur: Long) = Box("mdhd").apply {
        u32(0); u32(now); u32(now); u32(ts); u32(dur)
        u16(0x55C4); u16(0)
    }

    private fun hdlr(kind: String, label: String) = Box("hdlr").apply {
        u32(0); u32(0); str(kind); u32(0); u32(0); u32(0)
        str(label); u8(0)
    }

    private fun dinf() = Box("dinf").apply {
        add(Box("dref").apply {
            u32(0); u32(1)
            add(Box("url ").apply { u32(1) })
        })
    }

    private fun stscOnePerChunk() = Box("stsc").apply {
        u32(0); u32(1)
        u32(1); u32(1); u32(1)
    }

    private fun stsz(t: Track) = Box("stsz").apply {
        u32(0); u32(0); u32(t.sizes.n.toLong())
        for (i in 0 until t.sizes.n) u32(t.sizes.a[i].toLong())
    }

    private fun stco(t: Track) = Box("stco").apply {
        u32(0); u32(t.offsets.n.toLong())
        for (i in 0 until t.offsets.n) u32(t.offsets.a[i])
    }
}
