package com.songvideo.app

import android.graphics.Bitmap
import android.graphics.Canvas

// ------------------------------------------------------------------------------------------------
// Compilation maker: presets. This file is the compilation twin of Presets.kt and does NOT touch it.
// A compilation = one photo + up to 15 songs in a chosen order, joined into one video.
// ------------------------------------------------------------------------------------------------

/** Most songs one compilation can hold. */
const val COMP_MAX_SONGS = 15

/**
 * Everything the user can change in a compilation preset.
 * bgFromPhoto = true  -> the right-hand background colour is taken from the user's photo (bg is ignored).
 * Text fields (line1..line3, header) may be left empty: an empty line is simply not drawn.
 */
data class CompStyle(
    val bg: Int,
    val bgFromPhoto: Boolean,
    val title: Int,      // the two small title lines
    val big: Int,        // the big title line
    val rule: Int,       // the two lines above / below the title
    val head: Int,       // header text (for example "AUDIO JUKEBOX")
    val time: Int,       // timestamps
    val name: Int,       // song names
    val line: Int,       // thin lines between the songs
    val icon: Int,       // speaker icon and header icon
    val line1: String,
    val line2: String,
    val line3: String,
    val header: String,
    val titleFont: String = "serif",
    val titleFontPath: String = "",
    val titleFontName: String = "",
    val listFont: String = "roboto",
    val listFontPath: String = "",
    val listFontName: String = ""
)

/** One song in the finished video: the name shown in the list and the moment it starts (milliseconds). */
class CompSong(val title: String, val startMs: Long)

/**
 * A compilation picture. The video changes only when the next song starts (the speaker icon jumps to the
 * next row), so the renderer asks for ONE picture per song and repeats it, exactly like the still
 * cover presets do. Because of that [draw] is called only a handful of times (once per song).
 */
interface CompScene {
    val songCount: Int

    /** Paints the WHOLE canvas: the picture that is shown while song [index] (0 = first) is playing. */
    fun draw(c: Canvas, index: Int)
}

/**
 * roles   which colour rows the user sees (ids: bg, title, big, rule, head, time, name, line, icon)
 * width/height  video size (16:9, even numbers). The renderer steps down by itself if the phone's chip says no.
 * fps     frames per second (30). Lower fps are tried automatically if the chip cannot do it.
 * create  (photo, style, songs, width, height) -> the picture. Must never use anything but its arguments.
 */
class CompPresetDef(
    val id: String,
    val name: String,
    val defaults: CompStyle,
    val roles: Set<String>,
    val width: Int = 3840,
    val height: Int = 2160,
    val fps: Int = 30,
    val create: (Bitmap?, CompStyle, List<CompSong>, Int, Int) -> CompScene
)

val COMP_PRESETS = listOf(
    CompPresetDef(
        "jukebox", "Audio jukebox",
        CompStyle(
            bg = 0xFF000000.toInt(),
            bgFromPhoto = false,
            title = 0xFFE0E0E0.toInt(),
            big = 0xFF8AAFBF.toInt(),
            rule = 0xFFF0F0F0.toInt(),
            head = 0xFFA8C4D0.toInt(),
            time = 0xFF93A0AA.toInt(),
            name = 0xFFD3CEBC.toInt(),
            line = 0xFF909090.toInt(),
            icon = 0xFFE6E6E6.toInt(),
            line1 = "EVERGREEN",
            line2 = "HITS OF",
            line3 = "KK",
            header = "AUDIO JUKEBOX"
        ),
        roles = setOf("bg", "title", "big", "rule", "head", "time", "name", "line", "icon")
    ) { photo, st, songs, w, h -> JukeboxScene(photo, st, songs, w, h) }
)
