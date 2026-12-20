package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private fun nxAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

private fun nxMix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun ch(x: Int, y: Int): Int = (x + (y - x) * k).roundToInt()
    return Color.argb(255, ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
}

private fun nxLight(c: Int, t: Float) = nxMix(c, Color.WHITE, t)

private fun nxStep(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * "Neon" preset: glowing title + artist on the right, floating cover on the left, a mirrored waveform line,
 * rising glowing particles (3 depth layers), light shafts and a faint perspective grid. No lyrics.
 *
 * Every coordinate is in a 1112 x 624 design space (the size of the reference video) and is scaled by `sc`.
 * Colours: bg = dark base, accent = tint of backdrop / particles / shafts / glow, wave = waveform line.
 *
 * Speed: the backdrop, grid and text are drawn once in init. A frame only blits that, then draws
 * ~16 shafts, ~86 particle sprites, one waveform path (3 strokes), the cover and its halo. No blur, no allocation in draw.
 * Everything is a pure function of tMs (frames are drawn on several threads, in any order).
 */
class NeonScene(
    private val info: SongInfo,
    stIn: Style,
    private val an: Analysis,
    durationMs: Long,
    private val w: Int,
    private val h: Int,
    stereo: Boolean
) : Scene {

    private companion object {
        const val DW = 1112f
        const val DH = 624f

        // cover (centre + side)
        const val CX = 275f
        const val CY = 303f
        const val CS = 400f

        // text
        const val TEXT_CX = 804f
        const val TITLE_BASE = 255f
        const val ARTIST_BASE = 294f
        const val TEXT_MAXW = 548f

        // waveform
        const val WCX = 800f
        const val WCY = 383f
        const val WHALF = 170f
        const val WN = 170
        const val WAVE_AMP = 52f
        const val WAVE_LEN = 10.5f

        // particles: layer 0 small, 1 mid, 2 big
        val P_COUNT = intArrayOf(40, 30, 16)
        val P_ALPHA = floatArrayOf(0.8f, 0.9f, 1f)
        val P_SPEED = floatArrayOf(210f, 240f, 330f)   // design px per second (parallax)
        const val P_MARGIN = 40f

        // light shafts
        const val NSHAFT = 16
        const val SHAFT_Y0 = 280f

        const val FADE_IN_MS = 2200f
        const val PULSE_BASE = 14
    }

    private val sc = w / DW
    private val cover: Bitmap = squareCrop(info.cover, ceil(CS * sc).toInt())
    // colour recognizer: with autoColors on, every colour is derived from the cover art
    private val st: Style = if (stIn.autoColors) coverPalette(cover, stIn) else stIn
    private val font = fontFor(st)

    private val bgBmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val addBmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { xfermode = add }
    private val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        xfermode = add
    }
    private val coreP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = st.wave
        strokeWidth = 2.2f
    }
    private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
        color = nxAlpha(nxLight(st.accent, 0.7f), 90)
    }
    private val rect = RectF()
    private val path = Path()
    private val env = FloatArray(Analysis.NBARS)

    // ---- sprites (built once)
    private val streak: Array<Bitmap> = Array(3) { makeStreak(it) }
    private val shaft: Bitmap = makeShaft()
    private val halo: Bitmap = makeHalo()
    private val haloPad = 120f
    // Speed: the halo and the shafts are stretched to their final pixel size ONCE here, so a frame only blits them 1:1
    // (the stretching used to be redone on every frame).
    private val haloBig: Bitmap = Bitmap.createScaledBitmap(
        halo, ceil((CS + 2 * 120f) * sc).toInt(), ceil((CS + 2 * 120f) * sc).toInt(), true
    )
    private val shaftPx = arrayOfNulls<Bitmap>(NSHAFT)
    private val addPlain = Paint().apply { xfermode = add }   // no smoothing: used for 1:1 blits only

    // ---- particles (fixed random start values; position = function of time)
    private val pCount = P_COUNT.sum()
    private val pX = FloatArray(pCount)
    private val pPhase = FloatArray(pCount)
    private val pLayer = IntArray(pCount)
    private val pTilt = FloatArray(pCount)
    private val pTwPhase = FloatArray(pCount)
    private val pTwRate = FloatArray(pCount)
    private val pSway = FloatArray(pCount)

    // ---- shafts
    private val sX = FloatArray(NSHAFT)
    private val sW = FloatArray(NSHAFT)
    private val sBar = IntArray(NSHAFT)

    // ---- soft shapes with shaders created at the origin
    private val waveBloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = add
        shader = RadialGradient(
            0f, 0f, 230f,
            intArrayOf(nxAlpha(st.accent, 120), nxAlpha(st.accent, 40), nxAlpha(st.accent, 0)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val pulseP = Paint().apply {
        xfermode = add
        shader = LinearGradient(
            0f, 0f, 0f, DH * 0.75f,
            intArrayOf(nxAlpha(st.accent, 70), nxAlpha(st.accent, 0)), null, Shader.TileMode.CLAMP
        )
    }

    init {
        val rnd = Random(2024)
        var k = 0
        for (layer in 0..2) {
            for (n in 0 until P_COUNT[layer]) {
                pX[k] = rnd.nextFloat() * DW
                pPhase[k] = rnd.nextFloat()
                pLayer[k] = layer
                pTilt[k] = (rnd.nextFloat() * 2f - 1f) * 12f
                pTwPhase[k] = rnd.nextFloat()
                pTwRate[k] = 0.4f + rnd.nextFloat() * 1.4f
                pSway[k] = rnd.nextFloat()
                k++
            }
        }
        // shafts: fixed columns, each listens to its own spectrum bar (shuffled, so one flares at a time)
        val order = (0 until NSHAFT).toMutableList()
        order.shuffle(Random(5))
        for (i in 0 until NSHAFT) {
            sX[i] = 50f + i * (DW - 100f) / (NSHAFT - 1) + (rnd.nextFloat() - 0.5f) * 24f
            sW[i] = 44f + rnd.nextFloat() * 22f
            sBar[i] = 3 + order[i] * 4 + rnd.nextInt(3)
        }
        for (i in 0 until NSHAFT) {
            shaftPx[i] = Bitmap.createScaledBitmap(
                shaft, max(2, (sW[i] * sc).roundToInt()), max(2, ceil((DH - SHAFT_Y0) * sc).toInt()), true
            )
        }
        buildBackground()
    }

    // ====================================================================== static background

    private fun buildBackground() {
        val c = Canvas(bgBmp)
        c.drawColor(st.bg)

        // vertical backdrop: tint at the top fading to the base colour at the bottom
        val top = nxMix(st.bg, st.accent, 0.44f)
        val fr = floatArrayOf(0f, 0.10f, 0.19f, 0.32f, 0.48f, 0.64f, 0.80f, 0.90f, 1f)
        val lv = floatArrayOf(1f, 0.97f, 0.88f, 0.74f, 0.45f, 0.25f, 0.09f, 0.01f, 0f)
        val cols = IntArray(fr.size) { nxMix(st.bg, top, lv[it]) }
        val bg = Paint()
        bg.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), cols, fr, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        c.save()
        c.scale(sc, sc)

        // brighter patch top-left of centre
        val spot = Paint(Paint.ANTI_ALIAS_FLAG)
        spot.shader = RadialGradient(
            300f, 60f, 380f,
            intArrayOf(nxAlpha(nxLight(st.accent, 0.25f), 34), nxAlpha(st.accent, 0)),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, DW, DH, spot)

        // faint perspective floor: lines run to a vanishing point above the picture
        val vx = 556f
        val vy = 250f
        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        line.style = Paint.Style.STROKE
        line.strokeWidth = 1.3f
        line.color = nxLight(st.accent, 0.55f)
        line.shader = LinearGradient(
            0f, 330f, 0f, DH,
            nxAlpha(nxLight(st.accent, 0.55f), 0), nxAlpha(nxLight(st.accent, 0.55f), 30), Shader.TileMode.CLAMP
        )
        for (i in -9..9) {
            val xb = vx + i * 105f
            val x0 = vx + (xb - vx) * (330f - vy) / (DH - vy)
            c.drawLine(x0, 330f, xb, DH, line)
        }
        for (kk in 3..6) {
            val y = vy + (DH - vy) * (kk / 6f).pow(1.8f)
            c.drawLine(0f, y, DW, y, line)
        }
        // resting level of the beat pulse (the part that does not depend on the music) is baked in; a frame only adds the rest
        pulseP.alpha = PULSE_BASE
        c.drawRect(0f, 0f, DW, DH * 0.75f, pulseP)
        c.restore()

        dither(bgBmp)
        bakeTexts(c)
    }

    private fun bakeTexts(c: Canvas) {
        val glow = nxMix(st.accent, Color.WHITE, 0.35f)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font.face
            textScaleX = font.scaleX
            letterSpacing = 0.04f
        }
        val title = info.title.ifBlank { "Untitled" }.uppercase()
        val tl = fit(title, tp, listOf(46f to 1, 44f to 1, 42f to 1, 40f to 1, 38f to 1, 36f to 1, 34f to 1, 32f to 1,
            34f to 2, 32f to 2, 30f to 2, 28f to 2, 26f to 2, 24f to 2, 22f to 2))
        bake(c, tl.first, tl.second, TEXT_CX, TITLE_BASE, tl.second * 1.22f, font.face, font.scaleX, 0.04f,
            st.title, glow, 1f)

        val ap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(font.face, Typeface.NORMAL)
            textScaleX = font.scaleX
            letterSpacing = 0.06f
        }
        val artist = info.artist.trim().uppercase()
        if (artist.isNotEmpty()) {
            val al = fit(artist, ap, (21 downTo 14).map { it.toFloat() to 1 })
            bake(c, al.first, al.second, TEXT_CX + 4f, ARTIST_BASE, al.second * 1.2f,
                Typeface.create(font.face, Typeface.NORMAL), font.scaleX, 0.06f, st.artist, glow, 0.6f)
        }
    }

    /** Picks the first (size, lines) option that fits TEXT_MAXW; last resort: smallest size, cut with an ellipsis. */
    private fun fit(text: String, p: Paint, options: List<Pair<Float, Int>>): Pair<List<String>, Float> {
        for ((size, maxLines) in options) {
            p.textSize = size
            val lines = wrap(text, p, maxLines)
            if (lines != null) return lines to size
        }
        val size = options.last().first
        p.textSize = size
        var t = text
        while (t.length > 1 && p.measureText("$t…") > TEXT_MAXW) t = t.dropLast(1)
        return listOf("$t…") to size
    }

    private fun wrap(text: String, p: Paint, maxLines: Int): List<String>? {
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val lines = ArrayList<String>()
        var cur = ""
        for (wd in words) {
            if (p.measureText(wd) > TEXT_MAXW) return null
            val tryLine = if (cur.isEmpty()) wd else "$cur $wd"
            if (p.measureText(tryLine) <= TEXT_MAXW) cur = tryLine else {
                lines.add(cur); cur = wd
            }
        }
        lines.add(cur)
        return if (lines.size <= maxLines) lines else null
    }

    /** Text with a soft glow. Done in real pixels (not design units) so the blur radius is exact. */
    private fun bake(
        c: Canvas, lines: List<String>, size: Float, cx: Float, lastBase: Float, lh: Float,
        face: Typeface, scaleX: Float, spacing: Float, core: Int, glow: Int, strength: Float
    ) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = face
        p.textScaleX = scaleX
        p.letterSpacing = spacing
        p.textSize = size * sc
        p.textAlign = Paint.Align.CENTER
        val n = lines.size
        for (i in 0 until n) {
            val base = (lastBase - (n - 1 - i) * lh) * sc
            val x = cx * sc
            val layers = arrayOf(floatArrayOf(20f, 0.55f), floatArrayOf(9f, 0.8f), floatArrayOf(3.5f, 0.9f))
            for (l in layers) {
                p.color = nxAlpha(glow, (255 * l[1] * strength).toInt())
                p.maskFilter = BlurMaskFilter(l[0] * sc, BlurMaskFilter.Blur.NORMAL)
                c.drawText(lines[i], x, base, p)
            }
            p.maskFilter = null
            p.color = core
            c.drawText(lines[i], x, base, p)
        }
    }

    /** +-1 level noise so the video encoder does not show banding in the dark gradient. */
    private fun dither(b: Bitmap) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val rnd = Random(9)
        for (i in px.indices) {
            val n = rnd.nextInt(3) - 1
            val p = px[i]
            val r = (((p shr 16) and 255) + n).coerceIn(0, 255)
            val g = (((p shr 8) and 255) + n).coerceIn(0, 255)
            val bl = ((p and 255) + n).coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
    }

    // ====================================================================== sprites

    /** One glowing streak (rounded bar with a soft halo made of stacked, fading bars). */
    private fun makeStreak(layer: Int): Bitmap {
        val cw = floatArrayOf(3.5f, 5f, 7f)[layer]
        val ch = floatArrayOf(8f, 12f, 19f)[layer]
        val pad = cw * 0.9f
        val bw = max(4, ceil((cw + 2 * pad) * sc).toInt())
        val bh = max(4, ceil((ch + 2 * pad) * sc).toInt())
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = bw / 2f
        val cy = bh / 2f
        val steps = 6
        for (s in steps downTo 1) {
            val g = pad * s / steps * sc
            p.color = nxAlpha(st.accent, 22)
            val rw = cw * sc / 2f + g
            val rh = ch * sc / 2f + g
            c.drawRoundRect(cx - rw, cy - rh, cx + rw, cy + rh, rw, rw, p)
        }
        p.color = nxAlpha(nxLight(st.accent, 0.45f), 235)
        val hw = cw * sc / 2f
        val hh = ch * sc / 2f
        c.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, hw, hw, p)
        p.color = nxAlpha(nxLight(st.accent, 0.8f), 230)
        c.drawRoundRect(cx - hw * 0.5f, cy - hh * 0.7f, cx + hw * 0.5f, cy + hh * 0.7f, hw * 0.5f, hw * 0.5f, p)
        return b
    }

    /** One light column: soft sides, invisible at the top, strongest in the lower middle, fading at the very bottom. */
    private fun makeShaft(): Bitmap {
        val bw = 64
        val bh = 256
        val px = IntArray(bw * bh)
        val col = nxLight(st.accent, 0.15f)
        for (y in 0 until bh) {
            val v = y / (bh - 1f)
            val vp = nxStep(0f, 0.5f, v) * (1f - 0.8f * nxStep(0.5f, 1f, v))
            for (x in 0 until bw) {
                val u = (x + 0.5f) / bw * 2f - 1f
                val hp = (0.5f + 0.5f * kotlin.math.cos(u * PI.toFloat())).pow(1.3f)
                px[y * bw + x] = nxAlpha(col, (255f * vp * hp).toInt())
            }
        }
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        b.setPixels(px, 0, bw, 0, 0, bw, bh)
        return b
    }

    /** Soft glow around a square, drawn at half size and stretched (it is smooth anyway). */
    private fun makeHalo(): Bitmap {
        val pad = 120f
        val total = CS + 2 * pad
        val s = 0.5f
        val side = ceil(total * s).toInt()
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = nxAlpha(nxLight(st.accent, 0.5f), 7)
        val steps = 24
        for (k in steps downTo 1) {
            val g = pad * k / steps
            val l = (pad - g) * s
            val r = (pad + CS + g) * s
            c.drawRoundRect(l, l, r, r, g * s, g * s, p)
        }
        return b
    }

    // ====================================================================== per frame

    private fun smoothEnv(frame: Int) {
        for (i in 0 until Analysis.NBARS) env[i] = 0.62f * an.bar(frame, i) + 0.38f * an.bar(frame - 1, i)
    }

    private fun bass(frame: Int): Float {
        var s = 0f
        for (i in 0..6) s += an.bar(frame, i)
        return s / 7f
    }

    /** 0..1 kick strength: a quick rise in the low bars, fading over about 8 frames. */
    private fun punch(frame: Int): Float {
        var best = 0f
        var decay = 1f
        for (k in 0..8) {
            val f = frame - k
            val flux = bass(f) - 0.5f * (bass(f - 1) + bass(f - 2))
            val v = flux * decay
            if (v > best) best = v
            decay *= 0.78f
        }
        return (best * 4.5f).coerceIn(0f, 1f)
    }

    override fun draw(c: Canvas, tMs: Long) {
        c.drawBitmap(bgBmp, 0f, 0f, null)
        val t = tMs / 1000f
        val frame = (tMs * an.fps / 1000L).toInt()
        smoothEnv(frame)
        val kick = punch(frame)

        var energy = 0f
        for (i in 0..40) energy += env[i]
        energy = (energy / 41f * 1.4f).coerceIn(0f, 1f)

        c.save()
        c.scale(sc, sc)

        // whole-frame beat pulse: only the music-driven part is drawn (and only when there is one)
        val extra = (70 * kick).toInt()
        if (extra > 0) {
            pulseP.alpha = extra
            c.drawRect(0f, 0f, DW, DH * 0.75f, pulseP)
        }
        c.restore()

        // light shafts, one spectrum bar each (pre-stretched bitmaps, drawn 1:1)
        val shaftTop = SHAFT_Y0 * sc
        for (i in 0 until NSHAFT) {
            val lv = (0.6f * an.bar(frame, sBar[i]) + 0.4f * an.bar(frame - 1, sBar[i])).coerceIn(0f, 1f)
            val a = 0.16f + 0.84f * lv.pow(1.2f)
            addPlain.alpha = (a * 120f).toInt()
            c.drawBitmap(shaftPx[i]!!, (sX[i] - sW[i] / 2f) * sc, shaftTop, addPlain)
        }

        // particles: parallax layers, rising, behind the cover
        for (i in 0 until pCount) {
            val ly = pLayer[i]
            val span = DH + 2 * P_MARGIN
            val travel = pPhase[i] * span + P_SPEED[ly] * t
            val y = DH + P_MARGIN - (travel % span)
            val x = pX[i] + 2.5f * sin(2f * PI.toFloat() * (0.07f + 0.05f * pSway[i]) * t + pSway[i] * 6f)
            val tw = 0.5f + 0.5f * sin(2f * PI.toFloat() * (pTwRate[i] * t + pTwPhase[i]))
            val a = (0.35f + 0.65f * tw) * P_ALPHA[ly]
            addBmp.alpha = (a * 255f).toInt()
            val sp = streak[ly]
            c.save()
            c.translate(x * sc, y * sc)
            c.rotate(pTilt[i])
            c.drawBitmap(sp, -sp.width / 2f, -sp.height / 2f, addBmp)
            c.restore()
        }

        c.save()
        c.scale(sc, sc)

        // waveform: mirrored spectrum envelope x fast carrier
        waveBloom.alpha = (70 + 150 * energy).toInt()
        c.save()
        c.translate(WCX, WCY)
        c.scale(1f, 0.11f)
        c.drawCircle(0f, 0f, 230f, waveBloom)
        c.restore()

        path.rewind()
        val phase = frame * 1.9f
        for (k in 0..WN) {
            val u = k * 2f / WN - 1f
            val au = abs(u)
            val pos = 1.5f + au.pow(0.85f) * 62f
            val i0 = min(floor(pos).toInt(), Analysis.NBARS - 2)
            val fr = pos - i0
            val e = (env[i0] * (1f - fr) + env[i0 + 1] * fr).coerceIn(0f, 1f)
            val taper = (1f - au.pow(5f))
            val burst = ((e - 0.22f) / 0.78f).coerceIn(0f, 1f).pow(1.6f)
            val amp = (1.2f + WAVE_AMP * burst) * taper
            val x = WCX + u * WHALF
            val yy = WCY - amp * sin(2f * PI.toFloat() * (x - WCX) / WAVE_LEN + phase)
            if (k == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
        }
        glowP.color = nxAlpha(st.accent, 34)
        glowP.strokeWidth = 10f
        c.drawPath(path, glowP)
        glowP.color = nxAlpha(nxMix(st.wave, st.accent, 0.35f), 150)
        glowP.strokeWidth = 4.5f
        c.drawPath(path, glowP)
        c.drawPath(path, coreP)

        // cover: slow float only (no size change, no kick)
        val tau = 2f * PI.toFloat() * t
        val dx = 7f * sin(0.13f * tau + 0.3f) + 3f * sin(0.31f * tau + 1.7f)
        val dy = 8f * sin(0.21f * tau) + 4f * sin(0.47f * tau + 1f)
        c.restore()

        // halo behind the cover (pre-stretched, 1:1)
        addPlain.alpha = 150
        c.drawBitmap(haloBig, (CX + dx) * sc - haloBig.width / 2f, (CY + dy) * sc - haloBig.height / 2f, addPlain)

        c.save()
        c.scale(sc, sc)
        c.translate(CX + dx, CY + dy)
        rect.set(-CS / 2f, -CS / 2f, CS / 2f, CS / 2f)
        c.drawBitmap(cover, null, rect, smooth)
        c.drawRect(rect, rimP)
        c.restore()

        // fade in from 35% brightness
        if (tMs < FADE_IN_MS) {
            val k = 0.35f + 0.65f * (tMs / FADE_IN_MS)
            c.drawColor(Color.argb(((1f - k) * 255f).toInt(), 0, 0, 0))
        }
    }
}
