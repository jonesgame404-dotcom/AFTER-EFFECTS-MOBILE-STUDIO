# After Effects Mobile Studio

Native Android motion graphics and video editing app inspired by Adobe After Effects.

## What’s included

- **Home screen**: New Project, Open Project, Recent Projects, Templates, Animation Presets, Import Media, Settings
- **Editor workspace**: composition preview, multi-layer timeline, transport controls, graph editor panel, effects/properties panel
- **Tools**: selection, hand, zoom, rotation, pan-behind/anchor, rectangle/rounded-rect/ellipse/polygon/star, pen/add/delete/convert vertex, text, brush, clone stamp, eraser, roto brush, refine edge, puppet pin, camera, 3D transform
- **Animation**: keyframes (position/scale/rotation/opacity/anchor), easing (linear/ease in/ease out/easy ease), motion path overlay, graph editor, expressions (wiggle/loopOut/time/value/math)
- **Effects**: blur, glow, shadow, distort, noise/fractal noise, chromatic aberration, glitch/VHS, chroma/luma key, color correction, curves, levels, hue/saturation, Lumetri-style controls, tritone, invert, fill/gradient/checkerboard, lens flare, particle overlay
- **Compositing**: masks (add/subtract/intersect, feather/opacity/expansion/path keyframes), blend modes, solids/images/video/audio/text/shape/null/adjustment/camera/light/3D layers
- **Text**: custom font family, size, color, alignment, bold/italic, animator presets (typewriter/reveal)
- **3D**: 3D layer toggle, camera/light layers, OBJ model import and wireframe rendering
- **Audio**: audio import, waveform layer, beat/zoom/flash presets
- **Export**: MP4 (H.264/H.265 where supported) via Android MediaCodec/Muxer, 720p/1080p/2K/4K, 24/30/60 fps, bitrate control, render progress + cancel, PNG frame snapshot share
- **Project**: JSON project save/load, auto-save, recent projects

## Build

```bash
gradle assembleDebug
```

The debug APK is generated at:

```
app/build/outputs/apk/debug/app-debug.apk
```

A GitHub Actions workflow (`.github/workflows/build-apk.yml`) also builds the debug APK on push/dispatch and uploads it as an artifact.

## Tech

- Kotlin + Android Views
- MediaCodec / MediaMuxer (export)
- MediaMetadataRetriever (video frame decode)
- Canvas/Bitmap compositing + custom effect renderer
- Gson project persistence

## Media format support (v1.2.0)

### Download
- **APK**: https://github.com/jonesgame404-dotcom/AFTER-EFFECTS-MOBILE-STUDIO/raw/arena/a6723eca-after-effects-mobile-studio/build-logs/app-debug.apk
- **Source ZIP**: https://github.com/jonesgame404-dotcom/AFTER-EFFECTS-MOBILE-STUDIO/raw/arena/a6723eca-after-effects-mobile-studio/build-logs/AFTER-EFFECTS-MOBILE-STUDIO-project.zip

### Image formats (import as 3D plane / scene background / object texture)
| Format | Import | Transparency | Notes |
|---|---|---|---|
| JPG/JPEG | ✅ native | — | |
| PNG | ✅ native | ✅ preserved | RGBA → GL alpha blending + transparent PNG export |
| WebP (still) | ✅ native (API 30+) / FFmpeg | ✅ preserved | WebP lossless export supported |
| GIF (still + animated) | ✅ native + frame extraction | ✅ | animated → real MP4 video layer |
| BMP | ✅ native | — | |
| TIFF | ✅ FFmpeg | ✅ | |
| HEIC/HEIF | ✅ ImageDecoder (API 28+) / FFmpeg | — | |
| SVG | ✅ androidsvg rasterize | ✅ | rasterized at target resolution |
| ICO | ✅ built-in parser | ✅ | PNG + BMP entries |
| AVIF | ✅ ImageDecoder (API 31+) / FFmpeg (dav1d) | ✅ | |
| EXR | ✅ FFmpeg | — | tone-mapped to 8-bit PNG |
| HDR (Radiance) | ✅ FFmpeg | — | tone-mapped to 8-bit PNG |

### Video formats (plane texture, background, timeline, export source)
| Format | Playback | As 3D texture | Trim/seek/frame-step | Export |
|---|---|---|---|---|
| MP4 (H.264/HEVC) | ✅ native | ✅ live SurfaceTexture | ✅ | ✅ MP4 H.264/H.265 |
| MOV/M4V/3GP | ✅ native | ✅ | ✅ | ✅ |
| MKV/WebM | ✅ native | ✅ | ✅ | ✅ WebM (VP9) |
| MPEG-TS | ✅ native | ✅ | ✅ | ✅ |
| AVI/MPEG/MPG/VOB | ✅ FFmpeg → MP4 normalize | ✅ | ✅ | ✅ |
| WMV/ASF/FLV/OGV | ✅ FFmpeg → MP4 normalize | ✅ | ✅ | ✅ |
| GIF animation | ✅ frame extraction / MP4 convert | ✅ | ✅ | ✅ |

### Export
- **Video**: MP4 (H.264/H.265 hardware encoder), WebM (VP9) — 1280×720 / 1920×1080 / 3840×2160, 24/30/60 fps, bitrate control
- **Stills**: PNG / PNG (transparent) / JPG / WebP / WebP lossless — from live 3D GL frames at any timeline position
- Scene OBJ export (existing tool preserved)

### Known limitations
- EXR/HDR tone-mapped to 8-bit output (no 32-bit float export)
- Video with alpha channel (ProRes 4444 etc.) plays with black matte
- Animated WebP export converts to MP4 (WebM/MP4 video layers)
- APK is ~64 MB (FFmpeg native libs for arm64-v8a, armeabi-v7a, x86_64)
- Formats that cannot be supported: RealMedia (RA/RM), DRM-protected content, SWF — no viable open decoder path on Android

### Testing
- 34 JVM unit tests (format magic-byte sniffing, resolution, coverage of every requested format) run in CI on every build — all passing
- CI compiles the full import/playback/export pipeline (Kotlin + GL + FFmpeg binding)
- Device playback must be verified on hardware; the build sandbox has no Android device
