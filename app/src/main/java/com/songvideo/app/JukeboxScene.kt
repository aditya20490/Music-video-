package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File
import java.util.Locale
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ------------------------------------------------------------------------------------------------
// "Audio jukebox" compilation preset.
// Every coordinate below is in a 1920 x 1080 design space (the size of the reference picture) and is
// scaled once with sc = width / 1920, so the 1280 px preview and the real 4K video look the same.
// Left: the user's photo, fading into the background colour. Middle: a three line title between two
// lines. Right: a header and the song list with start times; a speaker icon marks the song playing.
// ------------------------------------------------------------------------------------------------

// ---- photo (left side)
private const val PHOTO_W = 1300f           // the photo is cut to this width (design px) and the full height
private const val PHOTO_FOCUS_Y = 0.30f     // tall photos: 0 = keep the top, 1 = keep the bottom (faces are usually high)
private const val PHOTO_BG_MAX_V = 0.24f    // "Photo colour" background: never brighter than this (0..1), so the text stays readable
private const val PHOTO_BG_DARKEN = 0.55f   // ... and the photo's average brightness is multiplied by this first

// ---- title block (middle)
private const val BLOCK_CX = 1012f          // horizontal centre of the title block
private const val BLOCK_W = 450f            // every title line is stretched / shrunk to this width
private const val BLOCK_CY = 544f           // vertical centre of the block (between the two lines)
private const val RULE_T = 3.5f             // thickness of the line above and below the title
private const val PAD_TOP = 25f             // line -> first letters
private const val PAD_BOT = 21f             // last letters -> line
private const val GAP_SMALL = 18f           // space between the two small lines
private const val GAP_BIG = 27f             // space before the big line
private const val MAXH_SMALL = 105f         // tallest a small line may become (short words must not get huge)
private const val MAXH_BIG = 270f           // tallest the big line may become
private const val BLOCK_MAX_H = 840f        // the whole block is shrunk if it would be taller than this
private const val SERIF_SCALE_X = 0.84f     // the built-in serif is squeezed a little: closer to the tall reference lettering
private const val PROBE = 400f              // text size used only for measuring

// ---- header (right side, above the list)
private const val HEAD_X = 1441f
private const val HEAD_BASE_Y = 223.5f
private const val HEAD_SIZE = 24f
private const val HEAD_ICON_X = 1387f
private const val HEAD_ICON_Y = 199f

// ---- list (right side)
private const val LIST_TOP = 262f           // the first thin line (for a full list of 15 songs)
private const val PITCH = 583f / 15f        // distance between two rows
private const val LINE_X0 = 1436f
private const val LINE_X1 = 1830f
private const val LINE_T = 2.4f
private const val NAME_X = 1448f
private const val NAME_RIGHT = 1880f        // names may use the space up to here
private const val NAME_MIN_FRAC = 0.62f     // a long name shrinks to this share of its size, then gets "…"
private const val TIME_RIGHT = 1430f        // timestamps are right-aligned here
private const val NAME_SIZE = 25f
private const val TIME_SIZE = 32f
private const val NAME_BASE_DY = 29.5f      // baseline of the name below the thin line above it
private const val TIME_BASE_DY = 32.5f
private const val ICON_W = 33f
private const val ICON_H = 30f
private const val ICON_GAP = 12f            // space between the speaker icon and the timestamp

private fun jAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

private fun jMix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun ch(x: Int, y: Int): Int = (x + (y - x) * k).roundToInt()
    return Color.argb(
        ch(Color.alpha(a), Color.alpha(b)),
        ch(Color.red(a), Color.red(b)),
        ch(Color.green(a), Color.green(b)),
        ch(Color.blue(a), Color.blue(b))
    )
}

private fun jLighten(c: Int, t: Float) = jMix(c, Color.WHITE, t)
private fun jDarken(c: Int, t: Float) = jMix(c, Color.BLACK, t)

/**
 * The deep colour the "Photo colour" background option uses: the photo's average colour, made darker so the
 * white and light-blue text on top stays easy to read. Also used by the app to show the colour in the colour row.
 */
fun compPhotoColor(photo: Bitmap?): Int {
    if (photo == null || photo.width < 2 || photo.height < 2) return 0xFF000000.toInt()
    return try {
        val grid = 64
        var r = 0L
        var g = 0L
        var b = 0L
        var cnt = 0
        for (gy in 0 until grid) {
            val y = ((gy + 0.5f) * photo.height / grid).toInt().coerceIn(0, photo.height - 1)
            for (gx in 0 until grid) {
                val x = ((gx + 0.5f) * photo.width / grid).toInt().coerceIn(0, photo.width - 1)
                val p = photo.getPixel(x, y)
                r += Color.red(p)
                g += Color.green(p)
                b += Color.blue(p)
                cnt++
            }
        }
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / cnt).toInt(), (g / cnt).toInt(), (b / cnt).toInt(), hsv)
        hsv[1] = min(1f, hsv[1] * 1.15f)
        hsv[2] = min(hsv[2] * PHOTO_BG_DARKEN, PHOTO_BG_MAX_V)
        Color.HSVToColor(hsv)
    } catch (_: Throwable) {
        0xFF000000.toInt()
    }
}

