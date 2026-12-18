package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File

interface Scene {
    fun draw(c: Canvas, tMs: Long)

    /** True when every frame is identical. The renderer then draws and converts just once. */
    val isStatic: Boolean get() = false
}

class LyricLine(val timeMs: Long, val text: String)

data class SongInfo(
    val title: String,
    val artist: String,
    val cover: Bitmap?,
    val lyricsRaw: String,
    val durationMs: Long
)

object LyricParser {
    private val tag = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")
    private val word = Regex("""<\d+:\d+(?:\.\d+)?>""")

    fun parse(raw: String, durationMs: Long): List<LyricLine> {
        val timed = ArrayList<LyricLine>()
        for (line in raw.lines()) {
            val ms = tag.findAll(line).toList()
            if (ms.isEmpty()) continue
            val text = word.replace(tag.replace(line, ""), "").trim()
            for (m in ms) {
                val t = m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong()
                timed.add(LyricLine(t, text))
            }
        }
        if (timed.isNotEmpty()) return timed.sortedBy { it.timeMs }
        val plain = raw.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !(it.startsWith("[") && it.endsWith("]")) }
        if (plain.isEmpty()) return emptyList()
        val start = durationMs * 0.04
        val step = durationMs * 0.9 / plain.size
        return plain.mapIndexed { i, s -> LyricLine((start + i * step).toLong(), s) }
    }
}

/** Centre square of the cover, shrunk only if it is bigger than maxSide (Deck keeps the old 1080; cover presets ask for more). */
fun squareCrop(src: Bitmap?, maxSide: Int = 1080): Bitmap {
    if (src == null) {
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF1A1A1A.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        p.textSize = 300f
        p.textAlign = Paint.Align.CENTER
        c.drawText("♪", 256f, 360f, p)
        return b
    }
    val s = minOf(src.width, src.height)
    var out = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s)
    if (s > maxSide) out = Bitmap.createScaledBitmap(out, maxSide, maxSide, true)
    return out
}

class FontSet(val face: Typeface, val scaleX: Float)

fun fontFor(st: Style): FontSet {
    if (st.font == "custom" && st.fontPath.isNotEmpty()) {
        try {
            if (File(st.fontPath).exists()) return FontSet(Typeface.createFromFile(st.fontPath), 1f)
        } catch (_: Throwable) {
        }
    }
    return when (st.font) {
        "sans" -> FontSet(Typeface.create("sans-serif", Typeface.BOLD), 1f)
        "serif" -> FontSet(Typeface.create(Typeface.SERIF, Typeface.BOLD), 1f)
        "mono" -> FontSet(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 1f)
        "script" -> FontSet(Typeface.create("cursive", Typeface.BOLD), 1f)
        else -> FontSet(Typeface.create("sans-serif-condensed", Typeface.BOLD), 0.82f)
    }
}
