package com.songvideo.app

import android.graphics.Bitmap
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
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// "The song shop": two till receipts on a stone counter. The photo comes out of the thermal printer
// in dots, the songs are the items bought. Heard songs are ticked in ball pen, the one playing is
// marked with a highlighter and copied onto a sticky note.
// ------------------------------------------------------------------------------------------------

private val SLIP = RectF(92f, -60f, 648f, 1012f)     // left receipt: shop, photo, title
private val BILL = RectF(716f, 30f, 1508f, 1140f)    // right receipt: the list
private const val SLIP_TILT = -1.5f
private const val BILL_TILT = 0.8f

/** 5 x 7 printer letters; each character is one row, five dots as a base-32 number. */
private val DOTS: Map<Char, String> = mapOf(
    'A' to "ehhvhhh", 'B' to "uhhuhhu", 'C' to "ehggghe", 'D' to "sihhhis", 'E' to "vgguggv", 'F' to "vgguggg",
    'G' to "ehgnhhf", 'H' to "hhhvhhh", 'I' to "e44444e", 'J' to "72222ic", 'K' to "hikokih", 'L' to "ggggggv",
    'M' to "hrllhhh", 'N' to "hhpljhh", 'O' to "ehhhhhe", 'P' to "uhhuggg", 'Q' to "ehhhlid", 'R' to "uhhukih",
    'S' to "fgge11u", 'T' to "v444444", 'U' to "hhhhhhe", 'V' to "hhhhha4", 'W' to "hhhllla", 'X' to "hha4ahh",
    'Y' to "hha4444", 'Z' to "v1248gv",
    '0' to "ehjlphe", '1' to "4c4444e", '2' to "eh1248v", '3' to "v2421he", '4' to "26aiv22", '5' to "vgu11he",
    '6' to "68guhhe", '7' to "v124888", '8' to "ehhehhe", '9' to "ehhf12c",
    ' ' to "0000000", '.' to "00000cc", ',' to "0000c48", ':' to "0cc0cc0", '-' to "000v000", '\'' to "c480000",
    '’' to "c480000", '(' to "2488842", ')' to "8422248", '&' to "cik8lid", '!' to "4444404", '?' to "eh12404",
    '/' to "01248g0", '#' to "aavavaa", '*' to "04lel40", '+' to "044v440", '=' to "00v0v00", '"' to "aaa0000",
    '…' to "000000l"
)

