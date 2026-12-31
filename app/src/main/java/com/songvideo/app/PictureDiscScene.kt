package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import java.util.Random
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// ------------------------------------------------------------------------------------------------
// "Picture disc": a turntable seen from above. The photo is pressed into the record, each song has
// its own band of grooves (as wide as the song is long) and the needle stands on the song playing.
// Right: the sleeve card with the title and the two sides of the track list.
// ------------------------------------------------------------------------------------------------

private const val CX = 580f                 // centre of the platter
private const val CY = 545f
private const val PLATTER_R = 494f
private const val DISC_R = 452f
private const val LEAD_IN = 438f            // grooves of the first song start here ...
private const val LEAD_OUT = 182f           // ... and the last song ends here
private const val PIVOT_X = 1122f           // tone arm
private const val PIVOT_Y = 172f
private const val ARM_LEN = 600f

private val CARD = RectF(1214f, 56f, 1866f, 1024f)
private const val CARD_TILT = -0.45f
private const val PAD = 46f

class PictureDiscScene(
    private val photo: Bitmap?,
    st: CompStyle,
    songs: List<CompSong>,
    w: Int,
    h: Int
) : DesignScene(st, songs, w, h) {

    private val deck: Int = if (st.bgFromPhoto && photo != null) compPhotoColor(photo) else st.bg
    private val deckInk: Int = Kit.inkOn(deck, 0xFF39434C.toInt(), 0xFFDCE4EA.toInt())

    // where each song starts on the record (radius), one more for the end
    private val bounds = FloatArray(n + 1)

    // track list
    private val listFace: Typeface = Kit.chosen(st.listFont, st.listFontPath, "sans-serif", 500)
    private val rowTop = FloatArray(n)
    private var rowH = 40f
    private var rowSize = 26f
    private var timeW = 60f
    private val headY = FloatArray(2) { -1f }
    private val sideA = (n + 1) / 2

    init {
        val total = max(1L, totalMs).toFloat()
        for (i in 0 until n) bounds[i] = LEAD_IN - (LEAD_IN - LEAD_OUT) * (list[i].startMs / total)
        bounds[n] = LEAD_OUT

        paintBase { c ->
            drawDeck(c)
            drawPlatter(c)
            drawDisc(c)
            drawDeckHardware(c)
            drawCard(c)
        }
        grain(2)
    }

    // ---------------------------------------------------------------- deck and platter

    private fun drawDeck(c: Canvas) {
        val p = Paint()
        p.shader = LinearGradient(0f, 0f, 1920f, 1080f, Kit.light(deck, 0.16f), Kit.dark(deck, 0.12f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, p)
        // powder coating
        c.drawRect(0f, 0f, 1920f, 1080f, Kit.grainPaint(Color.WHITE, 34, 0.30f, 11L, 1.7f))
        c.drawRect(0f, 0f, 1920f, 1080f, Kit.grainPaint(Color.BLACK, 26, 0.30f, 12L, 1.7f))
    }

    private fun drawPlatter(c: Canvas) {
        Kit.shadow(c, Kit.circle(CX, CY, PLATTER_R + 2f), 34f, 16f, 24f, 0x6E000000)
        val metal = Kit.paint(Color.WHITE)
        metal.shader = SweepGradient(
            CX, CY,
            intArrayOf(
                0xFFC9CED2.toInt(), 0xFF868D94.toInt(), 0xFFEDEFF1.toInt(), 0xFF9BA2A8.toInt(), 0xFFD5D9DC.toInt(),
                0xFF7D848B.toInt(), 0xFFE3E6E9.toInt(), 0xFF959CA3.toInt(), 0xFFC9CED2.toInt()
            ), null
        )
        c.drawCircle(CX, CY, PLATTER_R, metal)
        c.drawCircle(CX, CY, PLATTER_R - 1f, Kit.stroke(0xAAFFFFFF.toInt(), 2f))
        c.drawCircle(CX, CY, DISC_R + 12f, Kit.stroke(0x66000000, 2.5f))

        // strobe dots, three rings of them
        val dot = Kit.paint(0xFF34393F.toInt())
        ring(c, 483.5f, 150, 3.9f, dot)
        ring(c, 473.5f, 186, 2.3f, dot)
        // the lamp lights them up orange on one side
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        glow.shader = RadialGradient(215f, 857f, 150f, intArrayOf(0x80FF8A1F.toInt(), 0x30FF8A1F, 0x00FF8A1F), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.save()
        val rim = Path()
        rim.addCircle(CX, CY, PLATTER_R, Path.Direction.CW)
        c.clipPath(rim)
        c.drawCircle(215f, 857f, 150f, glow)
        c.restore()
    }

    private fun ring(c: Canvas, r: Float, count: Int, size: Float, p: Paint) {
        for (k in 0 until count) {
            val a = 2.0 * PI * k / count
            c.drawCircle(CX + r * cos(a).toFloat(), CY + r * sin(a).toFloat(), size, p)
        }
    }

    // ---------------------------------------------------------------- the record

    private fun drawDisc(c: Canvas) {
        Kit.shadow(c, Kit.circle(CX, CY, DISC_R), 9f, 5f, 8f, 0x90000000.toInt())
        val disc = RectF(CX - DISC_R, CY - DISC_R, CX + DISC_R, CY + DISC_R)
        if (photo != null) {
            val side = (DISC_R * 2f * sc).toInt() + 2
            val pic = Kit.cover(photo, side, side, 0.5f, 0.3f)
            c.drawOval(disc, Kit.photoPaint(pic, disc))
        } else {
            c.drawOval(disc, Kit.paint(0xFF141416.toInt()))
            c.drawCircle(CX, CY, 176f, Kit.paint(st.line))
            val big = st.line3.trim()
            if (big.isNotEmpty()) {
                val t = Kit.ink(Kit.chosen(st.titleFont, st.titleFontPath, "sans-serif-condensed", 700), 80f, st.title, Paint.Align.CENTER)
                c.drawText(Kit.fit(t, big.uppercase(), 80f, 300f), CX, CY - 44f, t)
            }
        }

        // fine grooves over the picture
        val rnd = Random(31)
        val g = Kit.stroke(Color.BLACK, 0.9f)
        var r = LEAD_OUT
        while (r < LEAD_IN + 6f) {
            g.color = if (rnd.nextFloat() < 0.8f) Kit.alpha(Color.BLACK, 8 + rnd.nextInt(34)) else Kit.alpha(Color.WHITE, 6 + rnd.nextInt(14))
            c.drawCircle(CX, CY, r, g)
            r += 2.3f
        }
        // the quiet band between two songs catches the light
        for (i in 1 until n) {
            val b = bounds[i]
            c.drawCircle(CX, CY, b, Kit.stroke(0x22FFFFFF, 3.4f))
            c.drawCircle(CX, CY, b + 2.6f, Kit.stroke(0x55000000, 1.3f))
            c.drawCircle(CX, CY, b - 2.6f, Kit.stroke(0x30000000, 1.1f))
        }
        c.drawCircle(CX, CY, LEAD_IN + 6f, Kit.stroke(0x60000000, 2f))
        c.drawCircle(CX, CY, LEAD_OUT, Kit.stroke(0x55FFFFFF, 2.2f))

        // light sliding over the vinyl
        val gloss = Paint(Paint.ANTI_ALIAS_FLAG)
        gloss.shader = SweepGradient(
            CX, CY,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x3CFFFFFF, 0x0CFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x58FFFFFF, 0x10FFFFFF, 0x00FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.065f, 0.125f, 0.165f, 0.24f, 0.55f, 0.625f, 0.665f, 0.74f, 1f)
        )
        c.drawCircle(CX, CY, DISC_R - 4f, gloss)

        // black rim of the record with a bright edge at the top left
        c.drawCircle(CX, CY, DISC_R - 4.5f, Kit.stroke(0xFF0B0B0D.toInt(), 9f))
        val arc = RectF(disc)
        arc.inset(2.5f, 2.5f)
        c.drawArc(arc, 185f, 86f, false, Kit.stroke(0x8CFFFFFF.toInt(), 2.2f))
        c.drawArc(arc, 5f, 80f, false, Kit.stroke(0x40FFFFFF, 1.6f))

        drawDiscLettering(c)

        // centre: pressed ring, spindle
        c.drawCircle(CX, CY, 96f, Kit.stroke(0x50FFFFFF, 2f))
        c.drawCircle(CX, CY, 92f, Kit.stroke(0x55000000, 2f))
        Kit.shadow(c, Kit.circle(CX, CY, 13f), 5f, 4f, 6f, 0x90000000.toInt())
        val pin = Kit.paint(Color.WHITE)
        pin.shader = RadialGradient(CX - 4f, CY - 4f, 17f, intArrayOf(0xFFFFFFFF.toInt(), 0xFFAEB4BA.toInt(), 0xFF4C5258.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(CX, CY, 13f, pin)
    }

    private fun drawDiscLettering(c: Canvas) {
        // stamped along the lower edge
        val print = Kit.ink(Kit.face("sans-serif-condensed", 700), 21f, 0xE6FFFFFF.toInt(), Paint.Align.CENTER)
        print.letterSpacing = 0.22f
        print.setShadowLayer(5f, 0f, 1f, 0xC0000000.toInt())
        val low = Path()
        low.addArc(RectF(CX - 426f, CY - 426f, CX + 426f, CY + 426f), 150f, -120f)
        c.drawTextOnPath("STEREO      33⅓ RPM", low, 0f, 0f, print)

        // scratched by hand into the smooth run-out, like a real pressing
        val etch = Kit.ink(Kit.face("casual"), 19f, 0xB0FFFFFF.toInt(), Paint.Align.CENTER)
        etch.setShadowLayer(3f, 0f, 1f, 0xB0000000.toInt())
        val top = Path()
        top.addArc(RectF(CX - 128f, CY - 128f, CX + 128f, CY + 128f), 185f, 170f)
        c.drawTextOnPath("SVLP ${1000 + n * 7}  A-1", top, 0f, 0f, etch)
        c.drawArc(CX - 160f, CY - 160f, CX + 160f, CY + 160f, 20f, 300f, false, Kit.stroke(0x50FFFFFF, 1.2f))
    }

    // ---------------------------------------------------------------- knobs and switches

    private fun chrome(r: Float, x: Float, y: Float): Paint {
        val p = Kit.paint(Color.WHITE)
        p.shader = RadialGradient(
            x - r * 0.35f, y - r * 0.4f, r * 1.7f,
            intArrayOf(0xFFFDFEFE.toInt(), 0xFFC3C9CE.toInt(), 0xFF6F767D.toInt()),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        return p
    }

    private fun knob(c: Canvas, x: Float, y: Float, r: Float) {
        Kit.shadow(c, Kit.circle(x, y, r), 9f, 5f, 8f, 0x70000000)
        c.drawCircle(x, y, r, chrome(r, x, y))
        c.drawCircle(x, y, r - 0.8f, Kit.stroke(0x50000000, 1.4f))
    }

    private fun drawDeckHardware(c: Canvas) {
        val label = Kit.ink(Kit.face("sans-serif-condensed", 700), 15f, deckInk, Paint.Align.CENTER)

        // screws in two corners
        for ((x, y) in listOf(34f to 34f, 34f to 1046f, 1178f to 34f)) {
            knob(c, x, y, 9f)
            c.drawLine(x - 5f, y + 3f, x + 5f, y - 3f, Kit.stroke(0xFF5B6168.toInt(), 2.4f))
        }

        // strobe lamp
        knob(c, 112f, 900f, 34f)
        val lens = Kit.paint(Color.WHITE)
        lens.shader = RadialGradient(116f, 894f, 22f, intArrayOf(0xFFFFE3B0.toInt(), 0xFFFF8A1F.toInt(), 0xFFB54A00.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(114f, 898f, 17f, lens)

        // start / stop
        val btn = RectF(52f, 972f, 160f, 1032f)
        Kit.shadow(c, btn, 8f, 9f, 5f, 8f, 0x70000000)
        val bp = Paint(Paint.ANTI_ALIAS_FLAG)
        bp.shader = LinearGradient(0f, btn.top, 0f, btn.bottom, 0xFFE9ECEE.toInt(), 0xFF9AA1A8.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(btn, 8f, 8f, bp)
        c.drawText("start  stop", btn.centerX(), btn.centerY() + 6f, Kit.ink(Kit.face("sans-serif-condensed", 700), 17f, 0xFF2D343B.toInt(), Paint.Align.CENTER))

        // speed buttons with their little lamps
        for ((k, s) in listOf("33", "45").withIndex()) {
            val x = 1114f + k * 56f
            knob(c, x, 1008f, 21f)
            c.drawText(s, x, 1014f, Kit.ink(Kit.face("sans-serif-condensed", 700), 17f, 0xFF2D343B.toInt(), Paint.Align.CENTER))
            val lit = k == 0
            c.drawCircle(x, 972f, 5.5f, Kit.paint(if (lit) st.icon else 0xFF4B5258.toInt()))
            if (lit) {
                val halo = Kit.paint(Kit.alpha(st.icon, 110))
                halo.maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
                c.drawCircle(x, 972f, 9f, halo)
            }
        }

        // pitch slider
        val slot = RectF(1147f, 690f, 1158f, 920f)
        c.drawRoundRect(slot, 5f, 5f, Kit.paint(0xFF22272C.toInt()))
        val tick = Kit.stroke(deckInk, 1.6f)
        for (k in 0..16) {
            val y = 697f + k * 13.5f
            val long = k % 8 == 0
            c.drawLine(if (long) 1122f else 1130f, y, 1139f, y, tick)
        }
        val num = Kit.ink(Kit.face("sans-serif-condensed", 700), 15f, deckInk, Paint.Align.RIGHT)
        c.drawText("+8", 1117f, 702f, num)
        c.drawText("0", 1117f, 810f, num)
        c.drawText("−8", 1117f, 918f, num)
        val fader = RectF(1130f, 793f, 1176f, 817f)
        Kit.shadow(c, fader, 4f, 7f, 4f, 7f, 0x80000000.toInt())
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        fp.shader = LinearGradient(0f, fader.top, 0f, fader.bottom, intArrayOf(0xFFF4F6F7.toInt(), 0xFFB4BAC0.toInt(), 0xFF7C838A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(fader, 4f, 4f, fp)
        c.drawLine(1134f, 805f, 1172f, 805f, Kit.stroke(0xFF2D343B.toInt(), 2.6f))
        c.drawText("pitch", 1152f, 672f, label)

        // cueing lever
        c.drawLine(1070f, 262f, 1040f, 300f, Kit.stroke(0xFF9AA1A8.toInt(), 9f))
        knob(c, 1072f, 258f, 14f)
        Kit.shadow(c, Kit.circle(1038f, 303f, 13f), 6f, 4f, 7f, 0x70000000)
        c.drawCircle(1038f, 303f, 13f, Kit.paint(0xFF24282D.toInt()))

        // arm rest: a post on a round foot, with the little rubber cradle the arm clicks into
        knob(c, 1168f, 512f, 24f)
        val cradle = RectF(1142f, 476f, 1194f, 500f)
        Kit.shadow(c, cradle, 6f, 7f, 5f, 8f, 0x80000000.toInt())
        c.drawRoundRect(cradle, 6f, 6f, Kit.paint(0xFF22252A.toInt()))
        c.drawRoundRect(RectF(1158f, 472f, 1178f, 489f), 8f, 8f, Kit.paint(deck))
        c.drawLine(1147f, 480f, 1154f, 480f, Kit.stroke(0x66FFFFFF, 2f))
        c.drawLine(1168f, 500f, 1168f, 512f, Kit.stroke(0xFF5B6168.toInt(), 10f))

        // the base of the tone arm
        Kit.shadow(c, Kit.circle(PIVOT_X, PIVOT_Y, 86f), 18f, 9f, 14f, 0x70000000)
        val plate = Kit.paint(Color.WHITE)
        plate.shader = SweepGradient(
            PIVOT_X, PIVOT_Y,
            intArrayOf(0xFFD6DADD.toInt(), 0xFF8B9299.toInt(), 0xFFF2F4F5.toInt(), 0xFF99A0A7.toInt(), 0xFFD6DADD.toInt()), null
        )
        c.drawCircle(PIVOT_X, PIVOT_Y, 86f, plate)
        c.drawCircle(PIVOT_X, PIVOT_Y, 66f, Kit.stroke(0x55000000, 2f))
        c.drawCircle(PIVOT_X, PIVOT_Y, 62f, chrome(62f, PIVOT_X, PIVOT_Y))
        val t = Kit.stroke(0xFF454B52.toInt(), 1.6f)
        for (k in 0 until 44) {
            val a = 2.0 * PI * k / 44
            val inner = if (k % 4 == 0) 68f else 73f
            c.drawLine(PIVOT_X + inner * cos(a).toFloat(), PIVOT_Y + inner * sin(a).toFloat(), PIVOT_X + 80f * cos(a).toFloat(), PIVOT_Y + 80f * sin(a).toFloat(), t)
        }
    }

    // ---------------------------------------------------------------- sleeve card

    private fun cardSpace(c: Canvas) {
        c.rotate(CARD_TILT, CARD.centerX(), CARD.centerY())
    }

    private fun drawCard(c: Canvas) {
        c.save()
        cardSpace(c)
        Kit.shadow(c, CARD, 6f, 22f, 10f, 16f, 0x66000000)
        c.drawRect(CARD, Kit.paint(st.line))
        c.save()
        c.clipRect(CARD)
        c.drawRect(CARD, Kit.grainPaint(Color.WHITE, 30, 0.35f, 21L, 1.4f))
        c.restore()
        c.drawRect(CARD.left + 1f, CARD.top + 1f, CARD.right - 1f, CARD.bottom - 1f, Kit.stroke(0x22FFFFFF, 2f))

        val left = CARD.left + PAD
        val right = CARD.right - PAD
        val width = right - left
        val design = st.titleFont == "design"
        var y = CARD.top + 34f

        val small = Kit.ink(
            if (design) Kit.face("serif", 400, true) else Kit.chosen(st.titleFont, st.titleFontPath, "serif"),
            42f, st.title
        )
        for (s in listOf(st.line1, st.line2)) {
            val t = s.trim()
            if (t.isEmpty()) continue
            val shown = Kit.fit(small, t, 42f, width)
            c.drawText(shown, left, y + 38f, small)
            y += 48f
        }

        val big = st.line3.trim().uppercase()
        if (big.isNotEmpty()) {
            val bp = Kit.ink(Kit.chosen(st.titleFont, st.titleFontPath, "sans-serif-condensed", 700), 164f, st.big)
            var tb = Kit.block(bp, big, 164f, width, 2, 0.5f)
            // two lines are set smaller, so the song list keeps its room
            if (tb.lines.size > 1) tb = Kit.block(bp, big, 128f, width, 2, 0.6f)
            val size = tb.size
            bp.textSize = size
            var base = y
            for ((k, line) in tb.lines.withIndex()) {
                base += if (k == 0) max(size * 0.80f, Kit.rise(bp, line)) + 6f
                else max(size * 0.90f, Kit.drop(bp, tb.lines[k - 1]) + Kit.rise(bp, line) + 6f)
                c.drawText(line, left - size * 0.02f, base, bp)
            }
            y = base + max(16f, Kit.drop(bp, tb.lines.last()) + 8f)
        }
        y += 14f
        val head = st.header.trim()
        if (head.isNotEmpty()) {
            val hp = Kit.ink(Kit.face("sans-serif-condensed", 400), 26f, st.head)
            hp.letterSpacing = 0.06f
            c.drawText(Kit.fit(hp, head, 26f, width - 120f), left, y + 26f, hp)
            val rp = Kit.ink(Kit.face("sans-serif-condensed", 700), 26f, st.head, Paint.Align.RIGHT)
            c.drawText("33⅓", right, y + 26f, rp)
            y += 44f
        }
        c.drawRect(left, y, right, y + 3f, Kit.paint(st.title))
        y += 3f

        layoutList(y + 6f)
        val times = Kit.ink(listFace, rowSize, st.time)
        timeW = (0 until n).maxOfOrNull { times.measureText(time(it)) } ?: 0f
        val side = Kit.ink(Kit.face("serif", 700, true), 30f, st.rule)
        val hair = Kit.paint(Kit.alpha(st.rule, 90))
        for (k in 0..1) {
            if (headY[k] < 0f) continue
            val s = if (k == 0) "Side A" else "Side B"
            c.drawText(s, left, headY[k] + 35f, side)
            c.drawRect(left + side.measureText(s) + 16f, headY[k] + 27f, right, headY[k] + 28.6f, hair)
        }
        for (i in 0 until n) drawRow(c, i, st.name, st.time)
        c.restore()
    }

    private fun layoutList(top: Float) {
        if (n == 0) return
        val bottom = CARD.bottom - 30f
        val heads = if (n > sideA) 2 else 1
        val headH = 50f
        rowH = min(52f, (bottom - top - heads * headH - 8f) / n)
        rowSize = min(30f, rowH * 0.76f)
        var y = top + max(0f, bottom - top - heads * headH - n * rowH) * 0.3f
        for (i in 0 until n) {
            if (i == 0) { headY[0] = y; y += headH }
            if (i == sideA) { y += 8f; headY[1] = y; y += headH }
            rowTop[i] = y
            y += rowH
        }
    }

    private fun drawRow(c: Canvas, i: Int, nameColor: Int, numColor: Int) {
        val left = CARD.left + PAD
        val right = CARD.right - PAD
        val no = if (i < sideA) "A${i + 1}" else "B${i - sideA + 1}"
        val np = Kit.ink(listFace, rowSize, nameColor)
        val base = rowTop[i] + rowH / 2f + Kit.capHeight(np) / 2f
        val num = Kit.ink(Kit.face("sans-serif-condensed", 700), rowSize, numColor)
        c.drawText(no, left, base, num)
        val x = left + rowSize * 2.25f
        val room = right - timeW - 22f - x
        np.textSize = rowSize
        if (rowH >= 44f && np.measureText(name(i)) * 0.72f > room) {
            // a very long name takes two lines when the rows are tall enough for it
            val two = Kit.block(np, name(i), rowSize * 0.74f, room, 2, 0.86f)
            val first = rowTop[i] + rowH / 2f + Kit.capHeight(np) / 2f - (two.lines.size - 1) * two.size * 0.52f
            for ((k, line) in two.lines.withIndex()) c.drawText(line, x, first + k * two.size * 1.04f, np)
        } else {
            c.drawText(Kit.fit(np, name(i), rowSize, room, 0.72f), x, base, np)
        }
        val tp = Kit.ink(listFace, rowSize, numColor, Paint.Align.RIGHT)
        c.drawText(time(i), right, base, tp)
    }

    // ---------------------------------------------------------------- the song playing

    override fun now(c: Canvas, i: Int) {
        // the marker on the sleeve
        c.save()
        cardSpace(c)
        val band = RectF(CARD.left + 24f, rowTop[i] + 1.5f, CARD.right - 24f, rowTop[i] + rowH - 1.5f)
        c.drawRoundRect(band, 7f, 7f, Kit.paint(st.icon))
        val ink = Kit.inkOn(st.icon, Kit.dark(st.line, 0.45f), 0xFFFFFFFF.toInt())
        drawRow(c, i, ink, ink)
        c.restore()

        // the needle
        val r = bounds[i] - min(9f, (bounds[i] - bounds[i + 1]) * 0.35f)
        val d = hypot(PIVOT_X - CX, PIVOT_Y - CY)
        val a = (r * r - ARM_LEN * ARM_LEN + d * d) / (2f * d)
        val hgt = sqrt(max(0f, r * r - a * a))
        val ux = (PIVOT_X - CX) / d
        val uy = (PIVOT_Y - CY) / d
        val sx = CX + a * ux - hgt * uy
        val sy = CY + a * uy + hgt * ux
        drawArm(c, sx, sy)
    }

    private fun drawArm(c: Canvas, sx: Float, sy: Float) {
        val dx = sx - PIVOT_X
        val dy = sy - PIVOT_Y
        val len = hypot(dx, dy)
        val ux = dx / len
        val uy = dy / len
        val nx = -uy
        val ny = ux
        val deg = (atan2(uy, ux) * 180f / PI.toFloat())
        val hx = sx - ux * 80f
        val hy = sy - uy * 80f

        val tube = Path()
        tube.moveTo(PIVOT_X - ux * 46f, PIVOT_Y - uy * 46f)
        tube.lineTo(PIVOT_X + ux * 40f, PIVOT_Y + uy * 40f)
        tube.cubicTo(
            PIVOT_X + ux * len * 0.40f - nx * 34f, PIVOT_Y + uy * len * 0.40f - ny * 34f,
            hx - ux * len * 0.24f + nx * 30f, hy - uy * len * 0.24f + ny * 30f,
            hx, hy
        )

        // shadow of the whole arm on the record
        val sh = Kit.stroke(0x66000000, 17f)
        sh.maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
        c.save()
        c.translate(20f, 30f)
        c.drawPath(tube, sh)
        val shHead = Kit.stroke(0x66000000, 30f)
        shHead.maskFilter = sh.maskFilter
        c.drawLine(hx, hy, sx, sy, shHead)
        c.restore()

        // counterweight
        val wx = PIVOT_X - ux * 92f
        val wy = PIVOT_Y - uy * 92f
        c.save()
        c.translate(wx, wy)
        c.rotate(deg)
        val cw = RectF(-36f, -38f, 34f, 38f)
        Kit.shadow(c, cw, 10f, 9f, 8f, 12f, 0x66000000)
        val cp = Paint(Paint.ANTI_ALIAS_FLAG)
        cp.shader = LinearGradient(0f, -38f, 0f, 38f, intArrayOf(0xFF5C636A.toInt(), 0xFFF3F5F6.toInt(), 0xFFA2A9AF.toInt(), 0xFF464C52.toInt()), floatArrayOf(0f, 0.3f, 0.62f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(cw, 10f, 10f, cp)
        c.drawRect(14f, -38f, 34f, 38f, Kit.paint(0x66000000))
        val tick = Kit.stroke(0xFFE9ECEE.toInt(), 1.5f)
        for (k in -4..4) c.drawLine(18f, k * 8f, if (k % 2 == 0) 30f else 26f, k * 8f, tick)
        c.restore()

        // the tube: dark edge, body, one bright line
        c.drawPath(tube, Kit.stroke(0xFF666D74.toInt(), 17f))
        c.drawPath(tube, Kit.stroke(0xFFC6CCD1.toInt(), 11f))
        c.save()
        c.translate(-2.4f, -1.6f)
        c.drawPath(tube, Kit.stroke(0xF2FFFFFF.toInt(), 3.2f))
        c.restore()

        // head shell and cartridge
        c.save()
        c.translate(hx, hy)
        c.rotate(deg)
        val collar = RectF(-16f, -13f, 8f, 13f)
        val col = Paint(Paint.ANTI_ALIAS_FLAG)
        col.shader = LinearGradient(0f, -13f, 0f, 13f, intArrayOf(0xFF6B7279.toInt(), 0xFFF5F6F7.toInt(), 0xFF5B6168.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(collar, 3f, 3f, col)
        c.drawLine(34f, -16f, 58f, -36f, Kit.stroke(0xFFD3D7DA.toInt(), 4.4f))
        val shell = Path()
        shell.moveTo(6f, -19f)
        shell.lineTo(66f, -17f)
        shell.quadTo(83f, -10f, 83f, 0f)
        shell.quadTo(83f, 10f, 66f, 17f)
        shell.lineTo(6f, 19f)
        shell.close()
        val sp = Paint(Paint.ANTI_ALIAS_FLAG)
        sp.shader = LinearGradient(0f, -19f, 0f, 19f, intArrayOf(0xFF4A5058.toInt(), 0xFF1B1D21.toInt(), 0xFF0E0F11.toInt()), null, Shader.TileMode.CLAMP)
        c.drawPath(shell, sp)
        c.drawRoundRect(RectF(46f, -10f, 78f, 10f), 3f, 3f, Kit.paint(st.icon))
        c.drawCircle(18f, -8f, 3.4f, Kit.paint(0xFFC9CED2.toInt()))
        c.drawCircle(18f, 8f, 3.4f, Kit.paint(0xFFC9CED2.toInt()))
        c.drawCircle(80f, 0f, 2.6f, Kit.paint(0xFFFFFFFF.toInt()))
        c.restore()

        // cap over the pivot
        knob(c, PIVOT_X, PIVOT_Y, 33f)
        c.drawCircle(PIVOT_X, PIVOT_Y, 17f, Kit.stroke(0x66000000, 2f))
        c.drawCircle(PIVOT_X, PIVOT_Y, 14f, chrome(14f, PIVOT_X, PIVOT_Y))
        c.drawLine(PIVOT_X - 8f, PIVOT_Y + 5f, PIVOT_X + 8f, PIVOT_Y - 5f, Kit.stroke(0xFF4C5258.toInt(), 3f))
    }
}
