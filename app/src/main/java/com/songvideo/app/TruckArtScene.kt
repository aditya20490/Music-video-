package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// "Horn OK Please": the back of a hand-painted Indian truck. The title is lettered on the crown
// board, the photo sits in a jharokha arch between two peacocks, and the songs are painted on the
// tailgate. The song playing gets a red ribbon and is called out on the banner under the photo.
// ------------------------------------------------------------------------------------------------

private const val RED = 0xFFD32F2F.toInt()
private const val YELLOW = 0xFFFFC61A.toInt()
private const val BLUE = 0xFF1A4BA8.toInt()
private const val GREEN = 0xFF1F9E6E.toInt()
private const val PINK = 0xFFE4438A.toInt()
private const val CREAM = 0xFFFFF3D2.toInt()
private const val INK = 0xFF15120F.toInt()

private val ARCH_PANEL = RectF(104f, 300f, 690f, 888f)
private val LIST_PANEL = RectF(716f, 300f, 1816f, 888f)

class TruckArtScene(
    private val photo: Bitmap?,
    st: CompStyle,
    songs: List<CompSong>,
    w: Int,
    h: Int
) : DesignScene(st, songs, w, h) {

    private val body: Int = st.line
    private val listFace: Typeface = Kit.chosen(st.listFont, st.listFontPath, "sans-serif-condensed", 700)
    private val design = st.titleFont == "design"
    private val titleFace: Typeface =
        if (design) Kit.face("sans-serif", 900) else Kit.chosen(st.titleFont, st.titleFontPath, "sans-serif", 900)

    private val cols = if (n > 8) 2 else 1
    private val perCol = if (n == 0) 1 else (n + cols - 1) / cols
    private val rowPitch = min(88f, 544f / perCol)
    private val colW = if (cols == 2) 516f else 1052f
    private val listTop = LIST_PANEL.top + 22f + max(0f, (544f - perCol * rowPitch) / 2f)

    init {
        paintBase { c ->
            drawSkyAndRoad(c)
            drawCrown(c)
            drawTailgate(c)
            drawArchPanel(c)
            drawListPanel(c)
            drawBumper(c)
            drawHornStrip(c)
        }
        grain(3)
    }

    // ---------------------------------------------------------------- painted surfaces

    /** Uneven hand-brushed paint: faint streaks and a few chips down to the primer. */
    private fun brush(c: Canvas, r: RectF, color: Int, seed: Long) {
        val rnd = Random(seed)
        c.save()
        c.clipRect(r)
        val p = Kit.stroke(Color.WHITE, 2f)
        val count = (r.height() * r.width() / 2600f).toInt()
        for (k in 0 until count) {
            val y = r.top + rnd.nextFloat() * r.height()
            val x = r.left + rnd.nextFloat() * r.width()
            val len = 30f + rnd.nextFloat() * 170f
            p.color = if (rnd.nextBoolean()) Kit.alpha(Color.WHITE, 6 + rnd.nextInt(14)) else Kit.alpha(Color.BLACK, 6 + rnd.nextInt(16))
            p.strokeWidth = 1f + rnd.nextFloat() * 4f
            c.drawLine(x, y, x + len, y + (rnd.nextFloat() - 0.5f) * 3f, p)
        }
        val chip = Kit.paint(Kit.alpha(Kit.dark(color, 0.55f), 190))
        for (k in 0 until count / 5) {
            val x = r.left + rnd.nextFloat() * r.width()
            val edge = rnd.nextFloat()
            val y = if (edge < 0.7f) (if (rnd.nextBoolean()) r.top + rnd.nextFloat() * rnd.nextFloat() * 26f else r.bottom - rnd.nextFloat() * rnd.nextFloat() * 26f)
            else r.top + rnd.nextFloat() * r.height()
            c.drawCircle(x, y, 0.6f + rnd.nextFloat() * rnd.nextFloat() * 3.4f, chip)
        }
        c.restore()
    }

    private fun sawtooth(c: Canvas, x0: Float, x1: Float, y: Float, size: Float, down: Boolean, color: Int) {
        val count = max(1, ((x1 - x0) / size).toInt())
        val step = (x1 - x0) / count
        val p = Path()
        for (k in 0 until count) {
            val x = x0 + k * step
            p.moveTo(x, y)
            p.lineTo(x + step / 2f, y + if (down) step * 0.62f else -step * 0.62f)
            p.lineTo(x + step, y)
            p.close()
        }
        c.drawPath(p, Kit.paint(color))
    }

    private fun dots(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, gap: Float, r: Float, color: Int) {
        val len = kotlin.math.hypot(x1 - x0, y1 - y0)
        val count = max(1, (len / gap).toInt())
        val p = Kit.paint(color)
        for (k in 0..count) {
            val t = k / count.toFloat()
            c.drawCircle(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, r, p)
        }
    }

    // ---------------------------------------------------------------- motifs

    private fun petal(x: Float, y: Float, len: Float, wide: Float, deg: Float): Path {
        val a = deg * PI.toFloat() / 180f
        val ux = sin(a)
        val uy = -cos(a)
        val nx = cos(a)
        val ny = sin(a)
        val p = Path()
        p.moveTo(x, y)
        p.cubicTo(x + ux * len * 0.25f + nx * wide, y + uy * len * 0.25f + ny * wide, x + ux * len * 0.75f + nx * wide * 0.7f, y + uy * len * 0.75f + ny * wide * 0.7f, x + ux * len, y + uy * len)
        p.cubicTo(x + ux * len * 0.75f - nx * wide * 0.7f, y + uy * len * 0.75f - ny * wide * 0.7f, x + ux * len * 0.25f - nx * wide, y + uy * len * 0.25f - ny * wide, x, y)
        p.close()
        return p
    }

    private fun lotus(c: Canvas, x: Float, y: Float, r: Float) {
        val edge = Kit.stroke(INK, max(1.4f, r * 0.028f))
        // leaves
        for (deg in floatArrayOf(-104f, 104f)) {
            val leaf = petal(x, y + r * 0.2f, r * 1.05f, r * 0.26f, deg)
            c.drawPath(leaf, Kit.paint(GREEN))
            c.drawPath(leaf, edge)
        }
        for (deg in floatArrayOf(-66f, 66f, -34f, 34f, 0f)) {
            val pt = petal(x, y + r * 0.24f, r * (1.1f - kotlin.math.abs(deg) / 300f), r * 0.29f, deg)
            c.drawPath(pt, Kit.paint(PINK))
            c.drawPath(pt, edge)
            c.drawPath(petal(x, y + r * 0.14f, r * 0.62f, r * 0.1f, deg), Kit.paint(0xFFFF9CC4.toInt()))
        }
        for (deg in floatArrayOf(-48f, 48f, 0f)) {
            val pt = petal(x, y + r * 0.3f, r * 0.62f, r * 0.21f, deg)
            c.drawPath(pt, Kit.paint(CREAM))
            c.drawPath(pt, edge)
        }
        c.drawCircle(x, y + r * 0.22f, r * 0.14f, Kit.paint(YELLOW))
        c.drawCircle(x, y + r * 0.22f, r * 0.14f, edge)
    }

    private fun marigold(c: Canvas, x: Float, y: Float, r: Float, turn: Float) {
        c.drawPath(Kit.star(x + 2f, y + 3f, r * 1.08f, r * 0.84f, 13, turn), Kit.paint(0x66000000))
        c.drawPath(Kit.star(x, y, r * 1.08f, r * 0.84f, 13, turn), Kit.paint(0xFFF26B0F.toInt()))
        c.drawPath(Kit.star(x, y, r * 0.78f, r * 0.55f, 11, turn + 14f), Kit.paint(0xFFFF9D1F.toInt()))
        c.drawPath(Kit.star(x, y, r * 0.45f, r * 0.3f, 8, turn + 5f), Kit.paint(YELLOW))
    }

    private fun nazar(c: Canvas, x: Float, y: Float, r: Float) {
        c.drawCircle(x, y, r, Kit.paint(BLUE))
        c.drawCircle(x, y, r, Kit.stroke(INK, 2f))
        c.drawCircle(x, y, r * 0.68f, Kit.paint(Color.WHITE))
        c.drawCircle(x, y, r * 0.44f, Kit.paint(0xFF4FC3F7.toInt()))
        c.drawCircle(x, y, r * 0.22f, Kit.paint(INK))
    }

    private fun feather(c: Canvas, x: Float, y: Float, deg: Float, len: Float) {
        val a = deg * PI.toFloat() / 180f
        val ux = cos(a)
        val uy = sin(a)
        val vane = petal(x + ux * len * 0.3f, y + uy * len * 0.3f, len * 0.78f, len * 0.16f, deg + 90f)
        c.drawPath(vane, Kit.paint(GREEN))
        c.drawPath(vane, Kit.stroke(INK, 1.6f))
        c.drawLine(x, y, x + ux * len * 0.9f, y + uy * len * 0.9f, Kit.stroke(0xFF0C5B41.toInt(), 2.4f))
        val ex = x + ux * len * 0.82f
        val ey = y + uy * len * 0.82f
        c.drawCircle(ex, ey, len * 0.118f, Kit.paint(YELLOW))
        c.drawCircle(ex, ey, len * 0.085f, Kit.paint(0xFF00A6A6.toInt()))
        c.drawCircle(ex - ux * 2f, ey - uy * 2f, len * 0.052f, Kit.paint(0xFF14266B.toInt()))
    }

    /** A painted peacock, its head at the inner side. [dir] 1 = faces right, -1 = faces left. */
    private fun peacock(c: Canvas, x: Float, y: Float, dir: Float) {
        c.save()
        c.translate(x, y)
        c.scale(dir, 1f)
        for ((k, deg) in floatArrayOf(84f, 104f, 124f, 146f, 168f, 190f, 212f).withIndex()) {
            feather(c, -8f, 10f, deg, 118f - kotlin.math.abs(k - 3) * 7f)
        }
        val edge = Kit.stroke(INK, 2.4f)
        val neck = Path()
        neck.moveTo(2f, 6f)
        neck.cubicTo(38f, -2f, 26f, -34f, 44f, -48f)
        neck.cubicTo(52f, -56f, 66f, -50f, 62f, -40f)
        neck.cubicTo(46f, -30f, 62f, 10f, 30f, 30f)
        neck.close()
        c.drawPath(neck, Kit.paint(BLUE))
        c.drawPath(neck, edge)
        val belly = RectF(-30f, 0f, 36f, 40f)
        c.drawOval(belly, Kit.paint(BLUE))
        c.drawOval(belly, edge)
        for (k in 0..2) c.drawArc(RectF(-20f + k * 14f, 10f, -2f + k * 14f, 30f), 20f, 140f, false, Kit.stroke(0xFF4FC3F7.toInt(), 2.4f))
        c.drawCircle(52f, -46f, 4.2f, Kit.paint(Color.WHITE))
        c.drawCircle(53f, -46f, 2f, Kit.paint(INK))
        val beak = Path()
        beak.moveTo(61f, -48f)
        beak.lineTo(78f, -42f)
        beak.lineTo(62f, -39f)
        beak.close()
        c.drawPath(beak, Kit.paint(YELLOW))
        c.drawPath(beak, Kit.stroke(INK, 1.6f))
        for ((dx, dy) in listOf(-4f to -18f, 8f to -22f, 19f to -18f)) {
            c.drawLine(48f, -54f, 48f + dx, -54f + dy, Kit.stroke(INK, 1.8f))
            c.drawCircle(48f + dx, -54f + dy, 4f, Kit.paint(YELLOW))
        }
        c.restore()
    }

    // ---------------------------------------------------------------- lettering

    /**
     * Sign-painter's letters: a deep drop, a black edge, the face, a thin light on the top left.
     * Latin words sit very slightly unevenly, as brush lettering does.
     */
    private fun painted(c: Canvas, text: String, cx: Float, base: Float, size: Float, face: Int, drop: Int, seed: Long) {
        val p = Kit.ink(titleFace, size, face)
        val wd = p.measureText(text)
        var x = cx - wd / 2f
        val rnd = Random(seed)
        val pieces = if (Kit.plain(text) && design) Kit.letters(text) else listOf(text)
        val depth = max(3, (size * 0.085f).toInt())
        for (piece in pieces) {
            val adv = p.measureText(piece)
            val dy = if (pieces.size > 1) (rnd.nextFloat() - 0.5f) * size * 0.035f else 0f
            val y = base + dy
            p.style = Paint.Style.STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeWidth = size * 0.09f
            p.color = INK
            for (k in depth downTo 0 step 2) c.drawText(piece, x + k, y + k, p)
            p.style = Paint.Style.FILL
            p.color = drop
            for (k in depth downTo 1) c.drawText(piece, x + k, y + k, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = size * 0.045f
            p.color = INK
            c.drawText(piece, x, y, p)
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, y - size * 0.72f, 0f, y, Kit.light(face, 0.28f), Kit.dark(face, 0.1f), Shader.TileMode.CLAMP)
            c.drawText(piece, x, y, p)
            p.shader = null
            x += adv
        }
    }

    // ---------------------------------------------------------------- sky, crown, tailgate

    private fun drawSkyAndRoad(c: Canvas) {
        val sky = Paint()
        sky.shader = LinearGradient(0f, 0f, 0f, 1040f, intArrayOf(st.bg, Kit.mix(st.bg, 0xFFF2A65A.toInt(), 0.45f), 0xFFF7B267.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, sky)
        val road = Paint()
        road.shader = LinearGradient(0f, 1030f, 0f, 1080f, 0xFF4A4440.toInt(), 0xFF2A2624.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 1036f, 1920f, 1080f, road)
        Kit.speckle(c, RectF(0f, 1038f, 1920f, 1080f), 0x55FFFFFF, 420, 0.6f, 2.2f, 3L)
        c.drawOval(RectF(40f, 1028f, 1880f, 1062f), Kit.paint(0x99000000.toInt()))
    }

    private fun crownPath(): Path {
        val p = Path()
        p.moveTo(60f, 284f)
        p.lineTo(60f, 108f)
        val count = 18
        fun y(t: Float) = 108f - 76f * sin(PI.toFloat() * t)
        for (k in 0 until count) {
            val t0 = k / count.toFloat()
            val t1 = (k + 1) / count.toFloat()
            val x0 = 60f + 1800f * t0
            val x1 = 60f + 1800f * t1
            p.quadTo((x0 + x1) / 2f, (y(t0) + y(t1)) / 2f - 34f, x1, y(t1))
        }
        p.lineTo(1860f, 284f)
        p.close()
        return p
    }

    private fun drawCrown(c: Canvas) {
        val crown = crownPath()
        Kit.shadow(c, crown, 14f, 0f, 10f, 0x77000000)
        c.drawPath(crown, Kit.paint(BLUE))
        c.save()
        c.clipPath(crown)
        brush(c, RectF(60f, 0f, 1860f, 284f), BLUE, 41L)
        // three painted bands follow the outline
        c.drawPath(crown, Kit.stroke(RED, 46f))
        c.drawPath(crown, Kit.stroke(YELLOW, 24f))
        c.drawPath(crown, Kit.stroke(INK, 9f))
        c.restore()
        c.drawPath(crown, Kit.stroke(INK, 5f))
        sawtooth(c, 84f, 1836f, 260f, 30f, false, YELLOW)
        c.drawRect(60f, 260f, 1860f, 272f, Kit.paint(RED))

        lotus(c, 196f, 158f, 66f)
        lotus(c, 1724f, 158f, 66f)
        nazar(c, 330f, 190f, 21f)
        nazar(c, 1590f, 190f, 21f)

        val small = listOf(st.line1, st.line2).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ").uppercase()
        val big = st.line3.trim().uppercase()
        val room = 1120f
        if (big.isEmpty()) {
            if (small.isNotEmpty()) {
                val p = Kit.ink(titleFace, 100f, CREAM)
                val s = Kit.fit(p, small, 100f, room, 0.5f)
                painted(c, s, 960f, 188f, p.textSize, CREAM, RED, 3L)
            }
            return
        }
        var bigBase = 234f
        var bigSize = 172f
        var smallWidth = 0f
        if (small.isNotEmpty()) {
            val p = Kit.ink(titleFace, 46f, CREAM)
            val s = Kit.fit(p, small, 46f, room - 160f, 0.6f)
            smallWidth = p.measureText(s)
            painted(c, s, 960f, 96f, p.textSize, CREAM, RED, 5L)
            bigSize = 156f
        } else {
            bigBase = 218f
        }
        val bp = Kit.ink(titleFace, bigSize, st.big)
        val s = Kit.fit(bp, big, bigSize, room, 0.34f)
        var base = bigBase - (bigSize - bp.textSize) * 0.32f
        // tall scripts must stay between the small line and the painted teeth below
        val roof = if (small.isNotEmpty()) 108f else 44f
        val floor = 254f
        val tall = Kit.rise(bp, s) + Kit.drop(bp, s)
        if (tall > floor - roof) bp.textSize = bp.textSize * (floor - roof) / tall
        base = min(base, floor - Kit.drop(bp, s))
        val reach = max(smallWidth * 0.62f, bp.measureText(s)) / 2f
        vines(c, 960f - reach - 46f)
        painted(c, s, 956f, base, bp.textSize, st.big, RED, 9L)
    }

    /** Painted creepers between the evil-eye charms and the title, as far as there is room. */
    private fun vines(c: Canvas, leftEnd: Float) {
        val x0 = 372f
        if (leftEnd - x0 < 90f) return
        for (side in 0..1) {
            c.save()
            if (side == 1) c.scale(-1f, 1f, 960f, 0f)
            val stem = Path()
            var x = x0
            stem.moveTo(x, 190f)
            val step = 92f
            var up = true
            while (x + step <= leftEnd) {
                stem.quadTo(x + step / 2f, if (up) 150f else 230f, x + step, 190f)
                x += step
                up = !up
            }
            c.drawPath(stem, Kit.stroke(INK, 8f))
            c.drawPath(stem, Kit.stroke(GREEN, 4.6f))
            var lx = x0
            var k = 0
            up = true
            while (lx + step <= leftEnd) {
                val cx = lx + step / 2f
                val cy = if (up) 170f else 210f
                for (deg in floatArrayOf(if (up) -38f else 142f, if (up) 46f else 226f)) {
                    val leaf = petal(cx, cy, 30f, 10f, deg)
                    c.drawPath(leaf, Kit.paint(GREEN))
                    c.drawPath(leaf, Kit.stroke(INK, 1.6f))
                }
                val fy = if (up) 212f else 168f
                c.drawPath(Kit.star(cx, fy, 15f, 8f, 7, k * 20f), Kit.paint(if (k % 2 == 0) PINK else YELLOW))
                c.drawCircle(cx, fy, 5f, Kit.paint(CREAM))
                lx += step
                k++
                up = !up
            }
            c.restore()
        }
    }

    private fun drawTailgate(c: Canvas) {
        val gate = RectF(60f, 280f, 1860f, 906f)
        Kit.shadow(c, gate, 4f, 16f, 0f, 12f, 0x77000000)
        c.drawRect(gate, Kit.paint(body))
        brush(c, gate, body, 42L)
        // plank joints
        for (y in floatArrayOf(494f, 700f)) {
            c.drawLine(gate.left, y, gate.right, y, Kit.stroke(0x66000000, 3f))
            c.drawLine(gate.left, y + 3f, gate.right, y + 3f, Kit.stroke(0x33FFFFFF, 1.6f))
        }
        // steel straps with rivets
        for (x in floatArrayOf(60f, 1832f)) {
            val strap = Paint(Paint.ANTI_ALIAS_FLAG)
            strap.shader = LinearGradient(x, 0f, x + 28f, 0f, intArrayOf(0xFF6D7378.toInt(), 0xFFD9DDE0.toInt(), 0xFF7A8085.toInt()), null, Shader.TileMode.CLAMP)
            c.drawRect(x, 280f, x + 28f, 906f, strap)
            var y = 298f
            while (y < 900f) {
                c.drawCircle(x + 14f, y, 6f, Kit.paint(0xFF50565B.toInt()))
                c.drawCircle(x + 12.6f, y - 1.6f, 3f, Kit.paint(0xFFEFF1F2.toInt()))
                y += 46f
            }
        }
    }

    // ---------------------------------------------------------------- photo in its arch

    private fun archPath(x0: Float, x1: Float, spring: Float, apex: Float, bottom: Float): Path {
        val cx = (x0 + x1) / 2f
        val half = cx - x0
        val rise = spring - apex
        fun pt(t: Float): Pair<Float, Float> {
            // a pointed arch from the springing to the tip
            val u = 1f - t
            val x = u * u * u * x0 + 3f * u * u * t * x0 + 3f * u * t * t * (x0 + half * 0.34f) + t * t * t * cx
            val y = u * u * u * spring + 3f * u * u * t * (spring - rise * 0.78f) + 3f * u * t * t * (apex + rise * 0.26f) + t * t * t * apex
            return x to y
        }
        val lobes = 4
        val pts = (0..lobes).map { pt(it / lobes.toFloat()) }
        // the control point of each foil, pushed outwards from the opening (left half)
        val bulge = (0 until lobes).map { k ->
            val (ax, ay) = pts[k]
            val (bx, by) = pts[k + 1]
            val len = max(1f, kotlin.math.hypot(bx - ax, by - ay))
            ((ax + bx) / 2f + (by - ay) / len * len * 0.34f) to ((ay + by) / 2f - (bx - ax) / len * len * 0.34f)
        }
        val p = Path()
        p.moveTo(x0, bottom)
        p.lineTo(x0, spring)
        for (k in 0 until lobes) p.quadTo(bulge[k].first, bulge[k].second, pts[k + 1].first, pts[k + 1].second)
        // the right half is the mirror image
        for (k in lobes - 1 downTo 0) p.quadTo(2f * cx - bulge[k].first, bulge[k].second, 2f * cx - pts[k].first, pts[k].second)
        p.lineTo(x1, bottom)
        p.close()
        return p
    }

    private fun drawArchPanel(c: Canvas) {
        val r = ARCH_PANEL
        Kit.shadow(c, r, 6f, 8f, 4f, 8f, 0x66000000)
        c.drawRect(r, Kit.paint(RED))
        brush(c, r, RED, 43L)
        c.drawRect(r.left + 4f, r.top + 4f, r.right - 4f, r.bottom - 4f, Kit.stroke(YELLOW, 8f))
        c.drawRect(r.left + 14f, r.top + 14f, r.right - 14f, r.bottom - 14f, Kit.stroke(INK, 3f))

        val arch = archPath(150f, 644f, 540f, 334f, 868f)
        if (photo != null) {
            val box = RectF(150f, 334f, 644f, 868f)
            val pic = Kit.cover(photo, (box.width() * sc).toInt() + 1, (box.height() * sc).toInt() + 1, 0.5f, 0.25f)
            c.drawPath(arch, Kit.photoPaint(pic, box))
        } else {
            c.drawPath(arch, Kit.paint(BLUE))
            lotus(c, 397f, 560f, 130f)
        }
        c.drawPath(arch, Kit.stroke(INK, 24f))
        c.drawPath(arch, Kit.stroke(YELLOW, 16f))
        c.drawPath(arch, Kit.stroke(RED, 5f))
        c.drawPath(arch, Kit.stroke(INK, 1.4f))

        peacock(c, 188f, 396f, 1f)
        peacock(c, 606f, 396f, -1f)

        // marigolds swung from the tip of the arch
        for (side in intArrayOf(-1, 1)) {
            val sx = 397f
            val sy = 330f
            val ex = 397f + side * 262f
            val ey = 560f
            var k = 0
            var t = 0f
            while (t <= 1.001f) {
                val x = sx + (ex - sx) * t
                val y = sy + (ey - sy) * t + sin(PI.toFloat() * t) * 52f
                marigold(c, x, y, if (k % 4 == 3) 13f else 17f, k * 37f)
                t += 0.074f
                k++
            }
            marigold(c, ex, ey + 30f, 15f, 12f)
            tassel(c, ex, ey + 44f, GREEN)
        }
        marigold(c, 397f, 326f, 27f, 9f)
    }

    private fun tassel(c: Canvas, x: Float, y: Float, color: Int) {
        c.drawLine(x, y, x, y + 10f, Kit.stroke(INK, 2.4f))
        c.drawCircle(x, y + 13f, 6f, Kit.paint(YELLOW))
        val s = Kit.stroke(color, 2.2f)
        for (k in -4..4) c.drawLine(x + k * 0.9f, y + 17f, x + k * 3.2f, y + 38f - kotlin.math.abs(k) * 0.8f, s)
    }

    // ---------------------------------------------------------------- the song list

    private fun colX(i: Int): Float = LIST_PANEL.left + 24f + (i / perCol) * (colW + 20f)

    private fun rowY(i: Int): Float = listTop + (i % perCol) * rowPitch

    private fun drawListPanel(c: Canvas) {
        val r = LIST_PANEL
        Kit.shadow(c, r, 6f, 8f, 4f, 8f, 0x66000000)
        c.drawRect(r, Kit.paint(CREAM))
        brush(c, r, CREAM, 44L)
        c.drawRect(r.left + 3f, r.top + 3f, r.right - 3f, r.bottom - 3f, Kit.stroke(RED, 10f))
        c.drawRect(r.left + 14f, r.top + 14f, r.right - 14f, r.bottom - 14f, Kit.stroke(BLUE, 4f))
        dots(c, r.left + 3f, r.top + 3f, r.right - 3f, r.top + 3f, 18f, 2.4f, CREAM)
        dots(c, r.left + 3f, r.bottom - 3f, r.right - 3f, r.bottom - 3f, 18f, 2.4f, CREAM)
        dots(c, r.left + 3f, r.top + 3f, r.left + 3f, r.bottom - 3f, 18f, 2.4f, CREAM)
        dots(c, r.right - 3f, r.top + 3f, r.right - 3f, r.bottom - 3f, 18f, 2.4f, CREAM)

        if (cols == 2) {
            val x = LIST_PANEL.left + 24f + colW + 10f
            dots(c, x, r.top + 34f, x, r.bottom - 34f, 17f, 2.8f, GREEN)
        }
        for (i in 0 until n) drawRow(c, i, false)
    }

    private fun drawRow(c: Canvas, i: Int, playing: Boolean) {
        val x = colX(i)
        val cy = rowY(i) + rowPitch / 2f
        val badge = min(23f, rowPitch * 0.36f)
        val bx = x + 26f
        val nameX = bx + badge + 18f
        val right = x + colW - 14f

        val timeP = Kit.ink(listFace, min(27f, rowPitch * 0.44f), if (playing) CREAM else st.time, Paint.Align.RIGHT)
        val t = time(i)
        val timeW = timeP.measureText(t)
        val room = right - timeW - 16f - nameX

        if (playing) {
            c.drawPath(Kit.star(bx, cy, badge * 1.55f, badge * 1.12f, 14), Kit.paint(YELLOW))
            c.drawPath(Kit.star(bx, cy, badge * 1.55f, badge * 1.12f, 14), Kit.stroke(INK, 2f))
        }
        val tones = intArrayOf(RED, BLUE, GREEN, PINK)
        c.drawCircle(bx, cy, badge, Kit.paint(if (playing) RED else tones[i % 4]))
        c.drawCircle(bx, cy, badge, Kit.stroke(INK, 2.2f))
        c.drawCircle(bx, cy, badge - 4.5f, Kit.stroke(0x99FFFFFF.toInt(), 1.4f))
        val num = Kit.ink(listFace, badge * 1.08f, Color.WHITE, Paint.Align.CENTER)
        c.drawText("${i + 1}", bx, cy + Kit.capHeight(num) / 2f, num)

        val size = min(36f, rowPitch * 0.52f)
        val np = Kit.ink(listFace, size, if (playing) CREAM else st.name)
        val upper = name(i).uppercase(Locale.getDefault())
        np.textSize = size
        if (np.measureText(upper) <= room / 0.8f) {
            val s = Kit.fit(np, upper, size, room, 0.8f)
            c.drawText(s, nameX, cy + Kit.capHeight(np) / 2f, np)
        } else {
            val tb = Kit.block(np, upper, min(size * 0.8f, rowPitch * 0.4f), room, 2, 0.8f)
            np.textSize = tb.size
            val cap = Kit.capHeight(np)
            if (tb.lines.size == 1) c.drawText(tb.lines[0], nameX, cy + cap / 2f, np)
            else {
                c.drawText(tb.lines[0], nameX, cy - tb.size * 0.14f, np)
                c.drawText(tb.lines[1], nameX, cy - tb.size * 0.14f + tb.size * 1.02f, np)
            }
        }
        c.drawText(t, right, cy + Kit.capHeight(timeP) / 2f, timeP)
        if (!playing && (i % perCol) < perCol - 1 && i < n - 1) {
            dots(c, nameX, rowY(i) + rowPitch, right, rowY(i) + rowPitch, 13f, 1.7f, 0x55B5651D)
        }
    }

    // ---------------------------------------------------------------- "horn ok please"

    private fun drawHornStrip(c: Canvas) {
        val r = RectF(60f, 906f, 1860f, 978f)
        c.drawRect(r, Kit.paint(YELLOW))
        brush(c, r, YELLOW, 45L)
        c.drawRect(r.left, r.top, r.right, r.top + 7f, Kit.paint(RED))
        c.drawRect(r.left, r.bottom - 7f, r.right, r.bottom, Kit.paint(RED))
        val head = st.header.trim().uppercase()
        val words = head.split(' ').filter { it.isNotEmpty() }
        val base = r.centerY() + 17f
        if (words.size == 3 && words[1].length <= 3 && words[0].length <= 9 && words[2].length <= 9) {
            val p = Kit.ink(titleFace, 48f, st.head)
            painted(c, Kit.fit(p, words[0], 48f, 420f), 560f, base, p.textSize, st.head, INK, 61L)
            val p2 = Kit.ink(titleFace, 48f, st.head)
            painted(c, Kit.fit(p2, words[2], 48f, 420f), 1360f, base, p2.textSize, st.head, INK, 62L)
            c.drawCircle(960f, r.centerY() - 2f, 43f, Kit.paint(BLUE))
            c.drawCircle(960f, r.centerY() - 2f, 43f, Kit.stroke(INK, 4f))
            c.drawCircle(960f, r.centerY() - 2f, 35f, Kit.stroke(CREAM, 3f))
            val ok = Kit.ink(titleFace, 40f, CREAM, Paint.Align.CENTER)
            c.drawText(Kit.fit(ok, words[1], 40f, 60f), 960f, r.centerY() - 2f + Kit.capHeight(ok) / 2f, ok)
            for (x in floatArrayOf(250f, 790f, 1130f, 1670f)) lotus(c, x, r.centerY() - 4f, 28f)
        } else if (head.isNotEmpty()) {
            val p = Kit.ink(titleFace, 48f, st.head)
            val s = Kit.fit(p, head, 48f, 1300f, 0.5f)
            val half = p.measureText(s) / 2f
            painted(c, s, 960f, base, p.textSize, st.head, INK, 63L)
            lotus(c, max(130f, 960f - half - 70f), r.centerY() - 4f, 28f)
            lotus(c, min(1790f, 960f + half + 70f), r.centerY() - 4f, 28f)
        }
    }

    // ---------------------------------------------------------------- bumper

    private fun stripes(c: Canvas, r: RectF) {
        c.drawRect(r, Kit.paint(0xFFF4F4F0.toInt()))
        c.save()
        c.clipRect(r)
        val p = Kit.paint(RED)
        var x = r.left - 60f
        while (x < r.right + 60f) {
            val q = Path()
            q.moveTo(x, r.bottom)
            q.lineTo(x + 32f, r.bottom)
            q.lineTo(x + 32f + r.height(), r.top)
            q.lineTo(x + r.height(), r.top)
            q.close()
            c.drawPath(q, p)
            x += 64f
        }
        c.restore()
        c.drawRect(r, Kit.stroke(INK, 3f))
    }

    private fun lamp(c: Canvas, x: Float, y: Float, color: Int) {
        c.drawCircle(x, y, 27f, Kit.paint(0xFFB9BFC4.toInt()))
        val glass = Kit.paint(color)
        glass.shader = RadialGradient(x - 6f, y - 8f, 30f, intArrayOf(Kit.light(color, 0.55f), color, Kit.dark(color, 0.45f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, 21f, glass)
        for (k in -2..2) {
            c.drawLine(x - 18f, y + k * 7f, x + 18f, y + k * 7f, Kit.stroke(0x40000000, 1.4f))
            c.drawLine(x + k * 7f, y - 18f, x + k * 7f, y + 18f, Kit.stroke(0x40000000, 1.4f))
        }
    }

    private fun drawBumper(c: Canvas) {
        val bar = RectF(60f, 978f, 1860f, 1038f)
        val steel = Paint()
        steel.shader = LinearGradient(0f, bar.top, 0f, bar.bottom, intArrayOf(0xFF3A3A3C.toInt(), 0xFF111112.toInt(), 0xFF262628.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(bar, steel)
        stripes(c, RectF(76f, 988f, 420f, 1028f))
        stripes(c, RectF(1500f, 988f, 1844f, 1028f))
        lamp(c, 462f, 1008f, 0xFFD3222A.toInt())
        lamp(c, 522f, 1008f, 0xFFF29A18.toInt())
        lamp(c, 1398f, 1008f, 0xFFF29A18.toInt())
        lamp(c, 1458f, 1008f, 0xFFD3222A.toInt())

        val plate = RectF(830f, 986f, 1090f, 1030f)
        c.drawRoundRect(plate, 6f, 6f, Kit.paint(YELLOW))
        c.drawRoundRect(plate, 6f, 6f, Kit.stroke(INK, 3f))
        val mins = (totalMs + 30_000L) / 60_000L
        // the plate carries the initials of the big title line ("Arijit Singh" -> AS)
        val words = st.line3.uppercase(Locale.ROOT).split(' ').map { word -> word.filter { it in 'A'..'Z' } }.filter { it.isNotEmpty() }
        val tag = when {
            words.size >= 2 -> "${words[0][0]}${words[1][0]}"
            words.size == 1 -> words[0].take(2)
            else -> "HT"
        }
        val number = String.format(Locale.ROOT, "SV %02d %s %04d", n, tag, mins)
        val pp = Kit.ink(Kit.face("sans-serif-condensed", 700), 33f, INK, Paint.Align.CENTER)
        c.drawText(Kit.fit(pp, number, 33f, 240f), plate.centerX(), plate.centerY() + Kit.capHeight(pp) / 2f, pp)

        val bye = Kit.ink(titleFace, 27f, CREAM, Paint.Align.CENTER)
        c.drawText("BYE BYE", 690f, 1018f, bye)
        val phir = Kit.ink(Kit.face("sans-serif", 700), 27f, CREAM, Paint.Align.CENTER)
        c.drawText("फिर मिलेंगे", 1242f, 1017f, phir)

        // black tassels and beads hang under the bumper
        var x = 100f
        var k = 0
        val tones = intArrayOf(RED, YELLOW, GREEN, PINK, BLUE)
        while (x < 1840f) {
            if (x < 800f || x > 1120f) tassel(c, x, 1036f, tones[k % tones.size])
            x += 44f
            k++
        }
    }

    // ---------------------------------------------------------------- the song playing

    override fun now(c: Canvas, i: Int) {
        val x = colX(i)
        val top = rowY(i) + 3f
        val bottom = rowY(i) + rowPitch - 3f
        val mid = (top + bottom) / 2f
        val rib = Path()
        rib.moveTo(x - 8f, top)
        rib.lineTo(x + colW + 6f, top)
        rib.lineTo(x + colW - 10f, mid)
        rib.lineTo(x + colW + 6f, bottom)
        rib.lineTo(x - 8f, bottom)
        rib.lineTo(x + 6f, mid)
        rib.close()
        Kit.shadow(c, rib, 6f, 3f, 6f, 0x66000000)
        c.drawPath(rib, Kit.paint(st.icon))
        c.drawPath(rib, Kit.stroke(INK, 2.4f))
        c.drawLine(x + 2f, top + 5f, x + colW - 6f, top + 5f, Kit.stroke(YELLOW, 2.4f))
        c.drawLine(x + 2f, bottom - 5f, x + colW - 6f, bottom - 5f, Kit.stroke(YELLOW, 2.4f))
        drawRow(c, i, true)

        // the call-out under the photo
        val banner = Path()
        banner.moveTo(126f, 794f)
        banner.lineTo(668f, 794f)
        banner.lineTo(648f, 832f)
        banner.lineTo(668f, 870f)
        banner.lineTo(126f, 870f)
        banner.lineTo(146f, 832f)
        banner.close()
        Kit.shadow(c, banner, 8f, 4f, 8f, 0x77000000)
        c.drawPath(banner, Kit.paint(YELLOW))
        c.drawPath(banner, Kit.stroke(INK, 3.4f))
        c.drawLine(152f, 802f, 642f, 802f, Kit.stroke(RED, 3f))
        c.drawLine(152f, 862f, 642f, 862f, Kit.stroke(RED, 3f))
        val np = Kit.ink(titleFace, 39f, RED, Paint.Align.CENTER)
        val song = name(i)
        if (np.measureText(song) <= 440f / 0.72f) {
            val one = Kit.fit(np, song, 39f, 440f, 0.72f)
            c.drawText(one, 397f, 832f + Kit.capHeight(np) / 2f, np)
        } else {
            val tb = Kit.block(np, song, 27f, 440f, 2, 0.8f)
            np.textSize = tb.size
            if (tb.lines.size == 1) c.drawText(tb.lines[0], 397f, 832f + Kit.capHeight(np) / 2f, np)
            else {
                c.drawText(tb.lines[0], 397f, 828f, np)
                c.drawText(tb.lines[1], 397f, 828f + tb.size * 1.06f, np)
            }
        }
    }
}
