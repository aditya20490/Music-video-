package com.songvideo.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private var audioUri: Uri? = null
    private var cover: Bitmap? = null
    private var presetIdx = 0
    private var ratioIdx = 1

    private lateinit var tvAudio: TextView
    private lateinit var tvCover: TextView
    private lateinit var preview: ImageView
    private lateinit var etTitle: EditText
    private lateinit var etArtist: EditText
    private lateinit var etLyrics: EditText
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView
    private lateinit var btnCreate: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.BLACK)
        scroll.fitsSystemWindows = true
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(18), dp(18), dp(40))
        scroll.addView(col)
        setContentView(scroll)

        col.addView(label("Song Video", 26, Color.WHITE, true))
        col.addView(label("Turn a song into a video. Audio stays untouched.", 13, 0xFF888888.toInt(), false))

        col.addView(button("Choose song") { pick("audio/*", 1) })
        tvAudio = label("No song selected", 13, 0xFF888888.toInt(), false)
        col.addView(tvAudio)

        col.addView(button("Choose cover art") { pick("image/*", 2) })
        tvCover = label("Cover is taken from the song if it has one", 13, 0xFF888888.toInt(), false)
        col.addView(tvCover)
        preview = ImageView(this)
        preview.layoutParams = LinearLayout.LayoutParams(dp(110), dp(110)).apply { topMargin = dp(8) }
        preview.scaleType = ImageView.ScaleType.CENTER_CROP
        col.addView(preview)

        etTitle = edit("Title", false)
        etArtist = edit("Artist", false)
        etLyrics = edit("Lyrics (plain text, or LRC with [mm:ss.xx] times)", true)
        col.addView(etTitle); col.addView(etArtist); col.addView(etLyrics)

        val bPreset = button("Preset: ${PRESETS[presetIdx]}") {}
        bPreset.setOnClickListener {
            presetIdx = (presetIdx + 1) % PRESETS.size
            bPreset.text = "Preset: ${PRESETS[presetIdx]}"
        }
        val bRatio = button("Ratio: ${RATIOS[ratioIdx].label}") {}
        bRatio.setOnClickListener {
            ratioIdx = (ratioIdx + 1) % RATIOS.size
            bRatio.text = "Ratio: ${RATIOS[ratioIdx].label}"
        }
        col.addView(bPreset); col.addView(bRatio)

        btnCreate = button("Create video") { create() }
        col.addView(btnCreate)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        bar.progressTintList = ColorStateList.valueOf(Color.WHITE)
        bar.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
        col.addView(bar)
        status = label("", 14, Color.WHITE, false)
        col.addView(status)
    }

    private fun label(t: String, sp: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = t; textSize = sp.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(2))
    }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(0xFF1C1C1C.toInt()); cornerRadius = dp(14).toFloat() }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
    }

    private fun edit(hintText: String, multi: Boolean) = EditText(this).apply {
        hint = hintText
        setHintTextColor(0xFF666666.toInt()); setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(0xFF111111.toInt()); cornerRadius = dp(12).toFloat() }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        if (multi) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6; gravity = Gravity.TOP
        } else inputType = InputType.TYPE_CLASS_TEXT
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
    }

    private fun pick(mime: String, code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = mime
        startActivityForResult(i, code)
    }

    private fun nameOf(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == 1) {
            audioUri = uri
            tvAudio.text = nameOf(uri)
            try {
                val mr = MediaMetadataRetriever()
                mr.setDataSource(this, uri)
                if (etTitle.text.isBlank()) etTitle.setText(mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: "")
                if (etArtist.text.isBlank()) etArtist.setText(mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "")
                val pic = mr.embeddedPicture
                if (cover == null && pic != null) {
                    cover = BitmapFactory.decodeByteArray(pic, 0, pic.size)
                    preview.setImageBitmap(cover)
                    tvCover.text = "Cover taken from the song"
                }
                mr.release()
            } catch (_: Throwable) {}
        } else if (requestCode == 2) {
            try {
                contentResolver.openInputStream(uri)?.use { cover = BitmapFactory.decodeStream(it) }
                preview.setImageBitmap(cover)
                tvCover.text = nameOf(uri)
            } catch (e: Throwable) {
                status.text = "Could not open image: ${e.message}"
            }
        }
    }

    private fun create() {
        val a = audioUri
        if (a == null) { status.text = "Choose a song first"; return }
        val info = SongInfo(etTitle.text.toString(), etArtist.text.toString(), cover, etLyrics.text.toString())
        val preset = presetIdx
        val ratio = RATIOS[ratioIdx]
        btnCreate.isEnabled = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        bar.progress = 0
        status.text = "Rendering... keep the app open"
        Thread {
            try {
                val out = File(cacheDir, "out.mp4")
                VideoRenderer.render(this, a, info, preset, ratio, out) { p ->
                    runOnUiThread { bar.progress = p; status.text = "Rendering $p%" }
                }
                val name = saveToMovies(out)
                runOnUiThread { status.text = "Done. Saved to Movies/SongVideos/$name" }
            } catch (e: Throwable) {
                runOnUiThread { status.text = "Failed: ${e.message ?: e.javaClass.simpleName}" }
            } finally {
                runOnUiThread {
                    btnCreate.isEnabled = true
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }.start()
    }

    private fun saveToMovies(f: File): String {
        val name = "SongVideo_${System.currentTimeMillis()}.mp4"
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SongVideos")
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)!!
        contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        f.delete()
        return name
    }
}
