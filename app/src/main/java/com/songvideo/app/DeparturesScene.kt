package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// "Departures": a railway platform. The title is the yellow station name board, the photo is a lit
// poster, and the songs are the trains on a flip-letter departure board. Songs already heard show
// DEPARTED, the one playing lights up, the next one is BOARDING.
// ------------------------------------------------------------------------------------------------

private val BOARD = RectF(690f, 46f, 1874f, 1026f)
private val SIGN = RectF(54f, 46f, 650f, 322f)
private val POSTER = RectF(54f, 356f, 650f, 936f)
private val TICKER = RectF(54f, 956f, 650f, 1026f)
private const val ROW_TOP = 226f
private const val ROW_PITCH = 52.6f
private const val CELL_H = 46f
private const val PITCH = 24f
private const val CELL_W = 22f
private const val TIME_X = 748f
private const val STATUS_X = 1650f
private const val STATUS_CELLS = 8
private const val ROWS = 15

class DeparturesScene(
    private val photo: Bitmap?,
    st: CompStyle,
    songs: List<CompSong>,
    w: Int,
    h: Int
) : DesignScene(st, songs, w, h) {

    private val wall: Int = if (st.bgFromPhoto && photo != null) compPhotoColor(photo) else st.bg
    private val flapFace: Typeface = Kit.chosen(st.listFont, st.listFontPath, "sans-serif-condensed", 700)
    private val timeCells = if (hours) 7 else 5
    private val nameX = TIME_X + timeCells * PITCH + 18f
    private val nameCells = ((STATUS_X - 18f - nameX) / PITCH).toInt()

    private val cellP = Kit.paint(Color.WHITE)
    private val charP = Kit.ink(flapFace, 31f, Color.WHITE, Paint.Align.CENTER)
    private val capH = Kit.capHeight(charP)
    private val box = RectF()

    init {
        paintBase { c ->
            drawWall(c)
            drawSign(c)
            drawPoster(c)
            drawTicker(c)
            drawBoard(c)
        }
        grain(2)
    }

    // ---------------------------------------------------------------- wall

    private fun drawWall(c: Canvas) {
        val grout = Kit.dark(wall, 0.42f)
        c.drawColor(grout)
        val rnd = Random(5)
        val t = 108f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val shine = Paint(Paint.ANTI_ALIAS_FLAG)
        var y = -34f
        while (y < 1080f) {
            var x = -22f
            while (x < 1920f) {
                val v = rnd.nextFloat()
                p.color = if (v < 0.5f) Kit.dark(wall, (0.5f - v) * 0.16f) else Kit.light(wall, (v - 0.5f) * 0.09f)
                box.set(x + 1.6f, y + 1.6f, x + t - 1.6f, y + t - 1.6f)
                c.drawRoundRect(box, 5f, 5f, p)
                // glaze: a soft bright corner and a thin lit edge
                shine.shader = LinearGradient(box.left, box.top, box.right, box.bottom, intArrayOf(0x2AFFFFFF, 0x05FFFFFF, 0x1F000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                c.drawRoundRect(box, 5f, 5f, shine)
                c.drawLine(box.left + 6f, box.top + 1.4f, box.right - 6f, box.top + 1.4f, Kit.stroke(0x38FFFFFF, 1.6f))
                x += t
            }
            y += t
        }
        // platform edge with its yellow warning strip
        val floor = Paint()
        floor.shader = LinearGradient(0f, 1048f, 0f, 1080f, 0xFF3B3A38.toInt(), 0xFF1C1B1A.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 1048f, 1920f, 1080f, floor)
        c.drawRect(0f, 1056f, 1920f, 1072f, Kit.paint(0xFFE3B21A.toInt()))
        var x = 6f
        while (x < 1920f) {
            c.drawCircle(x, 1064f, 4.4f, Kit.paint(0xFFB48A0E.toInt()))
            x += 18f
        }
    }

    // ---------------------------------------------------------------- station name board

    private fun drawSign(c: Canvas) {
        Kit.shadow(c, SIGN, 10f, 20f, 10f, 18f, 0x88000000.toInt())
        c.drawRoundRect(SIGN, 8f, 8f, Kit.paint(st.line))
        val sheen = Paint()
        sheen.shader = LinearGradient(SIGN.left, SIGN.top, SIGN.right, SIGN.bottom, intArrayOf(0x30FFFFFF, 0x00FFFFFF, 0x26000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(SIGN, 8f, 8f, sheen)
        val frame = RectF(SIGN)
        frame.inset(13f, 13f)
        c.drawRect(frame, Kit.stroke(st.title, 4f))
        for (x in floatArrayOf(SIGN.left + 30f, SIGN.right - 30f)) for (y in floatArrayOf(SIGN.top + 30f, SIGN.bottom - 30f)) {
            c.drawCircle(x, y, 7f, Kit.paint(Kit.dark(st.line, 0.35f)))
            c.drawCircle(x - 1.4f, y - 1.6f, 3.6f, Kit.paint(Kit.light(st.line, 0.45f)))
        }

        val design = st.titleFont == "design"
        val face = if (design) Kit.face("sans-serif-condensed", 700) else Kit.chosen(st.titleFont, st.titleFontPath, "sans-serif-condensed", 700)
        val cx = SIGN.centerX()
        val width = SIGN.width() - 96f
        val top = listOf(st.line1, st.line2).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").uppercase()
        val big = st.line3.trim().uppercase()

        val tp = Kit.ink(face, 40f, st.title, Paint.Align.CENTER)
        val topBlock = if (top.isEmpty()) null else Kit.block(tp, top, 40f, width, 2, 0.6f)
        val bp = Kit.ink(face, 172f, st.big, Paint.Align.CENTER)
        val bigBlock = if (big.isEmpty()) null else Kit.block(bp, big, 172f, width, 2, 0.3f)

        // height of the whole text stack, centred above the footer line
        val room = SIGN.height() - 24f - 66f
        // each line gets the height its own letters need (Hindi is taller than English capitals)
        fun above(p: Paint, l: String, min: Float) = max(p.textSize * min, Kit.rise(p, l))
        fun below(p: Paint, l: String, min: Float) = max(p.textSize * min, Kit.drop(p, l) + 2f)
        var topH = 0f
        if (topBlock != null) {
            tp.textSize = topBlock.size
            for (l in topBlock.lines) topH += above(tp, l, 0.86f) + below(tp, l, 0.22f)
        }
        var bigH = 0f
        var bigSize = bigBlock?.size ?: 0f
        if (bigBlock != null) {
            bp.textSize = bigSize
            for (l in bigBlock.lines) bigH += above(bp, l, 0.80f) + below(bp, l, 0.08f)
            if (bigH > room - topH) {
                bigSize *= (room - topH) / bigH
                bigH = room - topH
            }
        }
        var y = SIGN.top + 24f + max(0f, (SIGN.height() - 24f - 52f - topH - bigH) / 2f)
        if (topBlock != null) {
            tp.textSize = topBlock.size
            for (l in topBlock.lines) {
                y += above(tp, l, 0.86f)
                c.drawText(l, cx, y, tp)
                y += below(tp, l, 0.22f)
            }
        }
        if (bigBlock != null) {
            bp.textSize = bigSize
            for (l in bigBlock.lines) {
                y += above(bp, l, 0.80f)
                c.drawText(l, cx, y, bp)
                y += below(bp, l, 0.08f)
            }
        }

        val small = Kit.ink(Kit.face("sans-serif-condensed", 700), 23f, st.title)
        c.drawRect(frame.left + 38f, SIGN.bottom - 62f, frame.right - 38f, SIGN.bottom - 59.6f, Kit.paint(st.title))
        c.drawText(if (n == 1) "1 song" else "$n songs", frame.left + 40f, SIGN.bottom - 30f, small)
        small.textAlign = Paint.Align.RIGHT
        val mins = max(1L, (totalMs + 30_000L) / 60_000L)
        c.drawText(if (mins == 1L) "1 minute" else "$mins minutes", frame.right - 40f, SIGN.bottom - 30f, small)
    }

    // ---------------------------------------------------------------- lit poster

    private fun drawPoster(c: Canvas) {
        val spill = Kit.paint(0x40FFF3D6)
        spill.maskFilter = BlurMaskFilter(34f, BlurMaskFilter.Blur.NORMAL)
        c.drawRect(POSTER, spill)
        Kit.shadow(c, POSTER, 10f, 14f, 8f, 16f, 0x77000000)
        val metal = Paint(Paint.ANTI_ALIAS_FLAG)
        metal.shader = LinearGradient(POSTER.left, POSTER.top, POSTER.right, POSTER.bottom, intArrayOf(0xFFE7EAEC.toInt(), 0xFF878E95.toInt(), 0xFFD5D9DD.toInt(), 0xFF6E757C.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(POSTER, 10f, 10f, metal)
        val inner = RectF(POSTER)
        inner.inset(15f, 15f)
        if (photo != null) {
            val pic = Kit.cover(photo, (inner.width() * sc).toInt(), (inner.height() * sc).toInt(), 0.5f, 0.3f)
            c.drawRect(inner, Kit.photoPaint(pic, inner))
        } else {
            c.drawRect(inner, Kit.paint(Kit.dark(wall, 0.5f)))
            val word = st.line3.trim().uppercase()
            if (word.isNotEmpty()) {
                val p = Kit.ink(Kit.face("sans-serif-condensed", 700), 130f, 0xFFF4F1E6.toInt(), Paint.Align.CENTER)
                val tb = Kit.block(p, word, 130f, inner.width() - 80f, 3, 0.4f)
                p.textSize = tb.size
                var y = inner.centerY() - (tb.lines.size - 1) * tb.size * 0.5f + tb.size * 0.35f
                for (l in tb.lines) {
                    c.drawText(l, inner.centerX(), y, p)
                    y += tb.size
                }
            }
        }
        // glass in front of the poster
        c.save()
        c.clipRect(inner)
        val glass = Paint()
        glass.shader = LinearGradient(inner.left, inner.top, inner.right, inner.bottom, intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x2EFFFFFF, 0x0AFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.22f, 0.34f, 0.46f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(inner, glass)
        c.restore()
        c.drawRect(inner, Kit.stroke(0x99000000.toInt(), 3f))
    }

    private fun drawTicker(c: Canvas) {
        Kit.shadow(c, TICKER, 8f, 12f, 6f, 12f, 0x77000000)
        c.drawRoundRect(TICKER, 8f, 8f, Kit.paint(0xFF0C0D0F.toInt()))
        val inner = RectF(TICKER)
        inner.inset(10f, 9f)
        val pitch = 2.9f
        val off = Kit.paint(0xFF25201A.toInt())
        var y = inner.top + pitch / 2
        while (y < inner.bottom) {
            var x = inner.left + pitch / 2
            while (x < inner.right) {
                c.drawCircle(x, y, 1.05f, off)
                x += pitch
            }
            y += pitch
        }
    }

    /** The song playing, spelled in the little lamps of the sign under the poster. */
    private fun drawLamps(c: Canvas, text: String) {
        val inner = RectF(TICKER)
        inner.inset(10f, 9f)
        val pitch = 2.9f
        val cols = (inner.width() / pitch).toInt()
        val rows = (inner.height() / pitch).toInt()
        val bmp = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
        val bc = Canvas(bmp)
        val p = Kit.ink(Kit.face("sans-serif-condensed", 700), rows * 0.86f, Color.WHITE, Paint.Align.CENTER)
        val s = Kit.fit(p, text, rows * 0.86f, cols - 4f, 0.8f)
        bc.drawText(s, cols / 2f, rows * 0.79f, p)
        val px = IntArray(cols * rows)
        bmp.getPixels(px, 0, cols, 0, 0, cols, rows)
        val lit = Kit.paint(st.icon)
        val halo = Kit.paint(Kit.alpha(st.icon, 70))
        for (gy in 0 until rows) for (gx in 0 until cols) {
            val a = px[gy * cols + gx] ushr 24
            if (a < 96) continue
            val x = inner.left + gx * pitch + pitch / 2
            val y = inner.top + gy * pitch + pitch / 2
            c.drawCircle(x, y, 2.5f, halo)
            c.drawCircle(x, y, 1.35f, lit)
        }
        bmp.recycle()
    }

    // ---------------------------------------------------------------- departure board

    private fun drawBoard(c: Canvas) {
        Kit.shadow(c, BOARD, 18f, 26f, 12f, 22f, 0x99000000.toInt())
        val body = Paint(Paint.ANTI_ALIAS_FLAG)
        body.shader = LinearGradient(0f, BOARD.top, 0f, BOARD.bottom, 0xFF2B2F34.toInt(), 0xFF15171A.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(BOARD, 16f, 16f, body)
        val lip = RectF(BOARD)
        lip.inset(2f, 2f)
        c.drawRoundRect(lip, 15f, 15f, Kit.stroke(0x2EFFFFFF, 2f))
        val inner = RectF(BOARD)
        inner.inset(16f, 16f)
        inner.top = 160f
        c.drawRoundRect(inner, 8f, 8f, Kit.paint(0xFF101214.toInt()))

        // header: a train and the word
        val icon = RectF(718f, 70f, 786f, 138f)
        c.drawRoundRect(icon, 10f, 10f, Kit.paint(st.head))
        drawTrain(c, icon.centerX(), icon.centerY(), Kit.inkOn(st.head))
        val head = st.header.trim().uppercase()
        if (head.isNotEmpty()) {
            val hp = Kit.ink(Kit.chosen(st.titleFont, st.titleFontPath, "sans-serif-condensed", 700), 62f, st.head)
            hp.letterSpacing = 0.04f
            c.drawText(Kit.fit(hp, head, 62f, 920f, 0.55f), 810f, 126f, hp)
        }

        val col = Kit.ink(Kit.face("sans-serif-condensed", 700), 21f, st.rule)
        col.letterSpacing = 0.08f
        c.drawText("TIME", TIME_X, 196f, col)
        c.drawText("SONG", nameX, 196f, col)
        c.drawText("REMARKS", STATUS_X, 196f, col)
        c.drawRect(inner.left + 14f, 206f, inner.right - 14f, 207.6f, Kit.paint(Kit.alpha(st.rule, 80)))
        for (y in floatArrayOf(64f, 1006f)) for (x in floatArrayOf(704f, 1860f)) {
            c.drawCircle(x, y, 5f, Kit.paint(0xFF5A6066.toInt()))
            c.drawLine(x - 3f, y - 2f, x + 3f, y + 2f, Kit.stroke(0xFF202326.toInt(), 1.6f))
        }
    }

    private fun drawTrain(c: Canvas, cx: Float, cy: Float, ink: Int) {
        val p = Kit.paint(ink)
        val body = RectF(cx - 20f, cy - 25f, cx + 20f, cy + 15f)
        c.drawRoundRect(body, 11f, 11f, p)
        val hole = Kit.paint(st.head)
        c.drawRoundRect(RectF(cx - 14f, cy - 17f, cx - 2f, cy - 3f), 3f, 3f, hole)
        c.drawRoundRect(RectF(cx + 2f, cy - 17f, cx + 14f, cy - 3f), 3f, 3f, hole)
        c.drawCircle(cx - 11f, cy + 7f, 3.4f, hole)
        c.drawCircle(cx + 11f, cy + 7f, 3.4f, hole)
        val rail = Kit.stroke(ink, 4f)
        c.drawLine(cx - 10f, cy + 17f, cx - 18f, cy + 27f, rail)
        c.drawLine(cx + 10f, cy + 17f, cx + 18f, cy + 27f, rail)
        c.drawLine(cx - 13f, cy + 22f, cx + 13f, cy + 22f, rail)
    }

    private fun flap(c: Canvas, x: Float, top: Float, face: Int) {
        val mid = top + CELL_H / 2f
        cellP.color = Kit.light(face, 0.05f)
        box.set(x, top, x + CELL_W, mid)
        c.drawRoundRect(box, 3f, 3f, cellP)
        cellP.color = face
        box.set(x, mid, x + CELL_W, top + CELL_H)
        c.drawRoundRect(box, 3f, 3f, cellP)
    }

    private fun hinge(c: Canvas, x: Float, top: Float) {
        cellP.color = 0xC8000000.toInt()
        c.drawRect(x, top + CELL_H / 2f - 0.9f, x + CELL_W, top + CELL_H / 2f + 0.9f, cellP)
    }

    /**
     * A run of flaps showing [text]. Latin text gets one letter per flap; anything else (Hindi, or a
     * name too long for the row) is printed across the blank flaps in one piece.
     */
    private fun cells(c: Canvas, x0: Float, top: Float, count: Int, text: String, color: Int, face: Int) {
        val oneEach = Kit.plain(text) && text.length <= count
        for (k in 0 until count) {
            val x = x0 + k * PITCH
            flap(c, x, top, face)
        }
        charP.color = color
        val base = top + CELL_H / 2f + capH / 2f
        if (oneEach) {
            charP.textAlign = Paint.Align.CENTER
            charP.textSize = 31f
            for (k in text.indices) {
                val ch = text[k]
                if (ch != ' ') c.drawText(text, k, k + 1, x0 + k * PITCH + CELL_W / 2f, base, charP)
            }
            for (k in 0 until count) hinge(c, x0 + k * PITCH, top)
        } else {
            // the hinge goes under the print here, so that it does not strike the words through
            for (k in 0 until count) hinge(c, x0 + k * PITCH, top)
            charP.textAlign = Paint.Align.LEFT
            charP.textSize = 31f
            val room = count * PITCH - 12f
            if (charP.measureText(text) <= room * 1.25f) {
                c.drawText(Kit.fit(charP, text, 31f, room, 0.8f), x0 + 5f, base, charP)
            } else {
                // a very long name takes both halves of the flaps
                val two = Kit.block(charP, text, 22f, room, 2, 0.82f)
                charP.textSize = two.size
                if (two.lines.size == 1) c.drawText(two.lines[0], x0 + 5f, base - 4f, charP)
                else for ((k, l) in two.lines.withIndex()) c.drawText(l, x0 + 5f, top + 19f + k * 22.5f, charP)
            }
            charP.textSize = 31f
        }
    }

    private fun clock(c: Canvas, i: Int) {
        val cx = 1818f
        val cy = 104f
        c.drawCircle(cx, cy, 46f, Kit.paint(0xFF9DA3A9.toInt()))
        c.drawCircle(cx, cy, 41f, Kit.paint(0xFFF6F5F1.toInt()))
        val tick = Kit.stroke(0xFF17181A.toInt(), 2f)
        for (k in 0 until 12) {
            val a = k * PI.toFloat() / 6f
            val inner = if (k % 3 == 0) 30f else 34f
            tick.strokeWidth = if (k % 3 == 0) 4f else 2f
            c.drawLine(cx + inner * sin(a), cy - inner * cos(a), cx + 37f * sin(a), cy - 37f * cos(a), tick)
        }
        // the platform clock: an evening that starts at nine and moves on with the songs
        val minutes = 9 * 60 + list[i].startMs / 60_000L
        val m = (minutes % 60).toFloat()
        val hr = ((minutes / 60) % 12).toFloat() + m / 60f
        val ha = hr * PI.toFloat() / 6f
        val ma = m * PI.toFloat() / 30f
        c.drawLine(cx, cy, cx + 21f * sin(ha), cy - 21f * cos(ha), Kit.stroke(0xFF17181A.toInt(), 5.4f))
        c.drawLine(cx, cy, cx + 31f * sin(ma), cy - 31f * cos(ma), Kit.stroke(0xFF17181A.toInt(), 3.6f))
        c.drawLine(cx, cy + 8f, cx, cy - 33f, Kit.stroke(0xFFD2342A.toInt(), 1.8f))
        c.drawCircle(cx, cy, 3.6f, Kit.paint(0xFFD2342A.toInt()))
    }

    // ---------------------------------------------------------------- the song playing

    override fun now(c: Canvas, i: Int) {
        val dimName = Kit.mix(st.name, 0xFF15171A.toInt(), 0.48f)
        val dimTime = Kit.mix(st.time, 0xFF15171A.toInt(), 0.48f)
        for (row in 0 until ROWS) {
            val top = ROW_TOP + row * ROW_PITCH
            val playing = row == i
            val face = if (playing) 0xFF3B2F14.toInt() else 0xFF25292E.toInt()
            if (row >= n) {
                // an empty line of the board
                cells(c, TIME_X, top, timeCells, "", st.time, face)
                cells(c, nameX, top, nameCells, "", st.name, face)
                cells(c, STATUS_X, top, STATUS_CELLS, "", st.name, face)
                continue
            }
            val nameColor = when { playing -> st.icon; row < i -> dimName; else -> st.name }
            val timeColor = when { playing -> st.icon; row < i -> dimTime; else -> st.time }
            val t = if (hours) time(row).padStart(timeCells) else time(row)
            cells(c, TIME_X, top, timeCells, t, timeColor, face)
            cells(c, nameX, top, nameCells, name(row).uppercase(Locale.getDefault()), nameColor, face)
            val (word, color) = when {
                row < i -> "DEPARTED" to 0xFF7E858C.toInt()
                playing -> "PLAYING" to st.icon
                row == i + 1 -> "BOARDING" to 0xFFF4F6F7.toInt()
                else -> "ON TIME" to 0xFF98C99A.toInt()
            }
            cells(c, STATUS_X, top, STATUS_CELLS, word, color, face)
        }

        // a lamp beside the line that is playing
        val y = ROW_TOP + i * ROW_PITCH + CELL_H / 2f
        val halo = Kit.paint(Kit.alpha(st.icon, 150))
        halo.maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
        c.drawCircle(727f, y, 13f, halo)
        c.drawCircle(727f, y, 9f, Kit.paint(st.icon))
        c.drawCircle(724.6f, y - 2.8f, 3f, Kit.paint(0xCCFFFFFF.toInt()))

        clock(c, i)
        drawLamps(c, name(i))
    }
}
