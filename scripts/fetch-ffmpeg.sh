#!/usr/bin/env bash
# Downloads a pinned, checksum-verified static ffmpeg + ffprobe for one desktop target and puts them where
# Compose packages them: desktopApp/resources/<target>/. Used by CI; run it locally before packaging.
#
#   scripts/fetch-ffmpeg.sh macos-arm64 | macos-x64 | linux-x64 | windows-x64
#
# Sources (both linked from https://ffmpeg.org/download.html):
#   Windows/Linux: BtbN/FFmpeg-Builds (GPL static builds, sources and build scripts on GitHub)
#   macOS:         Martin Riedl's static builds (https://ffmpeg.martin-riedl.de)
set -euo pipefail

TARGET="${1:?target: macos-arm64 | macos-x64 | linux-x64 | windows-x64}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/desktopApp/resources/$TARGET"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# ---- pinned versions: bump together, checksums are verified against the publisher's own files ----
BTBN_TAG="autobuild-2026-12-22-12-44"
BTBN_NAME="ffmpeg-n9.1-55-g7b14643730"
RIEDL_ARM64="1795207104_9.1"
RIEDL_AMD64="1795212433_9.1"

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
fetch() { curl -fsSL --retry 3 -o "$2" "$1"; }
# unzip is missing from Git Bash on Windows runners; fall back to PowerShell there.
unzip_to() {
  if command -v unzip >/dev/null; then unzip -q -o "$1" -d "$2"
  else
    mkdir -p "$2"
    powershell.exe -NoProfile -Command "Expand-Archive -Force -LiteralPath '$(cygpath -w "$1")' -DestinationPath '$(cygpath -w "$2")'"
  fi
}

mkdir -p "$DEST"
case "$TARGET" in
  linux-x64|windows-x64)
    if [ "$TARGET" = linux-x64 ]; then FILE="$BTBN_NAME-linux64-gpl-9.1.tar.xz"; else FILE="$BTBN_NAME-win64-gpl-9.1.zip"; fi
    BASE="https://github.com/BtbN/FFmpeg-Builds/releases/download/$BTBN_TAG"
    fetch "$BASE/$FILE" "$WORK/$FILE"
    fetch "$BASE/checksums.sha256" "$WORK/checksums.sha256"
    WANT="$(grep " $FILE\$" "$WORK/checksums.sha256" | cut -d' ' -f1)"
    GOT="$(sha256 "$WORK/$FILE")"
    [ -n "$WANT" ] && [ "$WANT" = "$GOT" ] || { echo "checksum mismatch for $FILE" >&2; exit 1; }
    cd "$WORK"
    if [ "$TARGET" = linux-x64 ]; then
      tar -xJf "$FILE"; cp "${FILE%.tar.xz}/bin/ffmpeg" "${FILE%.tar.xz}/bin/ffprobe" "$DEST/"
    else
      unzip_to "$FILE" .; cp "${FILE%.zip}/bin/ffmpeg.exe" "${FILE%.zip}/bin/ffprobe.exe" "$DEST/"
    fi
    ;;
  macos-arm64|macos-x64)
    if [ "$TARGET" = macos-arm64 ]; then ARCH=arm64; VER="$RIEDL_ARM64"; else ARCH=amd64; VER="$RIEDL_AMD64"; fi
    BASE="https://ffmpeg.martin-riedl.de/download/macos/$ARCH/$VER"
    for tool in ffmpeg ffprobe; do
      fetch "$BASE/$tool.zip" "$WORK/$tool.zip"
      fetch "$BASE/$tool.zip.sha256" "$WORK/$tool.zip.sha256"
      WANT="$(cut -d' ' -f1 < "$WORK/$tool.zip.sha256")"
      GOT="$(sha256 "$WORK/$tool.zip")"
      [ "$WANT" = "$GOT" ] || { echo "checksum mismatch for $tool.zip" >&2; exit 1; }
      unzip_to "$WORK/$tool.zip" "$WORK/$tool"
      cp "$WORK/$tool/$tool" "$DEST/"
    done
    ;;
  *) echo "unknown target $TARGET" >&2; exit 1 ;;
esac
chmod 755 "$DEST"/ffmpeg* "$DEST"/ffprobe*
echo "ffmpeg for $TARGET -> $DEST"
ls -la "$DEST"
