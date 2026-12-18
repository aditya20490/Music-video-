package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.util.Random
import kotlin.math.max
import kotlin.math.min

enum class CoverMode { BLUR_SIDES, SOLID_SIDES, FULL }

/**
 * Cover-art-only presets. Nothing moves, so the whole frame is built once in init
 * and the renderer reuses it for every frame of the video.
 */
class CoverScene(
    info: SongInfo,
    st: Style,
    private val w: Int,
    private val h: Int,
    mode: CoverMode
) : Scene {

    private companion object {
        const val COVER_FRAC = 900f / 1080f // cover height as a share of the frame height
        const val BLUR_W = 240              // blur is done on a tiny copy, then stretched up
        const val BLUR_R = 8
        const val BLUR_PASSES = 3
        const val DIM = 100                 // 0..255, how much the blurred background is darkened
    }

    private val frame: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    init {
        val cover = squareCrop(info.cover, min(w, h)) // as sharp as the frame can show (up to 2160)
        val c = Canvas(frame)
        when (mode) {
            CoverMode.FULL -> {
                c.drawColor(Color.BLACK)
                val s = min(w, h).toFloat()
                c.drawBitmap(cover, null, RectF((w - s) / 2f, (h - s) / 2f, (w + s) / 2f, (h + s) / 2f), smooth)
            }
            CoverMode.BLUR_SIDES -> {
                drawBlurred(c, cover)
                dither()
                placeCover(c, cover)
            }
            CoverMode.SOLID_SIDES -> {
                c.drawColor(st.bg)
                placeCover(c, cover)
            }
        }
    }

    override val isStatic: Boolean get() = true

    override fun draw(c: Canvas, tMs: Long) {
        c.drawBitmap(frame, 0f, 0f, null)
    }

    private fun placeCover(c: Canvas, cover: Bitmap) {
        val s = h * COVER_FRAC
        val r = RectF((w - s) / 2f, (h - s) / 2f, (w + s) / 2f, (h + s) / 2f)
        val unit = h / 1080f
        val sh = Paint(Paint.ANTI_ALIAS_FLAG)
        sh.color = Color.argb(13, 0, 0, 0)
        for (k in 1..16) {
            val g = k * 3.2f * unit
            val dy = 10f * unit
            c.drawRoundRect(r.left - g, r.top - g + dy, r.right + g, r.bottom + g + dy, g, g, sh)
        }
        c.drawBitmap(cover, null, r, smooth)
    }

    /** The cover, zoomed to fill the whole frame, heavily blurred and darkened. */
    private fun drawBlurred(c: Canvas, cover: Bitmap) {
        val s = cover.width
        val scale = max(w, h).toFloat() / s
        val srcW = min(s, max(2, Math.round(w / scale)))
        val srcH = min(s, max(2, Math.round(h / scale)))
        val crop = Bitmap.createBitmap(cover, (s - srcW) / 2, (s - srcH) / 2, srcW, srcH)

        val sw = BLUR_W
        val sh = max(2, Math.round(BLUR_W * h / w.toFloat()))
        var cur = crop
        while (cur.width / 2 >= sw && cur.height / 2 >= sh) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        val small = Bitmap.createScaledBitmap(cur, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)

        val tmp = IntArray(px.size)
        repeat(BLUR_PASSES) {
            for (y in 0 until sh) blurLine(px, tmp, y * sw, 1, sw, BLUR_R)
            for (x in 0 until sw) blurLine(tmp, px, x, sw, sh, BLUR_R)
        }
        val blurred = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        blurred.setPixels(px, 0, sw, 0, 0, sw, sh)
        c.drawBitmap(blurred, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), smooth)
        c.drawColor(Color.argb(DIM, 0, 0, 0))
    }

    /** Box blur of one row or column (running sum, edges repeat). */
    private fun blurLine(src: IntArray, dst: IntArray, off: Int, step: Int, n: Int, r: Int) {
        val d = 2 * r + 1
        var sr = 0
        var sg = 0
        var sb = 0
        for (k in -r..r) {
            val p = src[off + step * k.coerceIn(0, n - 1)]
            sr += (p shr 16) and 255
            sg += (p shr 8) and 255
            sb += p and 255
        }
        for (i in 0 until n) {
            dst[off + step * i] = (0xFF shl 24) or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
            val add = src[off + step * (i + r + 1).coerceAtMost(n - 1)]
            val rem = src[off + step * (i - r).coerceAtLeast(0)]
            sr += ((add shr 16) and 255) - ((rem shr 16) and 255)
            sg += ((add shr 8) and 255) - ((rem shr 8) and 255)
            sb += (add and 255) - (rem and 255)
        }
    }

    /** +-1 level noise so the video encoder does not show banding in the smooth blur. */
    private fun dither() {
        val px = IntArray(w * h)
        frame.getPixels(px, 0, w, 0, 0, w, h)
        val rnd = Random(7)
        for (i in px.indices) {
            val n = rnd.nextInt(3) - 1
            val p = px[i]
            val r = (((p shr 16) and 255) + n).coerceIn(0, 255)
            val g = (((p shr 8) and 255) + n).coerceIn(0, 255)
            val b = ((p and 255) + n).coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        frame.setPixels(px, 0, w, 0, 0, w, h)
    }
}
