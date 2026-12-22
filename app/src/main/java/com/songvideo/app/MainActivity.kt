package com.songvideo.app

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    private class ColorField(
        val id: String,
        val label: String,
        val read: (Style) -> Int,
        val write: (Style, Int) -> Style
    )

    private val fields = listOf(
        ColorField("bg", "Background", { it.bg }, { s, c -> s.copy(bg = c) }),
        ColorField("accent", "Accent: spectrum, glow, lines", { it.accent }, { s, c -> s.copy(accent = c) }),
        ColorField("title", "Song title", { it.title }, { s, c -> s.copy(title = c) }),
        ColorField("artist", "Artist name", { it.artist }, { s, c -> s.copy(artist = c) }),
        ColorField("wave", "Waveform line", { it.wave }, { s, c -> s.copy(wave = c) }),
        ColorField("lyricOn", "Lyrics: current line", { it.lyricOn }, { s, c -> s.copy(lyricOn = c) }),
        ColorField("lyricOff", "Lyrics: other lines", { it.lyricOff }, { s, c -> s.copy(lyricOff = c) })
    )

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private val grey = 0xFF8A8A8A.toInt()
    private val card = 0xFF0F0F0F.toInt()

    private var audioUri: Uri? = null
    private var info: SongInfo? = null
    private var presetIdx = 0
    private var style: Style = PRESETS[0].defaults
    private var rendering = false
    private var onEdit = false
    private var previewGen = 0
    private var savedUri: Uri? = null
    private var useOriginal = false   // square preset: false = 2160x2160, true = the cover's original size (up to 3000)
    private val COVER_KEEP = 3000

    private var preview: ImageView? = null
    private var bar: ProgressBar? = null
    private var status: TextView? = null
    private var btnCreate: Button? = null
    private var btnOpen: Button? = null
    private var dock: Ui.RenderDock? = null
    private val ui by lazy { Ui(this) }
    private val colorRows = HashMap<String, Ui.RowView>()
    private var fontValue: TextView? = null
    private var lyricsNote: TextView? = null
    private val swatchUpdaters = ArrayList<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        showHome()
    }

    // ------------------------------------------------------------------ small helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(w: Int, h: Int, top: Int = 0) = LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun tv(t: String, sp: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = sp.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(t: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 16f
        setTextColor(if (filled) Color.BLACK else Color.WHITE)
        background = rounded(if (filled) Color.WHITE else 0xFF161616.toInt(), 14)
        stateListAnimator = null
        minHeight = dp(52)
        setOnClickListener { onClick() }
        layoutParams = lp(MATCH, WRAP, 12)
    }

    private fun section(t: String) = tv(t, 12, grey, true).apply {
        letterSpacing = 0.12f
        layoutParams = lp(MATCH, WRAP, 22)
    }

    private fun swatchDrawable(c: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(dp(2), 0x66FFFFFF)
    }

    private fun nameOf(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx) ?: "file"
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun fontLabel(st: Style) = when (st.font) {
        "sans" -> "Sans"
        "serif" -> "Serif"
        "mono" -> "Mono"
        "script" -> "Script"
        "custom" -> st.fontName.ifBlank { "My font" }
        else -> "Condensed"
    }

    // ------------------------------------------------------------------ screens

    private fun showHome() {
        onEdit = false
        dock = null
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(32), dp(22), dp(22))
        }
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))

        // brand
        col.addView(FrameLayout(this).apply {
            background = ui.brandGradient(20)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            addView(ui.icon(Ic.NOTE, Color.WHITE, 32), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        })
        col.addView(ui.text("Song Video", 34f, UiColors.T1, 2).apply { layoutParams = ui.lp(MATCH, WRAP, 20) })
        col.addView(ui.text("Turn any song into a video.", 16f, UiColors.T2).apply { layoutParams = ui.lp(MATCH, WRAP, 6) })

        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))

        col.addView(homeCard(
            Ic.NOTE, UiColors.ACC1, "Song video",
            "Pick a song. Its title, artist, cover and lyrics are read from the file and turned into a video.",
            "Original audio kept exactly as it is"
        ) { pickSong() })
        col.addView(homeCard(
            Ic.LIST, UiColors.ACC2, "Compilation video",
            "One photo and up to $COMP_MAX_SONGS songs in a single video, with a song list.",
            null
        ) { startActivity(Intent(this, CompilationActivity::class.java)) })

        col.addView(ui.text("Finished videos are saved in your Gallery.", 12.5f, UiColors.T3).apply {
            gravity = Gravity.CENTER
            layoutParams = ui.lp(MATCH, WRAP, 22)
        })
        setContentView(scroll)
        ui.fadeIn(scroll)
    }

    private fun homeCard(kind: Int, tint: Int, title: String, desc: String, badge: String?, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.ripple(ui.fill(UiColors.SURFACE, 22, UiColors.LINE), 22)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = ui.lp(MATCH, WRAP, 12)
            setOnClickListener { onClick() }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.tile(kind, tint, 48))
        head.addView(ui.text(title, 20f, UiColors.T1, 2).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(14) }
        })
        head.addView(ui.icon(Ic.CHEVRON, UiColors.T3, 18))
        card.addView(head)
        card.addView(ui.text(desc, 14.5f, UiColors.T2).apply {
            setLineSpacing(0f, 1.2f)
            layoutParams = ui.lp(MATCH, WRAP, 12)
        })
        if (badge != null) {
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ui.lp(MATCH, WRAP, 12)
            }
            b.addView(ui.icon(Ic.CHECK, UiColors.OK, 14))
            b.addView(ui.text(badge, 12.5f, UiColors.OK, 1).apply { setPadding(dp(6), 0, 0, 0) })
            card.addView(b)
        }
        return card
    }

    private fun backFromEdit() {
        if (rendering) {
            Toast.makeText(this, "Still rendering. It keeps going in the background", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        } else {
            showHome()
        }
    }

    private fun showEdit() {
        val inf = info ?: return
        onEdit = true
        swatchUpdaters.clear()
        colorRows.clear()
        fontValue = null
        lyricsNote = null
        val preset = PRESETS[presetIdx]

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
        }
        root.addView(ui.appBar("Song video") { backFromEdit() })

        // preview stays in view while the settings below scroll
        val screenH = resources.displayMetrics.heightPixels
        val pw = resources.displayMetrics.widthPixels - dp(32)
        val ph = minOf(pw * preset.height / preset.width, (screenH * 0.30f).toInt())
        val pvFrame = FrameLayout(this).apply {
            background = ui.fill(0xFF050507.toInt(), 16, UiColors.LINE)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(MATCH, ph).apply { setMargins(dp(16), dp(2), dp(16), dp(10)) }
        }
        val pv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        pvFrame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        preview = pv
        root.addView(pvFrame)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        scroll.addView(col)
        root.addView(scroll)

        col.addView(songCard(inf))

        // style (preset) chips
        col.addView(ui.sectionLabel("STYLE"))
        col.addView(ui.chipsRow(PRESETS.mapIndexed { i, p ->
            ui.chip(p.name, i == presetIdx) {
                if (!rendering && i != presetIdx) {
                    presetIdx = i
                    style = PRESETS[i].defaults
                    showEdit()
                }
            }
        }))

        if (preset.usesLyrics) {
            val ln = ui.text("", 13.5f, UiColors.T2).apply {
                setLineSpacing(0f, 1.15f)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = ui.ripple(ui.fill(UiColors.SURFACE, 14, UiColors.LINE), 14)
                layoutParams = ui.lp(MATCH, WRAP, 12)
            }
            ln.setOnClickListener { if (!rendering && info?.lyricsRaw.isNullOrBlank()) pickLyrics() }
            lyricsNote = ln
            col.addView(ln)
            updateLyricsNote()
        }

        if (preset.id == "square") {
            col.addView(ui.sectionLabel("VIDEO SIZE"))
            val g = ui.group()
            val rv = ui.row(Ic.FRAME, 0xFF2DD4BF.toInt(), "Size", sizeText(), null)
            rv.root.background = ui.ripple(null)
            rv.root.setOnClickListener { if (!rendering) pickSize { rv.value?.text = sizeText() } }
            rv.root.addView(ui.icon(Ic.CHEVRON, UiColors.T3, 16))
            g.add(rv.root)
            col.addView(g.card)
        }

        val autoOpt = preset.autoColorOption
        val shown = if (autoOpt && style.autoColors) emptyList() else fields.filter { it.id in preset.roles }
        if (autoOpt || shown.isNotEmpty()) {
            col.addView(ui.sectionLabel("COLORS"))
            val g = ui.group()
            if (autoOpt) g.add(autoRow())
            for (f in shown) g.add(colorRow(f))
            col.addView(g.card)
        }

        if (preset.usesFont) {
            col.addView(ui.sectionLabel("FONT"))
            val g = ui.group()
            g.add(fontRow())
            col.addView(g.card)
        }

        if (shown.isNotEmpty() || preset.usesFont || autoOpt) {
            col.addView(ui.linkButton("Reset to defaults") {
                if (!rendering) {
                    style = PRESETS[presetIdx].defaults
                    if (PRESETS[presetIdx].autoColorOption) showEdit() else applyStyleToViews()
                }
            })
        }

        // fixed bottom bar
        val dk = ui.renderDock("Create video", { create() }, { openVideo() })
        dock = dk
        bar = dk.bar
        status = dk.status
        btnCreate = dk.create
        btnOpen = dk.open
        root.addView(dk.root)

        setContentView(root)
        ui.fadeIn(root)
        refreshPreview()
    }

    private fun songCard(inf: SongInfo): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.ripple(ui.fill(UiColors.SURFACE, 18, UiColors.LINE), 18)
            setPadding(dp(12), dp(12), dp(14), dp(12))
            layoutParams = ui.lp(MATCH, WRAP, 4)
            setOnClickListener { if (!rendering) pickSong() }
        }
        val cv = inf.cover
        val art: View = if (cv != null) {
            val k = 160f / minOf(cv.width, cv.height)
            val thumb = Bitmap.createScaledBitmap(cv, maxOf(1, (cv.width * k).toInt()), maxOf(1, (cv.height * k).toInt()), true)
            ImageView(this).apply {
                setImageBitmap(thumb)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = ui.fill(UiColors.SURFACE2, 12)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            }
        } else {
            ui.tile(Ic.NOTE, UiColors.ACC1, 64)
        }
        r.addView(art)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(14); rightMargin = dp(10) }
        }
        col.addView(ui.text(inf.title, 17f, UiColors.T1, 2).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = listOfNotNull(
            inf.artist.takeIf { it.isNotBlank() },
            inf.durationMs.takeIf { it > 0 }?.let { ui.fmtMs(it) }
        ).joinToString("  \u00B7  ")
        if (sub.isNotEmpty()) col.addView(ui.text(sub, 14f, UiColors.T2).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        r.addView(col)
        r.addView(ui.text("Change", 13.5f, UiColors.T1, 1).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = ui.fill(UiColors.SURFACE2, 16)
        })
        return r
    }

    // ------------------------------------------------------------------ setting rows

    private fun colorRow(f: ColorField): View {
        val rv = ui.colorRow(f.label, f.read(style)) {
            if (!rendering) {
                pickColor(f.label, f.read(style)) { c ->
                    style = f.write(style, c)
                    ui.setRowColor(rowOf(f.id) ?: return@pickColor, c)
                    refreshPreview()
                }
            }
        }
        colorRows[f.id] = rv
        swatchUpdaters.add { ui.setRowColor(rv, f.read(style)) }
        return rv.root
    }

    private fun rowOf(id: String): Ui.RowView? = colorRows[id]

    /** "Match colours to cover art": On = colours come from the cover (colour rows hidden). Off = pick them by hand,
     *  starting from the colours the cover gave. */
    private fun autoRow(): View {
        var busy = false
        return ui.switchRow(
            Ic.SPARKLE, 0xFFFF7AB6.toInt(), "Match cover art colours",
            "Colours follow the cover automatically", style.autoColors
        ) { _ ->
            if (rendering || busy) return@switchRow
            busy = true
            style = if (style.autoColors) coverPalette(info?.cover, style).copy(autoColors = false)
            else style.copy(autoColors = true)
            window.decorView.postDelayed({ showEdit() }, 150)
        }
    }

    private fun fontRow(): View {
        val rv = ui.row(Ic.FONT, 0xFFF5B342.toInt(), "Font", fontLabel(style)) { if (!rendering) pickFont() }
        fontValue = rv.value
        return rv.root
    }

    // ---- square preset: 2160x2160, or the cover's original size (only when the cover really has more pixels)
    private fun originalSide(): Int {
        val c = info?.cover ?: return 0
        return minOf(minOf(c.width, c.height), 3000) and 1.inv()
    }

    private fun originalAvailable() = originalSide() > 2160

    /** 0 = the preset's own size (2160x2160). */
    private fun chosenSide(): Int = if (useOriginal && originalAvailable()) originalSide() else 0

    private fun sizeText(): String {
        val s = chosenSide()
        return if (s > 0) "$s x $s (original cover)" else "2160 x 2160"
    }

    private fun pickSize(onDone: () -> Unit) {
        val sh = ui.sheet("Video size")
        sh.body.addView(ui.option("2160 x 2160", "Sharp square, works on every phone", !(useOriginal && originalAvailable())) {
            sh.dismiss()
            useOriginal = false
            onDone()
        })
        if (originalAvailable()) {
            val s = originalSide()
            sh.body.addView(ui.option("Original cover: $s x $s", "Biggest and sharpest", useOriginal) {
                sh.dismiss()
                useOriginal = true
                onDone()
            })
            sh.body.addView(ui.sheetNote("If the phone's H.264 chip is too small, it uses H.265 (needs a newer player). Some phones make it at a lower fps because of the chip. For a still picture it looks the same."))
        } else {
            val c = info?.cover
            val t = if (c == null) "This song has no cover picture."
            else "Original size is not available: this cover is only ${c.width} x ${c.height}, no bigger than 2160."
            sh.body.addView(ui.sheetNote(t))
        }
        sh.show()
    }

    private fun applyStyleToViews() {
        for (u in swatchUpdaters) u()
        fontValue?.text = fontLabel(style)
        refreshPreview()
    }

    private fun updateLyricsNote() {
        val raw = info?.lyricsRaw ?: ""
        lyricsNote?.apply {
            if (raw.isBlank()) {
                text = "No lyrics found in this file. Tap to load an .lrc or .txt file."
                setTextColor(UiColors.WARN)
            } else {
                text = if (Regex("""\[\d+:\d+""").containsMatchIn(raw)) "Lyrics found in the file, synced to the song"
                else "Lyrics found in the file (plain text, spread evenly over the song)"
                setTextColor(UiColors.T2)
            }
        }
    }

    // ------------------------------------------------------------------ pickers (bottom sheets)

    private fun pickColor(title: String, current: Int, onPick: (Int) -> Unit) {
        val sh = ui.sheet(title)
        // Free chooser: gradient square + hue bar + hex box + one row of quick colours (see ColorPicker.kt)
        val chooser = ColorChooserView(this, current)
        sh.body.addView(chooser)
        sh.body.addView(ui.primaryButton("Apply") {
            onPick(chooser.color)
            sh.dismiss()
        }.apply { layoutParams = ui.lp(MATCH, dp(54), 18) })
        sh.show()
    }

    private fun pickFont() {
        val sh = ui.sheet("Font")
        val opts = listOf(
            Triple("cond", "Condensed", Typeface.create("sans-serif-condensed", Typeface.NORMAL)),
            Triple("sans", "Sans", Typeface.create("sans-serif", Typeface.NORMAL)),
            Triple("serif", "Serif", Typeface.create("serif", Typeface.NORMAL)),
            Triple("mono", "Mono", Typeface.MONOSPACE),
            Triple("script", "Script", Typeface.create("cursive", Typeface.NORMAL))
        )
        for ((k, n, face) in opts) {
            sh.body.addView(ui.option(n, null, style.font == k, face) {
                style = style.copy(font = k)
                fontValue?.text = fontLabel(style)
                refreshPreview()
                sh.dismiss()
            })
        }
        sh.body.addView(ui.option("Use my own font file", ".ttf or .otf", style.font == "custom") {
            sh.dismiss()
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2
            )
        })
        sh.show()
    }

    // ------------------------------------------------------------------ picking files

    private fun pickSong() {
        if (rendering) return
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), 1
        )
    }

    private fun pickLyrics() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            1 -> loadSong(uri)
            2 -> loadFont(uri)
            3 -> loadLrc(uri)
        }
    }

    private fun decodeSmall(b: ByteArray): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(b, 0, b.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            // Keep the cover at full quality up to 3000 px on its short side (the biggest video size we offer).
            // Shrink by whole halves only while the short side stays at least 3000 (a 6000x6000 cover becomes 3000x3000).
            var s = 1
            while (minOf(o.outWidth, o.outHeight) / (s * 2) >= COVER_KEEP || maxOf(o.outWidth, o.outHeight) / s > 4096) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            BitmapFactory.decodeByteArray(b, 0, b.size, o2)
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadSong(uri: Uri) {
        if (rendering) return
        Toast.makeText(this, "Reading song…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val mr = MediaMetadataRetriever()
                mr.setDataSource(this, uri)
                val tTitle = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                val tArtist = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                val dur = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                // Read the cover straight from the file first (works for huge 3000x3000 covers),
                // and only ask Android's own reader if that finds nothing.
                var cover: Bitmap? = TagReader.cover(this, uri)?.let { decodeSmall(it) }
                if (cover == null) {
                    val pic = try { mr.embeddedPicture } catch (_: Throwable) { null }
                    if (pic != null) cover = decodeSmall(pic)
                }
                mr.release()
                val lyr = TagReader.lyrics(this, uri)
                val title = tTitle?.takeIf { it.isNotBlank() } ?: nameOf(uri).substringBeforeLast('.')
                val si = SongInfo(title, tArtist ?: "", cover, lyr, dur)
                runOnUiThread {
                    audioUri = uri
                    info = si
                    showEdit()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    Toast.makeText(this, "Could not read this file: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadLrc(uri: Uri) {
        val inf = info ?: return
        try {
            val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            info = inf.copy(lyricsRaw = txt.removePrefix("\uFEFF"))
            updateLyricsNote()
            refreshPreview()
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not read that file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadFont(uri: Uri) {
        try {
            val f = File(filesDir, "custom_font.bin")
            contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val head = f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
            val tag = String(head, Charsets.ISO_8859_1)
            val ok = tag == "OTTO" || tag == "true" || tag == "ttcf" ||
                (head[0].toInt() == 0 && head[1].toInt() == 1 && head[2].toInt() == 0 && head[3].toInt() == 0)
            if (!ok) {
                Toast.makeText(this, "That file is not a .ttf / .otf font", Toast.LENGTH_LONG).show()
                return
            }
            Typeface.createFromFile(f)
            style = style.copy(font = "custom", fontPath = f.path, fontName = nameOf(uri).substringBeforeLast('.'))
            fontValue?.text = fontLabel(style)
            refreshPreview()
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not load that font: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ preview + render

    private fun refreshPreview() {
        val inf = info ?: return
        val st = style
        val p = PRESETS[presetIdx]
        val gen = ++previewGen
        Thread {
            try {
                val w = 1280
                val h = w * p.height / p.width
                val dur = if (inf.durationMs > 0) inf.durationMs else 180_000L
                val scene = p.create(inf, st, Analysis.demo(), dur, w, h, true)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                scene.draw(Canvas(bmp), (dur * 0.35).toLong())
                runOnUiThread { if (gen == previewGen) preview?.setImageBitmap(bmp) }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun create() {
        val a = audioUri ?: return
        val inf = info ?: return
        if (rendering) return
        if (RenderService.busy) {
            Toast.makeText(this, "A video is still being made in the background", Toast.LENGTH_LONG).show()
            return
        }
        rendering = true
        dock?.rendering()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Keep rendering when the person leaves the app: foreground service + progress notification (RenderService.kt)
        val appCtx = applicationContext
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 91)
        }
        RenderService.begin(appCtx, "Making your video")
        val st = style
        val p = PRESETS[presetIdx]
        val side = if (p.id == "square") chosenSide() else 0
        Thread {
            try {
                val out = File(cacheDir, "out.mp4")
                val made = VideoRenderer.render(this, a, inf, p, st, out, side) { stage, pct ->
                    RenderService.progress(appCtx, stage, pct)
                    runOnUiThread {
                        bar?.progress = pct
                        status?.text = "$stage $pct%"
                    }
                }
                RenderService.progress(appCtx, "Saving to your Gallery", 100)
                val uri = saveToGallery(out)
                RenderService.end(appCtx, true, "Saved in your Gallery (Camera folder)", uri)
                runOnUiThread {
                    savedUri = uri
                    dock?.finished(true, "Video saved", "In your Gallery (Camera folder)\n$made")
                }
            } catch (e: Throwable) {
                RenderService.end(appCtx, false, e.message ?: e.javaClass.simpleName, null)
                runOnUiThread { dock?.finished(false, "Could not make the video", e.message ?: e.javaClass.simpleName) }
            } finally {
                if (RenderService.busy) RenderService.end(appCtx, false, "The render stopped unexpectedly", null)
                runOnUiThread {
                    rendering = false
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }.start()
    }

    /** Saves straight into DCIM/Camera, so the video shows up in the Gallery like a normal camera video. */
    private fun saveToGallery(f: File): Uri {
        val name = "SongVideo_${System.currentTimeMillis()}.mp4"
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
            ?: throw IllegalStateException("Could not create the file in the Camera folder")
        try {
            contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 20) } }
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            try { contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
            throw t
        }
        f.delete()
        return uri
    }

    private fun openVideo() {
        val u = savedUri ?: return
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No video player found", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (rendering) {
            // leave the screen but keep rendering (RenderService keeps it alive)
            Toast.makeText(this, "Still rendering. It keeps going in the background", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
            return
        }
        if (onEdit) {
            showHome()
            return
        }
        super.onBackPressed()
    }
}
