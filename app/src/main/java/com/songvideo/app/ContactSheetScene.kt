package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ------------------------------------------------------------------------------------------------
// "Contact sheet": a photographer's table. Every song is one frame of a roll of black and white
// film, each a different framing of the photo. The frame of the song playing is ringed in red wax
// pencil and printed large, in colour; the titles are typed on the shot log beside it.
// ------------------------------------------------------------------------------------------------

private val SHEET = RectF(48f, 34f, 1240f, 1048f)
private val PRINT = RectF(1290f, 44f, 1876f, 470f)
private val LOG = RectF(1286f, 508f, 1880f, 1054f)
private const val FRAME_W = 258f
private const val FRAME_H = 160f
private const val GAP = 14f
private const val STRIP_H = 210f
private const val STRIP_GAP = 6f

/** zoom, where across (0..1), where down (0..1): sixteen ways of framing the same subject */
private val SHOTS = arrayOf(
    floatArrayOf(1.00f, 0.50f, 0.28f), floatArrayOf(1.62f, 0.48f, 0.14f), floatArrayOf(1.22f, 0.30f, 0.30f), floatArrayOf(2.15f, 0.50f, 0.20f),
    floatArrayOf(1.36f, 0.70f, 0.34f), floatArrayOf(1.06f, 0.50f, 0.66f), floatArrayOf(1.85f, 0.38f, 0.30f), floatArrayOf(1.30f, 0.56f, 0.06f),
    floatArrayOf(2.45f, 0.53f, 0.17f), floatArrayOf(1.14f, 0.66f, 0.46f), floatArrayOf(1.66f, 0.30f, 0.20f), floatArrayOf(1.44f, 0.50f, 0.42f),
    floatArrayOf(1.92f, 0.64f, 0.24f), floatArrayOf(1.24f, 0.40f, 0.12f), floatArrayOf(1.74f, 0.50f, 0.36f), floatArrayOf(1.10f, 0.50f, 0.22f)
)

