#!/usr/bin/env bash
set -euo pipefail
# Builds the download/offline container reader only. No network, decoding or encoding.
base="$(cd "$(dirname "$0")" && pwd)"
src="${FFMPEG_SOURCE_DIR:-$base/ffmpeg-8.1.3}"
if [[ ! -f "$src/configure" ]]; then tar -xJf "$base/ffmpeg-8.1.3.tar.xz" -C "$base"; fi
src="$(cd "$src" && pwd)"
case "$(uname -s)" in
  Linux*) host=linux-x86_64; suffix="" ;;
  Darwin*) host=darwin-x86_64; suffix="" ;;
  MSYS*|MINGW*|CYGWIN*) host=windows-x86_64; suffix=.exe ;;
  *) exit 2 ;;
esac
tools="$(cd "${ANDROID_NDK_HOME:?}/toolchains/llvm/prebuilt/$host/bin" && pwd)"
source_path="$src"
if [[ "$host" == windows-* ]]; then source_path="$(cygpath -am "$src")"; fi
out="${ANDROID_LIB_OUTPUT:-$base/../software-libs}"
build="${REMUX_BUILD_DIR:-$base/remux-build}"
mkdir -p "$build" "$out"
out="$(cd "$out" && pwd)"; build="$(cd "$build" && pwd)"
if [[ $# == 0 ]]; then set -- armeabi-v7a arm64-v8a x86_64 x86; fi
for abi in "$@"; do
  case "$abi" in
    armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi ;;
    arm64-v8a) arch=aarch64; triple=aarch64-linux-android ;;
    x86_64) arch=x86_64; triple=x86_64-linux-android ;;
    x86) arch=x86; triple=i686-linux-android ;;
    *) exit 2 ;;
  esac
  mkdir -p "$build/$abi" "$out/$abi"
  (
    cd "$build/$abi"
    cc=("$tools/clang$suffix" "--target=${triple}24")
    if [[ ! -f ffbuild/config.mak ]] || ! grep -q '^#define CONFIG_FLV_DEMUXER 1$' config_components.h; then
      bash "$src/configure" --target-os=android --arch="$arch" --enable-cross-compile \
        --cc="${cc[*]}" --host-cc="${FFMPEG_HOST_CC:-${cc[*]}}" --ar="$tools/llvm-ar$suffix" \
        --ranlib="$tools/llvm-ranlib$suffix" --nm="$tools/llvm-nm$suffix" --strip="$tools/llvm-strip$suffix" \
        --disable-everything --disable-autodetect --disable-network --disable-programs --disable-doc \
        --disable-debug --disable-symver --disable-avdevice --disable-avfilter --disable-swscale \
        --disable-swresample --disable-asm --enable-small --enable-pic --enable-static --disable-shared \
        --enable-demuxer=mpegts,mov,flv --enable-muxer=mp4 --enable-parser=h264,hevc,aac,av1,vp9 \
        --enable-bsf=aac_adtstoasc,extract_extradata \
        --extra-cflags="-ffunction-sections -fdata-sections -ffile-prefix-map=$source_path=ffmpeg"
    fi
    make -j"${BUILD_JOBS:-4}" libavformat/libavformat.a libavcodec/libavcodec.a libavutil/libavutil.a
    if [[ "${REMUX_LIBS_ONLY:-0}" == 1 ]]; then exit; fi
    "${cc[@]}" -std=c11 -Os -shared -s -Wl,--gc-sections -Wl,-z,max-page-size=16384 \
      -Wl,-soname,libreplayremux.so -Wl,--no-undefined -Wl,--exclude-libs,ALL -fvisibility=hidden \
      "$base/replay_remux.c" -I"$src" -I"$PWD" -Wl,--start-group libavformat/libavformat.a \
      libavcodec/libavcodec.a libavutil/libavutil.a -Wl,--end-group -lm -ldl -o "$out/$abi/libreplayremux.so"
  )
done