class ReceiptScene(
    private val photo: Bitmap?,
    st: CompStyle,
    songs: List<CompSong>,
    w: Int,
    h: Int
) : DesignScene(st, songs, w, h) {

    private val counter: Int = if (st.bgFromPhoto && photo != null) compPhotoColor(photo) else st.bg
    private val paper: Int = st.line
    private val inkC: Int = st.name
    private val dotP = Kit.paint(inkC)
    private val mono: Typeface = Kit.chosen(st.listFont, st.listFontPath, "monospace", 700)
    private val own = st.listFont == "design"

    private val rowTop = FloatArray(n)
    private var rowH = 40f
    private var pitch = 3.4f
    private val left = BILL.left + 46f
    private val right = BILL.right - 46f
    private val nameX = left + 84f
    private var timeW = 100f

    init {
        layout()
        paintBase { c ->
            drawCounter(c)
            drawSlip(c)
            drawBill(c)
            drawProps(c)
        }
        grain(2)
    }

    // ---------------------------------------------------------------- dot printing

    private fun covered(s: String): Boolean = s.all { DOTS.containsKey(it) }

    private fun dotWidth(s: String, p: Float): Float = max(0f, s.length * 6f * p - p)

    /** Prints [s] with its top left corner at (x, top), dot pitch [p]. Other scripts use the phone's letters. */
    private fun print(c: Canvas, s: String, x: Float, top: Float, p: Float, color: Int = inkC, maxW: Float = 10_000f) {
        val up = s.uppercase(Locale.getDefault())
        if (own && covered(up)) {
            dotP.color = color
            val rnd = Random(up.hashCode().toLong())
            var cx = x
            for (ch in up) {
                val g = DOTS.getValue(ch)
                for (row in 0 until 7) {
                    val bits = Character.digit(g[row], 32)
                    for (col in 0 until 5) {
                        if (bits and (16 shr col) != 0) {
                            c.drawCircle(cx + col * p + p / 2f, top + row * p + p / 2f, p * (0.56f + rnd.nextFloat() * 0.07f), dotP)
                        }
                    }
                }
                cx += 6f * p
            }
        } else {
            val tp = Kit.ink(mono, p * 9.4f, color)
            c.drawText(Kit.fit(tp, up, p * 9.4f, maxW, 0.7f), x, top + p * 6.8f, tp)
        }
    }

    private fun printWidth(s: String, p: Float): Float {
        val up = s.uppercase(Locale.getDefault())
        if (own && covered(up)) return dotWidth(up, p)
        val tp = Kit.ink(mono, p * 9.4f, inkC)
        return tp.measureText(up)
    }

    /** A centred line that shrinks its dots to fit [maxW]; returns the height used. */
    private fun centred(c: Canvas, s: String, cx: Float, top: Float, p: Float, maxW: Float, color: Int = inkC): Float {
        var q = p
        val wd = printWidth(s, q)
        if (wd > maxW) q = max(p * 0.5f, p * maxW / wd)
        var text = s
        while (text.length > 2 && printWidth(text, q) > maxW + 1f) text = text.dropLast(2).trimEnd() + "…"
        print(c, text, cx - printWidth(text, q) / 2f, top, q, color, maxW)
        return 7f * q
    }

    /** Words into lines of at most [chars] characters. */
    private fun wrapChars(s: String, chars: Int): List<String> {
        val out = ArrayList<String>()
        var cur = ""
        for (w0 in s.split(' ').filter { it.isNotEmpty() }) {
            var word = w0
            while (word.length > chars) {
                if (cur.isNotEmpty()) { out.add(cur); cur = "" }
                out.add(word.substring(0, chars))
                word = word.substring(chars)
            }
            val t = if (cur.isEmpty()) word else "$cur $word"
            if (t.length <= chars) cur = t else { out.add(cur); cur = word }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun rule(c: Canvas, x0: Float, x1: Float, y: Float, double: Boolean = false) {
        dotP.color = Kit.alpha(inkC, 210)
        var x = x0
        while (x < x1) {
            c.drawRect(x, y, x + 10f, y + 2.6f, dotP)
            if (double) c.drawRect(x, y + 6f, x + 10f, y + 8.6f, dotP)
            x += 16f
        }
    }

    // ---------------------------------------------------------------- counter

    private fun drawCounter(c: Canvas) {
        c.drawColor(counter)
        val rnd = Random(17)
        val tones = intArrayOf(
            Kit.light(counter, 0.62f), Kit.mix(counter, 0xFFE9A6A0.toInt(), 0.75f), Kit.mix(counter, 0xFFE8C26A.toInt(), 0.7f),
            Kit.dark(counter, 0.55f), Kit.light(counter, 0.22f), Kit.mix(counter, 0xFFF4EBDD.toInt(), 0.85f)
        )
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val chip = Path()
        for (k in 0 until 1150) {
            val x = rnd.nextFloat() * 1960f - 20f
            val y = rnd.nextFloat() * 1120f - 20f
            val r = 2.5f + rnd.nextFloat() * rnd.nextFloat() * rnd.nextFloat() * 24f
            val corners = 4 + rnd.nextInt(3)
            val turn = rnd.nextFloat() * 6.28f
            chip.reset()
            for (j in 0 until corners) {
                val a = turn + j * 6.2832f / corners + (rnd.nextFloat() - 0.5f) * 0.8f
                val d = r * (0.55f + rnd.nextFloat() * 0.6f)
                val px = x + d * cos(a)
                val py = y + d * sin(a)
                if (j == 0) chip.moveTo(px, py) else chip.lineTo(px, py)
            }
            chip.close()
            p.color = tones[rnd.nextInt(tones.size)]
            c.drawPath(chip, p)
        }
        c.drawRect(0f, 0f, 1920f, 1080f, Kit.grainPaint(Color.BLACK, 60, 0.3f, 18L, 1.8f))
        val light = Paint()
        light.shader = RadialGradient(620f, 160f, 1700f, intArrayOf(0x22FFF6E8, 0x00000000, 0x66000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, light)
    }

    // ---------------------------------------------------------------- paper

    private fun tear(r: RectF, seed: Long): Path {
        val rnd = Random(seed)
        val p = Path()
        p.moveTo(r.left, r.top + rnd.nextFloat() * 8f)
        var x = r.left
        var up = true
        while (x < r.right) {
            x = min(r.right, x + 9f + rnd.nextFloat() * 7f)
            p.lineTo(x, r.top + (if (up) 0f else 9f) + rnd.nextFloat() * 4f)
            up = !up
        }
        p.lineTo(r.right, r.bottom)
        x = r.right
        while (x > r.left) {
            x = max(r.left, x - 9f - rnd.nextFloat() * 7f)
            p.lineTo(x, r.bottom - (if (up) 0f else 9f) - rnd.nextFloat() * 4f)
            up = !up
        }
        p.close()
        return p
    }

    private fun sheet(c: Canvas, r: RectF, seed: Long) {
        val edge = tear(r, seed)
        Kit.shadow(c, edge, 18f, 10f, 14f, 0x80000000.toInt())
        c.drawPath(edge, Kit.paint(paper))
        // the roll keeps a gentle curl: darker at the sides
        val curl = Paint(Paint.ANTI_ALIAS_FLAG)
        curl.shader = LinearGradient(
            r.left, 0f, r.right, 0f,
            intArrayOf(0x24000000, 0x00000000, 0x12FFFFFF, 0x00000000, 0x2A000000), floatArrayOf(0f, 0.12f, 0.46f, 0.82f, 1f), Shader.TileMode.CLAMP
        )
        c.drawPath(edge, curl)
        c.save()
        c.clipPath(edge)
        c.drawRect(r, Kit.grainPaint(0xFF6B655A.toInt(), 34, 0.35f, seed + 1, 1.5f))
        // a faint streak of the printer head
        c.drawRect(r.left + r.width() * 0.71f, r.top, r.left + r.width() * 0.71f + 3f, r.bottom, Kit.paint(0x30FFFFFF))
        c.restore()
    }

    // ---------------------------------------------------------------- left receipt

    /** The photo as a thermal printer sees it: black dots only. */
    private fun thermal(src: Bitmap, wide: Int, high: Int): Bitmap {
        val cell = max(1, (2.1f * sc).roundToInt())
        val cols = max(8, wide / cell)
        val rows = max(8, high / cell)
        val small = Kit.cover(src, cols, rows, 0.5f, 0.3f)
        val px = IntArray(cols * rows)
        small.getPixels(px, 0, cols, 0, 0, cols, rows)
        val tone = FloatArray(cols * rows)
        var lo = 255f
        var hi = 0f
        for (k in px.indices) {
            val q = px[k]
            val l = (((q shr 16) and 255) * 0.299f + ((q shr 8) and 255) * 0.587f + (q and 255) * 0.114f)
            tone[k] = l
            lo = min(lo, l)
            hi = max(hi, l)
        }
        val span = max(40f, hi - lo)
        for (k in tone.indices) {
            val v = ((tone[k] - lo) / span).coerceIn(0f, 1f)
            tone[k] = (Math.pow(v.toDouble(), 0.82).toFloat() * 0.93f + 0.05f) * 255f
        }
        val out = IntArray(cols * cell * rows * cell)
        val black = Kit.alpha(inkC, 240)
        val outW = cols * cell
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val k = y * cols + x
                val old = tone[k]
                val on = old < 128f
                val err = old - if (on) 0f else 255f
                if (x + 1 < cols) tone[k + 1] += err * 7f / 16f
                if (y + 1 < rows) {
                    if (x > 0) tone[k + cols - 1] += err * 3f / 16f
                    tone[k + cols] += err * 5f / 16f
                    if (x + 1 < cols) tone[k + cols + 1] += err / 16f
                }
                if (on) for (dy in 0 until cell) for (dx in 0 until cell) out[(y * cell + dy) * outW + x * cell + dx] = black
            }
        }
        return Bitmap.createBitmap(out, outW, rows * cell, Bitmap.Config.ARGB_8888)
    }

    /** With no photo the shop prints its own little picture instead: a cassette. */
    private fun cassette(c: Canvas, box: RectF) {
        val wd = min(box.width() * 0.92f, box.height() * 1.4f)
        val u = wd / 100f                       // every size below is in hundredths of the cassette's width
        val r = RectF(box.centerX() - wd / 2f, box.centerY() - 32f * u, box.centerX() + wd / 2f, box.centerY() + 32f * u)
        val line = Kit.stroke(inkC, 1.1f * u)
        val solid = Kit.paint(inkC)
        c.drawRoundRect(r, 4f * u, 4f * u, line)
        for (x in floatArrayOf(r.left + 3.6f * u, r.right - 3.6f * u)) {
            for (yy in floatArrayOf(r.top + 3.6f * u, r.bottom - 3.6f * u)) c.drawCircle(x, yy, 1.1f * u, solid)
        }

        val label = RectF(r.left + 8f * u, r.top + 6f * u, r.right - 8f * u, r.top + 45f * u)
        c.drawRoundRect(label, 2f * u, 2f * u, line)
        centred(c, "side a", r.centerX(), label.top + 3f * u, 0.72f * u, label.width() - 6f * u)
        c.drawRect(label.left + 4f * u, label.top + 10.5f * u, label.right - 4f * u, label.top + 11.2f * u, solid)

        val window = RectF(r.centerX() - 28f * u, label.top + 16f * u, r.centerX() + 28f * u, label.top + 34f * u)
        c.drawRoundRect(window, 9f * u, 9f * u, line)
        val cy = window.centerY()
        for (side in intArrayOf(-1, 1)) {
            val cx = r.centerX() + side * 18f * u
            c.drawCircle(cx, cy, 6.4f * u, line)
            for (k in 0 until 6) {
                val a = k * 1.0472f + 0.3f * side
                c.drawLine(cx + 6.4f * u * cos(a), cy + 6.4f * u * sin(a), cx + 3.4f * u * cos(a), cy + 3.4f * u * sin(a), line)
            }
        }
        // the tape seen through the window
        var x = r.centerX() - 7.5f * u
        while (x <= r.centerX() + 7.5f * u) {
            c.drawRect(x, cy - 4f * u, x + 0.8f * u, cy + 4f * u, solid)
            x += 2.5f * u
        }

        val foot = Path()
        foot.moveTo(r.centerX() - 30f * u, r.bottom)
        foot.lineTo(r.centerX() - 26f * u, r.bottom - 13f * u)
        foot.lineTo(r.centerX() + 26f * u, r.bottom - 13f * u)
        foot.lineTo(r.centerX() + 30f * u, r.bottom)
        c.drawPath(foot, line)
        for (dx in floatArrayOf(-17f, -6f, 6f, 17f)) c.drawCircle(r.centerX() + dx * u, r.bottom - 6f * u, 1.9f * u, solid)
    }

    private fun drawSlip(c: Canvas) {
        c.save()
        c.rotate(SLIP_TILT, SLIP.centerX(), 540f)
        sheet(c, SLIP, 5L)
        val cx = SLIP.centerX()
        val wide = SLIP.width() - 72f
        var y = 36f
        val shop = st.header.trim()
        if (shop.isNotEmpty()) {
            y += centred(c, shop, cx, y, 5.4f, wide) + 18f
        }
        rule(c, SLIP.left + 36f, SLIP.right - 36f, y, true)
        y += 26f

        val small = listOf(st.line1, st.line2).map { it.trim() }.filter { it.isNotEmpty() }
        val big = st.line3.trim()
        val bigChars = if (big.length > 9) wrapChars(big, max(9, (big.length + 1) / 2 + 1)).take(3) else listOf(big)
        val longest = bigChars.maxOf { it.length }
        val bigP = if (big.isEmpty()) 0f else min(15f, wide / max(1f, longest * 6f - 1f))
        // other scripts are printed in the phone's letters, which stand taller and hang lower than the dots
        val tall = bigChars.map { line ->
            val up = line.uppercase(Locale.getDefault())
            if (big.isEmpty() || (own && covered(up))) 0f to 0f
            else {
                val tp = Kit.ink(mono, bigP * 9.4f, inkC)
                max(0f, Kit.rise(tp, up) - bigP * 6.8f) to max(0f, Kit.drop(tp, up) - bigP * 0.2f)
            }
        }
        var extra = tall.last().second
        for (t in tall) extra += t.first
        val textH = small.size * 42f + (if (big.isEmpty()) 0f else bigChars.size * (7f * bigP + bigP * 1.4f) + extra) + 92f
        val photoH = (SLIP.bottom - 40f - y - 34f - textH).coerceIn(230f, 484f)

        val box = RectF(cx - 242f, y, cx + 242f, y + photoH)
        if (photo != null) {
            val dots = thermal(photo, (box.width() * sc).roundToInt(), (box.height() * sc).roundToInt())
            c.drawBitmap(dots, null as android.graphics.Rect?, box, Paint(Paint.FILTER_BITMAP_FLAG))
            dots.recycle()
        } else {
            cassette(c, box)
        }
        y = box.bottom + 30f

        for (s in small) {
            centred(c, s, cx, y, 4.6f, wide)
            y += 42f
        }
        if (big.isNotEmpty()) {
            y += 4f
            for ((k, line) in bigChars.withIndex()) {
                y += tall[k].first
                centred(c, line, cx, y, bigP, wide)
                y += 7f * bigP + bigP * 1.4f
            }
        }
        y += if (big.isEmpty()) 14f else max(14f, tall.last().second + 6f)
        rule(c, SLIP.left + 36f, SLIP.right - 36f, y)
        y += 18f
        if (y < 950f) centred(c, "no returns, only replays", cx, y, 2.9f, wide)
        c.restore()
    }

    // ---------------------------------------------------------------- right receipt

    private fun layout() {
        val top = 232f
        val bottom = 850f
        rowH = min(58f, (bottom - top) / max(1, n))
        pitch = min(3.9f, rowH * 0.086f)
        for (i in 0 until n) rowTop[i] = top + i * rowH
    }

    private fun drawBill(c: Canvas) {
        c.save()
        c.rotate(BILL_TILT, BILL.centerX(), 540f)
        sheet(c, BILL, 9L)
        val cx = BILL.centerX()
        centred(c, "*** your order ***", cx, 76f, 5f, right - left)
        val mins = max(1L, (totalMs + 30_000L) / 60_000L)
        print(c, "bill ${1000 + n * 7 + mins}", left, 142f, 3f)
        val items = if (n == 1) "1 item" else "$n items"
        print(c, items, right - printWidth(items, 3f), 142f, 3f)
        rule(c, left, right, 176f)
        print(c, "no", left, 190f, 3f)
        print(c, "song", nameX, 190f, 3f)
        print(c, "from", right - printWidth("from", 3f), 190f, 3f)
        rule(c, left, right, 220f)

        timeW = (0 until n).maxOfOrNull { printWidth(time(it), pitch) } ?: 0f
        for (i in 0 until n) drawItem(c, i)

        var y = (if (n == 0) 232f else rowTop[n - 1] + rowH) + 10f
        rule(c, left, right, y, true)
        y += 30f
        print(c, "total time", left, y, 5f)
        val total = Kit.time(totalMs, hours)
        print(c, total, right - printWidth(total, 5f), y, 5f)
        y += 58f
        print(c, "paid in", left, y, 3.2f)
        print(c, "memories", right - printWidth("memories", 3.2f), y, 3.2f)
        y += 40f
        // bar code
        if (y < 990f) {
            val rnd = Random(77)
            var x = cx - 210f
            val bar = Kit.paint(inkC)
            while (x < cx + 210f) {
                val bw = 2f + rnd.nextInt(4) * 2f
                c.drawRect(x, y, x + bw, min(y + 74f, 1008f), bar)
                x += bw + 3f + rnd.nextInt(3) * 2f
            }
            y = min(y + 74f, 1008f) + 14f
        }
        if (y < 1040f) centred(c, "thank you, come again", cx, y, 3.2f, right - left)
        c.restore()
    }

    private fun drawItem(c: Canvas, i: Int) {
        val mid = rowTop[i] + rowH / 2f
        val top = mid - 3.5f * pitch
        print(c, (i + 1).toString().padStart(2, '0'), left, top, pitch)
        val t = time(i)
        print(c, t, right - printWidth(t, pitch), top, pitch)
        val room = right - timeW - 26f - nameX
        val s = name(i).uppercase(Locale.getDefault())
        var p = pitch
        val shown: Float
        if (printWidth(s, p) > room) p = max(pitch * 0.76f, pitch * room / printWidth(s, pitch))
        if (printWidth(s, p) <= room + 1f) {
            print(c, s, nameX, mid - 3.5f * p, p, inkC, room)
            shown = printWidth(s, p)
        } else {
            // two smaller lines inside the same row
            val q = min(pitch * 0.72f, rowH / 17f)
            if (own && covered(s)) {
                val chars = max(4, ((room + q) / (6f * q)).toInt())
                var lines = wrapChars(s, chars)
                if (lines.size > 2) lines = listOf(lines[0], (lines[1] + " " + lines[2]).take(chars - 1).trimEnd() + "…")
                if (lines.size == 1) print(c, lines[0], nameX, mid - 3.5f * q, q, inkC, room)
                else {
                    print(c, lines[0], nameX, mid - 8f * q, q, inkC, room)
                    print(c, lines[1], nameX, mid + 1f * q, q, inkC, room)
                }
            } else {
                print(c, s, nameX, mid - 3.5f * pitch * 0.8f, pitch * 0.8f, inkC, room)
            }
            shown = room
        }
        // leader dots up to the time
        var x = nameX + shown + 14f
        dotP.color = Kit.alpha(inkC, 120)
        while (x < right - timeW - 16f) {
            c.drawCircle(x, mid + 2.5f * pitch, pitch * 0.45f, dotP)
            x += pitch * 4f
        }
    }

    // ---------------------------------------------------------------- things on the counter

    private fun drawProps(c: Canvas) {
        // a ring left by a tea glass
        val ring = Kit.stroke(0x3A3A2008, 7f)
        c.drawArc(RectF(1690f, 872f, 1906f, 1088f), -30f, 320f, false, ring)
        ring.strokeWidth = 2.5f
        c.drawArc(RectF(1700f, 882f, 1900f, 1082f), 20f, 250f, false, ring)

        coin(c, 1600f, 612f, 52f, "10", 0xFFC9C4B4.toInt(), 0xFFC89B3C.toInt())
        coin(c, 1688f, 690f, 44f, "5", 0xFFD2AE55.toInt(), 0xFFD2AE55.toInt())
        coin(c, 1590f, 722f, 36f, "1", 0xFFC4C7C9.toInt(), 0xFFC4C7C9.toInt())
        pen(c, 1836f, 512f, 1630f, 1006f)
    }

    private fun coin(c: Canvas, x: Float, y: Float, r: Float, value: String, rim: Int, face: Int) {
        Kit.shadow(c, Kit.circle(x, y, r), 7f, 5f, 8f, 0x80000000.toInt())
        val p = Kit.paint(rim)
        p.shader = LinearGradient(x - r, y - r, x + r, y + r, intArrayOf(Kit.light(rim, 0.5f), rim, Kit.dark(rim, 0.4f)), null, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
        val q = Kit.paint(face)
        q.shader = LinearGradient(x + r, y + r, x - r, y - r, intArrayOf(Kit.light(face, 0.4f), face, Kit.dark(face, 0.25f)), null, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r * 0.74f, q)
        c.drawCircle(x, y, r * 0.9f, Kit.stroke(0x55000000, 1.6f))
        val t = Kit.ink(Kit.face("sans-serif", 700), r * 0.62f, Kit.dark(face, 0.5f), Paint.Align.CENTER)
        c.drawText("₹", x, y - r * 0.06f, t)
        t.textSize = r * 0.5f
        c.drawText(value, x, y + r * 0.46f, t)
    }

    private fun pen(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        val len = kotlin.math.hypot(x1 - x0, y1 - y0)
        val deg = kotlin.math.atan2(y1 - y0, x1 - x0) * 180f / PI.toFloat()
        c.save()
        c.translate(x0, y0)
        c.rotate(deg)
        val barrel = RectF(0f, -19f, len - 70f, 19f)
        Kit.shadow(c, RectF(0f, -16f, len - 10f, 16f), 14f, 9f, 14f, 8f, 0x77000000)
        val body = Paint(Paint.ANTI_ALIAS_FLAG)
        body.shader = LinearGradient(0f, -19f, 0f, 19f, intArrayOf(Kit.dark(st.rule, 0.2f), Kit.light(st.rule, 0.45f), st.rule, Kit.dark(st.rule, 0.55f)), floatArrayOf(0f, 0.28f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(barrel, 12f, 12f, body)
        // cap end and clip
        c.drawRoundRect(RectF(-22f, -12f, 8f, 12f), 6f, 6f, body)
        val steel = Paint(Paint.ANTI_ALIAS_FLAG)
        steel.shader = LinearGradient(0f, -20f, 0f, 20f, intArrayOf(0xFF8F969C.toInt(), 0xFFF4F6F7.toInt(), 0xFF6D737A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(10f, -27f, 200f, -17f), 4f, 4f, steel)
        c.drawRect(188f, -22f, 200f, -14f, steel)
        c.drawRect(len - 190f, -19f, len - 180f, 19f, steel)
        // grip, cone and point
        val grip = Kit.stroke(0x55000000, 2.2f)
        var g = len - 172f
        while (g < len - 86f) {
            c.drawLine(g, -17f, g, 17f, grip)
            g += 9f
        }
        val cone = Path()
        cone.moveTo(len - 70f, -19f)
        cone.lineTo(len - 14f, -5f)
        cone.lineTo(len - 14f, 5f)
        cone.lineTo(len - 70f, 19f)
        cone.close()
        c.drawPath(cone, steel)
        c.drawRect(len - 14f, -2.6f, len, 2.6f, Kit.paint(0xFF4A4F55.toInt()))
        c.restore()
    }

    // ---------------------------------------------------------------- the song playing

    override fun now(c: Canvas, i: Int) {
        c.save()
        c.rotate(BILL_TILT, BILL.centerX(), 540f)

        // ticks in pen for what has been heard
        for (k in 0 until i) {
            val y = rowTop[k] + rowH / 2f
            val s = min(1f, rowH / 44f)
            val tick = Path()
            tick.moveTo(left - 34f, y + 1f)
            tick.lineTo(left - 27f, y + 10f * s)
            tick.lineTo(left - 12f, y - 13f * s)
            Kit.crayon(c, tick, st.rule, 3.6f, 100L + k)
        }

        // highlighter: it darkens the paper but leaves the print black
        val y0 = rowTop[i] + rowH * 0.08f
        val y1 = rowTop[i] + rowH * 0.92f
        val mark = Path()
        mark.moveTo(left - 8f, y0 + 4f)
        mark.lineTo(right + 14f, y0)
        mark.quadTo(right + 6f, (y0 + y1) / 2f, right + 17f, y1 - 3f)
        mark.lineTo(left - 2f, y1)
        mark.quadTo(left - 14f, (y0 + y1) / 2f, left - 8f, y0 + 4f)
        mark.close()
        val hl = Kit.paint(st.icon)
        hl.xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
        c.drawPath(mark, hl)

        // a ring in pen round the time
        val t = time(i)
        val tw = printWidth(t, pitch)
        Kit.crayon(c, Kit.handLoop(right - tw / 2f, rowTop[i] + rowH / 2f, tw / 2f + 17f, rowH * 0.52f, 500L + i), st.rule, 3.4f, 600L + i)
        c.restore()

        stickyNote(c, i)
    }

    private fun stickyNote(c: Canvas, i: Int) {
        val r = RectF(1546f, 104f, 1866f, 420f)
        c.save()
        c.rotate(2.6f, r.centerX(), r.centerY())
        val note = Path()
        note.moveTo(r.left, r.top)
        note.lineTo(r.right, r.top)
        note.lineTo(r.right, r.bottom - 8f)
        note.quadTo(r.right - 30f, r.bottom + 2f, r.right - 80f, r.bottom)
        note.lineTo(r.left, r.bottom)
        note.close()
        Kit.shadow(c, note, 14f, 6f, 14f, 0x77000000)
        c.drawPath(note, Kit.paint(st.head))
        val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        shade.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0x1F000000, 0x00000000, 0x10FFFFFF), floatArrayOf(0f, 0.16f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(note, shade)
        val pen = Kit.inkOn(st.head, Kit.dark(st.rule, 0.15f), Kit.light(st.rule, 0.8f))
        val small = Kit.ink(Kit.face("casual"), 33f, pen)
        c.drawText("now playing", r.left + 28f, r.top + 62f, small)
        Kit.crayon(c, Kit.handLine(r.left + 28f, r.top + 76f, r.left + 28f + small.measureText("now playing"), r.top + 74f, 2.6f, Random(12)), pen, 2.6f, 3L)
        val big = Kit.ink(Kit.face("casual"), 50f, pen)
        val tb = Kit.block(big, name(i), 50f, r.width() - 52f, 4, 0.56f)
        big.textSize = tb.size
        var y = r.top + 96f + tb.size * 0.9f
        for (l in tb.lines) {
            c.drawText(l, r.left + 28f, y, big)
            y += tb.size * 1.16f
        }
        c.drawText("${i + 1} of $n", r.right - 26f, r.bottom - 22f, Kit.ink(Kit.face("casual"), 27f, pen, Paint.Align.RIGHT))
        // a doodle of two joined notes, drawn while listening
        if (y < r.bottom - 96f) {
            val x = r.left + 40f
            val b = r.bottom - 34f
            val rnd = Random(8)
            Kit.crayon(c, Kit.handLine(x + 17f, b, x + 20f, b - 46f, 2f, rnd), pen, 3f, 1L)
            Kit.crayon(c, Kit.handLine(x + 55f, b - 8f, x + 58f, b - 54f, 2f, rnd), pen, 3f, 2L)
            Kit.crayon(c, Kit.handLine(x + 20f, b - 46f, x + 58f, b - 54f, 2f, rnd), pen, 6f, 3L)
            for ((dx, dy) in listOf(9f to 2f, 47f to -6f)) {
                c.save()
                c.rotate(-20f, x + dx, b + dy)
                c.drawOval(RectF(x + dx - 10f, b + dy - 7f, x + dx + 10f, b + dy + 7f), Kit.paint(pen))
                c.restore()
            }
        }
        c.restore()
    }
}