class ContactSheetScene(
    private val photo: Bitmap?,
    st: CompStyle,
    songs: List<CompSong>,
    w: Int,
    h: Int
) : DesignScene(st, songs, w, h) {

    private val desk: Int = if (st.bgFromPhoto && photo != null) compPhotoColor(photo) else st.bg
    private val paper: Int = st.line
    private val typed: Typeface = Kit.chosen(st.listFont, st.listFontPath, "serif-monospace", 400)
    private val hand: Typeface = if (st.titleFont == "design") Kit.face("casual", 700) else Kit.chosen(st.titleFont, st.titleFontPath, "casual", 700)
    private var rowH = 30f
    private var rowTop = 600f

    // only as many strips of film as the songs need (never fewer than two); the title takes the rest
    private val strips = max(2, (n + 3) / 4)
    private val titleH = when (strips) { 4 -> 150f; 3 -> 268f; else -> 310f }
    private val titleTop = SHEET.top + (SHEET.height() - titleH - strips * (STRIP_H + STRIP_GAP)) / 2f
    private val firstStrip = titleTop + titleH

    init {
        layoutLog()
        paintBase { c ->
            drawDesk(c)
            drawSheet(c)
            drawPrintPaper(c)
            drawLog(c)
            drawPencil(c)
        }
        grain(2)
    }

    // ---------------------------------------------------------------- framing

    /** The part of the photo used for frame [k], as the film's 3:2 shape. */
    private fun shot(p: Bitmap, k: Int): android.graphics.Rect {
        val s = SHOTS[k % SHOTS.size]
        val ratio = FRAME_W / FRAME_H
        var cw: Float
        var ch: Float
        if (p.width.toFloat() / p.height > ratio) {
            ch = p.height.toFloat()
            cw = ch * ratio
        } else {
            cw = p.width.toFloat()
            ch = cw / ratio
        }
        cw /= s[0]
        ch /= s[0]
        val x = ((p.width - cw) * s[1]).roundToInt().coerceAtLeast(0)
        val y = ((p.height - ch) * s[2]).roundToInt().coerceAtLeast(0)
        return android.graphics.Rect(x, y, min(p.width, x + cw.roundToInt()), min(p.height, y + ch.roundToInt()))
    }

    private fun crop(p: Bitmap, k: Int, wide: Int, high: Int): Bitmap {
        val r = shot(p, k)
        val part = Bitmap.createBitmap(p, r.left, r.top, max(1, r.width()), max(1, r.height()))
        return Kit.cover(part, wide, high, 0.5f, 0.5f)
    }

    private fun frameRect(k: Int): RectF {
        val col = k % 4
        val row = k / 4
        val x = SHEET.left + 74f + col * (FRAME_W + GAP)
        val y = firstStrip + row * (STRIP_H + STRIP_GAP) + 27f
        return RectF(x, y, x + FRAME_W, y + FRAME_H)
    }

    // ---------------------------------------------------------------- desk and sheet

    private fun drawDesk(c: Canvas) {
        Kit.wood(c, RectF(0f, 0f, 1920f, 1080f), desk, 23L)
        val light = Paint()
        light.shader = LinearGradient(0f, 0f, 1500f, 1080f, intArrayOf(0x26FFF3DC, 0x00000000, 0x4D000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, light)
    }

    private fun drawSheet(c: Canvas) {
        Kit.shadow(c, SHEET, 3f, 20f, 9f, 16f, 0x77000000)
        c.drawRect(SHEET, Kit.paint(paper))
        c.drawRect(SHEET.left, SHEET.top, SHEET.right, SHEET.bottom, Kit.grainPaint(0xFF8A8478.toInt(), 22, 0.3f, 4L, 1.4f))
        drawTitle(c)
        for (row in 0 until strips) drawStrip(c, row)
    }

    private fun drawTitle(c: Canvas) {
        val x = SHEET.left + 46f
        val small = listOf(st.line1, st.line2).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        val big = st.line3.trim()
        val roomy = titleH > 200f
        // the wax pencil lies across the top right corner of the sheet
        val room = if (roomy) SHEET.width() - 120f else SHEET.width() - 440f
        val floor = firstStrip - if (roomy) 40f else 30f
        val ceiling = SHEET.top + 10f
        val sp = Kit.ink(hand, 40f, st.title)
        val bp = Kit.ink(hand, 90f, st.big)
        bp.style = Paint.Style.FILL_AND_STROKE
        bp.strokeJoin = Paint.Join.ROUND
        var scale = 1f
        while (true) {
            val smallSize = (if (roomy) 54f else 40f) * scale
            val bigSize = (if (roomy) 164f else 90f) * scale
            var base = floor
            var line = floor - 20f            // where the small line sits when there is no big word
            var topMost = floor
            var bigText = ""
            if (big.isNotEmpty()) {
                bigText = Kit.fit(bp, big, bigSize, room - 20f, 0.32f)
                bp.strokeWidth = bigSize * 0.028f
                // letters that hang below the line move up, clear of the pencil stroke
                base = floor - max(0f, Kit.drop(bp, bigText) - 10f)
                line = base - max(bigSize * 0.84f, Kit.rise(bp, bigText) + 8f) - if (roomy) 16f else 2f
                topMost = base - Kit.rise(bp, bigText)
            }
            var smallText = ""
            if (small.isNotEmpty()) {
                smallText = Kit.fit(sp, small, smallSize, room, 0.6f)
                line -= Kit.drop(sp, smallText) * 0.5f
                topMost = line - Kit.rise(sp, smallText)
            }
            if (topMost < ceiling && scale > 0.6f) {
                scale -= 0.06f
                continue
            }
            if (bigText.isNotEmpty()) {
                c.drawText(bigText, x - 3f, base, bp)
                val wd = bp.measureText(bigText)
                Kit.crayon(c, Kit.handLine(x, floor + 16f, x + wd + 24f, floor + 8f, 3.4f, Random(4)), st.icon, if (roomy) 8f else 6f, 15L)
            }
            if (smallText.isNotEmpty()) c.drawText(smallText, x, line, sp)
            break
        }
    }

    private fun drawStrip(c: Canvas, row: Int) {
        val top = firstStrip + row * (STRIP_H + STRIP_GAP)
        val strip = RectF(SHEET.left + 40f, top, SHEET.right - 36f, top + STRIP_H)
        Kit.shadow(c, strip, 2f, 4f, 2f, 4f, 0x55000000)
        c.drawRect(strip, Kit.paint(0xFF17130F.toInt()))
        // sprocket holes show the paper through
        val hole = Kit.paint(Kit.mix(paper, 0xFF6A6258.toInt(), 0.32f))
        var x = strip.left + 10f
        while (x < strip.right - 12f) {
            c.drawRoundRect(RectF(x, top + 4f, x + 9f, top + 12f), 2.2f, 2.2f, hole)
            c.drawRoundRect(RectF(x, top + STRIP_H - 9f, x + 9f, top + STRIP_H - 1.5f), 2.2f, 2.2f, hole)
            x += 22.6f
        }
        val edge = Kit.ink(Kit.face("sans-serif-condensed", 700), 12.5f, st.head)
        edge.letterSpacing = 0.14f
        val head = st.header.trim().uppercase()

        for (col in 0 until 4) {
            val k = row * 4 + col
            val r = frameRect(k)
            if (photo != null && k < n) {
                val pic = crop(photo, k, (r.width() * sc).roundToInt(), (r.height() * sc).roundToInt())
                val bw = Kit.gray(pic, 1.14f, if (k % 3 == 1) -0.04f else if (k % 5 == 2) 0.05f else 0f)
                Kit.noise(bw, 13, 200L + k)
                c.drawBitmap(bw, null as android.graphics.Rect?, r, Paint(Paint.FILTER_BITMAP_FLAG))
                bw.recycle()
            } else if (k < n) {
                c.drawRect(r, Kit.paint(0xFF4A4640.toInt()))
                val t = Kit.ink(Kit.face("casual"), 60f, 0xFFD9D4CA.toInt(), Paint.Align.CENTER)
                c.drawText("${k + 1}", r.centerX(), r.centerY() + 20f, t)
            } else {
                // film that was never exposed
                c.drawRect(r, Kit.paint(0xFF241A12.toInt()))
                if (k == n) {
                    val flare = Paint()
                    flare.shader = LinearGradient(r.left, 0f, r.right, 0f, intArrayOf(0xFFF6A23A.toInt(), 0xCC9C3A12.toInt(), 0x00241A12), floatArrayOf(0f, 0.25f, 0.75f), Shader.TileMode.CLAMP)
                    c.drawRect(r, flare)
                }
            }
            // the maker's print and the frame numbers along the edges of the film
            if (head.isNotEmpty() && col % 2 == 0) c.drawText(Kit.cut(edge, head, FRAME_W * 1.5f), r.left + 6f, top + 23.6f, edge)
            val num = Kit.ink(Kit.face("sans-serif-condensed", 700), 12.5f, st.head, Paint.Align.CENTER)
            c.drawText("${k + 1}", r.centerX(), top + STRIP_H - 11.4f, num)
            c.drawText("▸ ${k + 1}A", r.right - 26f, top + STRIP_H - 11.4f, num)
        }
    }

    // ---------------------------------------------------------------- the big print

    private fun drawPrintPaper(c: Canvas) {
        c.save()
        c.rotate(1.6f, PRINT.centerX(), PRINT.centerY())
        Kit.shadow(c, PRINT, 3f, 18f, 8f, 14f, 0x77000000)
        c.drawRect(PRINT, Kit.paint(Kit.light(paper, 0.35f)))
        c.restore()
    }

    // ---------------------------------------------------------------- shot log

    private fun layoutLog() {
        val top = LOG.top + 82f
        val bottom = LOG.bottom - 18f
        rowH = min(38f, (bottom - top) / max(1, n))
        rowTop = top
    }

    private fun drawLog(c: Canvas) {
        c.save()
        c.rotate(-0.8f, LOG.centerX(), LOG.centerY())
        Kit.shadow(c, LOG, 3f, 16f, 7f, 12f, 0x66000000)
        c.drawRect(LOG, Kit.paint(Kit.mix(paper, 0xFFEFE3C2.toInt(), 0.5f)))
        c.drawRect(LOG.left, LOG.top, LOG.right, LOG.bottom, Kit.grainPaint(0xFF8A7A58.toInt(), 30, 0.3f, 6L, 1.4f))
        val hp = Kit.ink(typed, 26f, st.name)
        c.drawText("Shot log", LOG.left + 26f, LOG.top + 46f, hp)
        hp.textAlign = Paint.Align.RIGHT
        val mins = max(1L, (totalMs + 30_000L) / 60_000L)
        c.drawText(if (n == 1) "1 song, $mins min" else "$n songs, $mins min", LOG.right - 26f, LOG.top + 46f, hp)
        c.drawRect(LOG.left + 24f, LOG.top + 62f, LOG.right - 24f, LOG.top + 63.6f, Kit.paint(Kit.alpha(st.name, 200)))
        for (i in 0 until n) drawEntry(c, i)
        // a bulldog clip holds the sheet
        val jaw = RectF(LOG.centerX() - 74f, LOG.top - 20f, LOG.centerX() + 74f, LOG.top + 14f)
        Kit.shadow(c, jaw, 6f, 8f, 4f, 7f, 0x66000000)
        val metal = Paint(Paint.ANTI_ALIAS_FLAG)
        metal.shader = LinearGradient(0f, jaw.top, 0f, jaw.bottom, intArrayOf(0xFF4C5054.toInt(), 0xFF25272A.toInt(), 0xFF0F1011.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(jaw, 6f, 6f, metal)
        val wire = Kit.stroke(0xFFB9BEC3.toInt(), 3.4f)
        c.drawArc(RectF(LOG.centerX() - 44f, LOG.top - 46f, LOG.centerX() - 12f, LOG.top - 6f), 150f, 240f, false, wire)
        c.drawArc(RectF(LOG.centerX() + 12f, LOG.top - 46f, LOG.centerX() + 44f, LOG.top - 6f), 150f, 240f, false, wire)
        c.restore()
    }

    private fun drawEntry(c: Canvas, i: Int) {
        val size = min(25f, rowH * 0.74f)
        val base = rowTop + i * rowH + rowH * 0.72f
        val p = Kit.ink(typed, size, st.name)
        val num = (i + 1).toString().padStart(2, '0')
        c.drawText(num, LOG.left + 26f, base, p)
        val tp = Kit.ink(typed, size, st.time, Paint.Align.RIGHT)
        val t = time(i)
        c.drawText(t, LOG.right - 26f, base, tp)
        val x = LOG.left + 78f
        val room = LOG.right - 26f - tp.measureText(t) - 18f - x
        if (rowH >= 34f && p.measureText(name(i)) * 0.66f > room) {
            // typed over two lines when the form has space for it
            val two = Kit.block(p, name(i), size * 0.66f, room, 2, 0.9f)
            val first = base - (two.lines.size - 1) * two.size * 0.55f
            for ((k, line) in two.lines.withIndex()) c.drawText(line, x, first + k * two.size * 1.06f, p)
        } else {
            c.drawText(Kit.fit(p, name(i), size, room, 0.62f), x, base, p)
        }
    }

    // ---------------------------------------------------------------- the wax pencil

    private fun drawPencil(c: Canvas) {
        c.save()
        c.translate(1216f, 52f)
        c.rotate(164f)
        val len = 368f
        Kit.shadow(c, RectF(0f, -12f, len + 40f, 12f), 10f, 9f, -8f, -12f, 0x66000000)
        val body = Paint(Paint.ANTI_ALIAS_FLAG)
        body.shader = LinearGradient(0f, -15f, 0f, 15f, intArrayOf(Kit.dark(st.icon, 0.15f), Kit.light(st.icon, 0.35f), st.icon, Kit.dark(st.icon, 0.45f)), floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, -15f, len - 66f, 15f, body)
        // the paper wrapper that is peeled back as the wax wears down
        val wrap = Path()
        wrap.moveTo(len - 66f, -15f)
        wrap.lineTo(len - 8f, -13f)
        wrap.lineTo(len - 2f, -4f)
        wrap.lineTo(len - 22f, 2f)
        wrap.lineTo(len - 6f, 8f)
        wrap.lineTo(len - 16f, 13f)
        wrap.lineTo(len - 66f, 15f)
        wrap.close()
        c.drawPath(wrap, Kit.paint(0xFFEDE7DA.toInt()))
        c.drawPath(wrap, Kit.stroke(0x55000000, 1.2f))
        val tip = Path()
        tip.moveTo(len - 24f, -9f)
        tip.lineTo(len + 34f, -2f)
        tip.quadTo(len + 40f, 0f, len + 34f, 3f)
        tip.lineTo(len - 24f, 9f)
        tip.close()
        c.drawPath(tip, body)
        c.drawLine(len - 74f, -15f, len - 74f, 15f, Kit.stroke(0x66000000, 2f))
        val print = Kit.ink(Kit.face("sans-serif-condensed", 700), 17f, 0xFFF6E7D8.toInt(), Paint.Align.CENTER)
        print.letterSpacing = 0.1f
        c.rotate(180f, 130f, 0f)
        c.drawText("CHINA MARKER", 130f, 6f, print)
        c.restore()
    }

    // ---------------------------------------------------------------- the song playing

    override fun now(c: Canvas, i: Int) {
        // the frame is chosen
        val r = frameRect(i)
        Kit.crayon(c, Kit.handLoop(r.centerX(), r.centerY(), r.width() * 0.56f, r.height() * 0.62f, 900L + i), st.icon, 8f, 40L + i)
        for (k in 0 until i) {
            val f = frameRect(k)
            val tick = Path()
            tick.moveTo(f.right - 40f, f.top + 20f)
            tick.lineTo(f.right - 30f, f.top + 32f)
            tick.lineTo(f.right - 10f, f.top + 4f)
            Kit.crayon(c, tick, st.icon, 4.4f, 70L + k)
        }

        // and printed large
        c.save()
        c.rotate(1.6f, PRINT.centerX(), PRINT.centerY())
        val box = RectF(PRINT.left + 20f, PRINT.top + 20f, PRINT.right - 20f, PRINT.bottom - 36f)
        if (photo != null) {
            val pic = crop(photo, i, (box.width() * sc).roundToInt(), (box.height() * sc).roundToInt())
            c.drawBitmap(pic, null as android.graphics.Rect?, box, Paint(Paint.FILTER_BITMAP_FLAG))
            pic.recycle()
        } else {
            c.drawRect(box, Kit.paint(0xFF4A4640.toInt()))
            c.drawText("${i + 1}", box.centerX(), box.centerY() + 44f, Kit.ink(Kit.face("casual"), 130f, 0xFFD9D4CA.toInt(), Paint.Align.CENTER))
        }
        val cap = Kit.ink(hand, 27f, 0xFF22201D.toInt())
        c.drawText("frame ${i + 1}", PRINT.left + 24f, PRINT.bottom - 9f, cap)
        cap.textAlign = Paint.Align.RIGHT
        c.drawText(time(i), PRINT.right - 24f, PRINT.bottom - 9f, cap)
        c.restore()

        // and marked in the log
        c.save()
        c.rotate(-0.8f, LOG.centerX(), LOG.centerY())
        val y = rowTop + i * rowH
        val rnd = Random(300L + i)
        Kit.crayon(c, Kit.handLine(LOG.left + 72f, y + rowH * 0.93f, LOG.right - 22f, y + rowH * 0.86f, 2.6f, rnd), st.icon, 4f, 80L + i)
        Kit.crayon(c, Kit.handLoop(LOG.left + 42f, y + rowH * 0.5f, 25f, rowH * 0.56f, 60L + i), st.icon, 3.2f, 90L + i)
        c.restore()
    }
}
