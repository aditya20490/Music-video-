package com.songvideo.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.*

/** Per-frame spectrum bars (0..1) and VU levels (dB, 0 = scale centre). */
class Analysis(
    val fps: Int,
    val frames: Int,
    val bars: FloatArray,
    val vuL: FloatArray,
    val vuR: FloatArray
) {
    fun bar(frame: Int, i: Int): Float = bars[frame.coerceIn(0, frames - 1) * NBARS + i]
    fun vl(frame: Int): Float = vuL[frame.coerceIn(0, frames - 1)]
    fun vr(frame: Int): Float = vuR[frame.coerceIn(0, frames - 1)]

    companion object {
        const val NBARS = 96

        fun flat(frames: Int, fps: Int) = Analysis(
            fps, frames, FloatArray(frames * NBARS),
            FloatArray(frames) { -30f }, FloatArray(frames) { -30f }
        )

        /** Fake bars, used only for the preview picture inside the app. */
        fun demo(): Analysis {
            val bars = FloatArray(NBARS) { i ->
                val hump = exp(-((i - 20.0) / 26.0).pow(2)).toFloat()
                val rip = 0.55f + 0.45f * abs(sin(i * 0.7f + 1f))
                (0.1f + 0.8f * hump * rip).coerceIn(0.04f, 0.92f)
            }
            return Analysis(30, 1, bars, floatArrayOf(-4f), floatArrayOf(-5f))
        }
    }
}

class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { (-sin(2.0 * PI * it / n)).toFloat() }
    private val rev = IntArray(n)

    init {
        var bits = 0
        while ((1 shl bits) < n) bits++
        for (i in 0 until n) {
            var x = i
            var r = 0
            for (b in 0 until bits) { r = (r shl 1) or (x and 1); x = x shr 1 }
            rev[i] = r
        }
    }

    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val tr = re[j + half] * wr - im[j + half] * wi
                    val ti = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - tr
                    im[j + half] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}

/**
 * Decodes the song ONLY to measure it (spectrum bars + VU needles).
 * The audio that goes into the video is copied separately, untouched.
 */
object AudioAnalyzer {
    private const val N = 2048
    private const val VU_OFFSET = 12.0 // a typical loud song (about -12 dBFS RMS) lands on the 0 mark

