package com.songvideo.app

// Must stay above everything that uses it as a default value.
val ALL_ROLES = setOf("bg", "accent", "title", "artist", "lyricOn", "lyricOff")

data class Style(
    val bg: Int,
    val accent: Int,
    val title: Int,
    val artist: Int,
    val lyricOn: Int,
    val lyricOff: Int,
    val font: String = "cond",
    val fontPath: String = "",
    val fontName: String = ""
)

/**
 * roles        which colour rows the user sees for this preset (ids from ALL_ROLES)
 * usesFont     show the Font row
 * usesLyrics   show the "lyrics found / not found" line
 * needsAnalysis  false = skip the spectrum/VU measuring of the song (saves time)
 * width/height   video size (default 1920x1080, must be even numbers)
 */
class PresetDef(
    val id: String,
    val name: String,
    val defaults: Style,
    val roles: Set<String> = ALL_ROLES,
    val usesFont: Boolean = true,
    val usesLyrics: Boolean = true,
    val needsAnalysis: Boolean = true,
    val width: Int = 1920,
    val height: Int = 1080,
    val create: (SongInfo, Style, Analysis, Long, Int, Int, Boolean) -> Scene
)

private fun plain(bg: Int) = Style(
    bg = bg,
    accent = 0xFFFFFFFF.toInt(),
    title = 0xFFFFFFFF.toInt(),
    artist = 0xFFB0B0B0.toInt(),
    lyricOn = 0xFFFFFFFF.toInt(),
    lyricOff = 0xFF808080.toInt()
)

val PRESETS = listOf(
    PresetDef(
        "deck", "Deck",
        Style(
            bg = 0xFF0B0A09.toInt(),
            accent = 0xFFF0A546.toInt(),
            title = 0xFFF1E8D8.toInt(),
            artist = 0xFFB3A58F.toInt(),
            lyricOn = 0xFFF3ECDE.toInt(),
            lyricOff = 0xFF80766A.toInt()
        )
    ) { info, st, an, dur, w, h, stereo -> DeckScene(info, st, an, dur, w, h, stereo) },

    PresetDef(
        "blur", "Cover + blurred sides", plain(0xFF000000.toInt()),
        roles = emptySet(), usesFont = false, usesLyrics = false, needsAnalysis = false
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.BLUR_SIDES) },

    PresetDef(
        "square", "Square cover only (1:1)", plain(0xFF000000.toInt()),
        roles = emptySet(), usesFont = false, usesLyrics = false, needsAnalysis = false,
        width = 1080, height = 1080
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.FULL) },

    PresetDef(
        "solid", "Cover + solid colour sides", plain(0xFF101010.toInt()),
        roles = setOf("bg"), usesFont = false, usesLyrics = false, needsAnalysis = false
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.SOLID_SIDES) }
)
