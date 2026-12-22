<p align="center"><img src="branding/out/png/essen-256.png" width="96" alt="ESSEN icon"></p>

<h1 align="center">ESSEN</h1>
<p align="center"><b>Preserve the essence, remove the unnecessary.</b><br>
Compress photos and videos, and see, remove or add the hidden metadata inside them.<br>
Android · Windows · macOS · Linux · free and open source (GPL-3.0)</p>

## What it does

**Compress**
- One-tap presets: Smart share, Balanced HD, Best quality, Tiny, Fit 25 MB, Web, Clean only — or save your own.
- Full control when you want it: resolution, frame rate, H.264 / H.265 / AV1, constant quality, target size or bitrate,
  encoder speed, audio, rotate, trim; photos as JPEG, WebP, AVIF or PNG with quality and maximum size.
- Never makes a file bigger: if compressing would not help, the original quality is kept.

**Metadata**
- **Remove all**: GPS and places, AI labels and content credentials (C2PA, IPTC "trained algorithmic media",
  Stable Diffusion / ComfyUI prompts, ChatGPT, Gemini, Firefly, Midjourney, Sora tags), device make, model and serial
  numbers, names, copyright, dates, hidden thumbnails, editing history, video tags and timed-metadata tracks.
  Pixels and sound are untouched — the image and video data are copied byte for byte.
- **Review & edit**: see everything a file contains, grouped and colour-coded by risk; untick or tick single items,
  whole blocks or whole kinds (e.g. all location data); add or change title, description, author, copyright,
  keywords, date taken, location and rating.
- Keeps the orientation and colour profile by default so pictures still look right (both can be removed).
- Honest limits: invisible watermarks woven into the pixels (e.g. Google SynthID) cannot be removed by any metadata tool.

Formats: JPEG, PNG, WebP, HEIC/HEIF, AVIF, MP4, MOV. Everything runs on your device; nothing is uploaded.

## Download

Every push to `main` publishes a release with:

| Platform | File |
|---|---|
| Android 10+ | `ESSEN-x.y.z-android.apk` |
| Windows 10/11 (x64) | `ESSEN-x.y.z-windows.msi` |
| macOS (Apple Silicon / Intel) | `ESSEN-x.y.z-macos-apple-silicon.dmg` / `-macos-intel.dmg` |
| Linux (x64) | `ESSEN-x.y.z-linux.deb` / `.rpm` |

The desktop installers include FFmpeg; nothing else to install.
The macOS app is not notarized yet: the first time, right-click ESSEN in Applications and choose **Open**.

## Build from source

Requirements: JDK 21, Android SDK with platform `android-37.2`.

```bash
./gradlew :core:test                     # engine tests (need exiftool and ffmpeg on PATH)
./gradlew :desktopApp:run                # run the desktop app (uses ffmpeg from PATH unless bundled)
./gradlew :androidApp:assembleDebug      # Android APK
scripts/fetch-ffmpeg.sh macos-arm64      # bundle FFmpeg (macos-arm64 | macos-x64 | linux-x64 | windows-x64)
./gradlew :desktopApp:packageDmg         # or packageMsi / packageDeb / packageRpm on that OS
```

Project layout: `core` (pure-Kotlin metadata engine and compression settings, shared by every platform),
`shared` (Compose Multiplatform UI + platform layers: FFmpeg on desktop, Media3 on Android), `androidApp`, `desktopApp`.

### Release signing (Android)

Set these repository secrets to sign the APK with your own key (otherwise it is debug-signed):
`ESSEN_KEYSTORE_BASE64` (the .jks file, base64), `ESSEN_KEYSTORE_PASSWORD`, `ESSEN_KEY_ALIAS`, `ESSEN_KEY_PASSWORD`.

## License

ESSEN is free software under the GNU General Public License v3.0 or later — see [LICENSE](LICENSE).
Bundled FFmpeg builds and other components: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
