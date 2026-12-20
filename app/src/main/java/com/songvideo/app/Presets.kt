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
    val fontName: String = "",
    val wave: Int = 0xFFA2A8EE.toInt(),   // waveform line (only presets that list "wave" in roles use it)
    val autoColors: Boolean = false       // true = colours come from the cover art (CoverPalette.kt), the colour rows are hidden
)

/**
 * roles        which colour rows the user sees for this preset (ids from ALL_ROLES)
 * usesFont     show the Font row
 * usesLyrics   show the "lyrics found / not found" line
 * needsAnalysis  false = skip the spectrum/VU measuring of the song (saves time)
 * width/height   video size (default 1920x1080, must be even numbers)
 * fps          frames per second (default 30). Still-picture presets use 60: it costs nothing, because the
 *              renderer encodes only a short piece and copies it. If the phone's chip cannot do the requested
 *              size / fps, the renderer steps down by itself (same fps at half size, then 30 fps).
 */
class PresetDef(
    val id: String,
    val name: String,
    val defaults: Style,
    val roles: Set<String> = ALL_ROLES,
    val usesFont: Boolean = true,
    val usesLyrics: Boolean = true,
    val needsAnalysis: Boolean = true,
    val autoColorOption: Boolean = false, // show the "Match colours to cover art" switch (the preset must honour Style.autoColors)
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 30,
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
        roles = emptySet(), usesFont = false, usesLyrics = false, needsAnalysis = false,
        width = 3840, height = 2160, fps = 60
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.BLUR_SIDES) },

    PresetDef(
        "square", "Square cover only (1:1)", plain(0xFF000000.toInt()),
        roles = emptySet(), usesFont = false, usesLyrics = false, needsAnalysis = false,
        width = 2160, height = 2160, fps = 60
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.FULL) },

    PresetDef(
        "solid", "Cover + solid colour sides", plain(0xFF101010.toInt()),
        roles = setOf("bg"), usesFont = false, usesLyrics = false, needsAnalysis = false,
        width = 3840, height = 2160, fps = 60
    ) { info, st, _, _, w, h, _ -> CoverScene(info, st, w, h, CoverMode.SOLID_SIDES) },

    PresetDef(
        "neon", "Neon glow",
        Style(
            bg = 0xFF010105.toInt(),
            accent = 0xFF4661D0.toInt(),
            title = 0xFFC4D8FE.toInt(),
            artist = 0xFF6373AD.toInt(),
            lyricOn = 0xFFFFFFFF.toInt(),   // not used by this preset
            lyricOff = 0xFF808080.toInt(),  // not used by this preset
            font = "sans",
            wave = 0xFFA2A8EE.toInt(),
            autoColors = true
        ),
        roles = setOf("bg", "accent", "title", "artist", "wave"),
        usesLyrics = false,
        autoColorOption = true
    ) { info, st, an, dur, w, h, stereo -> NeonScene(info, st, an, dur, w, h, stereo) }
)
