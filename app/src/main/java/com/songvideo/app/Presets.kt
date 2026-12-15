package com.songvideo.app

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

class PresetDef(
    val id: String,
    val name: String,
    val defaults: Style,
    val create: (SongInfo, Style, Analysis, Long, Int, Int, Boolean) -> Scene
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
    ) { info, st, an, dur, w, h, stereo -> DeckScene(info, st, an, dur, w, h, stereo) }
)
