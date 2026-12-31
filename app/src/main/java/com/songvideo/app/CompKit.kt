package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File
import java.text.BreakIterator
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// Shared tools for the compilation designs: the base class, colours, text, photo treatments,
// textures and hand-made strokes. Every design is laid out in a 1920 x 1080 space.
// ------------------------------------------------------------------------------------------------

/**
 * Base of the designs. The picture that never changes is painted once into a bitmap (paintBase).
 * The part that shows which song is playing is painted on top for each song (now).
 */
abstract class DesignScene(
    protected val st: CompStyle,
    songs: List<CompSong>,
    protected val w: Int,
    protected val h: Int
) : CompScene {
    protected val list: List<CompSong> = songs.take(COMP_MAX_SONGS)
    protected val n: Int = list.size
    override val songCount: Int get() = n

    /** Design pixels -> real pixels. */
    protected val sc: Float = w / 1920f
    private val base: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    /** True when the video runs an hour or more, so start times need hours. */
    protected val hours: Boolean = list.isNotEmpty() && list.last().startMs + Kit.lengthOf(list, list.size - 1) >= 3_600_000L
    protected val totalMs: Long = if (list.isEmpty()) 0L else list.last().startMs + Kit.lengthOf(list, list.size - 1)

    protected fun paintBase(block: (Canvas) -> Unit) {
        val c = Canvas(base)
        c.save()
        c.scale(sc, sc)
        block(c)
        c.restore()
    }

    /** A little grain over the finished base picture: it feels printed, and the video shows no banding. */
    protected fun grain(amount: Int, seed: Long = 7L) = Kit.noise(base, amount, seed)

    protected fun time(i: Int): String = Kit.time(list[i].startMs, hours)

    protected fun name(i: Int): String = list[i].title.trim().ifBlank { "Untitled" }

    final override fun draw(c: Canvas, index: Int) {
        c.drawBitmap(base, 0f, 0f, null)
        if (index < 0 || index >= n) return
        c.save()
        c.scale(sc, sc)
        now(c, index)
        c.restore()
    }

    /** Paints what belongs to song [i] (design space). */
    protected abstract fun now(c: Canvas, i: Int)
}

/** A wrapped piece of text: the lines and the size they were fitted at. */
class TextBlock(val lines: List<String>, val size: Float)

object Kit {

    // ---------------------------------------------------------------- colours

