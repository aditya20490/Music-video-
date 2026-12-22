# Song Video

Android app (Kotlin, no external libraries). The user picks a song. The app reads its tags (title, artist,
cover, embedded lyrics) and renders an MP4 using a "preset" (a visual style). Moving presets are 1920x1080 at 30 fps.
The cover-art (still picture) presets are 4K at 60 fps (square: 2160x2160). The finished video is saved in DCIM/Camera, so it
appears in the Gallery like a normal camera video.
The original audio is copied into the MP4 bit for bit.

The owner is NOT a programmer. They get code from Claude in chat and paste it into GitHub's web editor.
They build the APK with GitHub Actions (Actions > Build APK > Run workflow > a new Release appears with the APK).
Claude cannot compile this project in chat. Never claim code was compiled or tested. If the Action goes red,
the owner pastes the build log and Claude fixes it.

---

## 1. FOR CLAUDE: how to answer this owner

- Send COMPLETE files, never snippets. The owner replaces whole files (select all, paste).
- Format of every code reply: `File 1`, `File 2`,; then "Full file location 1..N";
  then a short plain-language explanation of what changed. note never write code in the message code should stay in the file you will send . Say which files are new and which replace old ones.
- Plain language, no jargon. The owner thinks in "what the screen looks like".
- Presets are made from a description or a reference image the owner sends. Work "by eye" in the image's pixel
  coordinates, say the result is close but not literally pixel-identical, and ask for a screenshot of a rendered frame to fine-tune.
- State your assumptions when a preset description is ambiguous, and make them easy to change (one named constant).

## 2. Owner's hard rules (do not break)

1. Audio is never changed. The song's compressed samples are copied into the MP4 as they are. The song is
   decoded ONLY by `AudioAnalyzer`, to measure spectrum bars and VU levels. Never put decoded/re-encoded audio in the output.
   AAC (.m4a) songs go through Android's `MediaMuxer` (wrapped as `AndroidMux`). MP3 songs go through our own small MP4 writer,
   `Mp4Writer.kt`, because Android's muxer refuses MP3: the MP3 frames are copied in byte for byte and stored as MPEG audio
   (esds object type 0x6B, or 0x69 for 24/22.05/16 kHz). FLAC, WAV and OGG are still not supported (clear message in the app).
   Supporting them would need a re-encode, so ask the owner first.
