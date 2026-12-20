package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The "colour recognizer". Looks at the cover art, finds its main colour (the most vivid hue, ignoring black, white and grey)
 * and builds a matching set of colours for a preset: dark background, accent (glow, particles, light), title, artist, waveform.
 * The relations (how bright / how colourful each role is) are copied from the reference video of the Neon preset, whose
 * hue was blue. Greyscale covers get a neutral grey-white palette.
 *
 * Only the colour fields of [base] are replaced; font and everything else stay as they are.
 * Cheap: it reads a 96 x 96 grid of pixels with getPixel, so a 3000 x 3000 cover is no problem.
 */
fun coverPalette(cover: Bitmap?, base: Style): Style {
    fun hsv(h: Float, s: Float, v: Float) = Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))

    val neutral = base.copy(
        bg = hsv(0f, 0f, 0.012f),
        accent = hsv(0f, 0f, 0.78f),
        title = hsv(0f, 0f, 0.98f),
        artist = hsv(0f, 0f, 0.66f),
        wave = hsv(0f, 0f, 0.93f)
    )
    if (cover == null || cover.width < 2 || cover.height < 2) return neutral

    val n = 96
    val bins = 36
    val hist = FloatArray(bins)
    val hh = FloatArray(n * n)
    val ss = FloatArray(n * n)
    val ww = FloatArray(n * n)
    val px = FloatArray(3)
    var colourful = 0
    for (j in 0 until n) {
        for (i in 0 until n) {
            val x = ((i + 0.5f) * cover.width / n).toInt().coerceIn(0, cover.width - 1)
            val y = ((j + 0.5f) * cover.height / n).toInt().coerceIn(0, cover.height - 1)
            Color.colorToHSV(cover.getPixel(x, y), px)
            val k = j * n + i
            hh[k] = px[0]; ss[k] = px[1]
            if (px[1] > 0.15f && px[2] > 0.15f) {
                colourful++
                val w = px[1] * (0.3f + px[2])
                ww[k] = w
                hist[(px[0] / 10f).toInt().coerceIn(0, bins - 1)] += w
            }
        }
    }
    if (colourful < n * n * 0.04f) return neutral

    // best hue region: a bin plus its two neighbours
    var best = 0
    var bestV = -1f
    for (b in 0 until bins) {
        val v = hist[b] + 0.5f * hist[(b + 1) % bins] + 0.5f * hist[(b + bins - 1) % bins]
        if (v > bestV) { bestV = v; best = b }
    }
    val centre = best * 10f + 5f
    var sx = 0f; var sy = 0f; var sw = 0f; var sSat = 0f
    for (k in 0 until n * n) {
        if (ww[k] <= 0f) continue
        var d = abs(hh[k] - centre)
        if (d > 180f) d = 360f - d
        if (d > 25f) continue
        val a = Math.toRadians(hh[k].toDouble())
        sx += (cos(a) * ww[k]).toFloat()
        sy += (sin(a) * ww[k]).toFloat()
        sSat += ss[k] * ww[k]
        sw += ww[k]
    }
    if (sw <= 0f) return neutral
    var hue = Math.toDegrees(Math.atan2(sy.toDouble(), sx.toDouble())).toFloat()
    if (hue < 0f) hue += 360f
    val sat = (sSat / sw).coerceIn(0.45f, 0.85f)

    return base.copy(
        bg = hsv(hue, 0.8f, 0.02f),
        accent = hsv(hue, sat, 0.85f),
        title = hsv(hue, 0.22f, 1f),
        artist = hsv(hue, 0.43f, 0.68f),
        wave = hsv(hue + 8f, 0.32f, 0.93f)
    )
}