    fun alpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(x: Int, y: Int): Int = (x + (y - x) * k).roundToInt()
        return Color.argb(255, ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    fun light(c: Int, t: Float): Int = mix(c, Color.WHITE, t)
    fun dark(c: Int, t: Float): Int = mix(c, Color.BLACK, t)

    /** Brightness as the eye sees it, 0 = black, 1 = white. */
    fun luma(c: Int): Float = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    /** A dark or a light ink, whichever can be read on [bg]. */
    fun inkOn(bg: Int, darkInk: Int = 0xFF151515.toInt(), lightInk: Int = 0xFFF6F3EC.toInt()): Int =
        if (luma(bg) > 0.55f) darkInk else lightInk

    // ---------------------------------------------------------------- paints

    /** A smooth filled paint. */
    fun paint(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    /** A smooth outline paint with round ends. */
    fun stroke(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** A paint for text. */
    fun ink(face: Typeface, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            typeface = face
            textSize = size
            this.color = color
            textAlign = align
        }

    // ---------------------------------------------------------------- times

    fun time(ms: Long, hours: Boolean): String {
        val t = (ms / 1000L).toInt().coerceAtLeast(0)
        val hh = t / 3600
        val mm = (t / 60) % 60
        val ss = t % 60
        return if (hours) String.format(Locale.ROOT, "%d:%02d:%02d", hh, mm, ss)
        else String.format(Locale.ROOT, "%02d:%02d", mm + hh * 60, ss)
    }

    /** Length of song [i]; guessed when the renderer did not say. */
    fun lengthOf(list: List<CompSong>, i: Int): Long {
        val s = list[i]
        if (s.lengthMs > 0L) return s.lengthMs
        if (i + 1 < list.size) return (list[i + 1].startMs - s.startMs).coerceAtLeast(1000L)
        return if (i > 0) (s.startMs / i).coerceAtLeast(1000L) else 240_000L
    }

    // ---------------------------------------------------------------- fonts

    fun face(family: String, weight: Int = 400, italic: Boolean = false): Typeface =
        Typeface.create(Typeface.create(family, Typeface.NORMAL), weight, italic)

    /** The user's font choice; "design" keeps the lettering the design was made with. */
    fun chosen(key: String, path: String, family: String, weight: Int = 400, italic: Boolean = false): Typeface {
        if (key == "custom" && path.isNotEmpty()) {
            try {
                if (File(path).exists()) return Typeface.createFromFile(path)
            } catch (_: Throwable) {
            }
        }
        val fam = when (key) {
            "serif" -> "serif"
            "sans", "roboto" -> "sans-serif"
            "cond" -> "sans-serif-condensed"
            "mono" -> "monospace"
            "script" -> "cursive"
            else -> family
        }
        return face(fam, weight, italic)
    }

    // ---------------------------------------------------------------- text

    /** True when the text is plain Latin, so it is safe to draw it letter by letter. Hindi etc. must stay whole. */
    fun plain(s: String): Boolean = s.all { it.code < 0x250 || it.code in 0x2010..0x2027 }

    /** The text cut into whole letters as a person sees them (a Hindi letter with its marks stays together). */
    fun letters(s: String): List<String> {
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        val out = ArrayList<String>(s.length)
        var a = it.first()
        var b = it.next()
        while (b != BreakIterator.DONE) {
            out.add(s.substring(a, b))
            a = b
            b = it.next()
        }
        return out
    }

    /** [s] shortened with "…" until it fits [maxW] at the paint's current size. */
    fun cut(p: Paint, s: String, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        val l = letters(s)
        var k = l.size - 1
        while (k > 1 && p.measureText(l.subList(0, k).joinToString("").trimEnd() + "…") > maxW) k--
        return l.subList(0, max(1, k)).joinToString("").trimEnd() + "…"
    }

    /** Sets the paint's size so [s] fits [maxW] (never below minFrac of [size]); cuts it only as a last resort. */
    fun fit(p: Paint, s: String, size: Float, maxW: Float, minFrac: Float = 0.62f): String {
        p.textSize = size
        val wd = p.measureText(s)
        if (wd <= maxW) return s
        p.textSize = max(size * minFrac, size * maxW / wd * 0.995f)
        return cut(p, s, maxW)
    }

    /** Greedy word wrap at the paint's current size. A word too long for a line is broken between letters. */
    fun wrap(p: Paint, s: String, maxW: Float): List<String> {
        val words = s.split(' ').filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var cur = ""
        for (w0 in words) {
            var word = w0
            while (p.measureText(word) > maxW && letters(word).size > 1) {
                if (cur.isNotEmpty()) { out.add(cur); cur = "" }
                val l = letters(word)
                var k = l.size - 1
                while (k > 1 && p.measureText(l.subList(0, k).joinToString("")) > maxW) k--
                out.add(l.subList(0, k).joinToString(""))
                word = l.subList(k, l.size).joinToString("")
            }
            val t = if (cur.isEmpty()) word else "$cur $word"
            if (p.measureText(t) <= maxW) cur = t else {
                if (cur.isNotEmpty()) out.add(cur)
                cur = word
            }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    /** Fits [s] into at most [maxLines] lines of [maxW], shrinking first (to minFrac) and cutting only at the end. */
    fun block(p: Paint, s: String, size: Float, maxW: Float, maxLines: Int, minFrac: Float = 0.66f): TextBlock {
        var sz = size
        var lines: List<String>
        while (true) {
            p.textSize = sz
            lines = wrap(p, s, maxW)
            if (lines.size <= maxLines) return TextBlock(lines, sz)
            if (sz <= size * minFrac) break
            sz = max(size * minFrac, sz * 0.93f)
        }
        val kept = ArrayList(lines.subList(0, maxLines))
        kept[maxLines - 1] = cut(p, kept[maxLines - 1] + "…", maxW)
        return TextBlock(kept, sz)
    }

    /** Height of capital letters for this paint (to centre text optically). */
    fun capHeight(p: Paint): Float {
        val r = android.graphics.Rect()
        p.getTextBounds("H", 0, 1, r)
        return (-r.top).toFloat()
    }

    /**
     * How far the letters of [s] really reach above / below the line they sit on, at the paint's current size.
     * Hindi and other scripts stand taller and hang lower than English capitals, so titles stacked in
     * several lines must measure the words themselves.
     */
    fun rise(p: Paint, s: String): Float {
        val r = android.graphics.Rect()
        p.getTextBounds(s, 0, s.length, r)
        return max(0f, (-r.top).toFloat())
    }

    fun drop(p: Paint, s: String): Float {
        val r = android.graphics.Rect()
        p.getTextBounds(s, 0, s.length, r)
        return max(0f, r.bottom.toFloat())
    }

    // ---------------------------------------------------------------- photo

    /**
     * The photo cropped to the box's shape and scaled to exactly [w] x [h]. focusY says which part of a
     * tall photo is kept (0 = top, 1 = bottom; faces are usually high).
     */
    fun cover(photo: Bitmap, w: Int, h: Int, focusX: Float = 0.5f, focusY: Float = 0.3f): Bitmap {
        val tw = max(1, w)
        val th = max(1, h)
        val ta = tw.toFloat() / th
        val sa = photo.width.toFloat() / photo.height
        val cw: Int
        val ch: Int
        if (sa > ta) {
            ch = photo.height
            cw = (ch * ta).roundToInt().coerceIn(1, photo.width)
        } else {
            cw = photo.width
            ch = (cw / ta).roundToInt().coerceIn(1, photo.height)
        }
        val x = ((photo.width - cw) * focusX).roundToInt().coerceIn(0, photo.width - cw)
        val y = ((photo.height - ch) * focusY).roundToInt().coerceIn(0, photo.height - ch)
        var cur = Bitmap.createBitmap(photo, x, y, cw, ch)
        // halve step by step when shrinking a lot: much cleaner than one big jump
        while (cur.width / 2 >= tw && cur.height / 2 >= th) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        var out = Bitmap.createScaledBitmap(cur, tw, th, true)
        if (out === photo) out = photo.copy(Bitmap.Config.ARGB_8888, true)
        return out
    }

    /** A black and white copy, with a little more contrast if asked. */
    fun gray(src: Bitmap, contrast: Float = 1f, lift: Float = 0f): Bitmap =
        mapTones(src) { l -> (((l - 0.5f) * contrast + 0.5f) + lift).coerceIn(0f, 1f).let { v -> Color.rgb((v * 255).roundToInt(), (v * 255).roundToInt(), (v * 255).roundToInt()) } }

    /** Shadows become [darkInk], highlights become [lightInk]. */
    fun duotone(src: Bitmap, darkInk: Int, lightInk: Int, contrast: Float = 1.1f): Bitmap =
        mapTones(src) { l -> mix(darkInk, lightInk, ((l - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)) }

    private fun mapTones(src: Bitmap, f: (Float) -> Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val table = IntArray(256) { f(it / 255f) }
        for (i in px.indices) {
            val p = px[i]
            val l = (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
            px[i] = table[l]
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** A paint that fills a shape with [bmp] placed in [r] (smooth edges, unlike clipping). */
    fun photoPaint(bmp: Bitmap, r: RectF): Paint {
        val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = Matrix()
        m.setScale(r.width() / bmp.width, r.height() / bmp.height)
        m.postTranslate(r.left, r.top)
        sh.setLocalMatrix(m)
        return Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = sh }
    }

    // ---------------------------------------------------------------- textures

    /** +- [amount] levels of noise on every pixel. */
    fun noise(b: Bitmap, amount: Int, seed: Long) {
        if (amount <= 0) return
        val w = b.width
        val rows = 64
        val px = IntArray(w * rows)
        val rnd = Random(seed)
        val span = amount * 2 + 1
        var y = 0
        while (y < b.height) {
            val hh = min(rows, b.height - y)
            b.getPixels(px, 0, w, 0, y, w, hh)
            for (i in 0 until w * hh) {
                val n = rnd.nextInt(span) - amount
                val p = px[i]
                val r = (((p shr 16) and 255) + n).coerceIn(0, 255)
                val g = (((p shr 8) and 255) + n).coerceIn(0, 255)
                val bl = ((p and 255) + n).coerceIn(0, 255)
                px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
            b.setPixels(px, 0, w, 0, y, w, hh)
            y += rows
        }
    }

    /** A repeating tile of random dots of [color]; fill a shape with it for paper, cloth or ink grain. */
    fun grainPaint(color: Int, maxAlpha: Int, density: Float, seed: Long, cell: Float = 1.5f): Paint {
        val size = 192
        val rnd = Random(seed)
        val px = IntArray(size * size)
        for (i in px.indices) {
            px[i] = if (rnd.nextFloat() < density) alpha(color, (rnd.nextFloat() * maxAlpha).roundToInt()) else 0
        }
        val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        val sh = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val m = Matrix()
        m.setScale(cell, cell)
        sh.setLocalMatrix(m)
        return Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = sh }
    }

    /** Scattered little discs (paint splashes, dust, stone chips). */
    fun speckle(c: Canvas, r: RectF, color: Int, count: Int, rMin: Float, rMax: Float, seed: Long) {
        val rnd = Random(seed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        for (i in 0 until count) {
            val x = r.left + rnd.nextFloat() * r.width()
            val y = r.top + rnd.nextFloat() * r.height()
            val rad = rMin + rnd.nextFloat() * rnd.nextFloat() * (rMax - rMin)
            c.drawCircle(x, y, rad, p)
        }
    }

    /** Wood: long wavy grain lines and a few knots, drawn over a flat base colour. */
    fun wood(c: Canvas, r: RectF, base: Int, seed: Long) {
        val rnd = Random(seed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = base
        c.drawRect(r, p)
        c.save()
        c.clipRect(r)
        p.style = Paint.Style.STROKE
        var y = r.top - 20f
        var phase = rnd.nextFloat() * 7f
        val path = Path()
        while (y < r.bottom + 20f) {
            val amp = 3f + rnd.nextFloat() * 9f
            val len = 380f + rnd.nextFloat() * 500f
            phase += rnd.nextFloat() * 1.3f
            path.reset()
            var x = r.left - 20f
            path.moveTo(x, y + amp * sin(phase + x / len * 2f * PI.toFloat()))
            while (x < r.right + 20f) {
                x += 24f
                path.lineTo(x, y + amp * sin(phase + x / len * 2f * PI.toFloat()) + (rnd.nextFloat() - 0.5f) * 0.8f)
            }
            val dk = rnd.nextFloat()
            p.color = if (dk < 0.72f) alpha(dark(base, 0.45f), 30 + rnd.nextInt(80)) else alpha(light(base, 0.25f), 14 + rnd.nextInt(34))
            p.strokeWidth = 0.8f + rnd.nextFloat() * rnd.nextFloat() * 9f
            c.drawPath(path, p)
            y += 2.5f + rnd.nextFloat() * 9f
        }
        c.restore()
    }

    // ---------------------------------------------------------------- shadows and shapes

    /** A soft shadow of [path], pushed by (dx, dy). Draw it before the object. */
    fun shadow(c: Canvas, path: Path, blur: Float, dx: Float, dy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        c.save()
        c.translate(dx, dy)
        c.drawPath(path, p)
        c.restore()
    }

    fun shadow(c: Canvas, r: RectF, corner: Float, blur: Float, dx: Float, dy: Float, color: Int) {
        val path = Path()
        path.addRoundRect(r, corner, corner, Path.Direction.CW)
        shadow(c, path, blur, dx, dy, color)
    }

    fun roundRect(r: RectF, corner: Float): Path {
        val path = Path()
        path.addRoundRect(r, corner, corner, Path.Direction.CW)
        return path
    }

    fun circle(x: Float, y: Float, r: Float): Path {
        val path = Path()
        path.addCircle(x, y, r, Path.Direction.CW)
        return path
    }

    fun star(cx: Float, cy: Float, outer: Float, inner: Float, points: Int, turn: Float = -90f): Path {
        val path = Path()
        for (k in 0 until points * 2) {
            val rad = if (k % 2 == 0) outer else inner
            val a = (turn + k * 180f / points) * PI.toFloat() / 180f
            val x = cx + rad * cos(a)
            val y = cy + rad * sin(a)
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    // ---------------------------------------------------------------- hand-made strokes

    /** A line a hand would draw: slightly bowed and uneven. */
    fun handLine(x0: Float, y0: Float, x1: Float, y1: Float, wobble: Float, rnd: Random): Path {
        val path = Path()
        path.moveTo(x0, y0)
        val len = kotlin.math.hypot(x1 - x0, y1 - y0)
        val steps = max(2, (len / 60f).toInt())
        val nx = -(y1 - y0) / max(1f, len)
        val ny = (x1 - x0) / max(1f, len)
        val bow = (rnd.nextFloat() - 0.5f) * wobble * 2.2f
        var px = x0
        var py = y0
        for (k in 1..steps) {
            val t = k / steps.toFloat()
            val off = bow * sin(PI.toFloat() * t) + if (k == steps) 0f else (rnd.nextFloat() - 0.5f) * wobble
            val x = x0 + (x1 - x0) * t + nx * off
            val y = y0 + (y1 - y0) * t + ny * off
            path.quadTo((px + x) / 2f + nx * (rnd.nextFloat() - 0.5f) * wobble, (py + y) / 2f + ny * (rnd.nextFloat() - 0.5f) * wobble, x, y)
            px = x
            py = y
        }
        return path
    }

    /** A quick circle round something, the way people mark a choice: it overshoots and does not quite meet. */
    fun handLoop(cx: Float, cy: Float, rx: Float, ry: Float, seed: Long, turns: Float = 1.12f): Path {
        val rnd = Random(seed)
        val path = Path()
        val start = 190f + rnd.nextFloat() * 30f
        val total = 360f * turns
        val steps = (total / 9f).toInt()
        val p1 = rnd.nextFloat() * 6f
        val p2 = rnd.nextFloat() * 6f
        for (k in 0..steps) {
            val t = k / steps.toFloat()
            val a = (start + total * t) * PI.toFloat() / 180f
            val grow = 1f + 0.075f * (t - 0.5f) + 0.025f * sin(a * 2f + p1) + 0.012f * sin(a * 5f + p2)
            val x = cx + rx * grow * cos(a)
            val y = cy + ry * grow * sin(a) - ry * 0.05f * t
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        return path
    }

    /**
     * Strokes [path] like a soft wax pencil or a felt pen: a few thin passes side by side plus gaps of grain.
     */
    fun crayon(c: Canvas, path: Path, color: Int, width: Float, seed: Long) {
        val rnd = Random(seed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = alpha(color, 215)
        p.strokeWidth = width
        c.drawPath(path, p)
        for (k in 0 until 3) {
            p.color = alpha(color, 110 + rnd.nextInt(80))
            p.strokeWidth = width * (0.25f + rnd.nextFloat() * 0.3f)
            c.save()
            c.translate((rnd.nextFloat() - 0.5f) * width * 0.9f, (rnd.nextFloat() - 0.5f) * width * 0.9f)
            c.drawPath(path, p)
            c.restore()
        }
    }
}