private fun jFile(path: String): Typeface? {
    if (path.isEmpty()) return null
    return try {
        if (File(path).exists()) Typeface.createFromFile(path) else null
    } catch (_: Throwable) {
        null
    }
}

private fun titleFace(st: CompStyle): Typeface {
    if (st.titleFont == "custom") jFile(st.titleFontPath)?.let { return it }
    return when (st.titleFont) {
        "sans" -> Typeface.create("sans-serif", Typeface.NORMAL)
        "cond" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        "mono" -> Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        "script" -> Typeface.create("cursive", Typeface.NORMAL)
        else -> Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    }
}

private fun listFace(st: CompStyle, light: Boolean): Typeface {
    if (st.listFont == "custom") jFile(st.listFontPath)?.let { return it }
    return when (st.listFont) {
        "cond" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        "serif" -> Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        "mono" -> Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        else -> Typeface.create(if (light) "sans-serif" else "sans-serif-medium", Typeface.NORMAL)
    }
}

class JukeboxScene(
    photo: Bitmap?,
    private val st: CompStyle,
    songs: List<CompSong>,
    private val w: Int,
    private val h: Int
) : CompScene {

    private val songs0: List<CompSong> = songs.take(COMP_MAX_SONGS)
    private val n = songs0.size
    override val songCount: Int get() = n

    private val sc = w / 1920f
    private val base: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val tb = Rect()
    private val speakerPath = Path()

    // where the speaker icon goes for each song (design px, top-left of its 33 x 30 box)
    private val iconX = FloatArray(n)
    private val iconY = FloatArray(n)

    init {
        // the speaker body is built once; the two sound waves are drawn as arcs
        speakerPath.moveTo(1f, 11f)
        speakerPath.lineTo(8f, 11f)
        speakerPath.lineTo(17f, 3f)
        speakerPath.lineTo(17f, 27f)
        speakerPath.lineTo(8f, 19f)
        speakerPath.lineTo(1f, 19f)
        speakerPath.close()

        val bgCol = if (st.bgFromPhoto && photo != null) compPhotoColor(photo) else st.bg
        val c = Canvas(base)
        c.drawColor(bgCol)
        if (photo != null) drawPhoto(c, photo)
        dither(base)

        c.save()
        c.scale(sc, sc)
        drawTitle(c)
        drawHeaderAndList(c)
        c.restore()
    }

    // ---------------------------------------------------------------- picture for one song

    override fun draw(c: Canvas, index: Int) {
        c.drawBitmap(base, 0f, 0f, null)
        if (index < 0 || index >= n) return
        c.save()
        c.scale(sc, sc)
        c.translate(iconX[index], iconY[index])
        drawSpeaker(c)
        c.restore()
    }

    private fun drawSpeaker(c: Canvas) {
        strokeP.shader = null
        strokeP.color = st.icon
        strokeP.strokeWidth = 2.4f
        c.drawPath(speakerPath, strokeP)
        rect.set(17f - 8.5f, 15f - 8.5f, 17f + 8.5f, 15f + 8.5f)
        c.drawArc(rect, -45f, 90f, false, strokeP)
        rect.set(17f - 15.5f, 15f - 15.5f, 17f + 15.5f, 15f + 15.5f)
        c.drawArc(rect, -45f, 90f, false, strokeP)
    }

    // ---------------------------------------------------------------- photo + background

    /** The photo fills the left part (full height, centre cut for wide photos, upper part kept for tall ones) and fades out to the right. */
    private fun drawPhoto(c: Canvas, photo: Bitmap) {
        val pw = PHOTO_W * sc
        val ph = h.toFloat()
        val ta = pw / ph
        val sw = photo.width.toFloat()
        val sh = photo.height.toFloat()
        val src = Rect()
        if (sw / sh > ta) {
            val cw = sh * ta
            val x0 = (sw - cw) / 2f
            src.set(x0.toInt(), 0, (x0 + cw).toInt(), photo.height)
        } else {
            val chh = sw / ta
            val y0 = (sh - chh) * PHOTO_FOCUS_Y
            src.set(0, y0.toInt(), photo.width, (y0 + chh).toInt())
        }
        src.left = src.left.coerceIn(0, photo.width - 1)
        src.top = src.top.coerceIn(0, photo.height - 1)
        src.right = src.right.coerceIn(src.left + 1, photo.width)
        src.bottom = src.bottom.coerceIn(src.top + 1, photo.height)

        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        lc.drawBitmap(photo, src, RectF(0f, 0f, pw, ph), smooth)

        // soft fade: fully visible until about 63% of the photo, then gently to nothing at its right edge
        val mask = Paint()
        mask.shader = LinearGradient(
            0f, 0f, pw, 0f,
            intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0xD7000000.toInt(), 0x96000000.toInt(), 0x50000000.toInt(), 0x1C000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.63f, 0.72f, 0.81f, 0.89f, 0.95f, 1f),
            Shader.TileMode.CLAMP
        )
        mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        lc.drawRect(0f, 0f, pw, ph, mask)

        c.drawBitmap(layer, 0f, 0f, null)
        layer.recycle()
    }

    /** +-1 level noise on the smooth dark gradients so the video encoder does not show banding. */
    private fun dither(b: Bitmap) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val rnd = Random(7)
        for (i in px.indices) {
            val nz = rnd.nextInt(3) - 1
            val p = px[i]
            val r = (((p shr 16) and 255) + nz).coerceIn(0, 255)
            val g = (((p shr 8) and 255) + nz).coerceIn(0, 255)
            val bl = ((p and 255) + nz).coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
    }

    // ---------------------------------------------------------------- title (middle)

    /**
     * Up to three lines, each stretched to the same width, between two thin lines.
     * Empty lines are left out and the block closes up; with no text at all nothing is drawn (not even the lines).
     */
    private fun drawTitle(c: Canvas) {
        val texts = listOf(st.line1, st.line2, st.line3).map { it.trim().uppercase() }
        val idx = ArrayList<Int>()
        for (k in 0..2) if (texts[k].isNotEmpty()) idx.add(k)
        if (idx.isEmpty()) return
        val m = idx.size

        val serifLook = st.titleFont == "serif"
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface = titleFace(st)
        tp.textScaleX = if (serifLook) SERIF_SCALE_X else 1f
        tp.textSize = PROBE

        val sizes = FloatArray(m)
        val bLeft = FloatArray(m)
        val bTop = FloatArray(m)
        val bW = FloatArray(m)
        val bH = FloatArray(m)
        for (j in 0 until m) {
            val k = idx[j]
            val t = texts[k]
            tp.getTextBounds(t, 0, t.length, tb)
            bLeft[j] = tb.left.toFloat()
            bTop[j] = tb.top.toFloat()
            bW[j] = max(1, tb.width()).toFloat()
            bH[j] = max(1, tb.height()).toFloat()
            val cap = if (k == 2) MAXH_BIG else MAXH_SMALL
            sizes[j] = min(PROBE * BLOCK_W / bW[j], PROBE * cap / bH[j])
        }

        fun gapBefore(j: Int): Float = if (j == 0) 0f else if (idx[j] == 2) GAP_BIG else GAP_SMALL
        fun total(f: Float): Float {
            var t = (PAD_TOP + PAD_BOT) * f
            for (j in 0 until m) t += (bH[j] * sizes[j] / PROBE + gapBefore(j)) * f
            return t
        }

        var f = 1f
        val t1 = total(1f)
        if (t1 > BLOCK_MAX_H) f = BLOCK_MAX_H / t1
        val tot = total(f)
        val top = BLOCK_CY - tot / 2f

        // the two thin lines
        fillP.shader = null
        fillP.color = st.rule
        rect.set(BLOCK_CX - BLOCK_W / 2f, top - RULE_T / 2f, BLOCK_CX + BLOCK_W / 2f, top + RULE_T / 2f)
        c.drawRect(rect, fillP)
        rect.set(BLOCK_CX - BLOCK_W / 2f, top + tot - RULE_T / 2f, BLOCK_CX + BLOCK_W / 2f, top + tot + RULE_T / 2f)
        c.drawRect(rect, fillP)

        var y = top + PAD_TOP * f
        val dp = Paint(Paint.ANTI_ALIAS_FLAG)
        dp.typeface = tp.typeface
        dp.textScaleX = tp.textScaleX
        for (j in 0 until m) {
            val k = idx[j]
            val s = sizes[j] * f
            val k2 = s / PROBE
            y += gapBefore(j) * f
            val inkH = bH[j] * k2
            val baseline = y - bTop[j] * k2
            val drawX = BLOCK_CX - (bLeft[j] + bW[j] / 2f) * k2
            dp.textSize = s
            val col = if (k == 2) st.big else st.title
            val cols = if (k == 2) intArrayOf(jDarken(col, 0.14f), col, jLighten(col, 0.08f))
            else intArrayOf(jLighten(col, 0.12f), col, jDarken(col, 0.34f))
            dp.shader = LinearGradient(
                0f, y, 0f, y + inkH, cols,
                floatArrayOf(0f, if (k == 2) 0.5f else 0.45f, 1f), Shader.TileMode.CLAMP
            )
            c.drawText(texts[k], drawX, baseline, dp)
            y += inkH
        }
    }

    // ---------------------------------------------------------------- header + list (right side)

    private fun fmt(ms: Long): String {
        val t = (ms / 1000L).toInt().coerceAtLeast(0)
        val hh = t / 3600
        val mm = (t / 60) % 60
        val ss = t % 60
        return if (hh > 0) String.format(Locale.ROOT, "%02d:%02d:%02d", hh, mm, ss)
        else String.format(Locale.ROOT, "%02d:%02d", mm, ss)
    }

    private fun fitName(p: Paint, text: String, maxW: Float): Pair<Float, String> {
        p.textSize = NAME_SIZE
        val wd = p.measureText(text)
        if (wd <= maxW) return Pair(NAME_SIZE, text)
        val sz = max(NAME_SIZE * NAME_MIN_FRAC, NAME_SIZE * maxW / wd)
        p.textSize = sz
        if (p.measureText(text) <= maxW) return Pair(sz, text)
        var t = text
        while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return Pair(sz, "$t…")
    }

    private fun drawHeaderAndList(c: Canvas) {
        // a short list sits in the middle of the same area a full list of 15 would use
        val dy = (COMP_MAX_SONGS - n) * PITCH / 2f

        val head = st.header.trim().uppercase()
        if (head.isNotEmpty()) {
            val hp = Paint(Paint.ANTI_ALIAS_FLAG)
            hp.typeface = listFace(st, false)
            hp.textSize = HEAD_SIZE
            hp.letterSpacing = 0.02f
            hp.color = st.head
            hp.textAlign = Paint.Align.LEFT
            val room = NAME_RIGHT - HEAD_X
            if (hp.measureText(head) > room) hp.textSize = max(HEAD_SIZE * 0.6f, HEAD_SIZE * room / hp.measureText(head))
            var hText = head
            while (hText.length > 1 && hp.measureText(hText) > room) hText = hText.dropLast(1)
            c.drawText(hText, HEAD_X, HEAD_BASE_Y + dy, hp)
            drawHeaderIcon(c, HEAD_ICON_X, HEAD_ICON_Y + dy)
        }
        if (n == 0) return

        val np = Paint(Paint.ANTI_ALIAS_FLAG)
        np.typeface = listFace(st, false)
        np.color = st.name
        np.textAlign = Paint.Align.LEFT
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface = listFace(st, true)
        tp.textSize = TIME_SIZE
        tp.color = st.time
        tp.textAlign = Paint.Align.RIGHT

        // thin lines: strongest at the left end, fading to nothing at the right
        val lineShader = LinearGradient(
            LINE_X0, 0f, LINE_X1, 0f,
            intArrayOf(jAlpha(st.line, 255), jAlpha(st.line, 0)), null, Shader.TileMode.CLAMP
        )
        fillP.shader = lineShader
        for (k in 0..n) {
            val ly = LIST_TOP + dy + PITCH * k
            c.drawRect(LINE_X0, ly - LINE_T / 2f, LINE_X1, ly + LINE_T / 2f, fillP)
        }
        fillP.shader = null

        for (k in 0 until n) {
            val ly = LIST_TOP + dy + PITCH * k
            val name = songs0[k].title.trim().ifBlank { "Untitled" }.uppercase()
            val fit = fitName(np, name, NAME_RIGHT - NAME_X)
            np.textSize = fit.first
            c.drawText(fit.second, NAME_X, ly + NAME_BASE_DY, np)

            val label = fmt(songs0[k].startMs)
            c.drawText(label, TIME_RIGHT, ly + TIME_BASE_DY, tp)

            val tsLeft = TIME_RIGHT - tp.measureText(label)
            iconX[k] = tsLeft - ICON_GAP - ICON_W
            iconY[k] = ly + NAME_BASE_DY - 8.5f - ICON_H / 2f + 1f
        }
    }

    /** The small "playlist with a note" icon in front of the header text. Box: 30 x 31 at (x, y). */
    private fun drawHeaderIcon(c: Canvas, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        strokeP.shader = null
        strokeP.color = st.icon
        strokeP.strokeWidth = 2.4f
        c.drawLine(0f, 4f, 17f, 4f, strokeP)
        c.drawLine(0f, 11.5f, 17f, 11.5f, strokeP)
        c.drawLine(0f, 19f, 10f, 19f, strokeP)
        c.drawLine(23.5f, 3f, 23.5f, 25f, strokeP)
        val flag = Path()
        flag.moveTo(23.5f, 3f)
        flag.quadTo(24.5f, 11f, 30f, 12.5f)
        c.drawPath(flag, strokeP)
        c.drawCircle(19.3f, 25.5f, 4.2f, strokeP)
        c.restore()
    }
}
