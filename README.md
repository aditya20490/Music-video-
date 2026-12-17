# Song Video

Android app (Kotlin, no external libraries). The user picks a song. The app reads its tags (title, artist,
cover, embedded lyrics) and renders a 1920x1080, 30 fps MP4 using a "preset" (a visual style).
The original audio is copied into the MP4 bit for bit.

The owner is NOT a programmer. They get code from Claude in chat and paste it into GitHub's web editor.
They build the APK with GitHub Actions (Actions > Build APK > Run workflow > a new Release appears with the APK).
Claude cannot compile this project in chat. Never claim code was compiled or tested. If the Action goes red,
the owner pastes the build log and Claude fixes it.

---

## 1. FOR CLAUDE: how to answer this owner

- Send COMPLETE files, never snippets. The owner replaces whole files (select all, paste).
- Format of every code reply: `File 1`, `File 2`, ... with full code; then "Full file location 1..N";
  then a short plain-language explanation of what changed. Say which files are new and which replace old ones.
- Say honestly that nothing was compiled and any speed gain is a guess until the owner times it.
- Plain language, no jargon. The owner thinks in "what the screen looks like".
- Presets are made from a reference image the owner sends. Work "by eye" in the image's pixel coordinates,
  say the result is close but not literally pixel-identical, and ask for a screenshot of a rendered frame to fine-tune.

## 2. Owner's hard rules (do not break)

