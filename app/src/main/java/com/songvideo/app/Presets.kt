package com.songvideo.app

data class Ratio(val label: String, val w: Int, val h: Int)

val RATIOS = listOf(
    Ratio("1:1", 1080, 1080),
    Ratio("16:9", 1280, 720),
    Ratio("9:16", 720, 1280)
)

val PRESETS = listOf("Classic", "Glow", "Minimal")
