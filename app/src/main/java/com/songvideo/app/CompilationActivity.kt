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

// ------------------------------------------------------------------------------------------------
// Compilation maker screen. A separate screen from the song maker (MainActivity): it shares no state with it.
// One photo + up to 15 songs in a chosen order -> one video. See CompPresets.kt / JukeboxScene.kt /
// CompilationRenderer.kt.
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
    private var songsBox: LinearLayout? = null
    private var songsInfo: TextView? = null
    private var audioNote: TextView? = null
    private var photoValue: TextView? = null
    private var titleFontValue: TextView? = null
    private var listFontValue: TextView? = null
    private val swatchUpdaters = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private val previewRun = Runnable { refreshPreview() }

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

    private fun effectiveBg(): Int = if (style.bgFromPhoto && photo != null) compPhotoColor(photo) else style.bg

    // ------------------------------------------------------------------ the screen

    private fun showMain() {
        swatchUpdaters.clear()
        val preset = COMP_PRESETS[presetIdx]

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

        col.addView(tv("Compilation video", 22, Color.WHITE, true))
        col.addView(tv("One photo, up to $COMP_MAX_SONGS songs, one video.", 13, grey).apply { setPadding(0, dp(2), 0, 0) })
        col.addView(tv("Back to song video", 13, Color.WHITE).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { if (!rendering) finish() }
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

        // ---- photo
        col.addView(section("PHOTO"))
        val photoRow = rowBase()
        val pvl = tv(if (photoName.isEmpty()) "Choose" else photoName, 14, grey).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(180)
        }
        photoValue = pvl
        photoRow.addView(labelCell("Photo (left side)"))
        photoRow.addView(pvl)
        photoRow.setOnClickListener { if (!rendering) pickPhoto() }
        col.addView(photoRow)

        // ---- title texts
        col.addView(section("TEXT (LEAVE EMPTY TO HIDE)"))
        col.addView(textField("Title, small line 1", style.line1) { style = style.copy(line1 = it); schedulePreview() })
        col.addView(textField("Title, small line 2", style.line2) { style = style.copy(line2 = it); schedulePreview() })
        col.addView(textField("Title, big line", style.line3) { style = style.copy(line3 = it); schedulePreview() })
        col.addView(textField("Header above the songs", style.header) { style = style.copy(header = it); schedulePreview() })

        // ---- songs
        col.addView(section("SONGS"))
        val si = tv("", 13, grey).apply { setPadding(0, dp(2), 0, dp(2)) }
        songsInfo = si
        col.addView(si)
        val an = tv("", 12, grey).apply { setPadding(0, 0, 0, dp(4)) }
        audioNote = an
        col.addView(an)
        val sb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        songsBox = sb
        col.addView(sb)
        col.addView(btn("Add songs", false) { pickSongs() })
        col.addView(tv(
            "Songs play in the order shown. Use the arrows to move a song up or down, tap a name to change how it is written in the list. " +
                "Any song type works: MP3, m4a, FLAC, WAV, OGG, mono or stereo, any sample rate.",
            12, grey
        ).apply { setPadding(0, dp(8), 0, 0) })
        rebuildSongs()

        // ---- colours
        val shown = fields.filter { it.id in preset.roles }
        if (shown.isNotEmpty()) {
            col.addView(section("COLORS"))
            for (f in shown) col.addView(colorRow(f))
        }

        // ---- fonts
        col.addView(section("FONT"))
        col.addView(fontRow(true))
        col.addView(fontRow(false))

        // ---- size
        col.addView(section("VIDEO SIZE"))
        col.addView(sizeRow())

        col.addView(tv("Reset to default", 13, grey).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(16), 0, dp(6))
            setOnClickListener {
                if (!rendering) {
                    style = COMP_PRESETS[presetIdx].defaults
                    showMain()
                }
            }
        })

        val bc = btn("Create video", true) { create() }.apply { layoutParams = lp(MATCH, WRAP, 18) }
        btnCreate = bc
        col.addView(bc)

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF222222.toInt())
            visibility = if (rendering) View.VISIBLE else View.GONE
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

    // ------------------------------------------------------------------ rows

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

    private fun textField(label: String, initial: String, onText: (String) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(MATCH, WRAP, 8)
        }
        box.addView(tv(label, 12, grey))
        val et = EditText(this).apply {
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF666666.toInt())
            hint = "(empty)"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = rounded(0xFF1A1A1A.toInt(), 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(MATCH, WRAP, 4)
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!rendering) onText(s?.toString() ?: "")
            }
        })
        box.addView(et)
        return box
    }

    private fun colorRow(f: CField): View {
        val row = rowBase()
        fun shownColor(): Int = if (f.id == "bg") effectiveBg() else f.read(style)
        val sw = View(this).apply {
            background = swatchDrawable(shownColor())
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        row.addView(labelCell(f.label))
        if (f.id == "bg") {
            val tag = tv(if (style.bgFromPhoto) "photo colour" else "", 12, grey).apply { setPadding(0, 0, dp(10), 0) }
            row.addView(tag)
            swatchUpdaters.add {
                tag.text = if (style.bgFromPhoto) "photo colour" else ""
                sw.background = swatchDrawable(shownColor())
            }
        } else {
            swatchUpdaters.add { sw.background = swatchDrawable(shownColor()) }
        }
        row.addView(sw)
        row.setOnClickListener { if (!rendering) pickColor(f) }
        return row
    }

    private fun updateSwatches() {
        for (u in swatchUpdaters) u()
    }

    private fun fontLabel(title: Boolean): String {
        val k = if (title) style.titleFont else style.listFont
        return when (k) {
            "sans" -> "Sans"
            "serif" -> if (title) "Serif (default)" else "Serif"
            "mono" -> "Mono"
            "script" -> "Script"
            "cond" -> "Condensed"
            "roboto" -> "Roboto (default)"
            "custom" -> (if (title) style.titleFontName else style.listFontName).ifBlank { "My font" }
            else -> k
        }
    }

    private fun fontRow(title: Boolean): View {
        val row = rowBase()
        val v = tv(fontLabel(title), 14, grey)
        if (title) titleFontValue = v else listFontValue = v
        row.addView(labelCell(if (title) "Title font" else "List font"))
        row.addView(v)
        row.setOnClickListener { if (!rendering) pickFont(title) }
        return row
    }

    private fun sizeText() = if (full4k) "4K  3840 x 2160" else "Full HD  1920 x 1080"

    private fun sizeRow(): View {
        val row = rowBase()
        val v = tv(sizeText(), 14, grey)
        row.addView(labelCell("Size"))
        row.addView(v)
        row.setOnClickListener {
            if (rendering) return@setOnClickListener
            val d = darkDialog()
            val box = dialogBox()
            box.addView(tv("Video size", 17, Color.WHITE, true))
            box.addView(optionRow("4K  3840 x 2160 (sharpest)", full4k) {
                full4k = true
                v.text = sizeText()
                d.dismiss()
            })
            box.addView(optionRow("Full HD  1920 x 1080 (smaller file)", !full4k) {
                full4k = false
                v.text = sizeText()
                d.dismiss()
            })
            box.addView(tv(
                "A compilation can be an hour long, so the file can get big. Full HD makes a much smaller file. " +
                    "If the phone's video chip cannot do 4K it steps down by itself.",
                12, grey
            ).apply { setPadding(dp(8), dp(4), dp(8), dp(8)) })
            showDialog(d, box)
        }
        return row
    }

    // ------------------------------------------------------------------ songs list

    private fun rebuildSongs() {
        val box = songsBox ?: return
        box.removeAllViews()
        var total = 0L
        for (s0 in items) total += s0.audio.durationUs / 1000L
        songsInfo?.text = if (items.isEmpty()) "No songs yet (up to $COMP_MAX_SONGS)."
        else "${items.size} of $COMP_MAX_SONGS songs, ${fmtDur(total)} in total"
        val an = audioNote
        if (an != null) {
            if (items.isEmpty()) {
                an.text = ""
            } else if (CompilationRenderer.canCopy(items.map { it.audio })) {
                an.text = "Audio: kept exactly as it is in your files."
                an.setTextColor(0xFF6FBF73.toInt())
            } else {
                an.text = "Audio: these songs differ in type or settings, so they are converted once into one high-quality " +
                    "AAC track (256 kbps, stereo). This takes a little longer."
                an.setTextColor(0xFFE0A040.toInt())
            }
        }

        for ((i, item) in items.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(card, 12)
                setPadding(dp(12), dp(2), dp(2), dp(2))
                layoutParams = lp(MATCH, WRAP, 6)
            }
            row.addView(tv("${i + 1}", 14, grey).apply { minWidth = dp(24) })
            row.addView(tv(item.title, 15, Color.WHITE).apply {
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(4), dp(14), dp(8), dp(14))
                setOnClickListener { if (!rendering) rename(i) }
            })
            row.addView(tv(fmtDur(item.audio.durationUs / 1000L), 12, grey).apply { setPadding(0, 0, dp(4), 0) })
            row.addView(smallButton("▲", i > 0) { move(i, -1) })
            row.addView(smallButton("▼", i < items.size - 1) { move(i, 1) })
            row.addView(smallButton("✕", true) { remove(i) })
            box.addView(row)
        }
    }

    private fun smallButton(label: String, enabled: Boolean, onClick: () -> Unit) =
        tv(label, 17, if (enabled) Color.WHITE else 0xFF3A3A3A.toInt()).apply {
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(48)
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
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv("Name in the list", 17, Color.WHITE, true))
        val et = EditText(this).apply {
            setText(items[i].title)
            setSelectAllOnFocus(true)
            setTextColor(Color.WHITE)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = rounded(0xFF1A1A1A.toInt(), 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(MATCH, WRAP, 12)
        }
        box.addView(et)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(tv("Cancel", 15, grey).apply {
            setPadding(dp(12), dp(14), dp(12), dp(6))
            setOnClickListener { d.dismiss() }
        })
        actions.addView(tv("OK", 15, Color.WHITE, true).apply {
            setPadding(dp(16), dp(14), dp(4), dp(6))
            setOnClickListener {
                if (i < items.size) {
                    val t = et.text.toString().trim()
                    if (t.isNotEmpty()) items[i].title = t
                }
                d.dismiss()
                rebuildSongs()
                refreshPreview()
            }
        })
        box.addView(actions)
        showDialog(d, box)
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

    /** The colour screen: a gradient pad (saturation / brightness), a rainbow bar for the hue, a hex box and a few quick colours. */
    private fun pickColor(f: CField) {
        val current = if (f.id == "bg") effectiveBg() else f.read(style)
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv(f.label, 17, Color.WHITE, true))

        if (f.id == "bg") {
            val hasPhoto = photo != null
            val label = if (hasPhoto) "Use the colour of my photo" else "Use the colour of my photo (choose a photo first)"
            box.addView(optionRow(label, style.bgFromPhoto && hasPhoto) {
                if (hasPhoto) {
                    style = style.copy(bgFromPhoto = true)
                    updateSwatches()
                    refreshPreview()
                    d.dismiss()
                }
            })
        }

        val hsv = FloatArray(3)
        Color.colorToHSV(current, hsv)
        val sv = SatValView(this).apply {
            hue = hsv[0]
            sat = hsv[1]
            bri = hsv[2]
            layoutParams = lp(MATCH, dp(190), 10)
        }
        val hueBar = HueBarView(this).apply {
            hue = hsv[0]
            layoutParams = lp(MATCH, dp(32), 12)
        }
        box.addView(sv)
        box.addView(hueBar)

        val swatch = View(this).apply {
            background = swatchDrawable(current)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val hex = EditText(this).apply {
            setText(String.format(Locale.ROOT, "#%06X", current and 0xFFFFFF))
            setTextColor(Color.WHITE)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = rounded(0xFF1A1A1A.toInt(), 10)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) }
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(MATCH, WRAP, 12)
        }
        line.addView(swatch)
        line.addView(hex)
        box.addView(line)
        val err = tv("", 12, 0xFFE05555.toInt())
        box.addView(err)

        var busy = false
        fun picked(): Int = Color.HSVToColor(floatArrayOf(sv.hue, sv.sat, sv.bri))
        fun showPicked() {
            val c = picked()
            swatch.background = swatchDrawable(c)
            busy = true
            hex.setText(String.format(Locale.ROOT, "#%06X", c and 0xFFFFFF))
            busy = false
            err.text = ""
        }
        sv.onChange = { showPicked() }
        hueBar.onChange = {
            sv.hue = hueBar.hue
            sv.invalidate()
            showPicked()
        }
        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (busy) return
                val raw = (s?.toString() ?: "").trim()
                if (raw.length != 7 || !raw.startsWith("#")) return
                try {
                    val parsed = Color.parseColor(raw) or 0xFF000000.toInt()
                    val h3 = FloatArray(3)
                    Color.colorToHSV(parsed, h3)
                    sv.hue = h3[0]; sv.sat = h3[1]; sv.bri = h3[2]
                    hueBar.hue = h3[0]
                    sv.invalidate()
                    hueBar.invalidate()
                    swatch.background = swatchDrawable(parsed)
                    err.text = ""
                } catch (_: Exception) {
                }
            }
        })

        // a few quick colours
        val quick = listOf(0xFF000000, 0xFF1A1A1A, 0xFF4D4D4D, 0xFFB3B3B3, 0xFFFFFFFF, 0xFF0D1B2A, 0xFF2A0D14).map { it.toInt() }
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = lp(MATCH, WRAP, 10)
        }
        for (q in quick) {
            quickRow.addView(View(this).apply {
                background = swatchDrawable(q)
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                setOnClickListener {
                    val h3 = FloatArray(3)
                    Color.colorToHSV(q, h3)
                    sv.hue = h3[0]; sv.sat = h3[1]; sv.bri = h3[2]
                    hueBar.hue = h3[0]
                    sv.invalidate()
                    hueBar.invalidate()
                    showPicked()
                }
            })
        }
        box.addView(quickRow)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(tv("Cancel", 15, grey).apply {
            setPadding(dp(12), dp(14), dp(12), dp(6))
            setOnClickListener { d.dismiss() }
        })
        actions.addView(tv("Apply", 15, Color.WHITE, true).apply {
            setPadding(dp(16), dp(14), dp(4), dp(6))
            setOnClickListener {
                val raw = hex.text.toString().trim()
                try {
                    val parsed = Color.parseColor(if (raw.startsWith("#")) raw else "#$raw") or 0xFF000000.toInt()
                    var ns = f.write(style, parsed)
                    if (f.id == "bg") ns = ns.copy(bgFromPhoto = false)
                    style = ns
                    updateSwatches()
                    refreshPreview()
                    d.dismiss()
                } catch (_: Exception) {
                    err.text = "Use 6 hex digits, like #F0A546"
                }
            }
        })
        box.addView(actions)
        showDialog(d, ScrollView(this).apply { addView(box) })
    }

    private fun pickFont(title: Boolean) {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv(if (title) "Title font" else "List font", 17, Color.WHITE, true))
        val opts = if (title) listOf("serif" to "Serif (default)", "sans" to "Sans", "cond" to "Condensed", "mono" to "Mono", "script" to "Script")
        else listOf("roboto" to "Roboto (default)", "cond" to "Condensed", "serif" to "Serif", "mono" to "Mono")
        val cur = if (title) style.titleFont else style.listFont
        for ((k, n) in opts) {
            box.addView(optionRow(n, cur == k) {
                style = if (title) style.copy(titleFont = k) else style.copy(listFont = k)
                titleFontValue?.text = fontLabel(true)
                listFontValue?.text = fontLabel(false)
                refreshPreview()
                d.dismiss()
            })
        }
        box.addView(optionRow("Use my own font file (.ttf / .otf)", cur == "custom") {
            d.dismiss()
            fontForTitle = title
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RC_FONT
            )
        })
        showDialog(d, box)
    }

    private fun showProblems(lines: List<String>) {
        val d = darkDialog()
        val box = dialogBox()
        box.addView(tv("Some files were not added", 17, Color.WHITE, true))
        val msg = lines.joinToString("\n\n") { "•  $it" }
        box.addView(ScrollView(this).apply {
            layoutParams = lp(MATCH, WRAP, 10)
            addView(tv(msg, 14, 0xFFCCCCCC.toInt()))
        })
        box.addView(tv("OK", 15, Color.WHITE, true).apply {
            gravity = Gravity.END
            setPadding(dp(16), dp(16), dp(8), dp(6))
            setOnClickListener { d.dismiss() }
        })
        showDialog(d, box)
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
            return names.mapIndexed { i, n -> CompSong(n, i * 215_000L) }
        }
        val out = ArrayList<CompSong>()
        var start = 0L
        for (s0 in items) {
            out.add(CompSong(s0.title, start))
            start += s0.audio.durationUs / 1000L
        }
        return out
    }

    private fun refreshPreview() {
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
                runOnUiThread { status?.text = "Saving to your Gallery…" }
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
