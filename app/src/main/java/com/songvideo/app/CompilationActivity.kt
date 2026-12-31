package com.songvideo.app

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale

// ------------------------------------------------------------------------------------------------
// Compilation maker screen. A separate screen from the song maker (MainActivity): it shares no state with it.
// One photo + up to 15 songs in a chosen order -> one video. The user picks one of the designs in
// CompPresets.kt. See also JukeboxScene.kt, the other *Scene.kt designs and CompilationRenderer.kt.
// ------------------------------------------------------------------------------------------------

/** The square of the colour picker: saturation to the right, brightness upwards, for the chosen hue. */
private class SatValView(ctx: Context) : View(ctx) {
    var hue = 0f
    var sat = 1f
    var bri = 1f
    var onChange: (() -> Unit)? = null
    private val p = Paint()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.WHITE
    }
    private val ringIn = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.BLACK
    }
    private val rr = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val pure = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        val horizontal = LinearGradient(0f, 0f, w, 0f, Color.WHITE, pure, Shader.TileMode.CLAMP)
        val vertical = LinearGradient(0f, 0f, 0f, h, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
        p.shader = ComposeShader(horizontal, vertical, PorterDuff.Mode.MULTIPLY)
        rr.set(0f, 0f, w, h)
        c.drawRoundRect(rr, 12f, 12f, p)
        val x = sat * w
        val y = (1f - bri) * h
        c.drawCircle(x, y, 13f, ring)
        c.drawCircle(x, y, 13f, ringIn)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (width <= 0 || height <= 0) return true
        sat = (e.x / width).coerceIn(0f, 1f)
        bri = 1f - (e.y / height).coerceIn(0f, 1f)
        invalidate()
        onChange?.invoke()
        return true
    }
}

/** The rainbow bar of the colour picker. */
private class HueBarView(ctx: Context) : View(ctx) {
    var hue = 0f
    var onChange: (() -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.WHITE
    }
    private val rr = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cols = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        p.shader = LinearGradient(0f, 0f, w, 0f, cols, null, Shader.TileMode.CLAMP)
        rr.set(0f, 0f, w, h)
        c.drawRoundRect(rr, h / 2f, h / 2f, p)
        val x = (hue / 360f) * w
        rr.set(x - 6f, 2f, x + 6f, h - 2f)
        c.drawRoundRect(rr, 6f, 6f, thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (width <= 0) return true
        hue = (e.x / width).coerceIn(0f, 1f) * 359.99f
        invalidate()
        onChange?.invoke()
        return true
    }
}

class CompilationActivity : Activity() {

    private class Item(val uri: Uri, var title: String, val audio: CompAudio)

    private class CField(
        val id: String,
        val label: String,
        val read: (CompStyle) -> Int,
        val write: (CompStyle, Int) -> CompStyle
    )

    private val fields = listOf(
        CField("bg", "Background (right side)", { it.bg }, { s, c -> s.copy(bg = c) }),
        CField("title", "Title text", { it.title }, { s, c -> s.copy(title = c) }),
        CField("big", "Big title word", { it.big }, { s, c -> s.copy(big = c) }),
        CField("rule", "Lines above / below title", { it.rule }, { s, c -> s.copy(rule = c) }),
        CField("head", "Header text", { it.head }, { s, c -> s.copy(head = c) }),
        CField("time", "Start times", { it.time }, { s, c -> s.copy(time = c) }),
        CField("name", "Song names", { it.name }, { s, c -> s.copy(name = c) }),
        CField("line", "Lines between songs", { it.line }, { s, c -> s.copy(line = c) }),
        CField("icon", "Icons (speaker and header)", { it.icon }, { s, c -> s.copy(icon = c) })
    )

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private val grey = 0xFF8A8A8A.toInt()
    private val card = 0xFF0F0F0F.toInt()

    private val RC_SONGS = 11
    private val RC_PHOTO = 12
    private val RC_FONT = 13
    private val PHOTO_KEEP = 2160   // keep the photo at full quality up to 2160 px on its short side
    private val THUMB_W = 480       // width of the small pictures in the design picker

