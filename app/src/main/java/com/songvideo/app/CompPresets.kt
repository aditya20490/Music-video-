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

/** One song in the finished video: the name shown in the list, the moment it starts and how long it is (milliseconds). */
class CompSong(val title: String, val startMs: Long, val lengthMs: Long = 0L)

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
 * labels  what those rows are called for this design (rows without an entry keep the general name)
 * photoBg offer "Use the colour of my photo" for the background colour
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
    val labels: Map<String, String> = emptyMap(),
    val photoBg: Boolean = true,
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
    ) { photo, st, songs, w, h -> JukeboxScene(photo, st, songs, w, h) },

    CompPresetDef(
        "picturedisc", "Picture disc",
        CompStyle(
            bg = 0xFFB9C4CC.toInt(), bgFromPhoto = false,
            title = 0xFFF3EFE4.toInt(), big = 0xFFF3EFE4.toInt(), rule = 0xFFFFA45C.toInt(), head = 0xFFA9BCE0.toInt(),
            time = 0xFF9FB2D8.toInt(), name = 0xFFEEF2FA.toInt(), line = 0xFF1E3561.toInt(), icon = 0xFFFF7A1A.toInt(),
            line1 = "Evergreen", line2 = "hits of", line3 = "KK", header = "Long playing record",
            titleFont = "design", listFont = "design"
        ),
        roles = setOf("bg", "line", "title", "big", "head", "rule", "name", "time", "icon"),
        labels = mapOf(
            "bg" to "Turntable colour", "line" to "Sleeve card colour", "head" to "Small line colour",
            "rule" to "Side A and B colour", "icon" to "Marker colour", "header" to "Small line on the sleeve"
        )
    ) { photo, st, songs, w, h -> PictureDiscScene(photo, st, songs, w, h) },

    CompPresetDef(
        "departures", "Departures",
        CompStyle(
            bg = 0xFF1B5A55.toInt(), bgFromPhoto = false,
            title = 0xFF141414.toInt(), big = 0xFF141414.toInt(), rule = 0xFF9BA7B0.toInt(), head = 0xFFF4F6F7.toInt(),
            time = 0xFFF1F1EA.toInt(), name = 0xFFF1F1EA.toInt(), line = 0xFFF7C71D.toInt(), icon = 0xFFFFB21E.toInt(),
            line1 = "Evergreen", line2 = "hits of", line3 = "KK", header = "Departures",
            titleFont = "design", listFont = "design"
        ),
        roles = setOf("bg", "line", "title", "big", "head", "rule", "name", "time", "icon"),
        labels = mapOf(
            "bg" to "Tile wall colour", "line" to "Station board colour", "head" to "Header colour",
            "rule" to "Column headings", "name" to "Song letters", "time" to "Time letters", "icon" to "Now playing colour",
            "header" to "Board heading"
        )
    ) { photo, st, songs, w, h -> DeparturesScene(photo, st, songs, w, h) },

    CompPresetDef(
        "truckart", "Horn OK Please",
        CompStyle(
            bg = 0xFF35508F.toInt(), bgFromPhoto = false,
            title = 0xFFFFF3D2.toInt(), big = 0xFFFFC61A.toInt(), rule = 0xFFD32F2F.toInt(), head = 0xFFD32F2F.toInt(),
            time = 0xFFC0261F.toInt(), name = 0xFF1C1712.toInt(), line = 0xFF12806A.toInt(), icon = 0xFFD32F2F.toInt(),
            line1 = "Evergreen", line2 = "hits of", line3 = "KK", header = "Horn OK Please",
            titleFont = "design", listFont = "design"
        ),
        roles = setOf("bg", "line", "big", "title", "head", "name", "time", "icon"),
        labels = mapOf(
            "bg" to "Sky colour", "line" to "Truck paint colour", "big" to "Big title colour", "title" to "Small title colour",
            "head" to "Bottom lettering colour", "name" to "Song names", "icon" to "Now playing ribbon",
            "header" to "Lettering at the bottom"
        ),
        photoBg = false
    ) { photo, st, songs, w, h -> TruckArtScene(photo, st, songs, w, h) },

    CompPresetDef(
        "receipt", "The song shop",
        CompStyle(
            bg = 0xFF22493D.toInt(), bgFromPhoto = false,
            title = 0xFF1D1B19.toInt(), big = 0xFF1D1B19.toInt(), rule = 0xFF1E4DB7.toInt(), head = 0xFFFF9DB8.toInt(),
            time = 0xFF1D1B19.toInt(), name = 0xFF1D1B19.toInt(), line = 0xFFF4F2EC.toInt(), icon = 0xFFFFE75A.toInt(),
            line1 = "Evergreen", line2 = "hits of", line3 = "KK", header = "The song shop",
            titleFont = "design", listFont = "design"
        ),
        roles = setOf("bg", "line", "name", "icon", "rule", "head"),
        labels = mapOf(
            "bg" to "Counter colour", "line" to "Paper colour", "name" to "Printing colour", "icon" to "Highlighter colour",
            "rule" to "Pen colour", "head" to "Sticky note colour", "header" to "Shop name"
        )
    ) { photo, st, songs, w, h -> ReceiptScene(photo, st, songs, w, h) },

    CompPresetDef(
        "contactsheet", "Contact sheet",
        CompStyle(
            bg = 0xFFBE9262.toInt(), bgFromPhoto = false,
            title = 0xFF1D1B19.toInt(), big = 0xFF1D1B19.toInt(), rule = 0xFFD8271C.toInt(), head = 0xFFF2A83B.toInt(),
            time = 0xFF2B2722.toInt(), name = 0xFF2B2722.toInt(), line = 0xFFF5F3EE.toInt(), icon = 0xFFD8271C.toInt(),
            line1 = "Evergreen", line2 = "hits of", line3 = "KK", header = "The evening session",
            titleFont = "design", listFont = "design"
        ),
        roles = setOf("bg", "line", "title", "big", "head", "name", "time", "icon"),
        labels = mapOf(
            "bg" to "Desk colour", "line" to "Paper colour", "title" to "Small title ink", "big" to "Big title ink",
            "head" to "Film edge print", "name" to "Typed song names", "time" to "Typed times", "icon" to "Marker colour",
            "header" to "Printed on the film edge"
        )
    ) { photo, st, songs, w, h -> ContactSheetScene(photo, st, songs, w, h) }
)
