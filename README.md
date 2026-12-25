# ApexCut Pro

Adobe Premiere Pro–inspired non-linear video editor (NLE) built natively for **Android Tablets** (Android 10+ / API 29+) using **Kotlin, Jetpack Compose, OpenGL ES 2.0, and Android MediaCodec / MediaMuxer / Media3**.

## Download APK (v1.1.0)

**[Download ApexCut-Pro-v1.1.0.apk (62 MB)](https://github.com/luciferturnedon-ai/ApexCut-Pro/raw/apk-release/ApexCut-Pro-v1.1.0.apk)**

Or browse the [`apk-release` branch](https://github.com/luciferturnedon-ai/ApexCut-Pro/tree/apk-release) directly.

> **v1.1.0 fixes (targeted for Android 10–15 / Redmi Pad 2 Pro 5G / HyperOS):**
> - Replaced blocking preview decoder & buzzing `AudioTrack` loop with hardware-accelerated **Media3 `ExoPlayer` OES video slots + multi-track audio** routed through all GLSL shaders.
> - Fixed timeline drag gestures (stale closures, snap break-free cumulative offset), enabled **vertical track-to-track dragging** (`V1 ↔ V2 ↔ V3`, `A1 ↔ A2 ↔ A3`), widened tablet trim handles (`20dp`), and fixed playhead height & ruler scrubbing.
> - Added local cache fallback for non-persistable HyperOS/MIUI gallery URIs and display cutout safe padding.

Install on your Android tablet (enable *Install unknown apps* if prompted), or via ADB:

```bash
adb install -r ApexCut-Pro-v1.1.0.apk
```

## Key Features

- **Multi-Track Stacked Timeline:** Dynamic unlimited Video (`V1…Vn`) and Audio (`A1…An`) tracks with Mute, Solo, Lock, Visibility, and `VOX SC` sidechain tags.
- **Premiere-Style Editing Tools:** Select (`V`), Track Forward (`A`), Ripple (`B`), Razor/Split (`C`), Slip (`Y`), Keyframe Pen (`P`), Hand (`H`), Type (`T`), Split at Playhead, Ripple Delete, Duplicate, Link/Unlink A/V, Copy/Paste FX Attributes, Markers, Work Area In/Out, Magnetic Snap, and 60-step Undo/Redo.
- **Smooth OpenGL ES Multi-Track Compositor:** Ping-pong FBO rendering with Blend Modes (`Normal`, `Screen`, `Multiply`, `Overlay`, `Add`, `Darken`, `Lighten`), Safe Margins, J/K/L shuttle, frame-by-frame stepping, and playback quality scaling (`Full / 1/2 / 1/4`).
- **Premiere-Style Slow Motion & Speed Ramping:** Constant speed (`0.1×`–`10×`), Reverse playback, Maintain Audio Pitch (WSOLA overlap-add), interactive draggable **Speed Ramp Curve Editor** with presets (*Hero Slow-Mo*, *Montage*, *Jump Cut*, *Bullet Drop*), and 3 **Time Interpolation** modes (`Frame Sampling`, `Frame Blending`, GPU `Optical Flow`).
- **All 6 Inspector Panels:**
  - **Motion:** Position, Scale, Rotation, Opacity with keyframe stopwatches and Flip H/V.
  - **Speed:** Speed/Duration, Reverse, Pitch Preserve, Time Interpolation, Speed Ramp editor.
  - **Color (Lumetri):** 8 cinematic looks, Exposure, Contrast, Highlights, Shadows, Whites, Blacks, Saturation, Vibrance, Temp, Tint, Vignette, Sharpen.
  - **FX & Key:** Blend Modes, Gaussian Blur, Sharpen, Glitch (RGB split + scanlines), Film Grain, YCbCr Chroma Key (Green Screen) with similarity/smoothness/spill suppression, and 7 Transitions.
  - **Audio Mixer:** Live L/R VU meter, Volume keyframes, Stereo Pan, Fade In/Out, 3-band biquad EQ, and voice-triggered Auto-Ducking.
  - **Essential Graphics / Text:** Custom titles, fonts, sizes, colors, stroke, shadow, background box, and animations (`Fade`, `Slide Up`, `Pop Scale`, `Typewriter`).
- **Multi-Format Import & Export:**
  - Import: `MP4`, `MOV`, `MKV`, `WebM`, `3GP`, `M4V`, `AVI`, `TS`, `MP3`, `AAC`, `M4A`, `WAV`, `FLAC`, `OGG`, `Opus`, `PNG`, `JPG`, `WebP`, `HEIC`, `BMP`.
  - Export: `MP4 (H.264 / HEVC)`, `WebM (VP9 / VP8)`, `3GP`, `M4A (AAC)`, `OGG (Opus)`, and uncompressed `WAV (PCM 16-bit)` saved directly to `Movies/ApexCut` or `Music/ApexCut`.
- **Built-in Showcase Demo:** Launch immediately into a multi-track showcase sequence rendered procedurally at 60 fps.

## Building from Source

Requires JDK 17+, Android SDK (`compileSdk 35`, `minSdk 29`), and Gradle 8.8+:

```bash
gradle testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
