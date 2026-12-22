package com.songvideo.app

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * The look of the whole app in one place: colours, icons, cards, rows, chips, buttons, bottom sheets.
 * Both screens (MainActivity, CompilationActivity) build their layouts from this kit, so the app looks like one app.
 * Everything is drawn in code (no image files, no libraries). The base is pure #000000.
 */
object UiColors {
    const val BG = 0xFF000000.toInt()          // pure black, always
    const val SURFACE = 0xFF0F0F12.toInt()     // cards
    const val SURFACE2 = 0xFF18181C.toInt()    // inputs, chips, tiles
    const val SHEET = 0xFF111115.toInt()       // bottom sheets
    const val LINE = 0xFF222228.toInt()        // thin dividers and outlines
    const val T1 = 0xFFF5F5F7.toInt()          // main text
    const val T2 = 0xFF9C9CA6.toInt()          // second text
    const val T3 = 0xFF62626C.toInt()          // quiet text
    const val ACC1 = 0xFF8B6BFF.toInt()        // brand gradient: violet ...
    const val ACC2 = 0xFF3F8CFF.toInt()        // ... to blue
    const val OK = 0xFF4ADE80.toInt()
    const val WARN = 0xFFF5B342.toInt()
    const val BAD = 0xFFFF6B6B.toInt()
}

/** Icon ids for [IconDrawable]. */
object Ic {
    const val NOTE = 0
    const val LIST = 1
    const val BACK = 2
    const val CHEVRON = 3
    const val CHECK = 4
    const val PALETTE = 5
    const val FONT = 6
    const val IMAGE = 7
    const val PLUS = 8
    const val CLOSE = 9
    const val UP = 10
    const val DOWN = 11
    const val SPARKLE = 12
    const val FRAME = 13
    const val PLAY = 14
    const val PENCIL = 15
    const val FILM = 16
}

