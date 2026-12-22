# Third-party software in ESSEN

ESSEN is free software under the **GNU General Public License v3.0 or later** (see `LICENSE`).

## FFmpeg (desktop builds)

The Windows, macOS and Linux apps ship unmodified static builds of **FFmpeg 9.1** (`ffmpeg` and `ffprobe`),
used for video and photo compression. These builds are licensed under the **GPL v3** because they include
GPL components such as libx264 and libx265. FFmpeg is a trademark of Fabrice Bellard; ESSEN is not affiliated with FFmpeg.

Exact builds and where to get their complete corresponding source:

| Platform | Build | Source and build scripts |
|---|---|---|
| Windows x64, Linux x64 | BtbN/FFmpeg-Builds `autobuild-2026-12-22-12-44`, `ffmpeg-n9.1-55-g7b14643730` (gpl) | https://github.com/BtbN/FFmpeg-Builds (scripts) and https://git.ffmpeg.org/ffmpeg.git at `n9.1-55-g7b14643730` |
| macOS arm64 / x64 | Martin Riedl FFmpeg build server, release `9.1` (`1795207104_9.1`, `1795212433_9.1`) | https://ffmpeg.martin-riedl.de (scripts: https://gitlab.com/martinr92/ffmpegbuild) and https://git.ffmpeg.org/ffmpeg.git at `n9.1` |

`scripts/fetch-ffmpeg.sh` pins these versions and verifies their SHA-256 checksums.
If you cannot get the source from those links, open an issue in this repository and we will provide it.

## Libraries

| Component | License |
|---|---|
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 |
| Compose Multiplatform, Jetpack Compose, Material 3 | Apache-2.0 |
| Material Icons (32 outlined icons, copied into EssenIcons.kt) | Apache-2.0 |
| AndroidX Media3 (Transformer, Effect) | Apache-2.0 |
| AndroidX Activity | Apache-2.0 |