1. Audio is never changed. The song's compressed AAC samples are copied into the MP4 as they are. The song is
   decoded ONLY by `AudioAnalyzer`, to measure spectrum bars and VU levels. Never put decoded/re-encoded audio in the output.
   Only AAC (.m4a) songs work with this method (Android's MP4 muxer cannot take MP3/FLAC/WAV/OGG untouched).
   The app shows a clear message for other formats. Supporting MP3 would need an extra library or a re-encode, so ask the owner first.
2. App UI is pure black (#000000), including status and navigation bars.
3. Horizontal video only: 1920x1080, 30 fps. The ratio options (1:1, 9:16, 16:9 choice) were removed on purpose.
4. No manual title / artist / cover / lyrics fields on the main screen. Everything comes from the song's tags.
   Only exception: if the song has no embedded lyrics, a small line offers to load a .lrc or .txt file.
5. The user may change ONLY colours (6 roles, see `Style`) and the font. Nothing else is user-adjustable.
6. Each preset must look like the owner's reference image, as close as possible.
7. Keep the render fast (section 5). Do not make the owner ask for this again in every chat.

## 3. Project map (all code in `app/src/main/java/com/songvideo/app/`)

- `MainActivity.kt`: UI. Home screen ("Choose song") and edit screen (live preview, colour rows, font row,
  preset row if there is more than one preset, "Create video"). Preview is drawn at 1280x720 from
  `Analysis.demo()` at 35% of the song.
- `Presets.kt`: `Style` (colours and font), `PresetDef`, and the `PRESETS` list.
- `Scene.kt`: the `Scene` interface, `SongInfo`, `LyricParser` (plain text or LRC), `squareCrop`, `fontFor`.
- `DeckScene.kt`: the first preset ("Deck", cassette player). Use it as the template for new presets.
- `AudioAnalyzer.kt`: `Analysis` (96 spectrum bars per frame, VU levels in dB per frame, 0 = scale centre), FFT, decoder.
- `TagReader.kt`: embedded lyrics (MP3 ID3 USLT, M4A lyr atom).
- `VideoRenderer.kt`: the render pipeline (section 5). Constants W, H, FPS, bitrate live here.
- Build files: `.github/workflows/build.yml`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`,
  `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`. Debug-signed APK. minSdk 29. Gradle 8.9, AGP 8.5.2, Kotlin 1.9.24, Java 17.

## 4. How to add a new preset

1. Get the reference image from the owner. Its pixel size is the "design space" (Deck uses 2576 x 1449).
   Write every coordinate in design-space pixels and scale once: `sc = w / designWidth`, then `c.scale(sc, sc)`.
2. Copy `DeckScene.kt` to `<Name>Scene.kt`, rename the class, and replace the drawing code. Keep the structure
   (static layer in `init`, small dynamic layer in `draw`).
3. Register it in `Presets.kt`:

        PresetDef("id", "Name", Style(bg = ..., accent = ..., title = ..., artist = ..., lyricOn = ..., lyricOff = ...)) {
            info, st, an, dur, w, h, stereo -> NameScene(info, st, an, dur, w, h, stereo)
        }

   Take the default colours from the reference image. Use the same six colour roles in every preset, because
   `MainActivity.fields` shows exactly those six rows. Add a role only if the preset really needs it, and then update
   `Style` and `MainActivity.fields` together.
4. Nothing else is needed. The preview and the renderer pick the preset up automatically. With more than one preset
   the "Preset" row appears and a tap cycles through them. With about 4+ presets, replace the cycling with a picker dialog.
5. Reuse existing helpers: lyrics (`LyricParser`, and DeckScene's wrap-and-fit code that never cuts a line),
   fonts (`fontFor(st)`), cover (`squareCrop(info.cover)`), spectrum (`an.bar(frame, i)`), VU (`an.vl(frame)`, `an.vr(frame)`,
   frame = `tMs * an.fps / 1000`).
6. Never cut off long text. Wrap it, shrink it, and only as a last resort ellipsize.

Minimal skeleton:

    class MyScene(info: SongInfo, private val st: Style, private val an: Analysis,
                  durationMs: Long, private val w: Int, private val h: Int, stereo: Boolean) : Scene {
        private val sc = w / 2576f
        private val staticBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        init {
            val c = Canvas(staticBmp)
            c.drawColor(st.bg)
            c.save(); c.scale(sc, sc)
            // draw everything that never moves, ONCE
            c.restore()
        }
        override fun draw(c: Canvas, tMs: Long) {
            c.drawBitmap(staticBmp, 0f, 0f, null)   // first op: covers the whole canvas
            c.save(); c.scale(sc, sc)
            // draw only what moves
            c.restore()
        }
    }

## 5. SPEED: how rendering is kept fast (follow these rules in every preset)

A 3-minute song is about 5,400 frames at 1080p. Every millisecond saved per frame saves about 5 seconds overall.

### The pipeline in `VideoRenderer.kt` (do not undo it)

1. The song is analysed once (`AudioAnalyzer`), giving per-frame spectrum and VU arrays.
2. Several DRAWING THREADS (up to 3, depending on CPU cores) each own a separate `Scene` instance and a bitmap,
   and draw different frames at the same time.
3. Finished frames go into a hand-off map keyed by frame number. The encoder loop takes them strictly in order.
   A buffer is taken BEFORE a frame number is claimed. That ordering makes a deadlock impossible. Keep it.
4. The ARGB to YUV420 colour conversion (BT.709, limited range, matching the colour tags on the video) is split
   into horizontal bands and run on 2-4 cores.
5. The hardware H.264 encoder runs with `KEY_PRIORITY = 1` (not real-time, so full speed).
6. The original compressed audio samples are copied into the MP4 interleaved with the video.

### Rules every Scene must follow (the pipeline depends on them)

- `draw(c, tMs)` must be a PURE function of `tMs` (and the read-only `Analysis`). Frames are drawn on different threads
  in any order. No state may carry over from one frame to the next, and no counters or "previous frame" variables.
- Never share mutable objects between Scene instances (each one has its own Paint, Path, Shader, caches).
  Sharing read-only things (`Analysis`, the source cover bitmap) is fine.
- `draw` must start by painting the WHOLE canvas (the bitmaps are reused between frames).
- Everything that does not change goes into a static bitmap built in `init` and is blitted once per frame:
  frame lines, grids, glows, cover art, device bodies, title text, labels. Dither/noise, blurs and large gradients
  belong there.
- Per frame, draw only what really moves (needles, reels, counters, bars, lyric rows, progress).
- NO allocation inside `draw`: no `Paint()`, `Path()`, `LinearGradient()`, `RadialGradient()`, `StaticLayout`, `Bitmap`,
  `String.format` on the hot path, or lists. Create them once as fields. To move a gradient, create it at the origin
  and `translate` the canvas (see `packShader` and `knobGlow` in DeckScene).
- Precompute text work in `init`: wrapping, measuring, shrink-to-fit, upper-casing. Do not call `measureText`
  in a loop per frame.
- Avoid per-frame full-screen effects: blur (`MaskFilter`), shadows (`setShadowLayer`), large rotated or scaled bitmaps,
  `saveLayer` on big areas, full-screen translucent overlays. Bake them into the static bitmap or use cheap vector approximations.
- Pre-scale bitmaps to their final on-screen size in `init`.
- Never run FFT or any audio analysis in a Scene. Read `Analysis`.
- Memory: every drawing thread holds one Scene plus one 1080p bitmap (about 8 MB each). Keep each Scene's static bitmaps small.
  The cover is capped at 1024x1024 by `squareCrop`. `largeHeap` is on in the manifest.

### Not done yet (ideas, ordered by gain; measure first)

1. GPU path: `MediaCodec.createInputSurface()` + `Surface.lockHardwareCanvas()`. It removes `getPixels` and the whole
   colour conversion. Caveats: (a) timestamps are assigned by the system, so rewrite each output sample's
   `presentationTimeUs` to `index * 1_000_000 / FPS`; (b) the encoder picks the RGB-to-YUV matrix itself, so compare colours
   against the CPU path before shipping; (c) hardware canvas differs slightly from the software one (check clips, gradients,
   text). Keep the CPU path as a fallback.
2. Skip unchanged tiles: compare each frame with the previous one (for example 64x16 tiles) and only convert tiles that changed.
   Lyrics are static most of the time. Output stays identical.
3. File size (not speed): the bitrate is 10 Mbps (about 195 MB for 3 minutes). 6 Mbps gives roughly 40% smaller files at the cost of
   softer fine edges and a risk of banding in dark gradients.
4. Ask the owner for the render time (song length vs time taken, phone model) before and after any change.

## 6. Build and release

Actions > "Build APK" > Run workflow. In about 4-5 minutes there is a green tick and a new Release (tag `v<run number>`)
with the APK attached. GitHub adds the source zip automatically.
