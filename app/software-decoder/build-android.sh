#!/usr/bin/env bash
set -euo pipefail

# Requires Android NDK r27d, GNU make, and x86 NASM (C-only x86 is available).
# Invocation: ANDROID_NDK_HOME=/path/to/ndk bash build-android.sh [ABI ...]
base="$(cd -- "$(dirname -- "$0")" && pwd)"
version=8.1.3
source="${FFMPEG_SOURCE_DIR:-$base/ffmpeg-$version}"
archive="$base/ffmpeg-$version.tar.xz"
build="${FFMPEG_BUILD_DIR:-$base/android-build}"
output="${ANDROID_LIB_OUTPUT:-$base/android-libs}"
jobs="${BUILD_JOBS:-4}"
api=24

case "$(uname -s)" in
  Linux*) host=linux-x86_64; extension="" ;;
  Darwin*) host=darwin-x86_64; extension="" ;;
  MSYS* | MINGW* | CYGWIN*) host=windows-x86_64; extension=.exe ;;
  *) echo "Unsupported host: $(uname -s)" >&2; exit 2 ;;
esac
ndk="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK root}"
tools="$ndk/toolchains/llvm/prebuilt/$host/bin"
if [[ ! -x "$tools/clang$extension" ]]; then
  echo "Cannot find the NDK clang under $tools" >&2
  exit 2
fi
tools="$(cd -- "$tools" && pwd)"
if [[ ! -f "$source/configure" ]]; then
  if [[ ! -f "$archive" ]]; then
    echo "Need the corresponding FFmpeg source archive: $archive" >&2
    exit 2
  fi
  tar -xJf "$archive" -C "$base"
fi
source="$(cd -- "$source" && pwd)"
mkdir -p "$build" "$output"
build="$(cd -- "$build" && pwd)"
output="$(cd -- "$output" && pwd)"
source_path="$source"
if [[ "$host" == windows-* ]]; then
  source_path="$(cygpath -am "$source")"
fi
file_map="-ffile-prefix-map=$source_path=ffmpeg"
if [[ $# == 0 ]]; then
  set -- armeabi-v7a arm64-v8a x86_64 x86
fi

for abi in "$@"; do
  cpu_args=()
  case "$abi" in
    armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi ;;
    arm64-v8a) arch=aarch64; triple=aarch64-linux-android ;;
    x86) arch=x86; triple=i686-linux-android ;;
    x86_64) arch=x86_64; triple=x86_64-linux-android ;;
    *) echo "Unsupported Android ABI: $abi" >&2; exit 2 ;;
  esac
  # swscale's 32-bit x86 assembler still emits text relocations that bionic
  # and lld reject in an Android shared library. Keep NASM for x86_64 only.
  if [[ "$abi" == x86 ]] || { [[ "$abi" == x86_64 ]] && ! command -v nasm >/dev/null 2>&1; }; then
    cpu_args+=(--disable-x86asm)
  fi
  if [[ "$abi" == x86 ]]; then
    cpu_args+=(--disable-inline-asm)
  fi
  cc=("$tools/clang$extension" "--target=$triple$api")
  # This profile only compiles static libraries, with no executable host
  # generators. Reuse the NDK compiler for configure's compile-only C11 probe
  # on Windows machines with only portable build tools installed.
  hostcc="${FFMPEG_HOST_CC:-$(command -v cc || command -v gcc || printf '%s' "${cc[*]}")}"
  readelf="$tools/llvm-readelf$extension"
  mkdir -p "$build/$abi" "$output/$abi"
  (
    cd "$build/$abi"
    davprefix="$PWD/dav1d/install"
    if [[ "${FFMPEG_LINK_ONLY:-0}" != 1 ]]; then
      bash "$base/build-dav1d.sh" "$abi" "$triple" "$tools" "$api" "$PWD"
      export PKG_CONFIG_LIBDIR="$davprefix/lib/pkgconfig"
      # Use bash directly to support distributions that mount the source tree
      # without preserving its executable bits.
      bash "$source/configure" \
        --target-os=android --arch="$arch" --enable-cross-compile \
        --cc="${cc[*]}" --host-cc="$hostcc" --ar="$tools/llvm-ar$extension" \
        --ranlib="$tools/llvm-ranlib$extension" --nm="$tools/llvm-nm$extension" \
        --strip="$tools/llvm-strip$extension" \
        --disable-everything --disable-autodetect --disable-network \
        --disable-programs --disable-doc --disable-debug --disable-symver \
        --enable-avformat --enable-demuxer=mov,matroska --disable-avfilter --disable-avdevice --disable-swresample \
        --enable-avcodec --enable-avutil --enable-swscale --enable-decoder=hevc,h264,vp9,vp8,libdav1d --enable-libdav1d --pkg-config="${PKG_CONFIG:-pkg-config}" \
        --enable-pic --enable-static --disable-shared \
        --extra-cflags="-ffunction-sections -fdata-sections $file_map" \
        "${cpu_args[@]}"
      make -j"$jobs" libavformat/libavformat.a libavcodec/libavcodec.a libavutil/libavutil.a libswscale/libswscale.a
    fi
    destination="$output/$abi"
    "${cc[@]}" -shared -s -Wl,--gc-sections -Wl,-z,max-page-size=16384 \
      -Wl,-soname,libreplayffmpeg.so -Wl,--no-undefined \
      -Xlinker --version-script -Xlinker "$base/ffmpeg.exports" \
      -Wl,--whole-archive libavformat/libavformat.a libavcodec/libavcodec.a libswscale/libswscale.a libavutil/libavutil.a \
      -Wl,--no-whole-archive "$davprefix/lib/libdav1d.a" -lm -ldl -o "$destination/libreplayffmpeg.so"
    "${cc[@]}" -std=c11 -O2 -shared -s -Wl,--gc-sections -Wl,-z,max-page-size=16384 \
      -Wl,-soname,libreplaysoftvideo.so -Wl,--no-undefined -fvisibility=hidden \
      -ffunction-sections -fdata-sections -I"$source" -I"$PWD" \
      "$base/replay_software_video.c" -L"$destination" -lreplayffmpeg -landroid -lEGL -lGLESv2 -llog -lm \
      -o "$destination/libreplaysoftvideo.so"
    "$readelf" -hld "$destination/libreplayffmpeg.so"
    "$readelf" -hld "$destination/libreplaysoftvideo.so"
  )
done
