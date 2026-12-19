package com.songvideo.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// Compilation maker: audio converter. Used ONLY when the chosen songs cannot be joined as they are
// (different types, sample rates or channel counts, or a type an MP4 cannot hold like FLAC / WAV / OGG).
// The owner decided that any song must work in a compilation, so here the audio IS changed:
//  1. every song is decoded (MediaCodec),
//  2. made stereo (mono is doubled, more than 2 channels: the first two are used),
//  3. resampled to ONE common rate with a windowed-sinc polyphase resampler (exact length, no drift),
//  4. all songs are encoded one after the other into ONE AAC-LC track (256 kbps) in a temp .m4a file.
// The renderer then copies that AAC track into the video. Song start times come from the exact
// number of converted frames, so the list timestamps stay exact.
// When the songs CAN be joined untouched, this file is not used at all (CompilationRenderer.canCopy).
// ------------------------------------------------------------------------------------------------
object CompAudioConverter {
    private const val BITRATE = 256_000
    private const val ZC = 10                 // zero crossings on each side of the resampler's kernel
    private val AAC_RATES = intArrayOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000)

    /** The one sample rate for the converted audio: the most common rate among the songs (AAC can do up to 48000). */
    fun targetRate(rates: List<Int>): Int {
        var best = 48000
        var bestCount = 0
        for (r in AAC_RATES) {
            var c = 0
            for (x in rates) if (x == r) c++
            if (c > bestCount || (c == bestCount && c > 0 && r > best)) {
                best = r
                bestCount = c
            }
        }
        return best
    }

    /**
     * Converts all songs into one AAC file ([outFile]). Returns the start time of every song in microseconds
     * (n + 1 numbers: the last one is the total length). [onProgress] gets (song index, 0..1 inside that song).
     */
    fun convert(
        ctx: Context, uris: List<Uri>, titles: List<String>, durationsUs: List<Long>, rate: Int, outFile: File,
        onProgress: (Int, Float) -> Unit
    ): LongArray {
        val n = uris.size
        val startsUs = LongArray(n + 1)
        val sink = AacSink(outFile, rate)
        try {
            for (i in 0 until n) {
                try {
                    decodeSong(ctx, uris[i], durationsUs[i], rate, sink) { fr -> onProgress(i, fr) }
                } catch (t: Throwable) {
                    throw IllegalStateException("Song ${i + 1} (${titles[i]}) could not be converted: ${t.message ?: t.javaClass.simpleName}")
                }
                startsUs[i + 1] = sink.frames * 1_000_000L / rate
            }
            sink.finish()
        } finally {
            sink.close()
        }
        return startsUs
    }

    // ---------------------------------------------------------------------------------------- decoding

    private fun decodeSong(ctx: Context, uri: Uri, durationUs: Long, rate: Int, sink: AacSink, progress: (Float) -> Unit) {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var idx = -1
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) { idx = i; break }
            }
            require(idx >= 0) { "No audio track found in this file" }
            val fmt = ex.getTrackFormat(idx)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: throw IllegalStateException("Unknown audio type")
            ex.selectTrack(idx)
            val d = MediaCodec.createDecoderByType(mime)
            dec = d
            d.configure(fmt, null, null, 0)
            d.start()

            val pipe = Pipe(rate, sink)
            val firstRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val firstCh = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            pipe.setFormat(firstRate, firstCh, false)
            val frames0 = sink.frames

            val bi = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var lastIn = 0L
            var fed = 0
            var idle = 0
            while (!outputDone) {
                if (!inputDone) {
                    val ii = d.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = d.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) {
                            d.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val t = ex.sampleTime
                            d.queueInputBuffer(ii, 0, sz, t, 0)
                            if (t > lastIn) lastIn = t
                            fed++
                            if (fed % 64 == 0 && durationUs > 0) progress((lastIn.toFloat() / durationUs).coerceIn(0f, 1f))
                            ex.advance()
                        }
                    }
                }
                var gotOutput = false
                while (true) {
                    val oi = d.dequeueOutputBuffer(bi, if (inputDone) 10_000L else 0L)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = d.outputFormat
                        val sr = if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) of.getInteger(MediaFormat.KEY_SAMPLE_RATE) else pipe.inRate
                        val ch = if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else pipe.inCh
                        val enc = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        if (enc != AudioFormat.ENCODING_PCM_16BIT && enc != AudioFormat.ENCODING_PCM_FLOAT) {
                            throw IllegalStateException("this phone's decoder gives an audio format the converter cannot read")
                        }
                        pipe.setFormat(sr, ch, enc == AudioFormat.ENCODING_PCM_FLOAT)
                        continue
                    }
                    if (oi < 0) continue
                    gotOutput = true
                    val ob = d.getOutputBuffer(oi)
                    // negative time = the silent priming block some m4a files start with: decoded (the decoder needs it) but not used
                    if (ob != null && bi.size > 0 && bi.presentationTimeUs >= 0) {
                        ob.position(bi.offset)
                        ob.limit(bi.offset + bi.size)
                        pipe.pcm(ob, bi.size)
                    }
                    d.releaseOutputBuffer(oi, false)
                    if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { outputDone = true; break }
                }
                if (inputDone && !gotOutput) {
                    idle++
                    if (idle > 3000) throw IllegalStateException("the decoder stopped responding")
                } else {
                    idle = 0
                }
            }
            pipe.finishSong()
            progress(1f)
            if (sink.frames == frames0) throw IllegalStateException("no sound could be read from it")
        } finally {
            try { dec?.stop() } catch (_: Throwable) {}
            try { dec?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Takes the decoder's raw sound of ONE song (any rate, mono / stereo / more, 16 bit or float),
     * makes it stereo, resamples it to the common rate if needed and hands it to the AAC encoder.
     */
    private class Pipe(private val rate: Int, private val sink: AacSink) {
        var inRate = 0
        var inCh = 2
        private var floatPcm = false
        private var rl: Resampler? = null
        private var rr: Resampler? = null
        private var l = FloatArray(8192)
        private var r = FloatArray(8192)
        private var rawS = ShortArray(16384)
        private var rawF = FloatArray(16384)
        private var pk = ShortArray(16384)

        fun setFormat(sr: Int, ch: Int, flt: Boolean) {
            if (sr != inRate) {
                flushResampler()
                inRate = sr
            }
            inCh = max(1, ch)
            floatPcm = flt
        }

        /** [buf] is positioned on [size] bytes of raw sound. */
        fun pcm(buf: ByteBuffer, size: Int) {
            val bytesPer = if (floatPcm) 4 else 2
            val frames = size / (bytesPer * inCh)
            if (frames <= 0) return
            if (l.size < frames) {
                l = FloatArray(frames)
                r = FloatArray(frames)
            }
            val count = frames * inCh
            buf.order(ByteOrder.nativeOrder())
            if (floatPcm) {
                if (rawF.size < count) rawF = FloatArray(count)
                buf.asFloatBuffer().get(rawF, 0, count)
                for (i in 0 until frames) {
                    l[i] = rawF[i * inCh]
                    r[i] = if (inCh > 1) rawF[i * inCh + 1] else l[i]
                }
            } else {
                if (rawS.size < count) rawS = ShortArray(count)
                buf.asShortBuffer().get(rawS, 0, count)
                for (i in 0 until frames) {
                    l[i] = rawS[i * inCh] / 32768f
                    r[i] = if (inCh > 1) rawS[i * inCh + 1] / 32768f else l[i]
                }
            }
            if (inRate == rate) {
                if (pk.size < frames * 2) pk = ShortArray(frames * 2)
                for (i in 0 until frames) {
                    pk[2 * i] = toShort(l[i])
                    pk[2 * i + 1] = toShort(r[i])
                }
                sink.write(pk, frames)
            } else {
                if (rl == null) {
                    rl = Resampler(inRate, rate)
                    rr = Resampler(inRate, rate)
                }
                rl!!.push(l, frames)
                rr!!.push(r, frames)
                emit()
            }
        }

        fun finishSong() {
            flushResampler()
        }

        private fun flushResampler() {
            val a = rl
            val b = rr
            if (a != null && b != null) {
                a.finish()
                b.finish()
                emit()
            }
            rl = null
            rr = null
        }

        /** Sends what the two resamplers have produced (left and right) to the encoder as interleaved stereo. */
        private fun emit() {
            val a = rl ?: return
            val b = rr ?: return
            val cnt = min(a.outLen, b.outLen)
            if (cnt > 0) {
                if (pk.size < cnt * 2) pk = ShortArray(cnt * 2)
                for (i in 0 until cnt) {
                    pk[2 * i] = toShort(a.out[i])
                    pk[2 * i + 1] = toShort(b.out[i])
                }
                sink.write(pk, cnt)
            }
            a.outLen = 0
            b.outLen = 0
        }

        private fun toShort(x: Float): Short {
            val v = Math.round(x * 32768f)
            return (if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort()
        }
    }

    // ---------------------------------------------------------------------------------------- resampler

    /**
     * Windowed-sinc polyphase resampler for ONE channel, fed in pieces. Output position m sits at the exact input
     * position m * src / dst (whole numbers only, so there is no drift on long songs). The kernel is cut at 97% of the
     * lower of the two Nyquist rates, so going down in rate does not alias. Output length is exactly ceil(input * dst / src).
     */
    private class Resampler(src: Int, dst: Int) {
        private val s: Int
        private val d: Int
        private val half: Int
        private val taps: Int
        private val coef: Array<FloatArray>
        private var buf: FloatArray
        private var len: Int
        private var base: Long        // input index of buf[0]
        private var m = 0L            // next output index
        private var inTotal = 0L
        var out = FloatArray(16384)
        var outLen = 0

        init {
            var a = src
            var b = dst
            while (b != 0) {
                val t = a % b
                a = b
                b = t
            }
            s = src / a
            d = dst / a
            val scale = max(1.0, src.toDouble() / dst)
            half = ceil(ZC * scale).toInt()
            taps = 2 * half
            val hf = half
            val tp = taps
            val dd = d
            coef = Array(dd) { ph ->
                val frac = ph.toDouble() / dd
                val k = DoubleArray(tp)
                var sum = 0.0
                for (t in 0 until tp) {
                    val x = (1 - hf + t) - frac
                    val u = 0.97 * x / scale
                    val sinc = if (abs(u) < 1e-12) 1.0 else sin(PI * u) / (PI * u)
                    val w = x / hf
                    val win = if (abs(w) >= 1.0) 0.0
                    else 0.35875 + 0.48829 * cos(PI * w) + 0.14128 * cos(2 * PI * w) + 0.01168 * cos(3 * PI * w)
                    k[t] = sinc * win
                    sum += k[t]
                }
                FloatArray(tp) { (k[it] / sum).toFloat() }
            }
            buf = FloatArray(half + 16384)   // starts with `half` zeros = the silence before the first sample
            len = half
            base = -half.toLong()
        }

        fun push(x: FloatArray, n: Int) {
            ensure(len + n)
            System.arraycopy(x, 0, buf, len, n)
            len += n
            inTotal += n
            produce(false)
        }

        /** The song is over: add silence after the last sample and produce the tail. */
        fun finish() {
            ensure(len + half)
            java.util.Arrays.fill(buf, len, len + half, 0f)
            len += half
            produce(true)
        }

        private fun ensure(need: Int) {
            if (need > buf.size) {
                val nb = FloatArray(max(buf.size * 2, need))
                System.arraycopy(buf, 0, nb, 0, len)
                buf = nb
            }
        }

        private fun produce(last: Boolean) {
            val total = inTotal * d
            while (true) {
                val num = m * s
                if (last && num >= total) break
                val ip = num / d
                if (ip + half >= base + len) break
                val off = (ip - half + 1 - base).toInt()
                val c = coef[(num % d).toInt()]
                var acc = 0f
                for (t in 0 until taps) acc += c[t] * buf[off + t]
                if (outLen == out.size) out = out.copyOf(out.size * 2)
                out[outLen++] = acc
                m++
                // throw away input nobody needs any more (in big steps, so it is cheap)
                val drop = (m * s) / d - half + 1 - base
                if (drop > 16384) {
                    val dr = drop.toInt()
                    System.arraycopy(buf, dr, buf, 0, len - dr)
                    len -= dr
                    base += dr
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------- AAC output

    /** Encodes interleaved 16 bit stereo into one AAC-LC track inside a temp .m4a file. */
    private class AacSink(file: File, private val rate: Int) {
        private val mux: MediaMuxer
        private val enc: MediaCodec
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var muxStarted = false
        var frames = 0L
            private set

        init {
            if (file.exists()) file.delete()
            mux = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                e.start()
            } catch (t: Throwable) {
                try { e.release() } catch (_: Throwable) {}
                try { mux.release() } catch (_: Throwable) {}
                throw t
            }
            enc = e
        }

        /** [nFrames] stereo frames from [pcm] (left, right, left, right ...). */
        fun write(pcm: ShortArray, nFrames: Int) {
            var done = 0
            while (done < nFrames) {
                val ii = nextInput()
                val buf = enc.getInputBuffer(ii)!!
                buf.clear()
                buf.order(ByteOrder.nativeOrder())
                val take = min(buf.capacity() / 4, nFrames - done)
                buf.asShortBuffer().put(pcm, done * 2, take * 2)
                enc.queueInputBuffer(ii, 0, take * 4, frames * 1_000_000L / rate, 0)
                frames += take
                done += take
                drain(0L)
            }
        }

        fun finish() {
            val ii = nextInput()
            enc.queueInputBuffer(ii, 0, 0, frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var guard = 0
            while (!drain(10_000L)) {
                guard++
                if (guard > 3000) throw IllegalStateException("the audio encoder stopped responding")
            }
        }

        fun close() {
            try { enc.stop() } catch (_: Throwable) {}
            try { enc.release() } catch (_: Throwable) {}
            try { if (muxStarted) mux.stop() } catch (_: Throwable) {}
            try { mux.release() } catch (_: Throwable) {}
        }

        private fun nextInput(): Int {
            var guard = 0
            while (true) {
                val ii = enc.dequeueInputBuffer(10_000)
                if (ii >= 0) return ii
                drain(0L)
                guard++
                if (guard > 2000) throw IllegalStateException("the audio encoder stopped responding")
            }
        }

        /** Moves finished AAC blocks into the file. Returns true once the encoder says the stream has ended. */
        private fun drain(timeoutUs: Long): Boolean {
            while (true) {
                val oi = enc.dequeueOutputBuffer(info, timeoutUs)
                if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) return false
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxStarted) {
                        track = mux.addTrack(enc.outputFormat)
                        mux.start()
                        muxStarted = true
                    }
                    continue
                }
                if (oi < 0) continue
                val ob = enc.getOutputBuffer(oi)
                if (ob != null && muxStarted && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    mux.writeSampleData(track, ob, info)
                }
                enc.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }
    }
}
