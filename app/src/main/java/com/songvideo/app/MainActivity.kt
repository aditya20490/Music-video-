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
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(28), dp(28), dp(28), dp(28))
            fitsSystemWindows = true
        }
        col.addView(tv("Song Video", 34, Color.WHITE, true))
        col.addView(tv("Pick a song. The video is built from its tags.", 14, grey).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
        col.addView(btn("Choose song", true) { pickSong() }.apply { layoutParams = lp(MATCH, WRAP, 40) })
        col.addView(btn("Compilation video", false) { startActivity(Intent(this, CompilationActivity::class.java)) })
        setContentView(col)
    }

    private fun showEdit() {
        val inf = info ?: return
        onEdit = true
        swatchUpdaters.clear()
        fontValue = null
        lyricsNote = null
        val preset = PRESETS[presetIdx]

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            isVerticalScrollBarEnabled = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(48))
        }
        scroll.addView(col)

        col.addView(tv(inf.title, 20, Color.WHITE, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (inf.artist.isNotBlank()) col.addView(tv(inf.artist, 14, grey))
        col.addView(tv("Change song", 13, Color.WHITE).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { if (!rendering) pickSong() }
        })

        val pw = resources.displayMetrics.widthPixels - dp(32)
        val pv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            background = rounded(0xFF0A0A0A.toInt(), 10)
            clipToOutline = true
            layoutParams = lp(MATCH, pw * preset.height / preset.width, 6)
        }
        preview = pv
        col.addView(pv)

        if (preset.usesLyrics) {
            val ln = tv("", 13, grey).apply { setPadding(0, dp(10), 0, 0) }
            ln.setOnClickListener { if (!rendering && info?.lyricsRaw.isNullOrBlank()) pickLyrics() }
            lyricsNote = ln
            col.addView(ln)
            updateLyricsNote()
        }

        if (PRESETS.size > 1) {
            col.addView(section("PRESET"))
            col.addView(presetRow())
        }

        if (preset.id == "square") {
            col.addView(section("VIDEO SIZE"))
            col.addView(sizeRow())
        }

        val autoOpt = preset.autoColorOption
        val shown = if (autoOpt && style.autoColors) emptyList() else fields.filter { it.id in preset.roles }
        if (autoOpt || shown.isNotEmpty()) col.addView(section("COLORS"))
        if (autoOpt) col.addView(autoRow())
        for (f in shown) col.addView(colorRow(f))

        if (preset.usesFont) {
            col.addView(section("FONT"))
            col.addView(fontRow())
        }

        if (shown.isNotEmpty() || preset.usesFont || autoOpt) {
            col.addView(tv("Reset to default", 13, grey).apply {
                paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                setPadding(0, dp(16), 0, dp(6))
                setOnClickListener {
                    if (!rendering) {
                        style = PRESETS[presetIdx].defaults
                        if (PRESETS[presetIdx].autoColorOption) showEdit() else applyStyleToViews()
                    }
                }
            })
        }

        val bc = btn("Create video", true) { create() }.apply { layoutParams = lp(MATCH, WRAP, 18) }
        btnCreate = bc
        col.addView(bc)

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF222222.toInt())
            visibility = View.GONE
            layoutParams = lp(MATCH, WRAP, 14)
        }
        bar = pb
        col.addView(pb)

        val st = tv("", 14, Color.WHITE).apply { setPadding(0, dp(8), 0, 0) }
        status = st
        col.addView(st)

        val bo = btn("Open video", false) { openVideo() }.apply { visibility = View.GONE }
        btnOpen = bo
        col.addView(bo)

        setContentView(scroll)
        refreshPreview()
    }

    // ------------------------------------------------------------------ setting rows

    private fun rowBase() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(card, 12)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = lp(MATCH, WRAP, 8)
    }

    private fun labelCell(t: String) = tv(t, 15, Color.WHITE).apply {
        layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
    }

    private fun colorRow(f: ColorField): View {
        val row = rowBase()
        val sw = View(this).apply {
            background = swatchDrawable(f.read(style))
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        swatchUpdaters.add { sw.background = swatchDrawable(f.read(style)) }
        row.addView(labelCell(f.label))
        row.addView(sw)
        row.setOnClickListener {
            if (rendering) return@setOnClickListener
            pickColor(f.label, f.read(style)) { c ->
                style = f.write(style, c)
                sw.background = swatchDrawable(c)
                refreshPreview()
            }
        }
        return row
    }

    /** "Match colours to cover art": On = colours come from the cover (colour rows hidden). Off = pick them by hand,
     *  starting from the colours the cover gave. */
    private fun autoRow(): View {
        val row = rowBase()
        row.addView(labelCell("Match colours to cover art"))
        row.addView(tv(if (style.autoColors) "On" else "Off", 14, if (style.autoColors) Color.WHITE else grey, style.autoColors))
        row.setOnClickListener {
            if (rendering) return@setOnClickListener
            style = if (style.autoColors) coverPalette(info?.cover, style).copy(autoColors = false)
            else style.copy(autoColors = true)
            showEdit()
        }
        return row
    }

    private fun fontRow(): View {
        val row = rowBase()
        val v = tv(fontLabel(style), 14, grey)
        fontValue = v
        row.addView(labelCell("Font"))
        row.addView(v)
        row.setOnClickListener { if (!rendering) pickFont() }
        return row
    }

    private fun presetRow(): View {
        val row = rowBase()
        val v = tv(PRESETS[presetIdx].name, 14, grey)
        row.addView(labelCell("Preset"))
        row.addView(v)
        row.setOnClickListener { if (!rendering) pickPreset() }
        return row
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

    private fun sizeRow(): View {
        val row = rowBase()
        val v = tv(sizeText(), 14, grey)
        row.addView(labelCell("Size"))
        row.addView(v)
        row.setOnClickListener { if (!rendering) pickSize { v.text = sizeText() } }
        return row
    }

    private fun pickSize(onDone: () -> Unit) {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv("Video size", 17, Color.WHITE, true))
        box.addView(optionRow("2160 x 2160", !(useOriginal && originalAvailable())) {
            d.dismiss()
            useOriginal = false
            onDone()
        })
        if (originalAvailable()) {
            val s = originalSide()
            box.addView(optionRow("Original cover: $s x $s", useOriginal) {
                d.dismiss()
                useOriginal = true
                onDone()
            })
            box.addView(tv("Biggest and sharpest. If the phone's H.264 chip is too small, it uses H.265 (needs a newer player). Some phones make it at a lower fps because of the chip. For a still picture it looks the same.", 12, grey).apply {
                setPadding(dp(8), 0, dp(8), dp(8))
            })
        } else {
            val c = info?.cover
            val t = if (c == null) "This song has no cover picture."
            else "Original size is not available: this cover is only ${c.width} x ${c.height}, no bigger than 2160."
            box.addView(tv(t, 13, 0xFF666666.toInt()).apply { setPadding(dp(8), dp(10), dp(8), dp(10)) })
        }
        showDialog(d, box)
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
                setTextColor(0xFFE0A040.toInt())
            } else {
                text = if (Regex("""\[\d+:\d+""").containsMatchIn(raw)) "Lyrics: synced, read from the file"
                else "Lyrics: plain text, spread evenly over the song"
                setTextColor(grey)
            }
        }
    }

    // ------------------------------------------------------------------ dialogs

    private fun darkDialog(): Dialog = Dialog(this).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun dialogBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(12))
        background = GradientDrawable().apply {
            setColor(0xFF0E0E0E.toInt())
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0xFF262626.toInt())
        }
    }

    private fun showDialog(d: Dialog, box: View) {
        d.setContentView(box)
        d.show()
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), WRAP)
    }

    private fun optionRow(label: String, selected: Boolean, onClick: () -> Unit) =
        tv(if (selected) "✓  $label" else label, 16, if (selected) Color.WHITE else 0xFFAAAAAA.toInt(), selected).apply {
            setPadding(dp(8), dp(14), dp(8), dp(14))
            setOnClickListener { onClick() }
        }

    private fun pickPreset() {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv("Preset", 17, Color.WHITE, true))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        PRESETS.forEachIndexed { i, p ->
            list.addView(optionRow(p.name, i == presetIdx) {
                d.dismiss()
                if (i != presetIdx) {
                    presetIdx = i
                    style = PRESETS[i].defaults
                    showEdit()
                }
            })
        }
        box.addView(ScrollView(this).apply { addView(list) })
        showDialog(d, box)
    }

    private fun pickColor(title: String, current: Int, onPick: (Int) -> Unit) {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv(title, 17, Color.WHITE, true))

        // Free chooser: gradient square + hue bar + hex box + one row of quick colours (see ColorPicker.kt)
        val chooser = ColorChooserView(this, current)
        box.addView(chooser)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = lp(MATCH, WRAP, 6)
        }
        actions.addView(tv("Cancel", 15, grey).apply {
            setPadding(dp(12), dp(12), dp(12), dp(6))
            setOnClickListener { d.dismiss() }
        })
        actions.addView(tv("Apply", 15, Color.WHITE, true).apply {
            setPadding(dp(16), dp(12), dp(4), dp(6))
            setOnClickListener {
                onPick(chooser.color)
                d.dismiss()
            }
        })
        box.addView(actions)

        val scroll = ScrollView(this).apply { addView(box) }
        d.setContentView(scroll)
        d.show()
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), WRAP)
    }

    private fun pickFont() {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv("Font", 17, Color.WHITE, true))
        val opts = listOf(
            "cond" to "Condensed", "sans" to "Sans", "serif" to "Serif", "mono" to "Mono", "script" to "Script"
        )
        for ((k, n) in opts) {
            box.addView(optionRow(n, style.font == k) {
                style = style.copy(font = k)
                fontValue?.text = fontLabel(style)
                refreshPreview()
                d.dismiss()
            })
        }
        box.addView(optionRow("Use my own font file (.ttf / .otf)", style.font == "custom") {
            d.dismiss()
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2
            )
        })
        showDialog(d, box)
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
        btnCreate?.isEnabled = false
        btnOpen?.visibility = View.GONE
        bar?.apply { progress = 0; visibility = View.VISIBLE }
        status?.text = "Starting…"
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
                    status?.text = "Done: $made\nSaved in your Gallery (Camera folder)"
                    btnOpen?.visibility = View.VISIBLE
                }
            } catch (e: Throwable) {
                RenderService.end(appCtx, false, e.message ?: e.javaClass.simpleName, null)
                runOnUiThread { status?.text = "Failed: ${e.message ?: e.javaClass.simpleName}" }
            } finally {
                if (RenderService.busy) RenderService.end(appCtx, false, "The render stopped unexpectedly", null)
                runOnUiThread {
                    rendering = false
                    btnCreate?.isEnabled = true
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