/** A crisp line icon drawn from a 24 x 24 grid, in any colour and size. */
class IconDrawable(private val kind: Int, tint: Int) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = tint
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = tint
    }
    private val p = Path()
    private val r = RectF()

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = minOf(b.width(), b.height()) / 24f
        c.save()
        c.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        c.scale(s, s)
        stroke.strokeWidth = 2f
        p.reset()
        when (kind) {
            Ic.BACK -> { p.moveTo(15f, 5f); p.lineTo(8f, 12f); p.lineTo(15f, 19f); c.drawPath(p, stroke) }
            Ic.CHEVRON -> { p.moveTo(9f, 5f); p.lineTo(16f, 12f); p.lineTo(9f, 19f); c.drawPath(p, stroke) }
            Ic.CHECK -> { p.moveTo(5f, 12.5f); p.lineTo(10f, 17.5f); p.lineTo(19f, 7f); c.drawPath(p, stroke) }
            Ic.PLUS -> { c.drawLine(12f, 5f, 12f, 19f, stroke); c.drawLine(5f, 12f, 19f, 12f, stroke) }
            Ic.CLOSE -> { c.drawLine(6f, 6f, 18f, 18f, stroke); c.drawLine(18f, 6f, 6f, 18f, stroke) }
            Ic.UP -> { p.moveTo(6f, 15f); p.lineTo(12f, 9f); p.lineTo(18f, 15f); c.drawPath(p, stroke) }
            Ic.DOWN -> { p.moveTo(6f, 9f); p.lineTo(12f, 15f); p.lineTo(18f, 9f); c.drawPath(p, stroke) }
            Ic.NOTE -> {
                c.drawCircle(8f, 17.5f, 3.2f, fill)
                c.drawLine(11.2f, 17.5f, 11.2f, 5f, stroke)
                p.moveTo(11.2f, 5f); p.cubicTo(13.5f, 6.5f, 17f, 7f, 18f, 11f)
                c.drawPath(p, stroke)
            }
            Ic.LIST -> {
                c.drawLine(4f, 7f, 15f, 7f, stroke)
                c.drawLine(4f, 12f, 15f, 12f, stroke)
                c.drawLine(4f, 17f, 10f, 17f, stroke)
                c.drawCircle(17.5f, 17f, 2.4f, fill)
                c.drawLine(19.9f, 17f, 19.9f, 10f, stroke)
            }
            Ic.PALETTE -> {
                c.drawCircle(12f, 12f, 8.5f, stroke)
                c.drawCircle(8.7f, 10.5f, 1.4f, fill)
                c.drawCircle(12f, 7.8f, 1.4f, fill)
                c.drawCircle(15.5f, 10.2f, 1.4f, fill)
                c.drawCircle(9.5f, 14.8f, 1.4f, fill)
            }
            Ic.FONT -> {
                val t = Paint(Paint.ANTI_ALIAS_FLAG)
                t.color = fill.color
                t.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                t.textSize = 17f
                t.textAlign = Paint.Align.CENTER
                c.drawText("Aa", 12f, 17.2f, t)
            }
            Ic.IMAGE -> {
                r.set(4f, 5f, 20f, 19f)
                c.drawRoundRect(r, 2.5f, 2.5f, stroke)
                c.drawCircle(9f, 10f, 1.6f, fill)
                p.moveTo(5f, 18f); p.lineTo(10f, 13f); p.lineTo(13.5f, 16.5f); p.lineTo(15.5f, 14.5f); p.lineTo(19f, 18f)
                c.drawPath(p, stroke)
            }
            Ic.SPARKLE -> {
                p.moveTo(12f, 3f); p.lineTo(14.2f, 9.8f); p.lineTo(21f, 12f); p.lineTo(14.2f, 14.2f)
                p.lineTo(12f, 21f); p.lineTo(9.8f, 14.2f); p.lineTo(3f, 12f); p.lineTo(9.8f, 9.8f); p.close()
                c.drawPath(p, fill)
            }
            Ic.FRAME -> {
                p.moveTo(4f, 9f); p.lineTo(4f, 4f); p.lineTo(9f, 4f)
                p.moveTo(15f, 4f); p.lineTo(20f, 4f); p.lineTo(20f, 9f)
                p.moveTo(20f, 15f); p.lineTo(20f, 20f); p.lineTo(15f, 20f)
                p.moveTo(9f, 20f); p.lineTo(4f, 20f); p.lineTo(4f, 15f)
                c.drawPath(p, stroke)
            }
            Ic.PLAY -> {
                p.moveTo(8f, 5.5f); p.lineTo(19f, 12f); p.lineTo(8f, 18.5f); p.close()
                c.drawPath(p, fill)
            }
            Ic.PENCIL -> {
                p.moveTo(4f, 20f); p.lineTo(4f, 16f); p.lineTo(15f, 5f); p.lineTo(19f, 9f); p.lineTo(8f, 20f); p.close()
                c.drawPath(p, stroke)
            }
            Ic.FILM -> {
                r.set(3.5f, 5.5f, 20.5f, 18.5f)
                c.drawRoundRect(r, 3f, 3f, stroke)
                p.moveTo(10f, 9f); p.lineTo(15f, 12f); p.lineTo(10f, 15f); p.close()
                c.drawPath(p, fill)
            }
        }
        c.restore()
    }

    override fun setAlpha(a: Int) { stroke.alpha = a; fill.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { stroke.colorFilter = f; fill.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** A round on/off switch that slides. */
class ToggleView(ctx: Context) : View(ctx) {
    var checked = false
        private set
    var onToggle: ((Boolean) -> Unit)? = null
    private var t = 0f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val r = RectF()
    private val d = resources.displayMetrics.density

    fun setCheckedNow(v: Boolean) {
        checked = v
        t = if (v) 1f else 0f
        invalidate()
    }

    init {
        setOnClickListener {
            checked = !checked
            ValueAnimator.ofFloat(t, if (checked) 1f else 0f).apply {
                duration = 140
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
            onToggle?.invoke(checked)
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((50 * d).toInt(), (30 * d).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val off = UiColors.SURFACE2
        val on = UiColors.ACC1
        track.color = Color.rgb(
            (Color.red(off) + (Color.red(on) - Color.red(off)) * t).toInt(),
            (Color.green(off) + (Color.green(on) - Color.green(off)) * t).toInt(),
            (Color.blue(off) + (Color.blue(on) - Color.blue(off)) * t).toInt()
        )
        r.set(0f, 0f, w, h)
        c.drawRoundRect(r, h / 2f, h / 2f, track)
        val pad = 3f * d
        val rad = h / 2f - pad
        val cx = pad + rad + (w - 2 * pad - 2 * rad) * t
        c.drawCircle(cx, h / 2f, rad, thumb)
    }
}

class Ui(private val ctx: Context) {

    private val d = ctx.resources.displayMetrics.density
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(v: Int) = (v * d).toInt()
    fun dpf(v: Float) = v * d

    // ------------------------------------------------------------------ basics

    /** weight 0 = regular, 1 = medium, 2 = bold */
    fun text(t: CharSequence, sp: Float, color: Int, weight: Int = 0): TextView = TextView(ctx).apply {
        text = t
        textSize = sp
        setTextColor(color)
        includeFontPadding = false
        typeface = when (weight) {
            1 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            2 -> Typeface.create("sans-serif", Typeface.BOLD)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }

    fun fill(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 1) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp.toFloat())
        if (strokeColor != 0) setStroke(dp(strokeDp), strokeColor)
    }

    fun brandGradient(radiusDp: Int) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(UiColors.ACC1, UiColors.ACC2)
    ).apply { cornerRadius = dpf(radiusDp.toFloat()) }

    /** Press feedback: a light ripple over [base]. A null mask makes it follow the view (for rows inside a card). */
    fun ripple(base: Drawable?, radiusDp: Int = 0, color: Int = 0x26FFFFFF): RippleDrawable {
        val mask: Drawable = if (radiusDp > 0) fill(Color.WHITE, radiusDp) else ColorDrawable(Color.WHITE)
        return RippleDrawable(ColorStateList.valueOf(color), base, mask)
    }

    fun lp(w: Int, h: Int, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    fun spacer(h: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(MATCH, dp(h)) }

    fun hairline() = View(ctx).apply {
        setBackgroundColor(UiColors.LINE)
        layoutParams = LinearLayout.LayoutParams(MATCH, 1)
    }

    fun icon(kind: Int, color: Int, sizeDp: Int): ImageView = ImageView(ctx).apply {
        setImageDrawable(IconDrawable(kind, color))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** A rounded square holding an icon, tinted with [tint]. */
    fun tile(kind: Int, tint: Int, sizeDp: Int = 34): FrameLayout = FrameLayout(ctx).apply {
        background = fill((tint and 0xFFFFFF) or 0x2E000000, 10)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        val ic = ImageView(ctx).apply { setImageDrawable(IconDrawable(kind, tint)) }
        addView(ic, FrameLayout.LayoutParams(dp(sizeDp * 55 / 100), dp(sizeDp * 55 / 100), Gravity.CENTER))
    }

    fun iconButton(kind: Int, color: Int = UiColors.T1, onClick: () -> Unit): ImageView = ImageView(ctx).apply {
        setImageDrawable(IconDrawable(kind, color))
        scaleType = ImageView.ScaleType.CENTER
        setPadding(dp(11), dp(11), dp(11), dp(11))
        background = ripple(null, 22)
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    // ------------------------------------------------------------------ bars, headings

    /** Top bar: back arrow, title and (optionally) a smaller line under it. */
    fun appBar(title: String, onBack: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(4), dp(16), dp(4))
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(56))
        addView(iconButton(Ic.BACK) { onBack() })
        addView(text(title, 20f, UiColors.T1, 2).apply {
            setPadding(dp(4), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
    }

    fun sectionLabel(t: String) = text(t, 12f, UiColors.T3, 2).apply {
        letterSpacing = 0.12f
        setPadding(dp(4), 0, 0, 0)
        layoutParams = lp(MATCH, WRAP, 24, 8)
    }

    fun note(t: CharSequence, color: Int = UiColors.T3) = text(t, 12.5f, color).apply {
        setLineSpacing(0f, 1.15f)
        setPadding(dp(6), 0, dp(6), 0)
        layoutParams = lp(MATCH, WRAP, 8)
    }

    // ------------------------------------------------------------------ cards and rows

    /** A card that holds rows separated by thin lines. */
    class Group(val card: LinearLayout, private val ui: Ui) {
        private var n = 0
        fun add(v: View): Group {
            if (n > 0) card.addView(View(card.context).apply {
                setBackgroundColor(UiColors.LINE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { leftMargin = ui.dp(16) }
            })
            card.addView(v)
            n++
            return this
        }
    }

    fun group(): Group {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = fill(UiColors.SURFACE, 18, UiColors.LINE)
            clipToOutline = true
            layoutParams = lp(MATCH, WRAP)
        }
        return Group(card, this)
    }

    class RowView(val root: LinearLayout, val value: TextView?, val swatch: View?)

    private fun rowShell(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ripple(null)
    }

    /** Settings row: icon tile, label, value on the right, arrow. */
    fun row(kind: Int, tint: Int, label: String, value: String?, onClick: (() -> Unit)?): RowView {
        val r = rowShell()
        r.addView(tile(kind, tint))
        r.addView(text(label, 16f, UiColors.T1).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) }
        })
        var v: TextView? = null
        if (value != null) {
            v = text(value, 14f, UiColors.T2).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.42f).toInt()
                setPadding(dp(8), 0, dp(6), 0)
            }
            r.addView(v)
        }
        if (onClick != null) {
            r.addView(icon(Ic.CHEVRON, UiColors.T3, 16))
            r.setOnClickListener { onClick() }
        } else {
            r.background = null
        }
        return RowView(r, v, null)
    }

    private fun swatchBg(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(9f)
        setStroke(dp(1), 0x44FFFFFF)
    }

    private fun hex(c: Int) = String.format(java.util.Locale.ROOT, "#%06X", c and 0xFFFFFF)

    /** Colour row: the colour itself as a swatch on the left, its hex code on the right. */
    fun colorRow(label: String, color: Int, onClick: () -> Unit): RowView {
        val r = rowShell()
        val sw = View(ctx).apply {
            background = swatchBg(color)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        }
        r.addView(sw)
        r.addView(text(label, 16f, UiColors.T1).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) }
        })
        val v = text(hex(color), 13.5f, UiColors.T2).apply {
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), 0, dp(6), 0)
        }
        r.addView(v)
        r.addView(icon(Ic.CHEVRON, UiColors.T3, 16))
        r.setOnClickListener { onClick() }
        return RowView(r, v, sw)
    }

    fun setRowColor(row: RowView, color: Int) {
        row.swatch?.background = swatchBg(color)
        row.value?.text = hex(color)
    }

    /** Row with an on/off switch. */
    fun switchRow(kind: Int, tint: Int, label: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val r = rowShell()
        r.background = null
        r.addView(tile(kind, tint))
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12); rightMargin = dp(10) }
        }
        col.addView(text(label, 16f, UiColors.T1))
        col.addView(text(sub, 12.5f, UiColors.T2).apply { setPadding(0, dp(2), 0, 0) })
        r.addView(col)
        val tg = ToggleView(ctx)
        tg.setCheckedNow(checked)
        tg.onToggle = onChange
        r.addView(tg)
        return r
    }

    // ------------------------------------------------------------------ buttons, chips

    fun primaryButton(label: String, onClick: () -> Unit): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(UiColors.T3, Color.WHITE)
        ))
        val off = fill(UiColors.SURFACE2, 28)
        val on = ripple(brandGradient(28), 28, 0x33FFFFFF)
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), off)
            addState(intArrayOf(), on)
        }
        stateListAnimator = null
        elevation = 0f
        minHeight = dp(56)
        minimumHeight = dp(56)
        setPadding(dp(20), 0, dp(20), 0)
        setOnClickListener { onClick() }
        layoutParams = lp(MATCH, dp(56), 0)
    }

    fun secondaryButton(label: String, onClick: () -> Unit): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(UiColors.T1)
        background = ripple(fill(UiColors.SURFACE2, 26), 26)
        stateListAnimator = null
        elevation = 0f
        minHeight = dp(52)
        minimumHeight = dp(52)
        setOnClickListener { onClick() }
        layoutParams = lp(MATCH, dp(52), 0)
    }

    fun linkButton(label: String, color: Int = UiColors.T2, onClick: () -> Unit): TextView =
        text(label, 14f, color, 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = ripple(null, 12)
            layoutParams = lp(MATCH, WRAP, 10)
            setOnClickListener { onClick() }
        }

    fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, 14.5f, if (selected) Color.WHITE else UiColors.T2, 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), 0, dp(18), 0)
            background = if (selected) ripple(brandGradient(20), 20, 0x33FFFFFF)
            else ripple(fill(UiColors.SURFACE2, 20, UiColors.LINE), 20)
            layoutParams = LinearLayout.LayoutParams(WRAP, dp(40)).apply { rightMargin = dp(8) }
            setOnClickListener { onClick() }
        }

    fun chipsRow(chips: List<View>): HorizontalScrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        layoutParams = lp(MATCH, WRAP)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in chips) row.addView(c)
        addView(row)
    }

    /** Slim progress bar with the brand gradient. */
    fun progressBar(): ProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        val bg = fill(UiColors.SURFACE2, 4)
        val fg = ClipDrawable(brandGradient(4), Gravity.START, ClipDrawable.HORIZONTAL)
        progressDrawable = LayerDrawable(arrayOf(bg, fg)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        layoutParams = lp(MATCH, dp(8), 10)
    }

    /** A single-line text input that sits inside a card row: small label on top, the text under it. */
    fun inputRow(label: String, initial: String, hint: String, onText: (String) -> Unit): LinearLayout {
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
        }
        r.addView(text(label, 12f, UiColors.T3, 1))
        val et = EditText(ctx).apply {
            setText(initial)
            setTextColor(UiColors.T1)
            setHintTextColor(UiColors.T3)
            this.hint = hint
            textSize = 16f
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = null
            setPadding(0, dp(4), 0, dp(8))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { onText(s?.toString() ?: "") }
            })
        }
        r.addView(et)
        return r
    }

    // ------------------------------------------------------------------ bottom sheets

    class Sheet(val dialog: Dialog, val body: LinearLayout, private val root: View) {
        fun show() {
            dialog.setContentView(root)
            dialog.window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.65f)
            }
            dialog.show()
        }
        fun dismiss() = dialog.dismiss()
    }

    /** A panel that slides up from the bottom. Put content into [Sheet.body], then call show(). */
    fun sheet(title: String?): Sheet {
        val dlg = Dialog(ctx)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.setCanceledOnTouchOutside(true)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val top = dpf(26f)
            background = GradientDrawable().apply {
                setColor(UiColors.SHEET)
                cornerRadii = floatArrayOf(top, top, top, top, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(18), dp(10), dp(18), dp(22))
        }
        root.addView(View(ctx).apply {
            background = fill(UiColors.LINE, 2)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) }
        })
        if (title != null) root.addView(text(title, 20f, UiColors.T1, 2).apply { setPadding(dp(2), 0, 0, dp(8)) })
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP))
        return Sheet(dlg, body, root)
    }

    /** One choice inside a sheet. A tick on the right marks the current one. [face] shows the label in that font. */
    fun option(label: String, sub: String?, selected: Boolean, face: Typeface? = null, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = ripple(null, 12)
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            }
            col.addView(text(label, 17f, if (selected) UiColors.T1 else 0xFFC8C8D0.toInt(), if (selected) 1 else 0).apply {
                if (face != null) typeface = face
            })
            if (sub != null) col.addView(text(sub, 12.5f, UiColors.T2).apply { setPadding(0, dp(3), 0, 0) })
            addView(col)
            if (selected) addView(icon(Ic.CHECK, UiColors.ACC1, 22))
            setOnClickListener { onClick() }
        }

    /** The pale panel that holds a long explanation inside a sheet. */
    fun sheetNote(t: String) = text(t, 13f, UiColors.T2).apply {
        setLineSpacing(0f, 1.15f)
        setPadding(dp(4), dp(10), dp(4), dp(4))
    }

    // ------------------------------------------------------------------ the bottom bar (Create / progress / result)

    /** The fixed bar at the bottom of a screen. It shows one of: the Create button, the progress of a running render, or the result. */
    class RenderDock(
        val root: LinearLayout,
        val progressBox: LinearLayout,
        val status: TextView,
        val bar: ProgressBar,
        val resultBox: LinearLayout,
        private val resultIcon: ImageView,
        private val resultTitle: TextView,
        private val resultDetail: TextView,
        val open: Button,
        val create: Button,
        private val createLabel: String
    ) {
        fun idle() {
            progressBox.visibility = View.GONE
            resultBox.visibility = View.GONE
            create.isEnabled = true
            create.text = createLabel
        }

        fun rendering() {
            bar.progress = 0
            status.text = "Starting\u2026"
            progressBox.visibility = View.VISIBLE
            resultBox.visibility = View.GONE
            create.isEnabled = false
            create.text = "Making your video\u2026"
        }

        fun finished(ok: Boolean, title: String, detail: String) {
            progressBox.visibility = View.GONE
            resultBox.visibility = View.VISIBLE
            resultIcon.setImageDrawable(IconDrawable(if (ok) Ic.CHECK else Ic.CLOSE, if (ok) UiColors.OK else UiColors.BAD))
            resultTitle.text = title
            resultDetail.text = detail
            open.visibility = if (ok) View.VISIBLE else View.GONE
            create.isEnabled = true
            create.text = createLabel
        }
    }

    fun renderDock(createLabel: String, onCreate: () -> Unit, onOpen: () -> Unit): RenderDock {
        val outer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiColors.BG)
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        outer.addView(hairline())
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        outer.addView(inner)

        // while rendering
        val progressBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = lp(MATCH, WRAP, 0, 12)
        }
        val status = text("", 15f, UiColors.T1, 1)
        val bar = progressBar()
        progressBox.addView(status)
        progressBox.addView(bar)
        progressBox.addView(text("You can leave the app. It keeps going in the background and shows its progress in a notification.", 12f, UiColors.T3).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(8), 0, 0)
        })
        inner.addView(progressBox)

        // when finished
        val resultBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = fill(UiColors.SURFACE, 16, UiColors.LINE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = lp(MATCH, WRAP, 0, 12)
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val resultIcon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = fill(UiColors.SURFACE2, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        }
        head.addView(resultIcon)
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) }
        }
        val rt = text("", 16f, UiColors.T1, 1)
        val rd = text("", 12.5f, UiColors.T2).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(3), 0, 0)
        }
        texts.addView(rt)
        texts.addView(rd)
        head.addView(texts)
        resultBox.addView(head)
        val open = secondaryButton("Open video", onOpen).apply { layoutParams = lp(MATCH, dp(48), 12) }
        resultBox.addView(open)
        inner.addView(resultBox)

        val create = primaryButton(createLabel, onCreate)
        inner.addView(create)
        return RenderDock(outer, progressBox, status, bar, resultBox, resultIcon, rt, rd, open, create, createLabel)
    }

    // ------------------------------------------------------------------ misc

    /** Fades a freshly built screen in. */
    fun fadeIn(v: View) {
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(170).start()
    }

    fun fmtMs(ms: Long): String {
        val t = (ms / 1000L).toInt()
        val h = t / 3600
        val m = (t / 60) % 60
        val s = t % 60
        return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
    }
}
