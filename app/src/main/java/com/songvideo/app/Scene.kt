package com.songvideo.app

import android.graphics.*
import android.text.*

class LyricLine(val timeMs: Long, val text: String)

class SongInfo(val title: String, val artist: String, val cover: Bitmap?, val lyricsRaw: String)

object LyricParser {
    private val tag = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")

    fun parse(raw: String, durationMs: Long): List<LyricLine> {
        val timed = ArrayList<LyricLine>()
        for (line in raw.lines()) {
            val ms = tag.findAll(line).toList()
            if (ms.isEmpty()) continue
            val text = tag.replace(line, "").trim()
            for (m in ms) {
                val t = (m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong())
                timed.add(LyricLine(t, text))
            }
        }
        if (timed.isNotEmpty()) return timed.sortedBy { it.timeMs }
        val plain = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (plain.isEmpty()) return emptyList()
        val step = durationMs / plain.size
        return plain.mapIndexed { i, s -> LyricLine(i * step, s) }
    }
}

private fun squareCrop(src: Bitmap?): Bitmap {
    if (src == null) {
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF1A1A1A.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE; p.textSize = 300f; p.textAlign = Paint.Align.CENTER
        c.drawText("♪", 256f, 360f, p)
        return b
    }
    val s = minOf(src.width, src.height)
    var out = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s)
    if (s > 1024) out = Bitmap.createScaledBitmap(out, 1024, 1024, true)
    return out
}