    fun analyze(ctx: Context, uri: Uri, fps: Int, frames: Int, onProgress: (Int) -> Unit): Analysis {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var ti = -1
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("audio/")) { ti = i; break }
            }
            require(ti >= 0) { "No audio track" }
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val d = MediaCodec.createDecoderByType(mime)
            dec = d

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var mono = ShortArray((rate.toLong() * (frames / fps + 2)).toInt().coerceAtLeast(1024))
            var n = 0
            val sumL = DoubleArray(frames)
            val sumR = DoubleArray(frames)
            val cnt = IntArray(frames)

            fun push(l: Float, r: Float) {
                if (n >= mono.size) mono = mono.copyOf(mono.size * 3 / 2 + 1024)
                mono[n] = (((l + r) * 0.5f) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                val f = (n.toLong() * fps / rate).toInt()
                if (f < frames) {
                    sumL[f] += (l * l).toDouble()
                    sumR[f] += (r * r).toDouble()
                    cnt[f]++
                }
                n++
            }

            d.configure(fmt, null, null, 0)
            d.start()
            val bi = MediaCodec.BufferInfo()
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var inDone = false
            var outDone = false
            var lastP = -1
            while (!outDone) {
                if (!inDone) {
                    val ii = d.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val ib = d.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) {
                            d.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            d.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = d.dequeueOutputBuffer(bi, 5_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = d.outputFormat
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi >= 0) {
                    val ob = d.getOutputBuffer(oi)!!
                    if (bi.size > 0) {
                        ob.position(bi.offset)
                        ob.limit(bi.offset + bi.size)
                        val sl = ob.slice().order(ByteOrder.nativeOrder())
                        if (isFloat) {
                            val fb = sl.asFloatBuffer()
                            val c = fb.remaining() / ch
                            for (k in 0 until c) {
                                val l = fb.get(k * ch)
                                val r = if (ch > 1) fb.get(k * ch + 1) else l
                                push(l, r)
                            }
                        } else {
                            val sb = sl.asShortBuffer()
                            val c = sb.remaining() / ch
                            for (k in 0 until c) {
                                val l = sb.get(k * ch) / 32768f
                                val r = if (ch > 1) sb.get(k * ch + 1) / 32768f else l
                                push(l, r)
                            }
                        }
                    }
                    d.releaseOutputBuffer(oi, false)
                    if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    if (durUs > 0) {
                        val p = (bi.presentationTimeUs * 60 / durUs).toInt().coerceIn(0, 60)
                        if (p != lastP) { lastP = p; onProgress(p) }
                    }
                }
            }

            // ---- VU levels: mean-square per video frame, smoothed like a real VU meter (~300 ms)
            val vuL = FloatArray(frames)
            val vuR = FloatArray(frames)
            val aV = 1.0 - exp(-1.0 / (fps * 0.065))
            var pl = 0.0
            var pr = 0.0
            for (f in 0 until frames) {
                val ml = if (cnt[f] > 0) sumL[f] / cnt[f] else 0.0
                val mr = if (cnt[f] > 0) sumR[f] / cnt[f] else 0.0
                pl += (ml - pl) * aV
                pr += (mr - pr) * aV
                vuL[f] = (10.0 * log10(pl + 1e-10) + VU_OFFSET).toFloat()
                vuR[f] = (10.0 * log10(pr + 1e-10) + VU_OFFSET).toFloat()
            }

            // ---- Spectrum: 96 log-spaced bands, 2048-point FFT centred on every video frame
            val nb = Analysis.NBARS
            val bars = FloatArray(frames * nb)
            val fft = Fft(N)
            val win = FloatArray(N) { (0.5 - 0.5 * cos(2.0 * PI * it / N)).toFloat() }
            val re = FloatArray(N)
            val im = FloatArray(N)
            val mag = FloatArray(N / 2)
            val norm = 1f / (N / 4f) // full-scale sine -> 1.0
            val rateD = rate.toDouble()
            val binHz = rateD / N
            val fLo = 45.0
            val fHi = min(16000.0, rateD * 0.46)
            val ratio = fHi / fLo
            val centers = DoubleArray(nb) { fLo * ratio.pow((it + 0.5) / nb) }
            val loB = IntArray(nb) { max(0, ceil(fLo * ratio.pow(it.toDouble() / nb) / binHz).toInt()) }
            val hiB = IntArray(nb) { min(N / 2 - 1, floor(fLo * ratio.pow((it + 1.0) / nb) / binHz).toInt()) }
            val prev = FloatArray(nb)

            for (f in 0 until frames) {
                val start = (f.toLong() * rate / fps).toInt() - N / 2
                for (i in 0 until N) {
                    val idx = start + i
                    re[i] = if (idx in 0 until n) mono[idx] / 32768f * win[i] else 0f
                    im[i] = 0f
                }
                fft.transform(re, im)
                for (k in 0 until N / 2) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k]) * norm
                for (i in 0 until nb) {
                    val pos = centers[i] / binHz
                    val i0 = pos.toInt().coerceIn(0, N / 2 - 2)
                    val fr = (pos - i0).toFloat()
                    var m = mag[i0] * (1f - fr) + mag[i0 + 1] * fr
                    for (k in loB[i]..hiB[i]) if (mag[k] > m) m = mag[k]
                    val db = 20.0 * log10(m + 1e-7) + 8.0 * i / nb
                    val v = ((db + 72.0) / 52.0).toFloat().coerceIn(0f, 1f)
                    val s = if (v > prev[i]) prev[i] + (v - prev[i]) * 0.75f else prev[i] + (v - prev[i]) * 0.22f
                    prev[i] = s
                    bars[f * nb + i] = s
                }
                if (f % 150 == 0) onProgress(60 + f * 40 / frames)
            }
            onProgress(100)
            return Analysis(fps, frames, bars, vuL, vuR)
        } finally {
            try { dec?.stop() } catch (_: Throwable) {}
            try { dec?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }
}
