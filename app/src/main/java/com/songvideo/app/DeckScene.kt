package com.songvideo.app

import android.graphics.*
import java.util.Locale
import java.util.Random
import kotlin.math.*

private fun alphaC(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)

private fun mix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun ch(x: Int, y: Int): Int = (x + (y - x) * k).roundToInt()
    return Color.argb(
        ch(Color.alpha(a), Color.alpha(b)),
        ch(Color.red(a), Color.red(b)),
        ch(Color.green(a), Color.green(b)),
        ch(Color.blue(a), Color.blue(b))
    )
}

private fun lighten(c: Int, t: Float) = mix(c, Color.WHITE, t)
private fun darken(c: Int, t: Float) = mix(c, Color.BLACK, t)

/**
 * "Deck" preset. Every coordinate is in a 2576 x 1449 design space and is scaled to the real
 * video size. Left column: big cover on top, cassette deck below (same width).
 * Right column: title + artist, full wrapped lyrics, spectrum, progress.
 */
class DeckScene(
    info: SongInfo,
    private val st: Style,
    private val an: Analysis,
    durationMs: Long,
    private val w: Int,
    private val h: Int,
    stereo: Boolean
) : Scene {

    private companion object {
        // right column
        const val RX = 890f
        const val RX2 = 2464f
        const val RW = RX2 - RX
        // left column
        const val CX0 = 112f
        const val CY0 = 92f
        const val CW = 656f
        const val DECK_X = 112f
        const val DECK_Y = 782f
        const val DECK_S = CW / 720f
        // right column vertical layout
        const val TY = 178f
        const val LY0 = 262f
        const val LY1 = 1000f
        const val LC = 631f
        const val GAP = 46f
        const val SB = 1236f
        const val HMAX = 210f
        const val PY = 1292f
        const val LABEL_Y = 1350f
        // lyrics sizing
        const val L_BASE = 100f
        const val L_MIN = 30f
        const val L_LH = 1.14f
        const val L_MAXH = 420f
    }

    private class Wrapped(val rows: List<String>, val size: Float, val h: Float)

    private val dur: Long = max(1L, durationMs)
    private val sc = w / 2576f
    private val font = fontFor(st)
    private val title = info.title.ifBlank { "Untitled" }.uppercase()
    private val artist = info.artist.trim().uppercase()
    private val lines: List<LyricLine> =
        LyricParser.parse(info.lyricsRaw, dur).map { LyricLine(it.timeMs, it.text.uppercase()) }
    private val coverBmp: Bitmap = squareCrop(info.cover)
    private val staticBmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    private val rect = RectF()
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bmpP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font.face
        textScaleX = font.scaleX
    }
    private val hwP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textScaleX = 0.9f
        textAlign = Paint.Align.CENTER
    }
    private val monoP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
    private val digitP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        textSize = 36f
        color = 0xFFEEEEE8.toInt()
    }

    // Every lyric line, wrapped into rows. Nothing is ever cut: long lines get smaller / more rows.
    private val wrapped: List<Wrapped> = lines.map { fitLine(it.text) }

    // VU scale: dB -> needle angle (degrees from vertical, + = right)
    private val vuDb = floatArrayOf(-20f, -16f, -8f, -3f, 0f, 2f, 3f)
    private val vuTh = floatArrayOf(-33f, -25f, -12f, 0f, 11f, 22f, 28f)

    private val barShader = LinearGradient(
        0f, SB - HMAX - 6f, 0f, SB,
        intArrayOf(lighten(st.accent, 0.6f), st.accent, darken(st.accent, 0.3f)),
        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
    )
    private val barP = Paint().apply { shader = barShader }
    private val ghostP = Paint().apply { color = alphaC(st.accent, 0x58) }
    private val packShader = RadialGradient(
        0f, 0f, 135f,
        intArrayOf(0xFF4A3A30.toInt(), 0xFF35271F.toInt(), 0xFF20160F.toInt()),
        floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
    )
    private val knobGlow = RadialGradient(
        0f, 0f, 38f,
        intArrayOf(alphaC(st.accent, 0x80), alphaC(st.accent, 0)),
        null, Shader.TileMode.CLAMP
    )

    init {
        val c = Canvas(staticBmp)
        c.drawColor(st.bg)
        c.save(); c.scale(sc, sc)
        glow(c, CX0 + CW / 2f, CY0 + CW / 2f, 700f, 0x40)
        glow(c, 440f, 1070f, 520f, 0x22)
        glow(c, 2250f, 330f, 950f, 0x1E)
        glow(c, 1700f, 900f, 800f, 0x0C)
        c.restore()
        dither(staticBmp)
        c.save(); c.scale(sc, sc)
        drawFrame(c)
        drawCover(c)
        c.save(); deckXform(c); drawDeck(c); c.restore()
        drawTexts(c)
        c.restore()
    }

    // ---------------------------------------------------------------- helpers

    private fun deckXform(c: Canvas) {
        c.translate(DECK_X, DECK_Y)
        c.scale(DECK_S, DECK_S)
        c.translate(-200f, -662f)
    }

    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, col: Int, wd: Float = 2f) {
        strokeP.color = col
        strokeP.strokeWidth = wd
        c.drawLine(x1, y1, x2, y2, strokeP)
    }

    private fun rrect(
        c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float,
        fill: Int, stroke: Int = 0, sw: Float = 2f
    ) {
        rect.set(l, t, r, b)
        if (fill != 0) { fillP.color = fill; c.drawRoundRect(rect, rad, rad, fillP) }
        if (stroke != 0) { strokeP.color = stroke; strokeP.strokeWidth = sw; c.drawRoundRect(rect, rad, rad, strokeP) }
    }

    private fun vgrad(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, top: Int, bot: Int) {
        fillP.shader = LinearGradient(0f, t, 0f, b, top, bot, Shader.TileMode.CLAMP)
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, rad, rad, fillP)
        fillP.shader = null
    }

    private fun circle(c: Canvas, x: Float, y: Float, r: Float, fill: Int, stroke: Int = 0, sw: Float = 2f) {
        if (fill != 0) { fillP.color = fill; c.drawCircle(x, y, r, fillP) }
        if (stroke != 0) { strokeP.color = stroke; strokeP.strokeWidth = sw; c.drawCircle(x, y, r, strokeP) }
    }

    private fun glow(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        fillP.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(alphaC(st.accent, a), alphaC(st.accent, a / 3), alphaC(st.accent, 0)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(cx - r, cy - r, cx + r, cy + r, fillP)
        fillP.shader = null
    }

    /** +-1 level noise on the dark gradients so the video encoder does not show banding. */
    private fun dither(b: Bitmap) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val rnd = Random(7)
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

    private fun fit(p: Paint, text: String, base: Float, maxW: Float, minFrac: Float = 0.5f): Pair<Float, String> {
        p.textSize = base
        val wd = p.measureText(text)
        if (wd <= maxW) return Pair(base, text)
        val sz = max(base * minFrac, base * maxW / wd)
        p.textSize = sz
        if (p.measureText(text) <= maxW) return Pair(sz, text)
        var t = text
        while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return Pair(sz, "$t…")
    }

    private fun ellipsize(p: Paint, text: String, maxW: Float): String {
        if (p.measureText(text) <= maxW) return text
        var t = text
        while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }

    private fun fmt(ms: Long): String {
        val t = (ms / 1000).toInt()
        return String.format(Locale.ROOT, "%02d:%02d", t / 60, t % 60)
    }

    private fun theta(db: Float): Float {
        val d = db.coerceIn(vuDb.first(), vuDb.last())
        for (i in 0 until vuDb.size - 1) {
            if (d <= vuDb[i + 1]) {
                val t = (d - vuDb[i]) / (vuDb[i + 1] - vuDb[i])
                return vuTh[i] + (vuTh[i + 1] - vuTh[i]) * t
            }
        }
        return vuTh.last()
    }

    // ------------------------------------------------------------ lyric wrapping

    /** Word-wraps text to maxW. A single word wider than maxW (or text with no spaces) is split by characters. */
    private fun wrapText(text: String, size: Float, maxW: Float): List<String> {
        textP.textSize = size
        val out = ArrayList<String>()
        val words = text.split(' ').filter { it.isNotEmpty() }
        var cur = ""
        for (w0 in words) {
            var word = w0
            while (textP.measureText(word) > maxW) {
                if (cur.isNotEmpty()) { out.add(cur); cur = "" }
                var n = word.length
                while (n > 1 && textP.measureText(word.substring(0, n)) > maxW) n--
                out.add(word.substring(0, n))
                word = word.substring(n)
            }
            if (word.isEmpty()) continue
            val trial = if (cur.isEmpty()) word else "$cur $word"
            if (textP.measureText(trial) <= maxW) {
                cur = trial
            } else {
                out.add(cur)
                cur = word
            }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    /** Biggest size (down to a floor) at which the whole line fits the height budget. Never truncates. */
    private fun fitLine(text: String): Wrapped {
        if (text.isBlank()) return Wrapped(emptyList(), L_BASE, L_BASE * L_LH)
        textP.letterSpacing = 0f
        val maxW = RW - 10f
        var s = L_BASE
        var rows = wrapText(text, s, maxW)
        var hh = rows.size * s * L_LH
        var guard = 0
        while (hh > L_MAXH && s > L_MIN && guard < 60) {
            s *= 0.94f
            rows = wrapText(text, s, maxW)
            hh = rows.size * s * L_LH
            guard++
        }
        return Wrapped(rows, s, hh)
    }

    /** Top y of lyric block i when line `a` is the active (centred) one. */
    private fun topFor(i: Int, a: Int): Float {
        val hA = if (a >= 0 && a < wrapped.size) wrapped[a].h else 0f
        if (i == a) return LC - hA / 2f
        if (i > a) {
            var y = LC + hA / 2f + GAP
            for (j in (a + 1) until i) y += wrapped[j].h + GAP
            return y
        }
        var y = LC - hA / 2f - GAP
        for (j in (a - 1) downTo (i + 1)) y -= wrapped[j].h + GAP
        return y - wrapped[i].h
    }

    // ------------------------------------------------------------ static layer

    private fun drawFrame(c: Canvas) {
        val a = st.accent
        val soft = alphaC(a, 0x3C)
        val faint = alphaC(a, 0x1C)
        val strong = alphaC(a, 0x7A)
        val fw = 2576f
        val fh = 1449f
        val m = 40f
        val len = 64f

        // thin outer border, close to the screen edge
        rrect(c, m, m, fw - m, fh - m, 0f, 0, alphaC(a, 0x14), 1.5f)

        // corner brackets
        line(c, m, m, m + len, m, strong, 3f); line(c, m, m, m, m + len, strong, 3f)
        line(c, fw - m, m, fw - m - len, m, strong, 3f); line(c, fw - m, m, fw - m, m + len, strong, 3f)
        line(c, m, fh - m, m + len, fh - m, strong, 3f); line(c, m, fh - m, m, fh - m - len, strong, 3f)
        line(c, fw - m, fh - m, fw - m - len, fh - m, strong, 3f); line(c, fw - m, fh - m, fw - m, fh - m - len, strong, 3f)

        // crosshairs
        line(c, 1258f, m, 1318f, m, strong); line(c, 1288f, m - 28f, 1288f, m + 28f, strong)
        line(c, 1258f, fh - m, 1318f, fh - m, strong); line(c, 1288f, fh - m - 28f, 1288f, fh - m + 28f, strong)
        line(c, m - 28f, 724f, m + 28f, 724f, strong); line(c, m, 696f, m, 752f, strong)
        line(c, fw - m - 28f, 724f, fw - m + 28f, 724f, strong); line(c, fw - m, 696f, fw - m, 752f, strong)

        // column divider + title underline
        line(c, 829f, CY0, 829f, 1357f, soft, 2f)
        line(c, RX, 216f, RX2, 216f, faint, 1.5f)

        // spectrum baseline + guide lines
        line(c, RX, SB, RX2, SB, soft, 2f)
        for (k in 0..3) line(c, RX, SB - HMAX - 10f + 58f * k, RX2, SB - HMAX - 10f + 58f * k, alphaC(a, 0x1E), 1.5f)

        // progress track
        line(c, RX, PY, RX2, PY, 0xFF3A3835.toInt(), 4f)
    }

    private fun drawCover(c: Canvas) {
        val r = RectF(CX0, CY0, CX0 + CW, CY0 + CW)
        c.save()
        val path = Path()
        path.addRoundRect(r, 10f, 10f, Path.Direction.CW)
        c.clipPath(path)
        c.drawBitmap(coverBmp, null, r, bmpP)
        fillP.shader = RadialGradient(
            r.centerX(), r.centerY(), CW * 0.72f,
            intArrayOf(0x00000000, 0x00000000, 0x66000000),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(r, fillP)
        fillP.shader = null
        c.restore()
        r.inset(3f, 3f)
        strokeP.color = 0xAA8B7F6C.toInt()
        strokeP.strokeWidth = 5f
        c.drawRoundRect(r, 8f, 8f, strokeP)
    }

    private fun drawDeck(c: Canvas) {
        for (k in 1..9) rrect(c, 200f - k * 6f, 662f - k * 3f, 920f + k * 6f, 1290f + k * 8f, 20f + k * 4f, 0x0E000000)
        vgrad(c, 200f, 662f, 920f, 1290f, 18f, 0xFF3C3C3A.toInt(), 0xFF242422.toInt())
        rrect(c, 200f, 662f, 920f, 1290f, 18f, 0, 0xFF5B5B57.toInt(), 3f)
        rrect(c, 218f, 684f, 902f, 1128f, 12f, 0xFF121211.toInt(), 0xFF040404.toInt(), 3f)
        rrect(c, 212f, 1140f, 908f, 1278f, 10f, 0xFF2D2D2B.toInt(), 0xFF1A1A19.toInt(), 2f)
        rrect(c, 191f, 800f, 203f, 1120f, 4f, 0xFF3A3A38.toInt(), 0xFF1A1A19.toInt(), 1.5f)
        rrect(c, 917f, 800f, 929f, 1120f, 4f, 0xFF3A3A38.toInt(), 0xFF1A1A19.toInt(), 1.5f)

        drawCassette(c)
        vuFace(c, 228f, "VU L")
        vuFace(c, 470f, "VU R")

        // tape counter frame
        rrect(c, 723f, 1188f, 845f, 1243f, 6f, 0xFF090909.toInt(), 0xFF4C4C48.toInt(), 2.5f)
        for (i in 1..3) line(c, 727f + 28.5f * i, 1192f, 727f + 28.5f * i, 1239f, 0xFF30302E.toInt(), 1.5f)

        // knob
        rrect(c, 862f, 1185f, 888f, 1245f, 5f, 0xFF2A2A28.toInt(), 0xFF4C4C48.toInt(), 2f)
        for (i in 0..3) line(c, 869f + i * 5.2f, 1193f, 869f + i * 5.2f, 1237f, 0xFF161615.toInt(), 1.6f)
    }

    private fun drawCassette(c: Canvas) {
        vgrad(c, 238f, 702f, 882f, 1112f, 24f, 0xFF4B4B49.toInt(), 0xFF2A2A29.toInt())
        rrect(c, 238f, 702f, 882f, 1112f, 24f, 0, 0xFF72726E.toInt(), 2.5f)
        rrect(c, 252f, 716f, 868f, 1098f, 16f, 0, 0xFF1C1C1B.toInt(), 2f)

        for (p in listOf(258f to 721f, 862f to 721f, 258f to 1093f, 862f to 1093f)) {
            circle(c, p.first, p.second, 13f, 0xFF3B3B39.toInt(), 0xFF101010.toInt(), 2f)
            line(c, p.first - 7f, p.second - 7f, p.first + 7f, p.second + 7f, 0xFF111111.toInt(), 2f)
            line(c, p.first - 7f, p.second + 7f, p.first + 7f, p.second - 7f, 0xFF111111.toInt(), 2f)
        }

        // paper label
        val ink = 0xFF2A261F.toInt()
        vgrad(c, 276f, 741f, 845f, 821f, 5f, 0xFFF1EBDA.toInt(), 0xFFE2DAC4.toInt())
        rrect(c, 276f, 741f, 845f, 821f, 5f, 0, 0xFFB5AB92.toInt(), 1.5f)
        textP.letterSpacing = 0f
        textP.textAlign = Paint.Align.LEFT
        textP.color = ink
        textP.textSize = 17f
        c.drawText("SIDE", 296f, 767f, textP)
        textP.textSize = 46f
        c.drawText("A", 298f, 811f, textP)
        line(c, 346f, 755f, 346f, 807f, ink, 2f)
        val t = fit(textP, title, 34f, 461f)
        textP.textSize = t.first
        c.drawText(t.second, 361f, 779f, textP)
        line(c, 361f, 789f, 822f, 789f, alphaC(ink, 0x90), 1.5f)
        if (artist.isNotEmpty()) {
            val a = fit(textP, artist, 24f, 461f)
            textP.textSize = a.first
            textP.color = 0xFF3C372D.toInt()
            c.drawText(a.second, 361f, 812f, textP)
        }

        // tape window
        rrect(c, 290f, 824f, 830f, 1008f, 14f, 0xFF171514.toInt(), 0xFF3C3936.toInt(), 2f)

        // bottom plate
        val trap = Path()
        trap.moveTo(352f, 1016f); trap.lineTo(768f, 1016f); trap.lineTo(792f, 1112f); trap.lineTo(328f, 1112f); trap.close()
        fillP.color = 0xFF1E1E1D.toInt(); c.drawPath(trap, fillP)
        strokeP.color = 0xFF4C4C48.toInt(); strokeP.strokeWidth = 2f; c.drawPath(trap, strokeP)
        circle(c, 560f, 1044f, 10f, 0xFF2A2A29.toInt(), 0xFF5A5A56.toInt(), 2f)
        line(c, 553f, 1044f, 567f, 1044f, 0xFF111111.toInt(), 2f)
        line(c, 560f, 1037f, 560f, 1051f, 0xFF111111.toInt(), 2f)
        rrect(c, 505f, 1070f, 615f, 1110f, 4f, 0xFF0F0F0E.toInt(), 0xFF4C4C48.toInt(), 2f)
        circle(c, 405f, 1090f, 14f, 0xFF050505.toInt(), 0xFF565652.toInt(), 2f)
        circle(c, 715f, 1090f, 14f, 0xFF050505.toInt(), 0xFF565652.toInt(), 2f)
        rrect(c, 457f, 1069f, 479f, 1095f, 3f, 0xFF050505.toInt(), 0xFF565652.toInt(), 1.5f)
        rrect(c, 641f, 1069f, 663f, 1095f, 3f, 0xFF050505.toInt(), 0xFF565652.toInt(), 1.5f)
        circle(c, 300f, 1073f, 22f, 0xFF2C2C2B.toInt(), 0xFF8A8A86.toInt(), 3f)
        circle(c, 300f, 1073f, 9f, 0xFF52524F.toInt())
        circle(c, 817f, 1073f, 22f, 0xFF2C2C2B.toInt(), 0xFF8A8A86.toInt(), 3f)
        circle(c, 817f, 1073f, 9f, 0xFF52524F.toInt())
    }

    private fun vuFace(c: Canvas, l: Float, name: String) {
        val cx = l + 110f
        val t = 1163f; val r = l + 220f; val b = 1268f
        rrect(c, l, t, r, b, 8f, 0xFF0A0A0A.toInt(), 0xFF3A3A37.toInt(), 2f)
        val fl = l + 6f; val ft = t + 6f; val fr = r - 6f; val fb = b - 5f
        vgrad(c, fl, ft, fr, fb, 4f, 0xFFF0E2B6.toInt(), 0xFFD6BF88.toInt())

        c.save(); c.clipRect(fl, ft, fr, fb)
        fillP.shader = RadialGradient(cx, fb, 140f, intArrayOf(0x70FFF4CC, 0x00FFF4CC), null, Shader.TileMode.CLAMP)
        c.drawRect(fl, ft, fr, fb, fillP)
        fillP.shader = null

        val cy = fb + 62f
        val ink = 0xFF2B2620.toInt()
        val red = 0xFFC9331F.toInt()

        rect.set(cx - 112f, cy - 112f, cx + 112f, cy + 112f)
        strokeP.color = ink; strokeP.strokeWidth = 2.5f
        c.drawArc(rect, -90f + theta(-20f), theta(0f) - theta(-20f), false, strokeP)
        strokeP.color = red; strokeP.strokeWidth = 5f
        c.drawArc(rect, -90f + theta(0f), theta(3f) - theta(0f), false, strokeP)

        for (db in -20..3) {
            val major = db == -20 || db == -16 || db == -8 || db == -3 || db == 0 || db == 2
            val th = Math.toRadians(theta(db.toFloat()).toDouble())
            val sn = sin(th).toFloat()
            val cs = cos(th).toFloat()
            val r1 = if (major) 125f else 119f
            line(
                c, cx + 112f * sn, cy - 112f * cs, cx + r1 * sn, cy - r1 * cs,
                if (db >= 0) red else ink, if (major) 2.2f else 1.4f
            )
        }

        hwP.textSize = 15f
        val labs = listOf(
            theta(-20f) to "-20dB", theta(-16f) to "-16", theta(-8f) to "-8",
            theta(-3f) to "-3", theta(0f) to "0", theta(2f) to "+2", 36f to "dB"
        )
        for (lb in labs) {
            val th = Math.toRadians(lb.first.toDouble())
            val px = cx + 139f * sin(th).toFloat()
            val py = cy - 139f * cos(th).toFloat()
            hwP.color = if (lb.second == "+2" || lb.second == "dB") red else ink
            c.save()
            c.translate(px, py)
            c.rotate(lb.first)
            c.drawText(lb.second, 0f, hwP.textSize * 0.35f, hwP)
            c.restore()
        }
        hwP.textSize = 22f
        hwP.color = ink
        c.drawText(name, cx, 1247f, hwP)
        c.restore()
    }

    private fun drawTexts(c: Canvas) {
        drawTitleRow(c)
        monoP.textAlign = Paint.Align.RIGHT
        monoP.textSize = 30f
        monoP.color = 0xFF9C917E.toInt()
        c.drawText(fmt(dur), RX2, LABEL_Y, monoP)
    }

    /** TITLE  •  ARTIST on one line. Shrinks to fit, then ellipsizes the artist as a last resort. */
    private fun drawTitleRow(c: Canvas) {
        textP.textAlign = Paint.Align.LEFT
        textP.letterSpacing = 0f
        val hasArtist = artist.isNotEmpty()
        val baseT = 104f
        val baseA = 62f
        textP.textSize = baseT
        val tw0 = textP.measureText(title)
        textP.textSize = baseA
        val aw0 = if (hasArtist) textP.measureText(artist) else 0f
        val extra0 = if (hasArtist) 2f * 30f + 2f * 5.5f else 0f
        val k = (RW / (tw0 + aw0 + extra0)).coerceIn(0.45f, 1f)
        val tsz = baseT * k
        val asz = baseA * k
        val gap = 30f * k
        val dr = 5.5f * k

        textP.textSize = tsz
        val tText = ellipsize(textP, title, RW)
        val tw = textP.measureText(tText)
        textP.color = st.title
        c.drawText(tText, RX, TY, textP)

        if (hasArtist) {
            val room = RW - tw - 2f * gap - 2f * dr
            if (room > asz * 2f) {
                textP.textSize = asz
                val aText = ellipsize(textP, artist, room)
                val dx = RX + tw + gap + dr
                fillP.shader = null
                fillP.color = st.artist
                c.drawCircle(dx, TY - tsz * 0.32f, dr, fillP)
                textP.color = st.artist
                c.drawText(aText, dx + dr + gap, TY, textP)
            }
        }
    }

    // ------------------------------------------------------------ dynamic layer

    override fun draw(c: Canvas, tMs: Long) {
        c.drawBitmap(staticBmp, 0f, 0f, null)
        c.save()
        c.scale(sc, sc)
        val frame = (tMs * an.fps / 1000L).toInt()
        c.save()
        deckXform(c)
        reels(c, tMs)
        needle(c, 228f, an.vl(frame))
        needle(c, 470f, an.vr(frame))
        counter(c, tMs)
        c.restore()
        lyricsLayer(c, tMs)
        spectrum(c, frame)
        progress(c, tMs)
        c.restore()
    }

    private fun reels(c: Canvas, tMs: Long) {
        val p = (tMs.toDouble() / dur).coerceIn(0.0, 1.0)
        val rl = 135.0 + (72.0 - 135.0) * p
        val rr = 72.0 + (135.0 - 72.0) * p
        val k = 324.0 * (dur / 1000.0) / 63.0
        val degL = Math.toDegrees(k * ln(135.0 / rl)) % 360.0
        val degR = Math.toDegrees(k * ln(rr / 72.0)) % 360.0

        c.save()
        c.clipRect(290f, 824f, 830f, 1008f)
        pack(c, 410f, 890f, rl.toFloat())
        pack(c, 700f, 890f, rr.toFloat())
        c.restore()
        hub(c, 410f, 890f, degL.toFloat())
        hub(c, 700f, 890f, degR.toFloat())

        // centre window
        rrect(c, 484f, 848f, 640f, 932f, 7f, 0x99090908.toInt(), 0xFF55524D.toInt(), 2.5f)
        line(c, 486f, 914f, 638f, 914f, 0xFF4A3A2E.toInt(), 3f)
        for (x in floatArrayOf(505f, 527f, 549f, 585f, 607f)) line(c, x, 880f, x, 902f, 0x90C4BCAB.toInt(), 2f)
    }

    private fun pack(c: Canvas, cx: Float, cy: Float, r: Float) {
        c.save()
        c.translate(cx, cy)
        fillP.shader = packShader
        c.drawCircle(0f, 0f, r, fillP)
        fillP.shader = null
        strokeP.color = 0x30000000
        strokeP.strokeWidth = 2f
        var q = r - 8f
        while (q > 70f) { c.drawCircle(0f, 0f, q, strokeP); q -= 9f }
        strokeP.color = 0xFF6A5444.toInt()
        strokeP.strokeWidth = 2.5f
        c.drawCircle(0f, 0f, r - 1f, strokeP)
        c.restore()
    }

    private fun hub(c: Canvas, cx: Float, cy: Float, deg: Float) {
        c.save()
        c.translate(cx, cy)
        fillP.color = 0xFF2B2A28.toInt(); c.drawCircle(0f, 0f, 62f, fillP)
        strokeP.color = 0xFFB9B9B3.toInt(); strokeP.strokeWidth = 7f; c.drawCircle(0f, 0f, 58f, strokeP)
        fillP.color = 0xFF171716.toInt(); c.drawCircle(0f, 0f, 49f, fillP)
        c.rotate(-deg)
        fillP.color = 0xFFDADAD4.toInt(); c.drawCircle(0f, 0f, 37f, fillP)
        fillP.color = 0xFF141413.toInt(); c.drawCircle(0f, 0f, 27f, fillP)
        fillP.color = 0xFFDADAD4.toInt()
        for (i in 0 until 6) {
            c.save()
            c.rotate(i * 60f)
            c.drawRect(-4.5f, -28f, 4.5f, -19f, fillP)
            c.restore()
        }
        fillP.color = 0xFF0C0C0B.toInt(); c.drawCircle(0f, 0f, 14f, fillP)
        strokeP.color = 0xFF8D8D88.toInt(); strokeP.strokeWidth = 2f; c.drawCircle(0f, 0f, 14f, strokeP)
        fillP.color = 0xFFBDBDB7.toInt(); c.drawCircle(0f, 0f, 5f, fillP)
        c.restore()
    }

    private fun needle(c: Canvas, l: Float, db: Float) {
        val cx = l + 110f
        val cy = 1325f
        val th = Math.toRadians(theta(db).toDouble())
        val tx = cx + 130f * sin(th).toFloat()
        val ty = cy - 130f * cos(th).toFloat()
        c.save()
        c.clipRect(l + 6f, 1169f, l + 214f, 1263f)
        line(c, cx + 3f, cy, tx + 3f, ty + 2f, 0x44000000, 3.5f)
        line(c, cx, cy, tx, ty, 0xFF111111.toInt(), 2.6f)
        fillP.color = 0xFF0E0E0E.toInt()
        c.drawCircle(cx, 1268f, 20f, fillP)
        c.restore()
    }

    private fun counter(c: Canvas, tMs: Long) {
        val sec = (tMs / 1000).toInt()
        val frac = (tMs % 1000) / 1000f
        val mm = (sec / 60) % 100
        val ss = sec % 60
        val digs = intArrayOf(mm / 10, mm % 10, ss / 10, ss % 10)
        for (i in 0..3) {
            val l = 727f + 28.5f * i
            c.save()
            c.clipRect(l + 1f, 1192f, l + 27.5f, 1239f)
            var off = 0f
            if (i == 3 && frac > 0.8f) off = ((frac - 0.8f) / 0.2f) * 47f
            val x = l + 14.25f
            c.drawText(digs[i].toString(), x, 1228f - off, digitP)
            if (off > 0f) c.drawText(((digs[i] + 1) % 10).toString(), x, 1228f - off + 47f, digitP)
            c.restore()
        }
    }

    private fun ease(x: Float): Float {
        val i = 1f - x
        return 1f - i * i * i
    }

    private fun lyricsLayer(c: Canvas, tMs: Long) {
        if (lines.isEmpty()) return
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= tMs) idx = i else break
        }
        val e = if (idx >= 0) ease(((tMs - lines[idx].timeMs) / 350f).coerceIn(0f, 1f)) else 1f
        val prevA = if (idx >= 0) idx - 1 else -1

        c.save()
        c.clipRect(RX - 30f, LY0 - 10f, RX2 + 30f, LY1 + 10f)
        textP.textAlign = Paint.Align.LEFT
        textP.letterSpacing = 0f
        for (i in (idx - 2)..(idx + 2)) {
            if (i < 0 || i >= lines.size) continue
            val wl = wrapped[i]
            if (wl.rows.isEmpty()) continue
            val pos = (i - idx) + (1f - e)
            val ap = abs(pos)
            if (ap >= 2f) continue
            val top = topFor(i, idx) * e + topFor(i, prevA) * (1f - e)
            val col = mix(st.lyricOff, st.lyricOn, (1f - ap).coerceIn(0f, 1f))
            val aMain = (2f - ap).coerceIn(0f, 1f)
            textP.textSize = wl.size
            val lh = wl.size * L_LH
            for (r in wl.rows.indices) {
                val mid = top + r * lh + lh / 2f
                val edge = min((mid - LY0) / 80f, (LY1 - mid) / 80f).coerceIn(0f, 1f)
                val a = (aMain * edge * Color.alpha(col)).toInt()
                if (a <= 0) continue
                textP.color = alphaC(col, a)
                c.drawText(wl.rows[r], RX, top + r * lh + wl.size * 0.88f, textP)
            }
        }
        c.restore()
    }

    private fun spectrum(c: Canvas, frame: Int) {
        val nb = Analysis.NBARS
        val pitch = RW / nb
        val bw = pitch * 0.72f
        for (i in 0 until nb) {
            val v = an.bar(frame, i)
            var g = v
            var wgt = 1f
            for (a in 1..10) {
                wgt *= 0.92f
                val q = an.bar(frame - a, i) * wgt
                if (q > g) g = q
            }
            val x = RX + i * pitch
            if (g > v + 0.012f) c.drawRect(x, SB - g * HMAX, x + bw, SB, ghostP)
            c.drawRect(x, SB - max(v * HMAX, 3f), x + bw, SB, barP)
        }
    }

    private fun progress(c: Canvas, tMs: Long) {
        val p = (tMs.toFloat() / dur).coerceIn(0f, 1f)
        val x = RX + RW * p
        val lite = lighten(st.accent, 0.35f)
        line(c, RX, PY, x, PY, alphaC(st.accent, 0x40), 11f)
        line(c, RX, PY, x, PY, lite, 4f)
        c.save()
        c.translate(x, PY)
        fillP.shader = knobGlow
        c.drawCircle(0f, 0f, 38f, fillP)
        fillP.shader = null
        fillP.color = lite
        c.drawCircle(0f, 0f, 12f, fillP)
        c.restore()
        monoP.textAlign = Paint.Align.LEFT
        monoP.textSize = 30f
        monoP.color = 0xFF9C917E.toInt()
        c.drawText(fmt(tMs), RX, LABEL_Y, monoP)
    }
}