    private val items = ArrayList<Item>()
    private var photo: Bitmap? = null
    private var photoName = ""
    private var presetIdx = 0
    private var style: CompStyle = COMP_PRESETS[0].defaults
    private var full4k = true
    private var rendering = false
    private var previewGen = 0
    private var savedUri: Uri? = null
    private var fontForTitle = true   // which font row asked for a font file

    private var preview: ImageView? = null
    private var bar: ProgressBar? = null
    private var status: TextView? = null
    private var btnCreate: Button? = null
    private var btnOpen: Button? = null
    private var dock: Ui.RenderDock? = null
    private val ui by lazy { Ui(this) }
    private var songsBox: LinearLayout? = null
    private var songsInfo: TextView? = null
    private var audioNote: TextView? = null
    private var photoValue: TextView? = null
    private var titleFontValue: TextView? = null
    private var listFontValue: TextView? = null
    private val swatchUpdaters = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private val previewRun = Runnable { refreshPreview() }

    // designs: `style` above is the one on screen; the others wait here
    private val styles = HashMap<String, CompStyle>()     // design id -> its colours, fonts and header
    private val typed = HashMap<String, String>()         // the three title lines the user typed; every design shows them
    private var photoBox: LinearLayout? = null            // these three are refilled when the design changes
    private var textsBox: LinearLayout? = null
    private var lookBox: LinearLayout? = null
    private val designFrames = ArrayList<FrameLayout>()
    private val designImages = ArrayList<ImageView>()
    private val designNames = ArrayList<TextView>()
    private val thumbKeys = HashMap<String, String>()     // what each small picture was drawn with
    @Volatile private var thumbGen = 0
    private val thumbRun = Runnable { refreshThumbs() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        showMain()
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

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun nameOf(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx) ?: "file"
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun fmtDur(ms: Long): String {
        val t = (ms / 1000L).toInt()
        val hh = t / 3600
        val mm = (t / 60) % 60
        val ss = t % 60
        return if (hh > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hh, mm, ss)
        else String.format(Locale.ROOT, "%d:%02d", mm, ss)
    }

    private fun effectiveBg(): Int =
        if (COMP_PRESETS[presetIdx].photoBg && style.bgFromPhoto && photo != null) compPhotoColor(photo) else style.bg

    private fun hideKeyboard() {
        val k = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        k.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    private fun box() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = lp(MATCH, WRAP)
    }

    // ------------------------------------------------------------------ the screen

    private fun backFromMain() {
        if (rendering) {
            toast("Still rendering. It keeps going in the background")
            moveTaskToBack(true)
        } else {
            finish()
        }
    }

    private fun showMain() {
        val preset = COMP_PRESETS[presetIdx]

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
        }
        root.addView(ui.appBar("Compilation video") { backFromMain() })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(28))
        }
        scroll.addView(col)
        root.addView(scroll)

        // ---- preview
        val pw = resources.displayMetrics.widthPixels - dp(32)
        val pvFrame = FrameLayout(this).apply {
            background = ui.fill(0xFF050507.toInt(), 16, UiColors.LINE)
            clipToOutline = true
            layoutParams = ui.lp(MATCH, pw * preset.height / preset.width, 0, 4)
        }
        val pv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        pvFrame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        preview = pv
        col.addView(pvFrame)

        // ---- design
        col.addView(ui.sectionLabel("DESIGN"))
        col.addView(designPicker())

        // ---- photo
        col.addView(ui.sectionLabel("PHOTO"))
        photoBox = box().also { col.addView(it) }
        fillPhoto()

        // ---- title texts
        col.addView(ui.sectionLabel("TITLE TEXT"))
        textsBox = box().also { col.addView(it) }
        fillTexts()

        // ---- songs
        col.addView(ui.sectionLabel("SONGS"))
        val si = ui.text("", 14f, UiColors.T1, 1).apply { setPadding(dp(4), 0, 0, dp(10)) }
        songsInfo = si
        col.addView(si)
        val sb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.fill(UiColors.SURFACE, 18, UiColors.LINE)
            clipToOutline = true
            layoutParams = ui.lp(MATCH, WRAP, 0, 10)
        }
        songsBox = sb
        col.addView(sb)
        val addG = ui.group()
        addG.add(ui.row(Ic.PLUS, UiColors.ACC2, "Add songs", null) { if (!rendering) pickSongs() }.root)
        col.addView(addG.card)
        val an = ui.note("")
        audioNote = an
        col.addView(an)
        col.addView(ui.note(
            "Songs play in the order shown. Tap a name to change how it is written in the list. " +
                "Any song type works: MP3, m4a, FLAC, WAV, OGG, mono or stereo, any sample rate."
        ))
        rebuildSongs()

        // ---- colours and fonts (which rows there are depends on the design)
        lookBox = box().also { col.addView(it) }
        fillLook()

        // ---- size
        col.addView(ui.sectionLabel("VIDEO SIZE"))
        val sg = ui.group()
        sg.add(sizeRow())
        col.addView(sg.card)

        col.addView(ui.linkButton("Reset to defaults") { if (!rendering) resetDesign() })

        // ---- fixed bottom bar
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

    // ------------------------------------------------------------------ designs

    /** A sideways row of the designs. Each card is a small picture of that design with your own photo and songs. */
    private fun designPicker(): View {
        designFrames.clear()
        designImages.clear()
        designNames.clear()
        thumbKeys.clear()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, p) in COMP_PRESETS.withIndex()) {
            val cardBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ui.ripple(null, 12)
                layoutParams = LinearLayout.LayoutParams(dp(156), WRAP).apply { rightMargin = dp(8) }
                setOnClickListener { chooseDesign(i) }
            }
            val frame = FrameLayout(this).apply {
                setPadding(dp(3), dp(3), dp(3), dp(3))
                layoutParams = LinearLayout.LayoutParams(MATCH, dp(90))
            }
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = ui.fill(UiColors.SURFACE2, 9)
                clipToOutline = true
            }
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
            cardBox.addView(frame)
            val nm = ui.text(p.name, 13f, UiColors.T2, 1).apply {
                setPadding(dp(5), dp(7), dp(5), dp(5))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            cardBox.addView(nm)
            designFrames.add(frame)
            designImages.add(img)
            designNames.add(nm)
            row.addView(cardBox)
        }
        markDesign()
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = lp(MATCH, WRAP)
            addView(row)
        }
    }

    /** Outlines the chosen card. */
    private fun markDesign() {
        for (i in designFrames.indices) {
            val on = i == presetIdx
            designFrames[i].background = if (on) ui.fill(Color.TRANSPARENT, 12, UiColors.ACC1, 2) else null
            designNames[i].setTextColor(if (on) UiColors.T1 else UiColors.T2)
        }
    }

    /** The style design [p] is shown with: its own colours, fonts and header, plus the title lines the user typed. */
    private fun styleFor(p: CompPresetDef): CompStyle = (styles[p.id] ?: p.defaults).copy(
        line1 = typed["line1"] ?: p.defaults.line1,
        line2 = typed["line2"] ?: p.defaults.line2,
        line3 = typed["line3"] ?: p.defaults.line3
    )

    private fun chooseDesign(i: Int) {
        if (rendering || i == presetIdx) return
        styles[COMP_PRESETS[presetIdx].id] = style
        presetIdx = i
        style = styleFor(COMP_PRESETS[i])
        hideKeyboard()
        markDesign()
        fillPhoto()
        fillTexts()
        fillLook()
        refreshPreview()
    }

    /** Puts this design back to how it was made, and the title lines back to their sample text. */
    private fun resetDesign() {
        val p = COMP_PRESETS[presetIdx]
        typed.clear()
        styles.remove(p.id)
        style = p.defaults
        hideKeyboard()
        fillTexts()
        fillLook()
        refreshPreview()
    }

    private fun fillPhoto() {
        val host = photoBox ?: return
        host.removeAllViews()
        val label = if (COMP_PRESETS[presetIdx].id == "jukebox") "Photo (left side)" else "Photo"
        val pr = ui.row(Ic.IMAGE, 0xFFFF7AB6.toInt(), label, if (photoName.isEmpty()) "Choose" else photoName) {
            if (!rendering) pickPhoto()
        }
        photoValue = pr.value
        host.addView(ui.group().add(pr.root).card)
    }

    private fun typeText(key: String, v: String) {
        if (rendering) return
        if (key != "header") typed[key] = v
        style = when (key) {
            "line1" -> style.copy(line1 = v)
            "line2" -> style.copy(line2 = v)
            "line3" -> style.copy(line3 = v)
            else -> style.copy(header = v)
        }
        schedulePreview()
    }

    private fun fillTexts() {
        val host = textsBox ?: return
        host.removeAllViews()
        val headerName = COMP_PRESETS[presetIdx].labels["header"] ?: "Header above the songs"
        val g = ui.group()
        g.add(ui.inputRow("Small line 1", style.line1, "(empty)") { typeText("line1", it) })
        g.add(ui.inputRow("Small line 2", style.line2, "(empty)") { typeText("line2", it) })
        g.add(ui.inputRow("Big line", style.line3, "(empty)") { typeText("line3", it) })
        g.add(ui.inputRow(headerName, style.header, "(empty)") { typeText("header", it) })
        host.addView(g.card)
        host.addView(ui.note("Leave a line empty to hide it."))
    }

    private fun fillLook() {
        val host = lookBox ?: return
        host.removeAllViews()
        swatchUpdaters.clear()
        val preset = COMP_PRESETS[presetIdx]

        val shown = fields.filter { it.id in preset.roles }
        if (shown.isNotEmpty()) {
            host.addView(ui.sectionLabel("COLORS"))
            val g = ui.group()
            for (f in shown) g.add(colorRow(f))
            host.addView(g.card)
        }

        host.addView(ui.sectionLabel("FONT"))
        val fg = ui.group()
        fg.add(fontRow(true))
        fg.add(fontRow(false))
        host.addView(fg.card)
    }

    // ------------------------------------------------------------------ rows

    /** What this design calls a colour. */
    private fun colorName(f: CField): String = COMP_PRESETS[presetIdx].labels[f.id] ?: f.label

    private fun colorRow(f: CField): View {
        fun shownColor(): Int = if (f.id == "bg") effectiveBg() else f.read(style)
        val rv = ui.colorRow(colorName(f), shownColor()) { if (!rendering) pickColor(f) }
        val upd = {
            ui.setRowColor(rv, shownColor())
            if (f.id == "bg" && COMP_PRESETS[presetIdx].photoBg && style.bgFromPhoto) rv.value?.text = "Photo colour"
        }
        upd()
        swatchUpdaters.add(upd)
        return rv.root
    }

    private fun updateSwatches() {
        for (u in swatchUpdaters) u()
    }

    /** The font the current design starts with. "design" = the lettering it was made with. */
    private fun startFont(title: Boolean): String =
        COMP_PRESETS[presetIdx].defaults.let { if (title) it.titleFont else it.listFont }

    private fun fontName(key: String, title: Boolean): String {
        val name = when (key) {
            "design" -> "As designed"
            "sans" -> "Sans"
            "serif" -> "Serif"
            "mono" -> "Mono"
            "script" -> "Script"
            "cond" -> "Condensed"
            "roboto" -> "Roboto"
            "custom" -> return (if (title) style.titleFontName else style.listFontName).ifBlank { "My font" }
            else -> key
        }
        return if (key == startFont(title) && key != "design") "$name (default)" else name
    }

    private fun fontLabel(title: Boolean): String = fontName(if (title) style.titleFont else style.listFont, title)

    private fun fontRow(title: Boolean): View {
        val rv = ui.row(Ic.FONT, 0xFFF5B342.toInt(), if (title) "Title font" else "List font", fontLabel(title)) {
            if (!rendering) pickFont(title)
        }
        if (title) titleFontValue = rv.value else listFontValue = rv.value
        return rv.root
    }

    private fun sizeText() = if (full4k) "4K  3840 x 2160" else "Full HD  1920 x 1080"

    private fun sizeRow(): View {
        val rv = ui.row(Ic.FRAME, 0xFF2DD4BF.toInt(), "Size", sizeText()) {}
        rv.root.setOnClickListener {
            if (rendering) return@setOnClickListener
            val sh = ui.sheet("Video size")
            sh.body.addView(ui.option("4K  3840 x 2160", "Sharpest", full4k) {
                full4k = true
                rv.value?.text = sizeText()
                sh.dismiss()
            })
            sh.body.addView(ui.option("Full HD  1920 x 1080", "Much smaller file", !full4k) {
                full4k = false
                rv.value?.text = sizeText()
                sh.dismiss()
            })
            sh.body.addView(ui.sheetNote(
                "A compilation can be an hour long, so the file can get big. Full HD makes a much smaller file. " +
                    "If the phone's video chip cannot do 4K it steps down by itself."
            ))
            sh.show()
        }
        return rv.root
    }

    // ------------------------------------------------------------------ songs list

    private fun rebuildSongs() {
        val box = songsBox ?: return
        box.removeAllViews()
        box.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        var total = 0L
        for (s0 in items) total += s0.audio.durationUs / 1000L
        songsInfo?.text = if (items.isEmpty()) "No songs yet. Add up to $COMP_MAX_SONGS."
        else "${items.size} of $COMP_MAX_SONGS songs  \u00B7  ${fmtDur(total)} in total"
        val an = audioNote
        if (an != null) {
            if (items.isEmpty()) {
                an.text = ""
                an.visibility = View.GONE
            } else if (CompilationRenderer.canCopy(items.map { it.audio })) {
                an.visibility = View.VISIBLE
                an.text = "Audio is kept exactly as it is in your files."
                an.setTextColor(UiColors.OK)
            } else {
                an.visibility = View.VISIBLE
                an.text = "These songs differ in type or settings, so they are converted once into one high-quality " +
                    "AAC track (256 kbps, stereo). This takes a little longer."
                an.setTextColor(UiColors.WARN)
            }
        }

        for ((i, item) in items.withIndex()) {
            if (i > 0) box.addView(View(this).apply {
                setBackgroundColor(UiColors.LINE)
                layoutParams = LinearLayout.LayoutParams(MATCH, 1).apply { leftMargin = dp(52) }
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(2), dp(4), dp(2))
            }
            row.addView(ui.text("${i + 1}", 13f, UiColors.T2, 1).apply {
                gravity = Gravity.CENTER
                background = ui.fill(UiColors.SURFACE2, 14)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            })
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ui.ripple(null)
                setPadding(dp(12), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                setOnClickListener { if (!rendering) rename(i) }
            }
            mid.addView(ui.text(item.title, 15.5f, UiColors.T1, 1).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            mid.addView(ui.text(fmtDur(item.audio.durationUs / 1000L), 12.5f, UiColors.T3).apply {
                setPadding(0, dp(3), 0, 0)
            })
            row.addView(mid)
            row.addView(smallIcon(Ic.UP, i > 0) { move(i, -1) })
            row.addView(smallIcon(Ic.DOWN, i < items.size - 1) { move(i, 1) })
            row.addView(smallIcon(Ic.CLOSE, true) { remove(i) })
            box.addView(row)
        }
    }

    private fun smallIcon(kind: Int, enabled: Boolean, onClick: () -> Unit): ImageView = ImageView(this).apply {
        setImageDrawable(IconDrawable(kind, if (enabled) UiColors.T1 else 0xFF3A3A42.toInt()))
        scaleType = ImageView.ScaleType.CENTER
        setPadding(dp(9), dp(13), dp(9), dp(13))
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(48))
        if (enabled) background = ui.ripple(null, 19)
        setOnClickListener { if (enabled && !rendering) onClick() }
    }

    private fun move(i: Int, d: Int) {
        val j = i + d
        if (i < 0 || j < 0 || i >= items.size || j >= items.size) return
        val a = items[i]
        items[i] = items[j]
        items[j] = a
        rebuildSongs()
        refreshPreview()
    }

    private fun remove(i: Int) {
        if (i < 0 || i >= items.size) return
        items.removeAt(i)
        rebuildSongs()
        refreshPreview()
    }

    private fun rename(i: Int) {
        if (i < 0 || i >= items.size) return
        val sh = ui.sheet("Name in the list")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.fill(UiColors.SURFACE, 16, UiColors.LINE)
            layoutParams = ui.lp(MATCH, WRAP, 4)
        }
        var typed = items[i].title
        val input = ui.inputRow("Song name", items[i].title, "Name") { typed = it }
        box.addView(input)
        sh.body.addView(box)
        sh.body.addView(ui.primaryButton("Save") {
            if (i < items.size) {
                val t = typed.trim()
                if (t.isNotEmpty()) items[i].title = t
            }
            sh.dismiss()
            rebuildSongs()
            refreshPreview()
        }.apply { layoutParams = ui.lp(MATCH, dp(54), 16) })
        sh.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sh.show()
    }

    // ------------------------------------------------------------------ pickers (bottom sheets)

    /** The colour sheet: the free chooser (gradient pad, hue bar, hex box, quick colours) from ColorPicker.kt. */
    private fun pickColor(f: CField) {
        val current = if (f.id == "bg") effectiveBg() else f.read(style)
        val sh = ui.sheet(colorName(f))

        if (f.id == "bg" && COMP_PRESETS[presetIdx].photoBg) {
            val hasPhoto = photo != null
            sh.body.addView(ui.option(
                "Use the colour of my photo",
                if (hasPhoto) null else "Choose a photo first",
                style.bgFromPhoto && hasPhoto
            ) {
                if (hasPhoto) {
                    style = style.copy(bgFromPhoto = true)
                    updateSwatches()
                    refreshPreview()
                    sh.dismiss()
                }
            })
        }

        val chooser = ColorChooserView(this, current)
        sh.body.addView(chooser)
        sh.body.addView(ui.primaryButton("Apply") {
            var ns = f.write(style, chooser.color)
            if (f.id == "bg") ns = ns.copy(bgFromPhoto = false)
            style = ns
            updateSwatches()
            refreshPreview()
            sh.dismiss()
        }.apply { layoutParams = ui.lp(MATCH, dp(54), 18) })
        sh.show()
    }

    private fun faceOf(k: String): Typeface = when (k) {
        "cond" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        "serif" -> Typeface.create("serif", Typeface.NORMAL)
        "mono" -> Typeface.MONOSPACE
        "script" -> Typeface.create("cursive", Typeface.NORMAL)
        else -> Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private fun pickFont(title: Boolean) {
        val sh = ui.sheet(if (title) "Title font" else "List font")
        val keys = ArrayList<String>()
        if (startFont(title) == "design") keys.add("design")
        keys.addAll(if (title) listOf("serif", "sans", "cond", "mono", "script") else listOf("roboto", "cond", "serif", "mono"))
        val cur = if (title) style.titleFont else style.listFont
        for (k in keys) {
            val sub = if (k == "design") "The lettering this design was made with" else null
            sh.body.addView(ui.option(fontName(k, title), sub, cur == k, if (k == "design") null else faceOf(k)) {
                style = if (title) style.copy(titleFont = k) else style.copy(listFont = k)
                titleFontValue?.text = fontLabel(true)
                listFontValue?.text = fontLabel(false)
                refreshPreview()
                sh.dismiss()
            })
        }
        sh.body.addView(ui.option("Use my own font file", ".ttf or .otf", cur == "custom") {
            sh.dismiss()
            fontForTitle = title
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RC_FONT
            )
        })
        sh.show()
    }

    private fun showProblems(lines: List<String>) {
        val sh = ui.sheet("Some files were not added")
        val msg = lines.joinToString("\n\n") { "\u2022  $it" }
        sh.body.addView(ui.text(msg, 14f, UiColors.T2).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(dp(2), dp(4), dp(2), dp(4))
        })
        sh.body.addView(ui.secondaryButton("OK") { sh.dismiss() }.apply { layoutParams = ui.lp(MATCH, dp(52), 16) })
        sh.show()
    }

    // ------------------------------------------------------------------ picking files

    private fun pickPhoto() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), RC_PHOTO
        )
    }

    private fun pickSongs() {
        if (rendering) return
        if (items.size >= COMP_MAX_SONGS) {
            toast("A compilation holds at most $COMP_MAX_SONGS songs")
            return
        }
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), RC_SONGS
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            RC_SONGS -> {
                val uris = ArrayList<Uri>()
                val cd = data.clipData
                if (cd != null) {
                    for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
                } else {
                    data.data?.let { uris.add(it) }
                }
                if (uris.isNotEmpty()) addSongs(uris)
            }
            RC_PHOTO -> data.data?.let { loadPhoto(it) }
            RC_FONT -> data.data?.let { loadFont(it) }
        }
    }

    private fun titleOf(uri: Uri): String {
        var t: String? = null
        try {
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(this, uri)
                t = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            } finally {
                mr.release()
            }
        } catch (_: Throwable) {
        }
        return t?.takeIf { it.isNotBlank() } ?: nameOf(uri).substringBeforeLast('.')
    }

    /** Reads every picked song (type, settings, exact length) and adds it. Any song type is accepted. */
    private fun addSongs(uris: List<Uri>) {
        if (rendering) return
        Toast.makeText(this, "Reading songs…", Toast.LENGTH_SHORT).show()
        val room0 = COMP_MAX_SONGS - items.size
        Thread {
            val added = ArrayList<Item>()
            val problems = ArrayList<String>()
            var room = room0
            for (u in uris) {
                if (room <= 0) {
                    problems.add("A compilation holds at most $COMP_MAX_SONGS songs. The rest were left out.")
                    break
                }
                val nm = titleOf(u)
                try {
                    val a = CompilationRenderer.probeAudio(this, u)
                    added.add(Item(u, nm, a))
                    room--
                } catch (t: Throwable) {
                    problems.add("$nm: ${t.message ?: t.javaClass.simpleName}")
                }
            }
            runOnUiThread {
                val space = COMP_MAX_SONGS - items.size
                items.addAll(added.take(space))
                rebuildSongs()
                refreshPreview()
                if (problems.isNotEmpty()) showProblems(problems)
            }
        }.start()
    }

    private fun loadPhoto(uri: Uri) {
        if (rendering) return
        Toast.makeText(this, "Reading photo…", Toast.LENGTH_SHORT).show()
        Thread {
            val bmp = decodePhoto(uri)
            runOnUiThread {
                if (bmp == null) {
                    toast("Could not read this photo")
                } else {
                    photo = bmp
                    photoName = nameOf(uri)
                    photoValue?.text = photoName
                    updateSwatches()
                    refreshPreview()
                }
            }
        }.start()
    }

    /** Reads the photo at full quality (up to 2160 px on its short side, 4096 on its long side) and turns it upright using its EXIF tag. */
    private fun decodePhoto(uri: Uri): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var s = 1
            while (minOf(o.outWidth, o.outHeight) / (s * 2) >= PHOTO_KEEP || maxOf(o.outWidth, o.outHeight) / s > 4096) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
            val orient = try {
                contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val m = Matrix()
            when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
                else -> return bmp
            }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            r
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadFont(uri: Uri) {
        try {
            val title = fontForTitle
            val f = File(filesDir, if (title) "comp_font_title.bin" else "comp_font_list.bin")
            contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val head = f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
            val tag = String(head, Charsets.ISO_8859_1)
            val ok = tag == "OTTO" || tag == "true" || tag == "ttcf" ||
                (head[0].toInt() == 0 && head[1].toInt() == 1 && head[2].toInt() == 0 && head[3].toInt() == 0)
            if (!ok) {
                toast("That file is not a .ttf / .otf font")
                return
            }
            Typeface.createFromFile(f)
            val nm = nameOf(uri).substringBeforeLast('.')
            style = if (title) style.copy(titleFont = "custom", titleFontPath = f.path, titleFontName = nm)
            else style.copy(listFont = "custom", listFontPath = f.path, listFontName = nm)
            titleFontValue?.text = fontLabel(true)
            listFontValue?.text = fontLabel(false)
            refreshPreview()
        } catch (e: Throwable) {
            toast("Could not load that font: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ preview + render

    private fun schedulePreview() {
        handler.removeCallbacks(previewRun)
        handler.postDelayed(previewRun, 250)
    }

    /** What the preview list shows: the real songs, or five sample rows while no song is chosen yet. */
    private fun previewSongs(): List<CompSong> {
        if (items.isEmpty()) {
            val names = listOf("Song one", "Song two", "Song three", "Song four", "Song five")
            return names.mapIndexed { i, n -> CompSong(n, i * 215_000L, 215_000L) }
        }
        val out = ArrayList<CompSong>()
        var start = 0L
        for (s0 in items) {
            val length = s0.audio.durationUs / 1000L
            out.add(CompSong(s0.title, start, length))
            start += length
        }
        return out
    }

    private fun scheduleThumbs() {
        handler.removeCallbacks(thumbRun)
        handler.postDelayed(thumbRun, 400)
    }

    /** Redraws the small pictures whose colours, texts, photo or songs have changed since they were last drawn. */
    private fun refreshThumbs() {
        if (designImages.size != COMP_PRESETS.size) return
        class Job(val i: Int, val st: CompStyle, val key: String)
        val ph = photo
        val songs = previewSongs()
        val stamp = "${System.identityHashCode(ph)} " + songs.joinToString("/") { "${it.title}:${it.lengthMs}" }
        val jobs = ArrayList<Job>()
        for ((i, p) in COMP_PRESETS.withIndex()) {
            val st = if (i == presetIdx) style else styleFor(p)
            val key = "$st $stamp"
            if (thumbKeys[p.id] != key) jobs.add(Job(i, st, key))
        }
        if (jobs.isEmpty()) return
        val gen = ++thumbGen
        Thread {
            for (job in jobs) {
                if (gen != thumbGen) break
                val p = COMP_PRESETS[job.i]
                try {
                    val h = THUMB_W * p.height / p.width
                    val scene = p.create(ph, job.st, songs, THUMB_W, h)
                    val bmp = Bitmap.createBitmap(THUMB_W, h, Bitmap.Config.ARGB_8888)
                    scene.draw(Canvas(bmp), minOf(3, scene.songCount - 1).coerceAtLeast(0))
                    runOnUiThread {
                        if (gen == thumbGen) {
                            thumbKeys[p.id] = job.key
                            designImages[job.i].setImageBitmap(bmp)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }.start()
    }

    private fun refreshPreview() {
        scheduleThumbs()
        val st = style
        val p = COMP_PRESETS[presetIdx]
        val ph = photo
        val songs = previewSongs()
        val gen = ++previewGen
        Thread {
            try {
                val w = 1280
                val h = w * p.height / p.width
                val scene = p.create(ph, st, songs, w, h)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                scene.draw(Canvas(bmp), minOf(3, scene.songCount - 1).coerceAtLeast(0))
                runOnUiThread { if (gen == previewGen) preview?.setImageBitmap(bmp) }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun create() {
        if (rendering) return
        if (items.isEmpty()) {
            toast("Add at least one song first")
            return
        }
        if (RenderService.busy) {
            toast("A video is still being made in the background")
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
        RenderService.begin(appCtx, "Making your compilation video")
        val st = style
        val p = COMP_PRESETS[presetIdx]
        val ph = photo
        val ins = items.map { CompInput(it.uri, it.title) }
        val big = full4k
        Thread {
            try {
                val out = File(cacheDir, "compilation_out.mp4")
                val made = CompilationRenderer.render(this, ins, ph, p, st, big, out) { stage, pct ->
                    RenderService.progress(appCtx, stage, pct)
                    runOnUiThread {
                        bar?.progress = pct
                        status?.text = "$stage $pct%"
                    }
                }
                RenderService.progress(appCtx, "Saving to your Gallery", 100)
                runOnUiThread { status?.text = "Saving to your Gallery" }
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
        val name = "Compilation_${System.currentTimeMillis()}.mp4"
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
        super.onBackPressed()
    }
}
