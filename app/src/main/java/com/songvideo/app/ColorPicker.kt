package com.songvideo.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import java.util.Locale

/**
 * Free colour chooser: a square (left = white ... right = pure colour, top = bright ... bottom = black),
 * a rainbow bar for the hue, a hex box and one row of quick colours.
 * It is used by every colour row in the app (MainActivity.pickColor).
 */

/** The big square: horizontal = saturation, vertical = brightness. */
class SatValBox(ctx: Context) : View(ctx) {
    var hue = 0f
        set(v) { field = v; rebuild(); invalidate() }
    var sat = 1f
    var value = 1f
    var onChange: (() -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val box = RectF()
    private val radius = 12f * resources.displayMetrics.density

    private fun rebuild() {
        if (width == 0 || height == 0) return
        val pure = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        fill.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, Color.WHITE, pure, Shader.TileMode.CLAMP)
        shade.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0x00000000, Color.BLACK, Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        box.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        rebuild()
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        c.save()
        c.clipPath(clip)
        c.drawRect(box, fill)
        c.drawRect(box, shade)
        c.restore()
        val x = sat * width
        val y = (1f - value) * height
        ring.strokeWidth = 4f * d
        ring.color = 0x88000000.toInt()
        c.drawCircle(x, y, 10f * d, ring)
        ring.strokeWidth = 2.5f * d
        ring.color = Color.WHITE
        c.drawCircle(x, y, 10f * d, ring)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                sat = (e.x / width).coerceIn(0f, 1f)
                value = 1f - (e.y / height).coerceIn(0f, 1f)
                invalidate()
                onChange?.invoke()
            }
        }
        return true
    }
}

/** The rainbow bar under the square. */
class HueBar(ctx: Context) : View(ctx) {
    var hue = 0f
    var onChange: (() -> Unit)? = null

    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val box = RectF()
    private val d = resources.displayMetrics.density

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val cols = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        bar.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, cols, null, Shader.TileMode.CLAMP)
        box.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(box, h / 2f, h / 2f, Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.clipPath(clip)
        c.drawRect(box, bar)
        c.restore()
        val r = height / 2f
        val x = (r + (hue / 360f) * (width - 2 * r))
        ring.strokeWidth = 4f * d
        ring.color = 0x88000000.toInt()
        c.drawCircle(x, r, r - 1f * d, ring)
        ring.strokeWidth = 2.5f * d
        ring.color = Color.WHITE
        c.drawCircle(x, r, r - 1f * d, ring)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val r = height / 2f
                hue = (((e.x - r) / (width - 2 * r)).coerceIn(0f, 1f)) * 360f
                invalidate()
                onChange?.invoke()
            }
        }
        return true
    }
}

/** The whole chooser as one view. Read the result with [color]. */
class ColorChooserView(ctx: Context, initial: Int) : LinearLayout(ctx) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val hsv = FloatArray(3)
    private val sv = SatValBox(ctx)
    private val hueBar = HueBar(ctx)
    private val hex: EditText
    private val preview = View(ctx)
    private var typing = false

    /** The chosen colour, always fully opaque. */
    val color: Int get() = Color.HSVToColor(floatArrayOf(hueBar.hue, sv.sat, sv.value)) or 0xFF000000.toInt()

    init {
        orientation = LinearLayout.VERTICAL
        Color.colorToHSV(initial, hsv)
        sv.hue = hsv[0]; sv.sat = hsv[1]; sv.value = hsv[2]
        hueBar.hue = hsv[0]

        // top row: preview + hex
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        preview.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        hex = EditText(ctx).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF666666.toInt())
            hint = "#RRGGBB"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(7))
            textSize = 16f
            background = GradientDrawable().apply { setColor(0xFF1A1A1A.toInt()); cornerRadius = dp(10).toFloat() }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) }
        }
        top.addView(preview)
        top.addView(hex)
        addView(top)

        sv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)).apply { topMargin = dp(14) }
        addView(sv)
        hueBar.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)).apply { topMargin = dp(14) }
        addView(hueBar)

        // one compact row of quick colours
        val quick = longArrayOf(
            0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFFE63946, 0xFFFF9F1C,
            0xFFFFE600, 0xFF2ECC71, 0xFF00B7FF, 0xFF3D7BFF, 0xFFB44CFF, 0xFFFF4D8D
        ).map { it.toInt() }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(14) }
        }
        for (q in quick) {
            row.addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(q)
                    setStroke(dp(1), 0x66FFFFFF)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener { setColor(q) }
            })
        }
        addView(row)

        sv.onChange = { fromPad() }
        hueBar.onChange = { sv.hue = hueBar.hue; fromPad() }
        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (typing) return
                val raw = s.toString().trim().removePrefix("#")
                if (raw.length != 6) return
                try {
                    val parsed = Color.parseColor("#$raw")
                    typing = true
                    loadHsv(parsed)
                    typing = false
                    paintPreview()
                } catch (_: Exception) {
                    typing = false
                }
            }
        })
        writeHex()
        paintPreview()
    }

    private fun setColor(c: Int) {
        loadHsv(c)
        writeHex()
        paintPreview()
    }

    private fun loadHsv(c: Int) {
        Color.colorToHSV(c, hsv)
        sv.sat = hsv[1]; sv.value = hsv[2]
        sv.hue = hsv[0]       // rebuilds the square
        hueBar.hue = hsv[0]
        hueBar.invalidate()
        sv.invalidate()
    }

    private fun fromPad() {
        writeHex()
        paintPreview()
    }

    private fun writeHex() {
        typing = true
        hex.setText(String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF))
        hex.setSelection(hex.text.length)
        typing = false
    }

    private fun paintPreview() {
        preview.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(10).toFloat()
            setStroke(dp(2), 0x66FFFFFF)
        }
    }
}
