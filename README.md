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