class Scene(
    info: SongInfo,
    private val preset: Int,
    private val w: Int,
    private val h: Int,
    private val durationMs: Long
) {
    private val lyrics = LyricParser.parse(info.lyricsRaw, durationMs)
    private val title = info.title.ifBlank { "Untitled" }
    private val artist = info.artist
    private val cover = squareCrop(info.cover)
    private val blur = Bitmap.createScaledBitmap(cover, 12, 12, true)
    private val u = minOf(w, h) * 0.05f
    private val portrait = h > w * 1.1f
    private val landscape = w > h * 1.1f
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint()

    fun draw(c: Canvas, tMs: Long) {
        c.drawColor(Color.BLACK)
        val idx = lyrics.indexOfLast { it.timeMs <= tMs }
        when (preset) {
            1 -> { drawBlurBg(c); card(c, idx, tMs, true) }
            2 -> minimal(c, idx, tMs)
            else -> card(c, idx, tMs, false)
        }
        progress(c, tMs)
    }

    private fun drawBlurBg(c: Canvas) {
        c.drawBitmap(blur, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), bmpPaint)
        c.drawColor(Color.argb(150, 0, 0, 0))
    }

    private fun card(c: Canvas, idx: Int, t: Long, rounded: Boolean) {
        val m = u * 1.6f
        val coverRect: RectF
        val textRect: RectF
        val align: Layout.Alignment
        if (landscape) {
            val s = h * 0.68f
            coverRect = RectF(m * 1.5f, (h - s) / 2, m * 1.5f + s, (h + s) / 2)
            textRect = RectF(coverRect.right + m * 1.5f, h * 0.12f, w - m * 1.5f, h * 0.88f)
            align = Layout.Alignment.ALIGN_NORMAL
        } else {
            val s = if (portrait) w * 0.74f else w * 0.5f
            val top = h * (if (portrait) 0.08f else 0.07f)
            coverRect = RectF((w - s) / 2, top, (w + s) / 2, top + s)
            textRect = RectF(m * 1.5f, coverRect.bottom + m, w - m * 1.5f, h * 0.92f)
            align = Layout.Alignment.ALIGN_CENTER
        }
        val pulse = 1f + 0.012f * Math.sin(t / 600.0).toFloat()
        c.save()
        c.scale(pulse, pulse, coverRect.centerX(), coverRect.centerY())
        if (rounded) {
            val path = Path()
            path.addRoundRect(coverRect, u * 1.2f, u * 1.2f, Path.Direction.CW)
            c.clipPath(path)
        }
        c.drawBitmap(cover, null, coverRect, bmpPaint)
        c.restore()

        val wd = textRect.width().toInt()
        var y = textRect.top
        lay(title, u * 1.15f, Color.WHITE, true, wd, align, 2)?.let { put(c, it, textRect.left, y); y += it.height + u * 0.15f }
        lay(artist, u * 0.8f, 0xFFAAAAAA.toInt(), false, wd, align, 1)?.let { put(c, it, textRect.left, y); y += it.height }
        y += u * 0.9f
        lyricBlock(c, RectF(textRect.left, y, textRect.right, textRect.bottom), align, idx, t, 1f)
    }

    private fun minimal(c: Canvas, idx: Int, t: Long) {
        val m = u * 1.6f
        val cs = u * 3.2f
        val coverRect = RectF(m, m, m + cs, m + cs)
        c.save()
        val path = Path()
        path.addRoundRect(coverRect, u * 0.4f, u * 0.4f, Path.Direction.CW)
        c.clipPath(path)
        c.drawBitmap(cover, null, coverRect, bmpPaint)
        c.restore()
        val x = m * 2 + cs
        val wd = (w - x - m).toInt()
        var y = m + cs * 0.12f
        lay(title, u * 1.0f, Color.WHITE, true, wd, Layout.Alignment.ALIGN_NORMAL, 1)?.let { put(c, it, x, y); y += it.height + u * 0.1f }
        lay(artist, u * 0.75f, 0xFFAAAAAA.toInt(), false, wd, Layout.Alignment.ALIGN_NORMAL, 1)?.let { put(c, it, x, y) }
        lyricBlock(c, RectF(m * 1.5f, m * 2 + cs, w - m * 1.5f, h * 0.92f), Layout.Alignment.ALIGN_CENTER, idx, t, 1.5f)
    }

    private fun lyricBlock(c: Canvas, r: RectF, align: Layout.Alignment, idx: Int, t: Long, scale: Float) {
        if (lyrics.isEmpty()) return
        val wd = r.width().toInt()
        val prev = if (idx > 0) lyrics[idx - 1].text else ""
        val cur = if (idx >= 0) lyrics[idx].text else ""
        val next = lyrics.getOrNull(idx + 1)?.text ?: ""
        val fade = if (idx >= 0) ((t - lyrics[idx].timeMs) / 300f).coerceIn(0f, 1f) else 1f
        val curColor = Color.argb((90 + 165 * fade).toInt(), 255, 255, 255)
        val ls = listOfNotNull(
            lay(prev, u * 0.9f * scale, 0x66FFFFFF, false, wd, align, 2),
            lay(cur, u * 1.35f * scale, curColor, true, wd, align, 3),
            lay(next, u * 0.9f * scale, 0x66FFFFFF, false, wd, align, 2)
        )
        if (ls.isEmpty()) return
        val gap = u * 0.5f
        val total = ls.sumOf { it.height.toDouble() }.toFloat() + gap * (ls.size - 1)
        var y = r.top + ((r.height() - total) / 2f).coerceAtLeast(0f)
        for (l in ls) { put(c, l, r.left, y); y += l.height + gap }
    }

    private fun progress(c: Canvas, t: Long) {
        val m = u * 1.6f
        val y = h - u * 1.0f
        val th = maxOf(4f, h * 0.006f)
        fill.color = 0x33FFFFFF
        c.drawRect(m, y, w - m, y + th, fill)
        fill.color = Color.WHITE
        val frac = (t.toFloat() / durationMs).coerceIn(0f, 1f)
        c.drawRect(m, y, m + (w - 2 * m) * frac, y + th, fill)
    }

    private fun lay(
        text: String, size: Float, color: Int, bold: Boolean,
        width: Int, align: Layout.Alignment, lines: Int
    ): StaticLayout? {
        if (text.isBlank() || width <= 0) return null
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
        p.textSize = size
        p.color = color
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width)
            .setAlignment(align)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun put(c: Canvas, l: StaticLayout, x: Float, y: Float) {
        c.save(); c.translate(x, y); l.draw(c); c.restore()
    }
}