2. App UI is pure black (#000000), including status and navigation bars. Build every screen with the UI kit in `Ui.kt` (section 3b), so the
   whole app keeps one look. Do not go back to plain `Button` / `Dialog` boxes.
3. Presets are horizontal 1920x1080, 30 fps by default. The global ratio chooser (1:1, 9:16, 16:9) was removed on purpose.
   A preset may still define its own size and speed (`PresetDef.width/height/fps`, even numbers). The three cover presets ask for
   3840x2160 at 60 fps, the square one for 2160x2160 at 60 fps (the owner compared with CapCut and wants the same crispness).
   If a phone's video chip cannot do that, the renderer steps down by itself. Do not bring the ratio chooser back.
   The square preset has a "Video size" row: 2160x2160 (default) or "Original cover" (the cover's own size, at most 3000x3000).
   Original is offered only when the cover's short side is bigger than 2160 (`MainActivity.originalAvailable`). It is passed to
   `VideoRenderer.render(..., sideOverride)`, which returns what was really made (the chip may force 2160 or 30 fps; the app shows it).
   Videos are saved to DCIM/Camera (owner's wish: like CapCut, straight in the Gallery). Do not move them back to Movies.
4. No manual title / artist / cover / lyrics fields on the main screen. Everything comes from the song's tags.
   Only exception: if the song has no embedded lyrics and the preset shows lyrics, a small line offers to load a .lrc or .txt file.
5. The user may change ONLY colours and the font, and only the ones the preset declares (`roles`, `usesFont`).
   A preset with nothing to customise shows no colour or font rows at all.
6. Each preset must look like what the owner described or showed, as close as possible.
7. Keep the render fast (section 5). Do not make the owner ask for this again in every chat.

## 3. Project map (all code in `app/src/main/java/com/songvideo/app/`)

- `Ui.kt`: the UI kit (section 3b). Colours, icons, switch, cards, rows, chips, bottom sheets and the bottom "Create" bar.
- `MainActivity.kt`: UI. Home screen (two big cards: Song video, Compilation video) and edit screen: top bar, a preview that stays pinned
  (live, in the preset's aspect ratio), then a scrolling list: song card, style chips (presets), colour rows, font row, reset link, and a fixed
  bottom bar (`Ui.RenderDock`) that shows Create / progress / result. Only the rows a preset declares are shown.
  Changing preset rebuilds the screen. Colour, font and size pickers are bottom sheets (`ui.sheet`). The preview is drawn at 1280 px wide
  from `Analysis.demo()` at 35% of the song.
- `Presets.kt`: `Style` (colours and font), `PresetDef` (see section 4) and the `PRESETS` list.
- `Scene.kt`: the `Scene` interface (`draw`, `isStatic`), `SongInfo`, `LyricParser` (plain text or LRC), `squareCrop`, `fontFor`.
- `DeckScene.kt`: preset "Deck" (cassette player, lyrics, spectrum, VU). Template for MOVING presets.
- `NeonScene.kt`: preset "Neon glow" (floating cover, glowing title + artist, mirrored spectrum waveform, rising particles in 3
  parallax layers (the cover only floats slowly; it must NOT pulse or change size: the owner dislikes that), light shafts driven by spectrum bars, faint perspective grid, no lyrics). Design space 1112 x 624 (the reference video).
  The reference video's audio was silent, so which bar drives what (waveform envelope, shafts, kick dip of the cover) is our own design.
  Tuning knobs are the named constants at the top (`P_SPEED`, `P_COUNT`, `WAVE_AMP`, `FADE_IN_MS`, ...).
- `CoverPalette.kt`: the colour recognizer `coverPalette(cover, baseStyle)`. Finds the cover's main hue (ignores black / white / grey) and
  returns a Style with matching bg, accent, title, artist, waveform colours (greyscale cover = neutral grey-white). A preset opts in with
  `PresetDef.autoColorOption = true` and `Style.autoColors = true` as default; it must then call `coverPalette` itself when `st.autoColors`
  (Neon does, in its constructor). The edit screen shows a "Match colours to cover art" row: On hides the colour rows; Off shows them,
  starting from the colours the cover gave.
- `ColorPicker.kt`: the free colour chooser (gradient square + hue bar + hex box + one row of quick colours). EVERY colour row of the song maker goes
  through `MainActivity.pickColor`, which shows it (the compilation screen has its own pad). Do not go back to fixed swatches only.
- `CoverScene.kt`: the three cover-art presets (blurred sides, solid-colour sides, square cover only). Template for STATIC presets.
- `AudioAnalyzer.kt`: `Analysis` (96 spectrum bars per frame, VU levels in dB per frame, 0 = scale centre), FFT, decoder.
- `TagReader.kt`: embedded lyrics (MP3 ID3 USLT, M4A lyr atom) and the embedded cover picture (MP3 ID3 APIC, M4A covr atom),
  read straight from the file with no size limit. The cover is read here first because Android's `MediaMetadataRetriever.embeddedPicture`
  fails on huge covers (a 9 MB 3000x3000 JPEG); it is only the fallback now.
- `Mp4Writer.kt`: `OutMux` (what the renderer needs from a muxer), `AndroidMux` (wraps MediaMuxer, for AAC) and `Mp4Writer`
  (our own MP4 writer for MP3: H.264 video + MP3 audio, samples first, index (moov) at the end).
- `VideoRenderer.kt`: the render pipeline (section 5). The size and fps come from the preset; the bitrate knobs (`STILL_BITS_PER_PIXEL`,
  `STILL_GOP_SECONDS`, `MOVING_BITRATE`) are at the top of the file.
- COMPILATION MAKER (separate from the song maker; shares only `OutMux`/`AndroidMux`/`Mp4Writer`; see section 4b):
  `CompilationActivity.kt` (its own screen, opened by the "Compilation video" button on the home screen),
  `CompPresets.kt` (`CompStyle`, `CompSong`, `CompScene`, `CompPresetDef`, `COMP_PRESETS`, `COMP_MAX_SONGS` = 15),
  `JukeboxScene.kt` (preset "Audio jukebox"), `CompilationRenderer.kt` (the renderer).
- Build files: `.github/workflows/build.yml`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`,
  `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`. Debug-signed APK. minSdk 29. Gradle 8.9, AGP 8.5.2, Kotlin 1.9.24, Java 17.

Current presets: Deck, Cover + blurred sides (4K), Square cover only (1:1, 2160x2160), Cover + solid colour sides (4K), Neon glow (1080p, 30 fps).
The three cover presets show only the cover and a background (no text, lyrics or bars) and use a 900/1080 cover size
(`COVER_FRAC` in `CoverScene.kt`). They are all 60 fps. The cover is cut to a square of up to the frame's short side (2160),
so it stays sharp; Deck still uses the 1080 cap (`squareCrop(info.cover)` default).

## 3b. UI kit (`Ui.kt`) and app look

- All UI is built in code (no layout xml). `Ui(ctx)` gives the builders: `appBar`, `sectionLabel`, `group()` (a card whose rows have thin
  dividers), `row` (icon tile + label + value + arrow), `colorRow` (swatch + hex), `switchRow` (animated `ToggleView`), `chip` / `chipsRow`,
  `inputRow`, `primaryButton` (violet to blue pill), `secondaryButton`, `linkButton`, `sheet(title)` + `option(...)` (bottom sheets),
  and `renderDock(...)` (the fixed bottom bar: `idle()`, `rendering()`, `finished(ok, title, detail)`).
- Colours are in `UiColors` (base `BG` is pure black). Icons are drawn by `IconDrawable` (ids in `Ic`). To add an icon add an id and a `when` branch.
- Rules: new screens use these builders; pickers are bottom sheets, never centre dialogs; the Create / progress / result area is always a
  `RenderDock`; activities keep `bar`, `status`, `btnCreate`, `btnOpen` pointing at the dock's views and call `dock.rendering()` and
  `dock.finished(...)` from `create()`. Do not add manual fields to the song screen (tags are read automatically).
- Resources (the only xml in the app): `res/values/themes.xml` (`AppTheme`, black window so there is no white flash), the adaptive icon
  `res/mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`, `res/drawable/ic_launcher_background.xml` (gradient) and
  `ic_launcher_foreground.xml` (white note). The manifest points at them (`android:icon`, `roundIcon`, `theme`).
- Not compiled or run by Claude in chat. After a build, look at every screen once on a phone (small and large) and report what looks off.

## 4. How to add a new preset

1. Get the description or reference image from the owner. The reference image's pixel size is the "design space"
   (Deck uses 2576 x 1449). Write every coordinate in design-space pixels and scale once: `sc = w / designWidth`, then `c.scale(sc, sc)`.
   Presets must also work at other sizes (the preview is 1280 wide), so never hard-code 1920 or 1080 as real pixels.
2. Copy `DeckScene.kt` (moving) or `CoverScene.kt` (static) to `<Name>Scene.kt`, rename, and replace the drawing code.
   Keep the structure: static layer built in `init`, only the moving parts in `draw`.
3. Register it in `Presets.kt`. All options of `PresetDef`:

        PresetDef(
            "id", "Name shown in the picker", Style(bg = .., accent = .., title = .., artist = .., lyricOn = .., lyricOff = ..),
            roles = setOf("bg", "accent"),   // colour rows to show; default ALL_ROLES = all six; emptySet() = none
            usesFont = false,                // show the Font row (default true)
            usesLyrics = false,              // show the lyrics-found line (default true)
            needsAnalysis = false,           // false = skip spectrum/VU measuring (default true)
            width = 1920, height = 1080      // video size, even numbers (default 1920x1080)
        ) { info, st, an, dur, w, h, stereo -> NameScene(info, st, an, dur, w, h, stereo) }

   Role ids: bg, accent, title, artist, lyricOn, lyricOff (these six are `ALL_ROLES`), plus `wave` (waveform line, used only by Neon:
   it is NOT in `ALL_ROLES`, so a preset must list it itself; `Style.wave` has a default value). Labels are in `MainActivity.fields`.
   Take default colours from the reference image. Add a new role only if really needed, and then update `Style`,
   `ALL_ROLES` (it must stay the first declaration in Presets.kt) and `MainActivity.fields` together.
4. Nothing else is needed. The preview, the picker (scrolls when long) and the renderer pick the preset up automatically.
5. Reuse helpers: lyrics (`LyricParser`, DeckScene's wrap-and-fit code that never cuts a line), fonts (`fontFor(st)`),
   cover (`squareCrop(info.cover)`), spectrum (`an.bar(frame, i)`), VU (`an.vl(frame)`, `an.vr(frame)`,
   frame = `tMs * an.fps / 1000`).
6. Moving presets that look "glowing": never use `setShadowLayer` or a blur in `draw`. Pre-render soft sprites (halo, streak, shaft) once in
   `init`, draw them with a `PorterDuff.Mode.ADD` paint, and drive their alpha from the spectrum. Particles are a pure function of time
   (`y = start - speed * t` wrapped), so frames can be drawn on several threads in any order.
7. Never cut off long text. Wrap it, shrink it, and only as a last resort ellipsize.

Skeleton of a MOVING preset:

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

For a STATIC preset (nothing ever moves): build the whole frame in `init`, `draw` just blits it, and add
`override val isStatic: Boolean get() = true`.

## 4b. Compilation maker (one photo + up to 15 songs -> one video)

Completely separate from the song maker: own screen, own presets list, own renderer. Never mix the two (no `Style`, `PRESETS`,
`Scene`, `VideoRenderer` in compilation code, and no compilation code in those).

- Screen (`CompilationActivity`): photo, title texts (3 title lines + header text, any may be empty = hidden), song list
  (add up to 15, move up / down, remove, tap a name to rename), colour rows that open a gradient colour sheet (pad + hex + quick colours),
  title font and list font (built-in or own .ttf/.otf), video size (4K or Full HD), preview (1280 px), Create.
- The song names in the list come from the title tag (file name if none) and can be renamed. Cover art, artist and lyrics of the
  songs are NOT used. The only picture is the user's photo.
- "Background" colour row has an extra option "Use the colour of my photo" (`CompStyle.bgFromPhoto`): `compPhotoColor()` in
  `JukeboxScene.kt` takes the photo's average colour and darkens it (`PHOTO_BG_DARKEN`, `PHOTO_BG_MAX_V`) so the light text stays readable.
- Audio: all songs must be the same type (all MP3 or all AAC/.m4a) with the same sample rate, channel count and (AAC) settings.
  Then their ORIGINAL compressed samples are written one after the other, bit for bit (rule 1 still holds). Mixed types are refused
  in the screen with a plain message (`CompilationRenderer.probeAudio` / `mismatch`). Joining different types would need a re-encode:
  ask the owner first. Song start times (the timestamps in the list) come from the exact audio length of each song
  (last audio block time + one block, read without decoding).
- Speed: the picture only changes when the next song starts, so it is the still-picture technique once per song: draw one picture
  per song (`CompScene.draw(canvas, songIndex)`), encode ONE `GOP_SECONDS` piece with a fresh encoder, copy it until the next song
  starts. At most 15 pieces get encoded. All pieces must share the same SPS/PPS (checked; the render stops with a message if not).
  Same encoder settings as the stills (High profile, VBR, no B-frames, `BITS_PER_PIXEL` 3.0). Helpers `chipVideoCaps`, `probe`,
  `copyCached`, `band` are copies of the private ones in `VideoRenderer.kt` (kept private there on purpose).
- Size ladder: preset size (4K) at 30 fps, then lower fps, then half size. Preset fps is 30 (a still picture needs no more, and the
  owner's chip does 4K at 30). Files can get big for hour-long compilations (Full HD is the small option). `Mp4Writer` (MP3) stops at 4 GB.
- To add a compilation preset: write `<Name>Scene.kt` (implement `CompScene`; build everything in the constructor, `draw` only blits
  the base picture and the per-song marker), add a `CompPresetDef` to `COMP_PRESETS`. Colour rows come from `roles`.
- `JukeboxScene` works in a 1920x1080 design space measured from the owner's reference picture (list rows every 583/15 px starting at
  y 262, names x 1448, timestamps right-aligned at x 1430, speaker icon left of the timestamp, title block 450 px wide centred at x 1012
  between two lines, photo 1300 px wide fading out). A short list is centred around the same middle as a full list of 15.
  Not copied from the reference on purpose: the T-Series logo and the faint light beams across the right side.
- Not compiled or run by Claude in chat. First thing to check after a build: one rendered frame at 4K, a 2-song and a 15-song
  compilation with different timestamps (under and over one hour), a very long song name, a photo with an EXIF rotation.

## 5. SPEED: how rendering is kept fast (follow these rules in every preset)

A 3-minute song is about 5,400 frames. Every millisecond saved per frame saves about 5 seconds overall.

### The pipeline in `VideoRenderer.kt` (do not undo it)

1. If `needsAnalysis` is true, the song is analysed once (`AudioAnalyzer`), giving per-frame spectrum and VU arrays.
   Otherwise this step is skipped.
2. STATIC scenes (`isStatic = true`): the frame is drawn and converted to YUV once. The encoder makes ONE piece of video
   (`STILL_GOP_SECONDS` = 2 s, starting with a keyframe, High profile, variable bitrate, no B-frames when the chip allows). That
   piece is kept in memory and written into the MP4 again and again until the song ends (each copy starts with its own keyframe,
   timestamps shifted). So a still video takes seconds, not minutes, at any resolution. The last copy is cut at the song's end.
   Before encoding, the renderer asks the chip if it can do the preset's size and fps; if not it tries the same fps at half size,
   then 30 fps (`VideoRenderer.render`, candidate list). Do not go back to encoding every frame of a still picture.
3. MOVING scenes: several DRAWING THREADS (2 to 4, depending on CPU cores) each own a separate `Scene` instance, a bitmap and a pixel
   array. Each thread does the WHOLE job for its frames: draw, `getPixels`, and ARGB to YUV420 colour conversion (`toYuv`, BT.709,
   limited range, same numbers as `band`). A drawing thread that cannot get its Scene (for example out of memory) just does not join.
4. Finished frames (small Y/U/V byte arrays, `Yuv`) go into a hand-off map keyed by frame number. The encoder loop takes them strictly
   in order and only copies the planes into the chip's buffer (`copyCached`). A buffer is taken BEFORE a frame number is claimed.
   That ordering makes a deadlock impossible. Keep it.
5. The moving encoder is asked to run flat out (`KEY_PRIORITY = 1` and `KEY_OPERATING_RATE = Short.MAX_VALUE`; `openEncoder` retries
   without the operating rate if the chip refuses it).
6. After a moving render, the "Done" message has a line "Speed: Nx ... draw X ms, colour Y ms, encoder side waited Z%". Use it to
   find the bottleneck before optimising: big "draw" = make the Scene cheaper; "waited" near 0 % = the chip (or the file writing) is
   the limit, adding drawing threads will not help; large "waited" = drawing is the limit.
7. The original compressed audio samples are copied into the MP4 interleaved with the video (through `AndroidMux` for AAC, `Mp4Writer` for MP3).

### Rendering in the background (`RenderService.kt`)

Both screens (`MainActivity` and `CompilationActivity`) start a foreground service (type dataSync) before they start the render thread.
The service renders nothing: it only keeps the app process "important" (so Android does not freeze or kill it when the person leaves
the app or the screen turns off), shows a progress notification, and holds a partial CPU wake lock (so the render does not slow down
with the screen off). The render threads are the same as before.
- Screen code: `RenderService.begin(appCtx, title)` before the thread, `RenderService.progress(appCtx, stage, pct)` in the progress
  callback, `RenderService.end(appCtx, ok, text, uri)` when done or failed. Always pass `applicationContext` (the screen may be gone).
- `RenderService.busy` blocks a second render from starting while one is still running (they share cache files).
- The Back button during a render now sends the app to the background (`moveTaskToBack`) instead of refusing.
- Manifest: FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, POST_NOTIFICATIONS, WAKE_LOCK and the `<service>` entry. Android 13+ asks for
  notification permission when Create is tapped; a "no" does not stop the render (only the notification is hidden).
- Do not move rendering into the service's own thread or change the drawing pipeline for this. Keep it as a keep-alive only.

### Rules every Scene must follow (the pipeline depends on them)

- `draw(c, tMs)` must be a PURE function of `tMs` (and the read-only `Analysis`). Frames are drawn on different threads
  in any order. No state may carry over from one frame to the next, and no counters or "previous frame" variables.
- Never share mutable objects between Scene instances (each one has its own Paint, Path, Shader, caches).
  Sharing read-only things (`Analysis`, the source cover bitmap) is fine.
- `draw` must start by painting the WHOLE canvas (the bitmaps are reused between frames).
- Everything that does not change goes into a static bitmap built in `init` and is blitted once per frame:
  frame lines, grids, glows, cover art, device bodies, title text, labels. Dither/noise, blurs and large gradients
  belong there. Do heavy blurs on a tiny copy and stretch it up (see `CoverScene.drawBlurred`).
- Per frame, draw only what really moves (needles, reels, counters, bars, lyric rows, progress).
- NO allocation inside `draw`: no `Paint()`, `Path()`, `LinearGradient()`, `RadialGradient()`, `StaticLayout`, `Bitmap`,
  `String.format` on the hot path, or lists. Create them once as fields. To move a gradient, create it at the origin
  and `translate` the canvas (see `packShader` and `knobGlow` in DeckScene).
- Precompute text work in `init`: wrapping, measuring, shrink-to-fit, upper-casing. Do not call `measureText`
  in a loop per frame.
- Avoid per-frame full-screen effects: blur (`MaskFilter`), shadows (`setShadowLayer`), large rotated or scaled bitmaps,
  `saveLayer` on big areas, full-screen translucent overlays. Bake them into the static bitmap or use cheap vector approximations.
- Pre-scale bitmaps to their final on-screen size in `init`.
  (Neon does this for its halo and light shafts and draws them 1:1 with a no-smoothing paint. Also bake the constant part of any
  per-frame overlay into the static bitmap and only draw the music-driven rest, skipping it when it is zero.)
- Never run FFT or any audio analysis in a Scene. Read `Analysis`.
- If a preset does not read `Analysis`, set `needsAnalysis = false` in its `PresetDef`.
- Memory: every drawing thread holds one Scene plus one video-size bitmap (about 8 MB at 1080p). Keep each Scene's static bitmaps small.
  The cover is capped at 1080x1080 by `squareCrop`. `largeHeap` is on in the manifest.

### Not done yet (ideas, ordered by gain; measure first)

1. GPU path for MOVING presets: `MediaCodec.createInputSurface()` + `Surface.lockHardwareCanvas()`. It removes `getPixels` and the whole
   colour conversion. Caveats: (a) timestamps are assigned by the system, so rewrite each output sample's
   `presentationTimeUs` to `index * 1_000_000 / FPS`; (b) the encoder picks the RGB-to-YUV matrix itself, so compare colours
   against the CPU path before shipping; (c) hardware canvas differs slightly from the software one (check clips, gradients,
   text). Keep the CPU path as a fallback.
2. Skip unchanged tiles: compare each frame with the previous one (for example 64x16 tiles) and only convert tiles that changed.
   Lyrics are static most of the time. Output stays identical.
3. File size (not speed): the bitrate for moving presets is 10 Mbps (about 195 MB for 3 minutes). 6 Mbps gives roughly 40% smaller files
   at the cost of softer fine edges and a risk of banding in dark gradients.
4. Ask the owner for the render time (song length vs time taken, phone model) before and after any change.

## 5b. Quality notes (owner compared with CapCut)

- Audio copy bug fixed: an m4a with an edit list (for example "Sicko Mode (edited)") starts with a silent priming sample that
  `MediaExtractor` reports with a NEGATIVE time. Only `-1` means end of audio. Negative times are skipped, never treated as the end.
  (Symptom was a video with no sound at all.)

- The owner's phone H.264 chip reports a biggest picture of 3840 wide x 2176 high, so 3000x3000 is impossible in H.264 there. (The
  983,040 macroblocks/s speed limit explains why 2160 is 30 fps, not why 3000 fails: my earlier guess about that was wrong.)
  Fallback chain for the "Original cover" option: H.264 at the asked size, then H.265 (HEVC) at the asked size (`Cand` list in
  `VideoRenderer.render`; H.265 is only tried when `sideOverride > 0`), then the chip's biggest square (e.g. 2176), then 2160, then half.
  Each step also walks the fps ladder first. `Mp4Writer` writes H.265 (`hvc1` + `hvcC`, parameter sets from the encoder, 4:2:0 8 bit);
  Android's own muxer (AAC songs) handles H.265 by itself. The H.265 path is untested on a real chip as of this writing: if a file
  does not play, look at `hvcC()` in `Mp4Writer.kt` first. HEVC level 5.x caps a picture at about 8.9 million pixels (about 2985x2985),
  so even a chip that supports H.265 may refuse 3000x3000; the "Done" message then names the reason.

- The owner's phone chip is limited to 983,040 macroblocks (16x16 blocks) per second (H.264 level 5.1). That is why 2160x2160 comes out
  at 30 fps (60 is over the limit) and why 3000x3000 only works at 27 fps or less. `VideoRenderer.render` therefore keeps the BIGGEST
  size and lowers fps first (ladder 60, 30, 25, 24, 20, 15), and `probe()` asks the chip before any scene is built. If a size is still
  refused, the "Done" message says why. A webm made by another tool does not prove the H.264 chip can do it (webm is a different,
  software-made format).

- `MainActivity.decodeSmall` keeps the cover at full quality up to 3000 px on its short side (`COVER_KEEP`). Before, it shrank a
  3000x3000 cover to 1500x1500, which made the 2160 video soft. Do not lower it again.
- The old blur came from the 1080 cap on the cover and the 1080x1080 / 30 fps output. CapCut exported 2160x2160 at 60 fps.
- The still bitrate is `width x height x STILL_BITS_PER_PIXEL` (3.0: about 14 Mbps for 2160x2160, 25 Mbps for 4K). Raise it if the
  owner still wants crisper, lower it for smaller files. Ask for a screenshot of a zoomed frame and the file size.
- Moving presets (Deck) are still 1080p / 30 fps / 10 Mbps. Making them 4K needs the GPU path from "Not done yet".

## 6. Build and release

Actions > "Build APK" > Run workflow. In about 4-5 minutes there is a green tick and a new Release (tag `v<run number>`)
with the APK attached. GitHub adds the source zip automatically.
